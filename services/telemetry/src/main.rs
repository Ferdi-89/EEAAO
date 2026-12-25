mod geo;

use std::{net::SocketAddr, time::Duration};

use axum::{
    extract::{Path, Query, State},
    http::{HeaderMap, StatusCode},
    routing::{delete, get, post},
    Json, Router,
};
use chrono::{DateTime, Utc};
use eeaao_common::{
    auth::{load_internal_token, verify_internal_request, HEADER_INTERNAL_TOKEN},
    config::EeaaoConfig,
    db::init_sqlite_pool,
    error::{AppError, AppResult},
    events::{HealthResponse, NotificationChannel, NotificationRequest},
    logging::init_logging,
};
use serde::{Deserialize, Serialize};
use sqlx::{Row, SqlitePool};
use uuid::Uuid;

const RAW_TELEMETRY_RETENTION_DAYS: i64 = 30;
const RAW_LOCATION_RETENTION_DAYS: i64 = 90;

#[derive(Clone)]
struct AppState {
    config: EeaaoConfig,
    pool: SqlitePool,
    http: reqwest::Client,
    internal_token: String,
}

#[tokio::main(flavor = "multi_thread", worker_threads = 2)]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let config = EeaaoConfig::load()?;
    init_logging("eeaao-telemetry", &config.log_level);

    let pool = init_sqlite_pool(
        &config.db_path("telemetry"),
        config.sqlite.cache_size_kb,
        config.sqlite.busy_timeout_ms,
    )
    .await?;
    init_schema(&pool).await?;

    let http = reqwest::Client::builder()
        .timeout(Duration::from_secs(10))
        .build()?;
    let internal_token = load_internal_token();
    let bind_addr: SocketAddr = config.services.telemetry_bind.parse()?;

    let state = AppState {
        config,
        pool,
        http,
        internal_token,
    };

    // Automatic retention cleanup every 24 hours
    let ret_state = state.clone();
    tokio::spawn(async move {
        let mut ticker = tokio::time::interval(Duration::from_secs(86_400));
        loop {
            ticker.tick().await;
            if let Err(e) = run_retention(&ret_state.pool, Utc::now()).await {
                tracing::warn!(error = %e, "telemetry retention job failed");
            }
        }
    });

    let app = build_router(state);
    let listener = tokio::net::TcpListener::bind(bind_addr).await?;
    tracing::info!(%bind_addr, "eeaao-telemetry listening");
    axum::serve(listener, app)
        .with_graceful_shutdown(shutdown_signal())
        .await?;
    Ok(())
}

fn build_router(state: AppState) -> Router {
    Router::new()
        .route("/healthz", get(healthz))
        // Telemetry (gateway strips /api/v1/telemetry prefix)
        .route("/batch", post(ingest_batch))
        .route("/usage", get(get_usage))
        .route("/summary", get(get_summary))
        .route("/retention/run", post(trigger_retention))
        // Find My Phone (gateway preserves /fmp prefix)
        .route("/fmp/:device_id/location", post(post_location))
        .route("/fmp/:device_id/latest", get(get_latest_location))
        .route("/fmp/:device_id/history", get(get_location_history))
        .route("/fmp/:device_id/command", post(send_fmp_command))
        .route("/fmp/:device_id/commands", get(list_fmp_commands))
        .route("/fmp/:device_id/commands/:cmd_id/ack", post(ack_fmp_command))
        .route("/fmp/geofences", get(list_geofences).post(create_geofence))
        .route("/fmp/geofences/:id", delete(delete_geofence))
        .with_state(state)
}

pub(crate) async fn init_schema(pool: &SqlitePool) -> AppResult<()> {
    sqlx::raw_sql(
        r#"
        CREATE TABLE IF NOT EXISTS device_telemetry (
            id TEXT PRIMARY KEY,
            device_id TEXT NOT NULL,
            metric_type TEXT NOT NULL,
            app_package TEXT,
            duration_secs INTEGER NOT NULL DEFAULT 0,
            battery_pct INTEGER,
            cpu_pct REAL,
            ram_mb REAL,
            network_type TEXT,
            meta_json TEXT NOT NULL DEFAULT '{}',
            recorded_at TEXT NOT NULL,
            created_at TEXT NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_telem_device_time ON device_telemetry(device_id, recorded_at DESC);

        CREATE TABLE IF NOT EXISTS daily_usage_summary (
            id TEXT PRIMARY KEY,
            device_id TEXT NOT NULL,
            day TEXT NOT NULL,
            app_package TEXT NOT NULL,
            total_duration_secs INTEGER NOT NULL DEFAULT 0,
            sample_count INTEGER NOT NULL DEFAULT 0,
            avg_battery_pct REAL,
            updated_at TEXT NOT NULL,
            UNIQUE(device_id, day, app_package)
        );
        CREATE INDEX IF NOT EXISTS idx_summary_device_day ON daily_usage_summary(device_id, day DESC);

        CREATE TABLE IF NOT EXISTS device_locations (
            id TEXT PRIMARY KEY,
            device_id TEXT NOT NULL,
            latitude REAL NOT NULL,
            longitude REAL NOT NULL,
            accuracy_m REAL,
            altitude_m REAL,
            speed_mps REAL,
            battery_pct INTEGER,
            provider TEXT,
            recorded_at TEXT NOT NULL,
            created_at TEXT NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_loc_device_time ON device_locations(device_id, recorded_at DESC);

        CREATE TABLE IF NOT EXISTS fmp_commands (
            id TEXT PRIMARY KEY,
            device_id TEXT NOT NULL,
            command TEXT NOT NULL,
            payload_json TEXT NOT NULL DEFAULT '{}',
            status TEXT NOT NULL DEFAULT 'pending',
            requested_by TEXT NOT NULL,
            created_at TEXT NOT NULL,
            acked_at TEXT
        );
        CREATE INDEX IF NOT EXISTS idx_fmp_cmd_device ON fmp_commands(device_id, status, created_at ASC);

        CREATE TABLE IF NOT EXISTS geofences (
            id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            device_id TEXT,
            latitude REAL NOT NULL,
            longitude REAL NOT NULL,
            radius_m REAL NOT NULL,
            alert_on_enter INTEGER NOT NULL DEFAULT 1,
            alert_on_exit INTEGER NOT NULL DEFAULT 1,
            last_state_json TEXT NOT NULL DEFAULT '{}',
            created_at TEXT NOT NULL
        );
        "#,
    )
    .execute(pool)
    .await?;
    Ok(())
}

async fn healthz() -> Json<HealthResponse> {
    Json(HealthResponse::ok("eeaao-telemetry"))
}

// --- Device Telemetry ---

#[derive(Debug, Deserialize)]
struct TelemetrySample {
    metric_type: String,
    app_package: Option<String>,
    #[serde(default)]
    duration_secs: i64,
    battery_pct: Option<i64>,
    cpu_pct: Option<f64>,
    ram_mb: Option<f64>,
    network_type: Option<String>,
    #[serde(default)]
    meta: serde_json::Value,
    recorded_at: DateTime<Utc>,
}

#[derive(Debug, Deserialize)]
struct TelemetryBatchRequest {
    device_id: String,
    samples: Vec<TelemetrySample>,
}

async fn ingest_batch(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<TelemetryBatchRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("telemetry:write")?;
    let accepted = store_telemetry_batch(&state.pool, &req).await?;
    Ok((
        StatusCode::ACCEPTED,
        Json(serde_json::json!({
            "device_id": req.device_id,
            "accepted": accepted,
        })),
    ))
}

pub(crate) async fn store_telemetry_batch(
    pool: &SqlitePool,
    req: &TelemetryBatchRequest,
) -> AppResult<usize> {
    if req.device_id.trim().is_empty() {
        return Err(AppError::BadRequest("device_id is required".into()));
    }
    if req.samples.len() > 500 {
        return Err(AppError::BadRequest("max 500 samples per batch".into()));
    }

    let now = Utc::now().to_rfc3339();
    let mut tx = pool.begin().await?;
    let mut accepted = 0usize;

    for s in &req.samples {
        let id = Uuid::new_v4().to_string();
        let recorded = s.recorded_at.to_rfc3339();
        let day = s.recorded_at.format("%Y-%m-%d").to_string();
        let app_key = s
            .app_package
            .as_deref()
            .filter(|v| !v.trim().is_empty())
            .unwrap_or("_device_")
            .to_string();
        let meta_json = serde_json::to_string(&s.meta).unwrap_or_else(|_| "{}".into());
        let duration = s.duration_secs.max(0);
        let batt = s.battery_pct.map(|b| b.clamp(0, 100));

        sqlx::query(
            r#"
            INSERT INTO device_telemetry
            (id, device_id, metric_type, app_package, duration_secs, battery_pct, cpu_pct, ram_mb, network_type, meta_json, recorded_at, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            "#,
        )
        .bind(&id)
        .bind(req.device_id.trim())
        .bind(&s.metric_type)
        .bind(&s.app_package)
        .bind(duration)
        .bind(batt)
        .bind(s.cpu_pct)
        .bind(s.ram_mb)
        .bind(&s.network_type)
        .bind(&meta_json)
        .bind(&recorded)
        .bind(&now)
        .execute(&mut *tx)
        .await?;

        let summary_id = format!("{}:{}:{}", req.device_id.trim(), day, app_key);
        let batt_val = batt.map(|b| b as f64);
        sqlx::query(
            r#"
            INSERT INTO daily_usage_summary
            (id, device_id, day, app_package, total_duration_secs, sample_count, avg_battery_pct, updated_at)
            VALUES (?, ?, ?, ?, ?, 1, ?, ?)
            ON CONFLICT(device_id, day, app_package) DO UPDATE SET
                total_duration_secs = total_duration_secs + excluded.total_duration_secs,
                avg_battery_pct = CASE
                    WHEN excluded.avg_battery_pct IS NULL THEN avg_battery_pct
                    WHEN avg_battery_pct IS NULL THEN excluded.avg_battery_pct
                    ELSE ((avg_battery_pct * sample_count) + excluded.avg_battery_pct) / (sample_count + 1)
                END,
                sample_count = sample_count + 1,
                updated_at = excluded.updated_at
            "#,
        )
        .bind(&summary_id)
        .bind(req.device_id.trim())
        .bind(&day)
        .bind(&app_key)
        .bind(duration)
        .bind(batt_val)
        .bind(&now)
        .execute(&mut *tx)
        .await?;

        accepted += 1;
    }

    tx.commit().await?;
    Ok(accepted)
}

#[derive(Debug, Deserialize)]
struct UsageQuery {
    device_id: Option<String>,
    limit: Option<i64>,
}

async fn get_usage(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<UsageQuery>,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("telemetry:read")?;
    let limit = q.limit.unwrap_or(100).clamp(1, 500);
    let rows = match q.device_id {
        Some(dev) => {
            sqlx::query(
                "SELECT id, device_id, metric_type, app_package, duration_secs, battery_pct, cpu_pct, ram_mb, network_type, recorded_at FROM device_telemetry WHERE device_id = ? ORDER BY recorded_at DESC LIMIT ?",
            )
            .bind(dev)
            .bind(limit)
            .fetch_all(&state.pool)
            .await?
        }
        None => {
            sqlx::query(
                "SELECT id, device_id, metric_type, app_package, duration_secs, battery_pct, cpu_pct, ram_mb, network_type, recorded_at FROM device_telemetry ORDER BY recorded_at DESC LIMIT ?",
            )
            .bind(limit)
            .fetch_all(&state.pool)
            .await?
        }
    };

    Ok(Json(
        rows.into_iter()
            .map(|r| {
                serde_json::json!({
                    "id": r.get::<String, _>("id"),
                    "device_id": r.get::<String, _>("device_id"),
                    "metric_type": r.get::<String, _>("metric_type"),
                    "app_package": r.get::<Option<String>, _>("app_package"),
                    "duration_secs": r.get::<i64, _>("duration_secs"),
                    "battery_pct": r.get::<Option<i64>, _>("battery_pct"),
                    "cpu_pct": r.get::<Option<f64>, _>("cpu_pct"),
                    "ram_mb": r.get::<Option<f64>, _>("ram_mb"),
                    "network_type": r.get::<Option<String>, _>("network_type"),
                    "recorded_at": r.get::<String, _>("recorded_at"),
                })
            })
            .collect(),
    ))
}

#[derive(Debug, Deserialize)]
struct SummaryQuery {
    device_id: Option<String>,
    range: Option<String>,
}

async fn get_summary(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<SummaryQuery>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("telemetry:read")?;
    let days = parse_range_days(q.range.as_deref().unwrap_or("7d"));
    let since_day = (Utc::now() - chrono::Duration::days(days))
        .format("%Y-%m-%d")
        .to_string();

    let rows = match &q.device_id {
        Some(dev) => {
            sqlx::query(
                "SELECT device_id, day, app_package, total_duration_secs, sample_count, avg_battery_pct FROM daily_usage_summary WHERE device_id = ? AND day >= ? ORDER BY day DESC, total_duration_secs DESC",
            )
            .bind(dev)
            .bind(&since_day)
            .fetch_all(&state.pool)
            .await?
        }
        None => {
            sqlx::query(
                "SELECT device_id, day, app_package, total_duration_secs, sample_count, avg_battery_pct FROM daily_usage_summary WHERE day >= ? ORDER BY day DESC, total_duration_secs DESC",
            )
            .bind(&since_day)
            .fetch_all(&state.pool)
            .await?
        }
    };

    let mut total_screen_secs = 0_i64;
    let items: Vec<serde_json::Value> = rows
        .into_iter()
        .map(|r| {
            let dur: i64 = r.get("total_duration_secs");
            total_screen_secs += dur;
            serde_json::json!({
                "device_id": r.get::<String, _>("device_id"),
                "day": r.get::<String, _>("day"),
                "app_package": r.get::<String, _>("app_package"),
                "total_duration_secs": dur,
                "sample_count": r.get::<i64, _>("sample_count"),
                "avg_battery_pct": r.get::<Option<f64>, _>("avg_battery_pct"),
            })
        })
        .collect();

    Ok(Json(serde_json::json!({
        "since_day": since_day,
        "days": days,
        "total_duration_secs": total_screen_secs,
        "items": items,
    })))
}

fn parse_range_days(raw: &str) -> i64 {
    raw.trim()
        .trim_end_matches('d')
        .parse::<i64>()
        .unwrap_or(7)
        .clamp(1, 365)
}

async fn trigger_retention(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("telemetry:write")?;
    let report = run_retention(&state.pool, Utc::now()).await?;
    Ok(Json(report))
}

pub(crate) async fn run_retention(pool: &SqlitePool, now: DateTime<Utc>) -> AppResult<serde_json::Value> {
    let telem_cutoff = (now - chrono::Duration::days(RAW_TELEMETRY_RETENTION_DAYS)).to_rfc3339();
    let loc_cutoff = (now - chrono::Duration::days(RAW_LOCATION_RETENTION_DAYS)).to_rfc3339();

    let telem_del = sqlx::query("DELETE FROM device_telemetry WHERE recorded_at < ?")
        .bind(&telem_cutoff)
        .execute(pool)
        .await?
        .rows_affected();
    let loc_del = sqlx::query("DELETE FROM device_locations WHERE recorded_at < ?")
        .bind(&loc_cutoff)
        .execute(pool)
        .await?
        .rows_affected();

    Ok(serde_json::json!({
        "deleted_telemetry": telem_del,
        "deleted_locations": loc_del,
        "telemetry_cutoff": telem_cutoff,
        "location_cutoff": loc_cutoff,
    }))
}

// --- Find My Phone ---

#[derive(Debug, Deserialize)]
struct LocationPingRequest {
    latitude: f64,
    longitude: f64,
    accuracy_m: Option<f64>,
    altitude_m: Option<f64>,
    speed_mps: Option<f64>,
    battery_pct: Option<i64>,
    provider: Option<String>,
    recorded_at: Option<DateTime<Utc>>,
}

async fn post_location(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(device_id): Path<String>,
    Json(req): Json<LocationPingRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("fmp:write")?;
    if !(-90.0..=90.0).contains(&req.latitude) || !(-180.0..=180.0).contains(&req.longitude) {
        return Err(AppError::BadRequest("invalid latitude/longitude".into()));
    }

    let id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();
    let recorded_at = req.recorded_at.unwrap_or_else(Utc::now).to_rfc3339();
    let batt = req.battery_pct.map(|b| b.clamp(0, 100));

    sqlx::query(
        r#"
        INSERT INTO device_locations
        (id, device_id, latitude, longitude, accuracy_m, altitude_m, speed_mps, battery_pct, provider, recorded_at, created_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        "#,
    )
    .bind(&id)
    .bind(&device_id)
    .bind(req.latitude)
    .bind(req.longitude)
    .bind(req.accuracy_m)
    .bind(req.altitude_m)
    .bind(req.speed_mps)
    .bind(batt)
    .bind(&req.provider)
    .bind(&recorded_at)
    .bind(&now)
    .execute(&state.pool)
    .await?;

    let triggered = evaluate_geofences(&state, &device_id, req.latitude, req.longitude).await?;

    Ok((
        StatusCode::CREATED,
        Json(serde_json::json!({
            "id": id,
            "device_id": device_id,
            "latitude": req.latitude,
            "longitude": req.longitude,
            "recorded_at": recorded_at,
            "geofence_events": triggered,
        })),
    ))
}

async fn evaluate_geofences(
    state: &AppState,
    device_id: &str,
    lat: f64,
    lon: f64,
) -> AppResult<Vec<serde_json::Value>> {
    let rows = sqlx::query(
        "SELECT id, name, device_id, latitude, longitude, radius_m, alert_on_enter, alert_on_exit, last_state_json FROM geofences WHERE device_id IS NULL OR device_id = ?",
    )
    .bind(device_id)
    .fetch_all(&state.pool)
    .await?;

    let mut events = Vec::new();
    for r in rows {
        let gf_id: String = r.get("id");
        let name: String = r.get("name");
        let gf_lat: f64 = r.get("latitude");
        let gf_lon: f64 = r.get("longitude");
        let radius_m: f64 = r.get("radius_m");
        let on_enter = r.get::<i64, _>("alert_on_enter") != 0;
        let on_exit = r.get::<i64, _>("alert_on_exit") != 0;
        let raw_state: String = r.get("last_state_json");
        let mut map: serde_json::Map<String, serde_json::Value> =
            serde_json::from_str(&raw_state).unwrap_or_default();
        let prev_inside = map.get(device_id).and_then(|v| v.as_bool());

        let (now_inside, transition) =
            geo::detect_transition(prev_inside, gf_lat, gf_lon, radius_m, lat, lon);

        map.insert(device_id.to_string(), serde_json::Value::Bool(now_inside));
        sqlx::query("UPDATE geofences SET last_state_json = ? WHERE id = ?")
            .bind(serde_json::Value::Object(map).to_string())
            .bind(&gf_id)
            .execute(&state.pool)
            .await?;

        if let Some(tr) = transition {
            let should_alert = (tr == geo::GeofenceTransition::Entered && on_enter)
                || (tr == geo::GeofenceTransition::Exited && on_exit);
            if should_alert {
                let kind = match tr {
                    geo::GeofenceTransition::Entered => "entered",
                    geo::GeofenceTransition::Exited => "exited",
                };
                notify_event(
                    state,
                    &format!("Geofence {name}"),
                    &format!("Perangkat '{device_id}' {kind} area '{name}'"),
                    4,
                    serde_json::json!({
                        "kind": "geofence",
                        "geofence_id": gf_id,
                        "device_id": device_id,
                        "transition": kind,
                    }),
                )
                .await;
                events.push(serde_json::json!({ "geofence": name, "transition": kind }));
            }
        }
    }

    Ok(events)
}

async fn get_latest_location(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(device_id): Path<String>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("fmp:read")?;
    let row = sqlx::query(
        "SELECT id, device_id, latitude, longitude, accuracy_m, altitude_m, speed_mps, battery_pct, provider, recorded_at FROM device_locations WHERE device_id = ? ORDER BY recorded_at DESC LIMIT 1",
    )
    .bind(&device_id)
    .fetch_optional(&state.pool)
    .await?
    .ok_or_else(|| AppError::NotFound("no location recorded for device".into()))?;

    Ok(Json(map_location(&row)))
}

#[derive(Debug, Deserialize)]
struct HistoryQuery {
    limit: Option<i64>,
}

async fn get_location_history(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(device_id): Path<String>,
    Query(q): Query<HistoryQuery>,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("fmp:read")?;
    let limit = q.limit.unwrap_or(50).clamp(1, 500);
    let rows = sqlx::query(
        "SELECT id, device_id, latitude, longitude, accuracy_m, altitude_m, speed_mps, battery_pct, provider, recorded_at FROM device_locations WHERE device_id = ? ORDER BY recorded_at DESC LIMIT ?",
    )
    .bind(&device_id)
    .bind(limit)
    .fetch_all(&state.pool)
    .await?;

    Ok(Json(rows.iter().map(map_location).collect()))
}

fn map_location(r: &sqlx::sqlite::SqliteRow) -> serde_json::Value {
    serde_json::json!({
        "id": r.get::<String, _>("id"),
        "device_id": r.get::<String, _>("device_id"),
        "latitude": r.get::<f64, _>("latitude"),
        "longitude": r.get::<f64, _>("longitude"),
        "accuracy_m": r.get::<Option<f64>, _>("accuracy_m"),
        "altitude_m": r.get::<Option<f64>, _>("altitude_m"),
        "speed_mps": r.get::<Option<f64>, _>("speed_mps"),
        "battery_pct": r.get::<Option<i64>, _>("battery_pct"),
        "provider": r.get::<Option<String>, _>("provider"),
        "recorded_at": r.get::<String, _>("recorded_at"),
    })
}

#[derive(Debug, Deserialize)]
struct FmpCommandRequest {
    command: String,
    #[serde(default)]
    payload: serde_json::Value,
}

async fn send_fmp_command(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(device_id): Path<String>,
    Json(req): Json<FmpCommandRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("fmp:write")?;

    let cmd = req.command.trim().to_ascii_lowercase();
    if !matches!(cmd.as_str(), "locate" | "ring" | "lost_mode" | "clear_lost_mode") {
        return Err(AppError::BadRequest(
            "command must be one of: locate, ring, lost_mode, clear_lost_mode".into(),
        ));
    }

    let id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();
    let payload_json = serde_json::to_string(&req.payload).unwrap_or_else(|_| "{}".into());

    sqlx::query(
        "INSERT INTO fmp_commands (id, device_id, command, payload_json, status, requested_by, created_at) VALUES (?, ?, ?, ?, 'pending', ?, ?)",
    )
    .bind(&id)
    .bind(&device_id)
    .bind(&cmd)
    .bind(&payload_json)
    .bind(&auth.subject)
    .bind(&now)
    .execute(&state.pool)
    .await?;

    // Broadcast real-time command via eeaao-notify (WS + ntfy)
    notify_event(
        &state,
        &format!("Find My Phone: {cmd}"),
        &format!("Perintah '{cmd}' dikirim ke '{device_id}'"),
        5,
        serde_json::json!({
            "kind": "fmp_command",
            "command_id": id,
            "device_id": device_id,
            "command": cmd,
            "payload": req.payload,
        }),
    )
    .await;

    Ok((
        StatusCode::ACCEPTED,
        Json(serde_json::json!({
            "id": id,
            "device_id": device_id,
            "command": cmd,
            "status": "pending",
            "created_at": now,
        })),
    ))
}

#[derive(Debug, Deserialize)]
struct CommandQuery {
    status: Option<String>,
}

async fn list_fmp_commands(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(device_id): Path<String>,
    Query(q): Query<CommandQuery>,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("fmp:read")?;
    let status = q.status.unwrap_or_else(|| "pending".to_string());
    let rows = sqlx::query(
        "SELECT id, device_id, command, payload_json, status, requested_by, created_at, acked_at FROM fmp_commands WHERE device_id = ? AND status = ? ORDER BY created_at ASC LIMIT 50",
    )
    .bind(&device_id)
    .bind(&status)
    .fetch_all(&state.pool)
    .await?;

    Ok(Json(
        rows.into_iter()
            .map(|r| {
                let raw: String = r.get("payload_json");
                serde_json::json!({
                    "id": r.get::<String, _>("id"),
                    "device_id": r.get::<String, _>("device_id"),
                    "command": r.get::<String, _>("command"),
                    "payload": serde_json::from_str::<serde_json::Value>(&raw).unwrap_or(serde_json::Value::Null),
                    "status": r.get::<String, _>("status"),
                    "requested_by": r.get::<String, _>("requested_by"),
                    "created_at": r.get::<String, _>("created_at"),
                    "acked_at": r.get::<Option<String>, _>("acked_at"),
                })
            })
            .collect(),
    ))
}

async fn ack_fmp_command(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path((device_id, cmd_id)): Path<(String, String)>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("fmp:write")?;
    let now = Utc::now().to_rfc3339();
    let res = sqlx::query(
        "UPDATE fmp_commands SET status = 'acked', acked_at = ? WHERE id = ? AND device_id = ?",
    )
    .bind(&now)
    .bind(&cmd_id)
    .bind(&device_id)
    .execute(&state.pool)
    .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("command not found".into()));
    }
    Ok(Json(serde_json::json!({ "id": cmd_id, "status": "acked", "acked_at": now })))
}

#[derive(Debug, Deserialize, Serialize)]
struct CreateGeofenceRequest {
    name: String,
    device_id: Option<String>,
    latitude: f64,
    longitude: f64,
    radius_m: f64,
    #[serde(default = "default_true")]
    alert_on_enter: bool,
    #[serde(default = "default_true")]
    alert_on_exit: bool,
}

fn default_true() -> bool {
    true
}

async fn list_geofences(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("fmp:read")?;
    let rows = sqlx::query(
        "SELECT id, name, device_id, latitude, longitude, radius_m, alert_on_enter, alert_on_exit, created_at FROM geofences ORDER BY created_at DESC",
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(
        rows.into_iter()
            .map(|r| {
                serde_json::json!({
                    "id": r.get::<String, _>("id"),
                    "name": r.get::<String, _>("name"),
                    "device_id": r.get::<Option<String>, _>("device_id"),
                    "latitude": r.get::<f64, _>("latitude"),
                    "longitude": r.get::<f64, _>("longitude"),
                    "radius_m": r.get::<f64, _>("radius_m"),
                    "alert_on_enter": r.get::<i64, _>("alert_on_enter") != 0,
                    "alert_on_exit": r.get::<i64, _>("alert_on_exit") != 0,
                    "created_at": r.get::<String, _>("created_at"),
                })
            })
            .collect(),
    ))
}

async fn create_geofence(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<CreateGeofenceRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("fmp:write")?;
    if req.name.trim().is_empty() || req.radius_m <= 0.0 {
        return Err(AppError::BadRequest("name and radius_m > 0 are required".into()));
    }
    let id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();
    sqlx::query(
        "INSERT INTO geofences (id, name, device_id, latitude, longitude, radius_m, alert_on_enter, alert_on_exit, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
    )
    .bind(&id)
    .bind(req.name.trim())
    .bind(&req.device_id)
    .bind(req.latitude)
    .bind(req.longitude)
    .bind(req.radius_m)
    .bind(if req.alert_on_enter { 1_i64 } else { 0_i64 })
    .bind(if req.alert_on_exit { 1_i64 } else { 0_i64 })
    .bind(&now)
    .execute(&state.pool)
    .await?;

    Ok((StatusCode::CREATED, Json(serde_json::json!({
        "id": id,
        "name": req.name.trim(),
        "device_id": req.device_id,
        "latitude": req.latitude,
        "longitude": req.longitude,
        "radius_m": req.radius_m,
    }))))
}

async fn delete_geofence(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<StatusCode> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("fmp:write")?;
    let res = sqlx::query("DELETE FROM geofences WHERE id = ?")
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("geofence not found".into()));
    }
    Ok(StatusCode::NO_CONTENT)
}

async fn notify_event(
    state: &AppState,
    title: &str,
    body: &str,
    priority: u8,
    data: serde_json::Value,
) {
    let url = format!("http://{}/internal/notify", state.config.services.notify_bind);
    let req = NotificationRequest {
        title: title.to_string(),
        body: body.to_string(),
        priority,
        channels: vec![NotificationChannel::Ws, NotificationChannel::Ntfy],
        topic: None,
        data,
    };
    let _ = state
        .http
        .post(&url)
        .header(HEADER_INTERNAL_TOKEN, &state.internal_token)
        .json(&req)
        .send()
        .await;
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
    tracing::info!("shutdown signal received");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn telemetry_batch_rolls_up_daily_summary_and_retention_cleans_raw() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();

        let old_ts = Utc::now() - chrono::Duration::days(45);
        let new_ts = Utc::now();
        store_telemetry_batch(
            &pool,
            &TelemetryBatchRequest {
                device_id: "pixel-1".into(),
                samples: vec![
                    TelemetrySample {
                        metric_type: "app_usage".into(),
                        app_package: Some("com.example.app".into()),
                        duration_secs: 120,
                        battery_pct: Some(80),
                        cpu_pct: None,
                        ram_mb: None,
                        network_type: Some("wifi".into()),
                        meta: serde_json::json!({}),
                        recorded_at: old_ts,
                    },
                    TelemetrySample {
                        metric_type: "app_usage".into(),
                        app_package: Some("com.example.app".into()),
                        duration_secs: 60,
                        battery_pct: Some(60),
                        cpu_pct: None,
                        ram_mb: None,
                        network_type: Some("wifi".into()),
                        meta: serde_json::json!({}),
                        recorded_at: new_ts,
                    },
                ],
            },
        )
        .await
        .unwrap();

        let rep = run_retention(&pool, Utc::now()).await.unwrap();
        assert_eq!(rep["deleted_telemetry"].as_u64(), Some(1));

        let remaining_raw: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM device_telemetry")
            .fetch_one(&pool)
            .await
            .unwrap();
        assert_eq!(remaining_raw, 1);

        let summaries: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM daily_usage_summary")
            .fetch_one(&pool)
            .await
            .unwrap();
        assert_eq!(summaries, 2);
    }
}
