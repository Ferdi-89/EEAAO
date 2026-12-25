mod integrations;
mod rrule;

use std::{net::SocketAddr, time::Duration};

use axum::{
    extract::{Path, Query, State},
    http::{HeaderMap, StatusCode},
    routing::{delete, get, patch, post},
    Json, Router,
};
use chrono::{DateTime, Utc};
use eeaao_common::{
    auth::{load_internal_token, verify_internal_request, HEADER_INTERNAL_TOKEN},
    config::EeaaoConfig,
    db::init_sqlite_pool,
    error::{AppError, AppResult},
    events::{EventEnvelope, HealthResponse, NotificationChannel, NotificationRequest},
    logging::init_logging,
};
use serde::Deserialize;
use sqlx::{Row, SqlitePool};
use uuid::Uuid;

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
    init_logging("eeaao-planner", &config.log_level);

    let pool = init_sqlite_pool(
        &config.db_path("planner"),
        config.sqlite.cache_size_kb,
        config.sqlite.busy_timeout_ms,
    )
    .await?;
    init_schema(&pool).await?;

    let http = reqwest::Client::builder()
        .timeout(Duration::from_secs(15))
        .build()?;
    let internal_token = load_internal_token();
    let bind_addr: SocketAddr = config.services.planner_bind.parse()?;

    let state = AppState {
        config,
        pool,
        http,
        internal_token,
    };

    // Lightweight background loop checking due alarms every 15s
    let alarm_state = state.clone();
    tokio::spawn(async move {
        alarm_loop(alarm_state).await;
    });

    let app = build_router(state);
    let listener = tokio::net::TcpListener::bind(bind_addr).await?;
    tracing::info!(%bind_addr, "eeaao-planner listening");
    axum::serve(listener, app)
        .with_graceful_shutdown(shutdown_signal())
        .await?;
    Ok(())
}

fn build_router(state: AppState) -> Router {
    Router::new()
        .route("/healthz", get(healthz))
        // Alarms
        .route("/alarms", get(list_alarms).post(create_alarm))
        .route("/alarms/:id", patch(update_alarm).delete(delete_alarm))
        .route("/alarms/:id/snooze", post(snooze_alarm))
        .route("/alarms/:id/ring", post(ring_alarm))
        // Schedules & RRULE expansion
        .route("/schedules", get(list_schedules).post(create_schedule))
        .route("/schedules/expand", get(expand_schedules))
        .route("/schedules/:id", patch(update_schedule).delete(delete_schedule))
        // Tasks
        .route("/tasks", get(list_tasks).post(create_task))
        .route("/tasks/:id", patch(update_task).delete(delete_task))
        // Todos
        .route("/todos", get(list_todos).post(create_todo))
        .route("/todos/:id", patch(update_todo).delete(delete_todo))
        // Goals (Notion-grade Target hubs grouping alarms, schedules, tasks, todos, notes)
        .route("/goals", get(list_goals).post(create_goal))
        .route("/goals/:id", get(get_goal_detail).patch(update_goal).delete(delete_goal))
        // Notes + FTS5 Search
        .route("/notes", get(list_notes).post(create_note))
        .route("/notes/search", get(search_notes))
        .route("/notes/:id", patch(update_note).delete(delete_note))
        // National Holidays
        .route("/holidays", get(list_holidays).post(create_holiday))
        .route("/holidays/:id", delete(delete_holiday))
        .route("/holidays/sync", post(sync_holidays))
        // External Calendar / Workspace Integrations
        .route("/integrations/google-calendar/sync", post(sync_google_cal))
        .route("/integrations/notion/sync", post(sync_notion))
        .route("/integrations/status", get(integrations_status))
        .with_state(state)
}

pub(crate) async fn init_schema(pool: &SqlitePool) -> AppResult<()> {
    sqlx::raw_sql(
        r#"
        CREATE TABLE IF NOT EXISTS alarms (
            id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            trigger_at TEXT NOT NULL,
            rrule TEXT,
            enabled INTEGER NOT NULL DEFAULT 1,
            last_triggered_at TEXT,
            created_at TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS schedules (
            id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            description TEXT NOT NULL DEFAULT '',
            start_at TEXT NOT NULL,
            end_at TEXT,
            rrule TEXT,
            timezone TEXT NOT NULL DEFAULT 'Asia/Jakarta',
            source TEXT NOT NULL DEFAULT 'local',
            external_id TEXT,
            created_at TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS tasks (
            id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            description TEXT NOT NULL DEFAULT '',
            priority TEXT NOT NULL DEFAULT 'medium',
            status TEXT NOT NULL DEFAULT 'pending',
            due_at TEXT,
            tags TEXT NOT NULL DEFAULT '',
            source TEXT NOT NULL DEFAULT 'local',
            created_at TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS todos (
            id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            done INTEGER NOT NULL DEFAULT 0,
            due_at TEXT,
            created_at TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS goals (
            id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            description TEXT NOT NULL DEFAULT '',
            target_value REAL NOT NULL,
            current_value REAL NOT NULL DEFAULT 0,
            unit TEXT NOT NULL DEFAULT 'units',
            deadline TEXT,
            created_at TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS notes (
            id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            body TEXT NOT NULL DEFAULT '',
            tags TEXT NOT NULL DEFAULT '',
            pinned INTEGER NOT NULL DEFAULT 0,
            created_at TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );

        CREATE VIRTUAL TABLE IF NOT EXISTS notes_fts USING fts5(
            title, body, tags, content='notes', content_rowid='rowid'
        );

        CREATE TRIGGER IF NOT EXISTS notes_ai AFTER INSERT ON notes BEGIN
            INSERT INTO notes_fts(rowid, title, body, tags)
            VALUES (new.rowid, new.title, new.body, new.tags);
        END;

        CREATE TRIGGER IF NOT EXISTS notes_ad AFTER DELETE ON notes BEGIN
            INSERT INTO notes_fts(notes_fts, rowid, title, body, tags)
            VALUES ('delete', old.rowid, old.title, old.body, old.tags);
        END;

        CREATE TRIGGER IF NOT EXISTS notes_au AFTER UPDATE ON notes BEGIN
            INSERT INTO notes_fts(notes_fts, rowid, title, body, tags)
            VALUES ('delete', old.rowid, old.title, old.body, old.tags);
            INSERT INTO notes_fts(rowid, title, body, tags)
            VALUES (new.rowid, new.title, new.body, new.tags);
        END;

        CREATE TABLE IF NOT EXISTS holidays (
            id TEXT PRIMARY KEY,
            date TEXT NOT NULL,
            name TEXT NOT NULL,
            country TEXT NOT NULL DEFAULT 'ID',
            is_national INTEGER NOT NULL DEFAULT 1,
            source TEXT NOT NULL DEFAULT 'manual',
            updated_at TEXT NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_holidays_date ON holidays(country, date);

        CREATE TABLE IF NOT EXISTS external_sync_state (
            id TEXT PRIMARY KEY,
            provider TEXT NOT NULL UNIQUE,
            cursor TEXT,
            last_status TEXT NOT NULL,
            last_synced_at TEXT NOT NULL
        );
        "#,
    )
    .execute(pool)
    .await?;

    // Safe idempotent migrations for existing SQLite databases (zero data loss)
    for (col, def) in [
        ("status", "TEXT NOT NULL DEFAULT 'active'"),
        ("priority", "TEXT NOT NULL DEFAULT 'medium'"),
        ("category", "TEXT NOT NULL DEFAULT 'umum'"),
        ("progress_mode", "TEXT NOT NULL DEFAULT 'auto'"),
        ("cover_color", "TEXT NOT NULL DEFAULT '#3E46C9'"),
    ] {
        ensure_column(pool, "goals", col, def).await?;
    }
    for tbl in ["alarms", "schedules", "tasks", "todos", "notes"] {
        ensure_column(pool, tbl, "goal_id", "TEXT").await?;
        let idx_sql = format!("CREATE INDEX IF NOT EXISTS idx_{tbl}_goal_id ON {tbl}(goal_id)");
        sqlx::query(&idx_sql).execute(pool).await?;
    }
    Ok(())
}

async fn ensure_column(pool: &SqlitePool, table: &str, column: &str, definition: &str) -> AppResult<()> {
    let info_sql = format!("PRAGMA table_info({table})");
    let rows = sqlx::query(&info_sql).fetch_all(pool).await?;
    let exists = rows.iter().any(|r| r.get::<String, _>("name") == column);
    if !exists {
        let alter = format!("ALTER TABLE {table} ADD COLUMN {column} {definition}");
        sqlx::query(&alter).execute(pool).await?;
    }
    Ok(())
}

/// Normalizes optional `goal_id`: `None` keeps existing, `Some("")` unlinks (`None`), `Some(id)` verifies existence.
async fn normalize_goal_id_update(
    pool: &SqlitePool,
    existing: Option<String>,
    incoming: Option<String>,
) -> AppResult<Option<String>> {
    match incoming {
        None => Ok(existing),
        Some(raw) => {
            let trimmed = raw.trim();
            if trimmed.is_empty() {
                Ok(None)
            } else {
                ensure_goal_exists(pool, trimmed).await?;
                Ok(Some(trimmed.to_string()))
            }
        }
    }
}

async fn normalize_goal_id_create(pool: &SqlitePool, incoming: Option<String>) -> AppResult<Option<String>> {
    match incoming {
        None => Ok(None),
        Some(raw) => {
            let trimmed = raw.trim();
            if trimmed.is_empty() {
                Ok(None)
            } else {
                ensure_goal_exists(pool, trimmed).await?;
                Ok(Some(trimmed.to_string()))
            }
        }
    }
}

async fn ensure_goal_exists(pool: &SqlitePool, goal_id: &str) -> AppResult<()> {
    let found: Option<String> = sqlx::query_scalar("SELECT id FROM goals WHERE id = ?")
        .bind(goal_id)
        .fetch_optional(pool)
        .await?;
    if found.is_none() {
        return Err(AppError::NotFound(format!("goal '{goal_id}' not found")));
    }
    Ok(())
}

async fn healthz() -> Json<HealthResponse> {
    Json(HealthResponse::ok("eeaao-planner"))
}

fn publish_planner_change(state: &AppState, resource: &'static str, action: &'static str, id: String) {
    let url = format!("http://{}/internal/events", state.config.services.gateway_bind);
    let token = state.internal_token.clone();
    let http = state.http.clone();
    let event = EventEnvelope {
        id: Uuid::new_v4().to_string(),
        topic: "planner.changed".into(),
        source: "eeaao-planner".into(),
        timestamp: Utc::now(),
        payload: serde_json::json!({ "resource": resource, "action": action, "id": id }),
    };
    tokio::spawn(async move {
        let _ = http
            .post(&url)
            .header(HEADER_INTERNAL_TOKEN, token)
            .json(&event)
            .send()
            .await;
    });
}

// --- Alarms ---

#[derive(Debug, Deserialize)]
struct CreateAlarmRequest {
    title: String,
    trigger_at: DateTime<Utc>,
    rrule: Option<String>,
    #[serde(default = "default_true")]
    enabled: bool,
    goal_id: Option<String>,
}

#[derive(Debug, Deserialize)]
struct UpdateAlarmRequest {
    title: Option<String>,
    trigger_at: Option<DateTime<Utc>>,
    rrule: Option<String>,
    enabled: Option<bool>,
    goal_id: Option<String>,
}

fn default_true() -> bool {
    true
}

fn map_alarm_row(r: &sqlx::sqlite::SqliteRow) -> serde_json::Value {
    serde_json::json!({
        "id": r.get::<String, _>("id"),
        "title": r.get::<String, _>("title"),
        "trigger_at": r.get::<String, _>("trigger_at"),
        "rrule": r.get::<Option<String>, _>("rrule"),
        "enabled": r.get::<i64, _>("enabled") != 0,
        "last_triggered_at": r.get::<Option<String>, _>("last_triggered_at"),
        "goal_id": r.get::<Option<String>, _>("goal_id"),
        "created_at": r.get::<String, _>("created_at"),
        "updated_at": r.get::<String, _>("updated_at"),
    })
}

async fn list_alarms(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:read")?;
    let rows = sqlx::query(
        "SELECT id, title, trigger_at, rrule, enabled, last_triggered_at, goal_id, created_at, updated_at FROM alarms ORDER BY trigger_at ASC",
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(rows.iter().map(map_alarm_row).collect()))
}

async fn create_alarm(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<CreateAlarmRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    if req.title.trim().is_empty() {
        return Err(AppError::BadRequest("title is required".into()));
    }
    let goal_id = normalize_goal_id_create(&state.pool, req.goal_id).await?;
    let id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();
    let trigger = req.trigger_at.to_rfc3339();
    sqlx::query(
        "INSERT INTO alarms (id, title, trigger_at, rrule, enabled, goal_id, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
    )
    .bind(&id)
    .bind(req.title.trim())
    .bind(&trigger)
    .bind(&req.rrule)
    .bind(if req.enabled { 1_i64 } else { 0_i64 })
    .bind(&goal_id)
    .bind(&now)
    .bind(&now)
    .execute(&state.pool)
    .await?;
    publish_planner_change(&state, "alarms", "create", id.clone());
    Ok((
        StatusCode::CREATED,
        Json(serde_json::json!({
            "id": id,
            "title": req.title.trim(),
            "trigger_at": trigger,
            "rrule": req.rrule,
            "enabled": req.enabled,
            "goal_id": goal_id,
            "created_at": now
        })),
    ))
}

async fn update_alarm(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(req): Json<UpdateAlarmRequest>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let existing = sqlx::query("SELECT title, trigger_at, rrule, enabled, goal_id FROM alarms WHERE id = ?")
        .bind(&id)
        .fetch_optional(&state.pool)
        .await?
        .ok_or_else(|| AppError::NotFound("alarm not found".into()))?;

    let title = req.title.unwrap_or_else(|| existing.get("title"));
    let trigger_at = req
        .trigger_at
        .map(|d| d.to_rfc3339())
        .unwrap_or_else(|| existing.get("trigger_at"));
    let rrule = match req.rrule {
        Some(r) if r.trim().is_empty() => None,
        Some(r) => Some(r),
        None => existing.get("rrule"),
    };
    let enabled = req
        .enabled
        .map(|b| if b { 1_i64 } else { 0_i64 })
        .unwrap_or_else(|| existing.get("enabled"));
    let goal_id = normalize_goal_id_update(&state.pool, existing.get("goal_id"), req.goal_id).await?;
    let now = Utc::now().to_rfc3339();

    sqlx::query("UPDATE alarms SET title = ?, trigger_at = ?, rrule = ?, enabled = ?, goal_id = ?, updated_at = ? WHERE id = ?")
        .bind(&title)
        .bind(&trigger_at)
        .bind(&rrule)
        .bind(enabled)
        .bind(&goal_id)
        .bind(&now)
        .bind(&id)
        .execute(&state.pool)
        .await?;

    publish_planner_change(&state, "alarms", "update", id.clone());
    Ok(Json(serde_json::json!({
        "id": id, "title": title, "trigger_at": trigger_at, "rrule": rrule, "enabled": enabled != 0, "goal_id": goal_id, "updated_at": now
    })))
}

async fn delete_alarm(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<StatusCode> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let res = sqlx::query("DELETE FROM alarms WHERE id = ?")
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("alarm not found".into()));
    }
    publish_planner_change(&state, "alarms", "delete", id);
    Ok(StatusCode::NO_CONTENT)
}

#[derive(Debug, Deserialize)]
struct SnoozeAlarmRequest {
    #[serde(default = "default_snooze_minutes")]
    minutes: i64,
}

fn default_snooze_minutes() -> i64 {
    5
}

async fn snooze_alarm(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
    req: Option<Json<SnoozeAlarmRequest>>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let minutes = req.map(|Json(r)| r.minutes).unwrap_or(5).clamp(1, 1440);
    let next_at = (Utc::now() + chrono::Duration::minutes(minutes)).to_rfc3339();
    let now = Utc::now().to_rfc3339();
    let res = sqlx::query("UPDATE alarms SET trigger_at = ?, enabled = 1, updated_at = ? WHERE id = ?")
        .bind(&next_at)
        .bind(&now)
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("alarm not found".into()));
    }
    publish_planner_change(&state, "alarms", "update", id.clone());
    Ok(Json(serde_json::json!({
        "id": id,
        "trigger_at": next_at,
        "enabled": true,
        "snoozed_minutes": minutes,
    })))
}

async fn ring_alarm(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let row = sqlx::query("SELECT title FROM alarms WHERE id = ?")
        .bind(&id)
        .fetch_optional(&state.pool)
        .await?
        .ok_or_else(|| AppError::NotFound("alarm not found".into()))?;
    let title: String = row.get("title");
    let url = format!("http://{}/internal/notify", state.config.services.notify_bind);
    let nreq = NotificationRequest {
        title: format!("Alarm (Tes): {title}"),
        body: "Pengingat tes dikirim dari server EEAAO.".into(),
        priority: 5,
        channels: vec![NotificationChannel::Ntfy, NotificationChannel::Ws],
        topic: None,
        data: serde_json::json!({ "kind": "alarm_test", "alarm_id": id }),
    };
    let dispatched = state
        .http
        .post(&url)
        .header(HEADER_INTERNAL_TOKEN, &state.internal_token)
        .json(&nreq)
        .send()
        .await
        .map(|r| r.status().is_success())
        .unwrap_or(false);
    Ok(Json(serde_json::json!({ "id": id, "title": title, "dispatched": dispatched })))
}

async fn alarm_loop(state: AppState) {
    let mut ticker = tokio::time::interval(Duration::from_secs(15));
    loop {
        ticker.tick().await;
        if let Err(e) = trigger_due_alarms(&state).await {
            tracing::warn!(error = %e, "alarm check failed");
        }
    }
}

async fn trigger_due_alarms(state: &AppState) -> AppResult<()> {
    let now = Utc::now();
    let now_str = now.to_rfc3339();
    let rows = sqlx::query(
        "SELECT id, title, trigger_at, rrule FROM alarms WHERE enabled = 1 AND trigger_at <= ?",
    )
    .bind(&now_str)
    .fetch_all(&state.pool)
    .await?;

    for row in rows {
        let id: String = row.get("id");
        let title: String = row.get("title");
        let trigger_raw: String = row.get("trigger_at");
        let rrule_opt: Option<String> = row.get("rrule");

        // Dispatch notification to eeaao-notify (ntfy + ws)
        let url = format!("http://{}/internal/notify", state.config.services.notify_bind);
        let req = NotificationRequest {
            title: format!("Alarm: {title}"),
            body: format!("Jadwal alarm pada {trigger_raw}"),
            priority: 5,
            channels: vec![NotificationChannel::Ntfy, NotificationChannel::Ws],
            topic: None,
            data: serde_json::json!({ "kind": "alarm", "alarm_id": id }),
        };
        let _ = state
            .http
            .post(&url)
            .header(HEADER_INTERNAL_TOKEN, &state.internal_token)
            .json(&req)
            .send()
            .await;

        if let Some(rule_str) = rrule_opt.as_deref().filter(|s| !s.trim().is_empty()) {
            let start = DateTime::parse_from_rfc3339(&trigger_raw)
                .map(|d| d.with_timezone(&Utc))
                .unwrap_or(now);
            let next_items = rrule::expand_occurrences(
                start,
                Some(rule_str),
                now + chrono::Duration::seconds(1),
                now + chrono::Duration::days(370),
                1,
            );
            if let Some(next_dt) = next_items.first() {
                sqlx::query("UPDATE alarms SET trigger_at = ?, last_triggered_at = ?, updated_at = ? WHERE id = ?")
                    .bind(next_dt.to_rfc3339())
                    .bind(&now_str)
                    .bind(&now_str)
                    .bind(&id)
                    .execute(&state.pool)
                    .await?;
                continue;
            }
        }

        sqlx::query("UPDATE alarms SET enabled = 0, last_triggered_at = ?, updated_at = ? WHERE id = ?")
            .bind(&now_str)
            .bind(&now_str)
            .bind(&id)
            .execute(&state.pool)
            .await?;
    }
    Ok(())
}

// --- Schedules ---

#[derive(Debug, Deserialize)]
struct CreateScheduleRequest {
    title: String,
    #[serde(default)]
    description: String,
    start_at: DateTime<Utc>,
    end_at: Option<DateTime<Utc>>,
    rrule: Option<String>,
    timezone: Option<String>,
    goal_id: Option<String>,
}

#[derive(Debug, Deserialize)]
struct UpdateScheduleRequest {
    title: Option<String>,
    description: Option<String>,
    start_at: Option<DateTime<Utc>>,
    end_at: Option<DateTime<Utc>>,
    rrule: Option<String>,
    goal_id: Option<String>,
}

#[derive(Debug, Deserialize)]
struct ExpandQuery {
    from: DateTime<Utc>,
    to: DateTime<Utc>,
}

fn map_schedule_row(r: &sqlx::sqlite::SqliteRow) -> serde_json::Value {
    serde_json::json!({
        "id": r.get::<String, _>("id"),
        "title": r.get::<String, _>("title"),
        "description": r.get::<String, _>("description"),
        "start_at": r.get::<String, _>("start_at"),
        "end_at": r.get::<Option<String>, _>("end_at"),
        "rrule": r.get::<Option<String>, _>("rrule"),
        "timezone": r.get::<String, _>("timezone"),
        "source": r.get::<String, _>("source"),
        "external_id": r.get::<Option<String>, _>("external_id"),
        "goal_id": r.get::<Option<String>, _>("goal_id"),
    })
}

async fn list_schedules(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:read")?;
    let rows = sqlx::query(
        "SELECT id, title, description, start_at, end_at, rrule, timezone, source, external_id, goal_id, created_at, updated_at FROM schedules ORDER BY start_at ASC",
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(rows.iter().map(map_schedule_row).collect()))
}

async fn expand_schedules(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<ExpandQuery>,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:read")?;
    if q.to < q.from {
        return Err(AppError::BadRequest("'to' must be >= 'from'".into()));
    }
    let rows = sqlx::query("SELECT id, title, start_at, rrule, source FROM schedules")
        .fetch_all(&state.pool)
        .await?;

    let mut occurrences = Vec::new();
    for r in rows {
        let id: String = r.get("id");
        let title: String = r.get("title");
        let start_raw: String = r.get("start_at");
        let rrule_opt: Option<String> = r.get("rrule");
        let source: String = r.get("source");
        let Ok(start_dt) = DateTime::parse_from_rfc3339(&start_raw) else {
            continue;
        };
        for occ in rrule::expand_occurrences(start_dt.with_timezone(&Utc), rrule_opt.as_deref(), q.from, q.to, 200) {
            occurrences.push(serde_json::json!({
                "schedule_id": id,
                "title": title,
                "occurrence_at": occ.to_rfc3339(),
                "source": source,
            }));
        }
    }
    Ok(Json(occurrences))
}

async fn create_schedule(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<CreateScheduleRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    if req.title.trim().is_empty() {
        return Err(AppError::BadRequest("title is required".into()));
    }
    if let Some(end) = req.end_at {
        if end < req.start_at {
            return Err(AppError::BadRequest("end_at must be >= start_at".into()));
        }
    }
    let goal_id = normalize_goal_id_create(&state.pool, req.goal_id).await?;
    let id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();
    let start_at = req.start_at.to_rfc3339();
    let end_at = req.end_at.map(|d| d.to_rfc3339());
    let tz = req
        .timezone
        .unwrap_or_else(|| state.config.planner.default_timezone.clone());
    sqlx::query(
        "INSERT INTO schedules (id, title, description, start_at, end_at, rrule, timezone, source, goal_id, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'local', ?, ?, ?)",
    )
    .bind(&id)
    .bind(req.title.trim())
    .bind(&req.description)
    .bind(&start_at)
    .bind(&end_at)
    .bind(&req.rrule)
    .bind(&tz)
    .bind(&goal_id)
    .bind(&now)
    .bind(&now)
    .execute(&state.pool)
    .await?;
    publish_planner_change(&state, "schedules", "create", id.clone());
    Ok((
        StatusCode::CREATED,
        Json(serde_json::json!({
            "id": id, "title": req.title.trim(), "description": req.description,
            "start_at": start_at, "end_at": end_at, "rrule": req.rrule, "timezone": tz, "source": "local", "goal_id": goal_id
        })),
    ))
}

async fn update_schedule(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(req): Json<UpdateScheduleRequest>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let existing = sqlx::query("SELECT title, description, start_at, end_at, rrule, goal_id FROM schedules WHERE id = ?")
        .bind(&id)
        .fetch_optional(&state.pool)
        .await?
        .ok_or_else(|| AppError::NotFound("schedule not found".into()))?;
    let title = req.title.unwrap_or_else(|| existing.get("title"));
    let description = req.description.unwrap_or_else(|| existing.get("description"));
    let start_at = req
        .start_at
        .map(|d| d.to_rfc3339())
        .unwrap_or_else(|| existing.get("start_at"));
    let end_at = req
        .end_at
        .map(|d| d.to_rfc3339())
        .or_else(|| existing.get("end_at"));
    let rrule = match req.rrule {
        Some(r) if r.trim().is_empty() => None,
        Some(r) => Some(r),
        None => existing.get("rrule"),
    };
    let goal_id = normalize_goal_id_update(&state.pool, existing.get("goal_id"), req.goal_id).await?;
    let now = Utc::now().to_rfc3339();
    sqlx::query("UPDATE schedules SET title = ?, description = ?, start_at = ?, end_at = ?, rrule = ?, goal_id = ?, updated_at = ? WHERE id = ?")
        .bind(&title)
        .bind(&description)
        .bind(&start_at)
        .bind(&end_at)
        .bind(&rrule)
        .bind(&goal_id)
        .bind(&now)
        .bind(&id)
        .execute(&state.pool)
        .await?;
    publish_planner_change(&state, "schedules", "update", id.clone());
    Ok(Json(serde_json::json!({
        "id": id, "title": title, "description": description, "start_at": start_at, "end_at": end_at, "rrule": rrule, "goal_id": goal_id
    })))
}

async fn delete_schedule(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<StatusCode> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let res = sqlx::query("DELETE FROM schedules WHERE id = ?")
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("schedule not found".into()));
    }
    publish_planner_change(&state, "schedules", "delete", id);
    Ok(StatusCode::NO_CONTENT)
}

// --- Tasks ---

#[derive(Debug, Deserialize)]
struct CreateTaskRequest {
    title: String,
    #[serde(default)]
    description: String,
    #[serde(default = "default_medium")]
    priority: String,
    due_at: Option<DateTime<Utc>>,
    #[serde(default)]
    tags: String,
    goal_id: Option<String>,
}

#[derive(Debug, Deserialize)]
struct UpdateTaskRequest {
    title: Option<String>,
    description: Option<String>,
    priority: Option<String>,
    status: Option<String>,
    due_at: Option<DateTime<Utc>>,
    tags: Option<String>,
    goal_id: Option<String>,
}

fn default_medium() -> String {
    "medium".to_string()
}

fn map_task_row(r: &sqlx::sqlite::SqliteRow) -> serde_json::Value {
    serde_json::json!({
        "id": r.get::<String, _>("id"),
        "title": r.get::<String, _>("title"),
        "description": r.get::<String, _>("description"),
        "priority": r.get::<String, _>("priority"),
        "status": r.get::<String, _>("status"),
        "due_at": r.get::<Option<String>, _>("due_at"),
        "tags": r.get::<String, _>("tags"),
        "goal_id": r.get::<Option<String>, _>("goal_id"),
        "source": r.get::<String, _>("source"),
    })
}

async fn list_tasks(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:read")?;
    let rows = sqlx::query(
        "SELECT id, title, description, priority, status, due_at, tags, goal_id, source, created_at, updated_at FROM tasks ORDER BY created_at DESC",
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(rows.iter().map(map_task_row).collect()))
}

fn validate_task_priority(prio: &str) -> AppResult<&str> {
    match prio {
        "low" | "medium" | "high" => Ok(prio),
        _ => Err(AppError::BadRequest("priority must be low, medium, or high".into())),
    }
}

fn validate_task_status(status: &str) -> AppResult<&str> {
    match status {
        "pending" | "in_progress" | "done" => Ok(status),
        _ => Err(AppError::BadRequest("status must be pending, in_progress, or done".into())),
    }
}

async fn create_task(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<CreateTaskRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    if req.title.trim().is_empty() {
        return Err(AppError::BadRequest("title is required".into()));
    }
    let priority = validate_task_priority(req.priority.trim())?;
    let goal_id = normalize_goal_id_create(&state.pool, req.goal_id).await?;
    let id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();
    let due_at = req.due_at.map(|d| d.to_rfc3339());
    sqlx::query(
        "INSERT INTO tasks (id, title, description, priority, status, due_at, tags, goal_id, source, created_at, updated_at) VALUES (?, ?, ?, ?, 'pending', ?, ?, ?, 'local', ?, ?)",
    )
    .bind(&id)
    .bind(req.title.trim())
    .bind(&req.description)
    .bind(priority)
    .bind(&due_at)
    .bind(&req.tags)
    .bind(&goal_id)
    .bind(&now)
    .bind(&now)
    .execute(&state.pool)
    .await?;
    publish_planner_change(&state, "tasks", "create", id.clone());
    Ok((
        StatusCode::CREATED,
        Json(serde_json::json!({
            "id": id, "title": req.title.trim(), "description": req.description, "priority": priority,
            "status": "pending", "due_at": due_at, "tags": req.tags, "goal_id": goal_id
        })),
    ))
}

async fn update_task(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(req): Json<UpdateTaskRequest>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let existing = sqlx::query("SELECT title, description, priority, status, due_at, tags, goal_id FROM tasks WHERE id = ?")
        .bind(&id)
        .fetch_optional(&state.pool)
        .await?
        .ok_or_else(|| AppError::NotFound("task not found".into()))?;
    let title = req.title.unwrap_or_else(|| existing.get("title"));
    let description = req.description.unwrap_or_else(|| existing.get("description"));
    let priority = req.priority.unwrap_or_else(|| existing.get("priority"));
    let status = req.status.unwrap_or_else(|| existing.get("status"));
    validate_task_priority(&priority)?;
    validate_task_status(&status)?;
    let due_at = req
        .due_at
        .map(|d| d.to_rfc3339())
        .or_else(|| existing.get("due_at"));
    let tags = req.tags.unwrap_or_else(|| existing.get("tags"));
    let goal_id = normalize_goal_id_update(&state.pool, existing.get("goal_id"), req.goal_id).await?;
    let now = Utc::now().to_rfc3339();
    sqlx::query("UPDATE tasks SET title = ?, description = ?, priority = ?, status = ?, due_at = ?, tags = ?, goal_id = ?, updated_at = ? WHERE id = ?")
        .bind(&title)
        .bind(&description)
        .bind(&priority)
        .bind(&status)
        .bind(&due_at)
        .bind(&tags)
        .bind(&goal_id)
        .bind(&now)
        .bind(&id)
        .execute(&state.pool)
        .await?;
    publish_planner_change(&state, "tasks", "update", id.clone());
    Ok(Json(serde_json::json!({
        "id": id, "title": title, "description": description, "priority": priority, "status": status, "due_at": due_at, "tags": tags, "goal_id": goal_id
    })))
}

async fn delete_task(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<StatusCode> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let res = sqlx::query("DELETE FROM tasks WHERE id = ?")
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("task not found".into()));
    }
    publish_planner_change(&state, "tasks", "delete", id);
    Ok(StatusCode::NO_CONTENT)
}

// --- Todos ---

#[derive(Debug, Deserialize)]
struct CreateTodoRequest {
    title: String,
    due_at: Option<DateTime<Utc>>,
    goal_id: Option<String>,
}

#[derive(Debug, Deserialize)]
struct UpdateTodoRequest {
    title: Option<String>,
    done: Option<bool>,
    goal_id: Option<String>,
}

fn map_todo_row(r: &sqlx::sqlite::SqliteRow) -> serde_json::Value {
    serde_json::json!({
        "id": r.get::<String, _>("id"),
        "title": r.get::<String, _>("title"),
        "done": r.get::<i64, _>("done") != 0,
        "due_at": r.get::<Option<String>, _>("due_at"),
        "goal_id": r.get::<Option<String>, _>("goal_id"),
    })
}

async fn list_todos(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:read")?;
    let rows = sqlx::query("SELECT id, title, done, due_at, goal_id, created_at FROM todos ORDER BY done ASC, created_at DESC")
        .fetch_all(&state.pool)
        .await?;
    Ok(Json(rows.iter().map(map_todo_row).collect()))
}

async fn create_todo(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<CreateTodoRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    if req.title.trim().is_empty() {
        return Err(AppError::BadRequest("title is required".into()));
    }
    let goal_id = normalize_goal_id_create(&state.pool, req.goal_id).await?;
    let id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();
    let due_at = req.due_at.map(|d| d.to_rfc3339());
    sqlx::query("INSERT INTO todos (id, title, done, due_at, goal_id, created_at, updated_at) VALUES (?, ?, 0, ?, ?, ?, ?)")
        .bind(&id)
        .bind(req.title.trim())
        .bind(&due_at)
        .bind(&goal_id)
        .bind(&now)
        .bind(&now)
        .execute(&state.pool)
        .await?;
    publish_planner_change(&state, "todos", "create", id.clone());
    Ok((StatusCode::CREATED, Json(serde_json::json!({ "id": id, "title": req.title.trim(), "done": false, "due_at": due_at, "goal_id": goal_id }))))
}

async fn update_todo(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(req): Json<UpdateTodoRequest>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let existing = sqlx::query("SELECT title, done, goal_id FROM todos WHERE id = ?")
        .bind(&id)
        .fetch_optional(&state.pool)
        .await?
        .ok_or_else(|| AppError::NotFound("todo not found".into()))?;
    let title = req.title.unwrap_or_else(|| existing.get("title"));
    let done = req
        .done
        .map(|b| if b { 1_i64 } else { 0_i64 })
        .unwrap_or_else(|| existing.get("done"));
    let goal_id = normalize_goal_id_update(&state.pool, existing.get("goal_id"), req.goal_id).await?;
    let now = Utc::now().to_rfc3339();
    sqlx::query("UPDATE todos SET title = ?, done = ?, goal_id = ?, updated_at = ? WHERE id = ?")
        .bind(&title)
        .bind(done)
        .bind(&goal_id)
        .bind(&now)
        .bind(&id)
        .execute(&state.pool)
        .await?;
    publish_planner_change(&state, "todos", "update", id.clone());
    Ok(Json(serde_json::json!({ "id": id, "title": title, "done": done != 0, "goal_id": goal_id })))
}

async fn delete_todo(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<StatusCode> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let res = sqlx::query("DELETE FROM todos WHERE id = ?")
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("todo not found".into()));
    }
    publish_planner_change(&state, "todos", "delete", id);
    Ok(StatusCode::NO_CONTENT)
}

// --- Goals (Notion-style grouped workspace hubs with live rollups) ---

#[derive(Debug, Deserialize)]
struct CreateGoalRequest {
    title: String,
    #[serde(default)]
    description: String,
    #[serde(default = "default_goal_status")]
    status: String,
    #[serde(default = "default_medium")]
    priority: String,
    #[serde(default = "default_goal_category")]
    category: String,
    #[serde(default = "default_progress_mode")]
    progress_mode: String,
    #[serde(default = "default_cover_color")]
    cover_color: String,
    #[serde(default = "default_target_value")]
    target_value: f64,
    #[serde(default)]
    current_value: f64,
    #[serde(default = "default_unit")]
    unit: String,
    deadline: Option<String>,
}

#[derive(Debug, Deserialize)]
struct UpdateGoalRequest {
    title: Option<String>,
    description: Option<String>,
    status: Option<String>,
    priority: Option<String>,
    category: Option<String>,
    progress_mode: Option<String>,
    cover_color: Option<String>,
    current_value: Option<f64>,
    target_value: Option<f64>,
    unit: Option<String>,
    deadline: Option<String>,
}

#[derive(Debug, Deserialize)]
struct DeleteGoalQuery {
    #[serde(default)]
    cascade: bool,
}

fn default_goal_status() -> String {
    "active".to_string()
}
fn default_goal_category() -> String {
    "umum".to_string()
}
fn default_progress_mode() -> String {
    "auto".to_string()
}
fn default_cover_color() -> String {
    "#3E46C9".to_string()
}
fn default_target_value() -> f64 {
    10.0
}

fn validate_goal_status(status: &str) -> AppResult<&str> {
    match status {
        "not_started" | "active" | "on_track" | "at_risk" | "completed" | "archived" => Ok(status),
        _ => Err(AppError::BadRequest("invalid goal status".into())),
    }
}

fn validate_progress_mode(mode: &str) -> AppResult<&str> {
    match mode {
        "auto" | "manual" => Ok(mode),
        _ => Err(AppError::BadRequest("progress_mode must be auto or manual".into())),
    }
}

fn compute_progress_pct(current: f64, target: f64) -> f64 {
    if target <= 0.0 {
        0.0
    } else {
        ((current / target) * 100.0).clamp(0.0, 100.0)
    }
}

fn compute_deadline_meta(deadline: Option<&str>, progress_pct: f64) -> (Option<i64>, bool, &'static str) {
    let today = Utc::now().date_naive();
    let days_remaining = deadline.and_then(|raw| {
        let s = raw.trim();
        let date_part = if s.len() >= 10 { &s[..10] } else { s };
        chrono::NaiveDate::parse_from_str(date_part, "%Y-%m-%d")
            .ok()
            .map(|d| (d - today).num_days())
    });
    let is_overdue = days_remaining.is_some_and(|d| d < 0) && progress_pct < 100.0;
    let health = if progress_pct >= 100.0 {
        "completed"
    } else if is_overdue {
        "overdue"
    } else if days_remaining.is_some_and(|d| d <= 3) && progress_pct < 70.0 {
        "at_risk"
    } else if progress_pct > 0.0 {
        "on_track"
    } else {
        "not_started"
    };
    (days_remaining, is_overdue, health)
}

async fn enrich_goal_row(pool: &SqlitePool, r: &sqlx::sqlite::SqliteRow) -> AppResult<serde_json::Value> {
    let id: String = r.get("id");
    let target: f64 = r.get("target_value");
    let current: f64 = r.get("current_value");
    let progress_mode: String = r.get("progress_mode");
    let deadline: Option<String> = r.get("deadline");

    let todos_total: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM todos WHERE goal_id = ?")
        .bind(&id).fetch_one(pool).await?;
    let todos_done: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM todos WHERE goal_id = ? AND done = 1")
        .bind(&id).fetch_one(pool).await?;
    let tasks_total: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM tasks WHERE goal_id = ?")
        .bind(&id).fetch_one(pool).await?;
    let tasks_done: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM tasks WHERE goal_id = ? AND status = 'done'")
        .bind(&id).fetch_one(pool).await?;
    let tasks_in_progress: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM tasks WHERE goal_id = ? AND status = 'in_progress'")
        .bind(&id).fetch_one(pool).await?;
    let schedules_count: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM schedules WHERE goal_id = ?")
        .bind(&id).fetch_one(pool).await?;
    let alarms_count: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM alarms WHERE goal_id = ?")
        .bind(&id).fetch_one(pool).await?;
    let alarms_active_count: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM alarms WHERE goal_id = ? AND enabled = 1")
        .bind(&id).fetch_one(pool).await?;
    let notes_count: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM notes WHERE goal_id = ?")
        .bind(&id).fetch_one(pool).await?;

    let checklist_total = todos_total + tasks_total;
    let checklist_done = todos_done + tasks_done;
    let pct = if progress_mode == "auto" && checklist_total > 0 {
        compute_progress_pct(checklist_done as f64, checklist_total as f64)
    } else {
        compute_progress_pct(current, target)
    };
    let (days_remaining, is_overdue, health) = compute_deadline_meta(deadline.as_deref(), pct);

    Ok(serde_json::json!({
        "id": id,
        "title": r.get::<String, _>("title"),
        "description": r.get::<String, _>("description"),
        "status": r.get::<String, _>("status"),
        "priority": r.get::<String, _>("priority"),
        "category": r.get::<String, _>("category"),
        "progress_mode": progress_mode,
        "cover_color": r.get::<String, _>("cover_color"),
        "target_value": target,
        "current_value": current,
        "progress_pct": pct,
        "unit": r.get::<String, _>("unit"),
        "deadline": deadline,
        "days_remaining": days_remaining,
        "is_overdue": is_overdue,
        "health": health,
        "todos_total": todos_total,
        "todos_done": todos_done,
        "tasks_total": tasks_total,
        "tasks_done": tasks_done,
        "tasks_in_progress": tasks_in_progress,
        "checklist_total": checklist_total,
        "checklist_done": checklist_done,
        "schedules_count": schedules_count,
        "alarms_count": alarms_count,
        "alarms_active_count": alarms_active_count,
        "notes_count": notes_count,
    }))
}

fn default_unit() -> String {
    "units".to_string()
}

async fn list_goals(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:read")?;
    let rows = sqlx::query(
        "SELECT id, title, description, status, priority, category, progress_mode, cover_color, target_value, current_value, unit, deadline FROM goals ORDER BY created_at DESC",
    )
    .fetch_all(&state.pool)
    .await?;
    let mut out = Vec::with_capacity(rows.len());
    for r in &rows {
        out.push(enrich_goal_row(&state.pool, r).await?);
    }
    Ok(Json(out))
}

async fn get_goal_detail(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:read")?;
    let row = sqlx::query(
        "SELECT id, title, description, status, priority, category, progress_mode, cover_color, target_value, current_value, unit, deadline FROM goals WHERE id = ?",
    )
    .bind(&id)
    .fetch_optional(&state.pool)
    .await?
    .ok_or_else(|| AppError::NotFound("goal not found".into()))?;
    let goal = enrich_goal_row(&state.pool, &row).await?;
    let todos: Vec<_> = sqlx::query("SELECT id, title, done, due_at, goal_id FROM todos WHERE goal_id = ? ORDER BY done ASC, created_at DESC")
        .bind(&id).fetch_all(&state.pool).await?.iter().map(map_todo_row).collect();
    let tasks: Vec<_> = sqlx::query("SELECT id, title, description, priority, status, due_at, tags, goal_id, source FROM tasks WHERE goal_id = ? ORDER BY created_at DESC")
        .bind(&id).fetch_all(&state.pool).await?.iter().map(map_task_row).collect();
    let schedules: Vec<_> = sqlx::query("SELECT id, title, description, start_at, end_at, rrule, timezone, source, external_id, goal_id FROM schedules WHERE goal_id = ? ORDER BY start_at ASC")
        .bind(&id).fetch_all(&state.pool).await?.iter().map(map_schedule_row).collect();
    let alarms: Vec<_> = sqlx::query("SELECT id, title, trigger_at, rrule, enabled, last_triggered_at, goal_id, created_at, updated_at FROM alarms WHERE goal_id = ? ORDER BY trigger_at ASC")
        .bind(&id).fetch_all(&state.pool).await?.iter().map(map_alarm_row).collect();
    let notes = map_note_rows(
        sqlx::query("SELECT id, title, body, tags, pinned, goal_id, created_at, updated_at FROM notes WHERE goal_id = ? ORDER BY pinned DESC, updated_at DESC")
            .bind(&id).fetch_all(&state.pool).await?,
    );
    Ok(Json(serde_json::json!({
        "goal": goal,
        "todos": todos,
        "tasks": tasks,
        "schedules": schedules,
        "alarms": alarms,
        "notes": notes,
    })))
}

async fn create_goal(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<CreateGoalRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    if req.title.trim().is_empty() {
        return Err(AppError::BadRequest("title is required".into()));
    }
    let status = validate_goal_status(req.status.trim())?;
    let priority = validate_task_priority(req.priority.trim())?;
    let progress_mode = validate_progress_mode(req.progress_mode.trim())?;
    if req.target_value <= 0.0 {
        return Err(AppError::BadRequest("target_value must be > 0".into()));
    }
    if req.current_value < 0.0 {
        return Err(AppError::BadRequest("current_value must be >= 0".into()));
    }
    let id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();
    let deadline = req.deadline.and_then(|d| {
        let t = d.trim().to_string();
        if t.is_empty() { None } else { Some(t) }
    });
    sqlx::query(
        "INSERT INTO goals (id, title, description, status, priority, category, progress_mode, cover_color, target_value, current_value, unit, deadline, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
    )
    .bind(&id)
    .bind(req.title.trim())
    .bind(&req.description)
    .bind(status)
    .bind(priority)
    .bind(req.category.trim())
    .bind(progress_mode)
    .bind(req.cover_color.trim())
    .bind(req.target_value)
    .bind(req.current_value)
    .bind(&req.unit)
    .bind(&deadline)
    .bind(&now)
    .bind(&now)
    .execute(&state.pool)
    .await?;
    let row = sqlx::query(
        "SELECT id, title, description, status, priority, category, progress_mode, cover_color, target_value, current_value, unit, deadline FROM goals WHERE id = ?",
    )
    .bind(&id)
    .fetch_one(&state.pool)
    .await?;
    let enriched = enrich_goal_row(&state.pool, &row).await?;
    publish_planner_change(&state, "goals", "create", id);
    Ok((StatusCode::CREATED, Json(enriched)))
}

async fn update_goal(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(req): Json<UpdateGoalRequest>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let existing = sqlx::query(
        "SELECT title, description, status, priority, category, progress_mode, cover_color, target_value, current_value, unit, deadline FROM goals WHERE id = ?",
    )
    .bind(&id)
    .fetch_optional(&state.pool)
    .await?
    .ok_or_else(|| AppError::NotFound("goal not found".into()))?;
    let title = req.title.unwrap_or_else(|| existing.get("title"));
    let description = req.description.unwrap_or_else(|| existing.get("description"));
    let status = req.status.unwrap_or_else(|| existing.get("status"));
    let priority = req.priority.unwrap_or_else(|| existing.get("priority"));
    let category = req.category.unwrap_or_else(|| existing.get("category"));
    let progress_mode = req.progress_mode.unwrap_or_else(|| existing.get("progress_mode"));
    let cover_color = req.cover_color.unwrap_or_else(|| existing.get("cover_color"));
    let target = req.target_value.unwrap_or_else(|| existing.get("target_value"));
    let current = req.current_value.unwrap_or_else(|| existing.get("current_value"));
    let unit = req.unit.unwrap_or_else(|| existing.get("unit"));
    let deadline = match req.deadline {
        Some(d) if d.trim().is_empty() => None,
        Some(d) => Some(d.trim().to_string()),
        None => existing.get("deadline"),
    };
    validate_goal_status(&status)?;
    validate_task_priority(&priority)?;
    validate_progress_mode(&progress_mode)?;
    if target <= 0.0 || current < 0.0 {
        return Err(AppError::BadRequest("target_value must be > 0 and current_value >= 0".into()));
    }
    let now = Utc::now().to_rfc3339();
    sqlx::query("UPDATE goals SET title = ?, description = ?, status = ?, priority = ?, category = ?, progress_mode = ?, cover_color = ?, target_value = ?, current_value = ?, unit = ?, deadline = ?, updated_at = ? WHERE id = ?")
        .bind(&title)
        .bind(&description)
        .bind(&status)
        .bind(&priority)
        .bind(&category)
        .bind(&progress_mode)
        .bind(&cover_color)
        .bind(target)
        .bind(current)
        .bind(&unit)
        .bind(&deadline)
        .bind(&now)
        .bind(&id)
        .execute(&state.pool)
        .await?;
    let row = sqlx::query(
        "SELECT id, title, description, status, priority, category, progress_mode, cover_color, target_value, current_value, unit, deadline FROM goals WHERE id = ?",
    )
    .bind(&id)
    .fetch_one(&state.pool)
    .await?;
    let enriched = enrich_goal_row(&state.pool, &row).await?;
    publish_planner_change(&state, "goals", "update", id);
    Ok(Json(enriched))
}

async fn delete_goal(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Query(q): Query<DeleteGoalQuery>,
) -> AppResult<StatusCode> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    for tbl in ["alarms", "schedules", "tasks", "todos", "notes"] {
        let sql = if q.cascade {
            format!("DELETE FROM {tbl} WHERE goal_id = ?")
        } else {
            format!("UPDATE {tbl} SET goal_id = NULL WHERE goal_id = ?")
        };
        sqlx::query(&sql).bind(&id).execute(&state.pool).await?;
    }
    let res = sqlx::query("DELETE FROM goals WHERE id = ?")
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("goal not found".into()));
    }
    publish_planner_change(&state, "goals", "delete", id);
    Ok(StatusCode::NO_CONTENT)
}

// --- Notes + FTS5 Search ---

#[derive(Debug, Deserialize)]
struct CreateNoteRequest {
    title: String,
    #[serde(default)]
    body: String,
    #[serde(default)]
    tags: String,
    #[serde(default)]
    pinned: bool,
    goal_id: Option<String>,
}

#[derive(Debug, Deserialize)]
struct UpdateNoteRequest {
    title: Option<String>,
    body: Option<String>,
    tags: Option<String>,
    pinned: Option<bool>,
    goal_id: Option<String>,
}

#[derive(Debug, Deserialize)]
struct SearchQuery {
    q: String,
}

async fn list_notes(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:read")?;
    let rows = sqlx::query("SELECT id, title, body, tags, pinned, goal_id, created_at, updated_at FROM notes ORDER BY pinned DESC, updated_at DESC")
        .fetch_all(&state.pool)
        .await?;
    Ok(Json(map_note_rows(rows)))
}

async fn search_notes(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<SearchQuery>,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:read")?;
    let rows = search_notes_fts(&state.pool, &q.q).await?;
    Ok(Json(map_note_rows(rows)))
}

pub(crate) async fn search_notes_fts(
    pool: &SqlitePool,
    raw_query: &str,
) -> AppResult<Vec<sqlx::sqlite::SqliteRow>> {
    // Wrap tokens safely to prevent FTS5 operator injection/syntax errors
    let sanitized = raw_query
        .split_whitespace()
        .map(|tok| format!("\"{}\"", tok.replace('"', "\"\"")))
        .collect::<Vec<_>>()
        .join(" ");
    if sanitized.is_empty() {
        return Ok(Vec::new());
    }

    let rows = sqlx::query(
        r#"
        SELECT n.id, n.title, n.body, n.tags, n.pinned, n.goal_id, n.created_at, n.updated_at
        FROM notes n
        JOIN notes_fts ON notes_fts.rowid = n.rowid
        WHERE notes_fts MATCH ?
        ORDER BY bm25(notes_fts)
        LIMIT 50
        "#,
    )
    .bind(&sanitized)
    .fetch_all(pool)
    .await?;
    Ok(rows)
}

fn map_note_rows(rows: Vec<sqlx::sqlite::SqliteRow>) -> Vec<serde_json::Value> {
    rows.into_iter()
        .map(|r| {
            serde_json::json!({
                "id": r.get::<String, _>("id"),
                "title": r.get::<String, _>("title"),
                "body": r.get::<String, _>("body"),
                "tags": r.get::<String, _>("tags"),
                "pinned": r.get::<i64, _>("pinned") != 0,
                "goal_id": r.get::<Option<String>, _>("goal_id"),
                "created_at": r.get::<String, _>("created_at"),
                "updated_at": r.get::<String, _>("updated_at"),
            })
        })
        .collect()
}

async fn create_note(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<CreateNoteRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    if req.title.trim().is_empty() {
        return Err(AppError::BadRequest("title is required".into()));
    }
    let goal_id = normalize_goal_id_create(&state.pool, req.goal_id).await?;
    let id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();
    sqlx::query("INSERT INTO notes (id, title, body, tags, pinned, goal_id, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
        .bind(&id)
        .bind(req.title.trim())
        .bind(&req.body)
        .bind(&req.tags)
        .bind(if req.pinned { 1_i64 } else { 0_i64 })
        .bind(&goal_id)
        .bind(&now)
        .bind(&now)
        .execute(&state.pool)
        .await?;
    publish_planner_change(&state, "notes", "create", id.clone());
    Ok((StatusCode::CREATED, Json(serde_json::json!({
        "id": id, "title": req.title.trim(), "body": req.body, "tags": req.tags, "pinned": req.pinned, "goal_id": goal_id, "created_at": now
    }))))
}

async fn update_note(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(req): Json<UpdateNoteRequest>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let existing = sqlx::query("SELECT title, body, tags, pinned, goal_id FROM notes WHERE id = ?")
        .bind(&id)
        .fetch_optional(&state.pool)
        .await?
        .ok_or_else(|| AppError::NotFound("note not found".into()))?;
    let title = req.title.unwrap_or_else(|| existing.get("title"));
    let body = req.body.unwrap_or_else(|| existing.get("body"));
    let tags = req.tags.unwrap_or_else(|| existing.get("tags"));
    let pinned = req
        .pinned
        .map(|b| if b { 1_i64 } else { 0_i64 })
        .unwrap_or_else(|| existing.get("pinned"));
    let goal_id = normalize_goal_id_update(&state.pool, existing.get("goal_id"), req.goal_id).await?;
    let now = Utc::now().to_rfc3339();
    sqlx::query("UPDATE notes SET title = ?, body = ?, tags = ?, pinned = ?, goal_id = ?, updated_at = ? WHERE id = ?")
        .bind(&title)
        .bind(&body)
        .bind(&tags)
        .bind(pinned)
        .bind(&goal_id)
        .bind(&now)
        .bind(&id)
        .execute(&state.pool)
        .await?;
    publish_planner_change(&state, "notes", "update", id.clone());
    Ok(Json(serde_json::json!({
        "id": id, "title": title, "body": body, "tags": tags, "pinned": pinned != 0, "goal_id": goal_id, "updated_at": now
    })))
}

async fn delete_note(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<StatusCode> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let res = sqlx::query("DELETE FROM notes WHERE id = ?")
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("note not found".into()));
    }
    publish_planner_change(&state, "notes", "delete", id);
    Ok(StatusCode::NO_CONTENT)
}

// --- National Holidays & External Integrations ---

#[derive(Debug, Deserialize)]
struct HolidayQuery {
    year: Option<i32>,
    country: Option<String>,
}

#[derive(Debug, Deserialize)]
struct CreateHolidayRequest {
    date: String,
    name: String,
    country: Option<String>,
    #[serde(default = "default_true")]
    is_national: bool,
}

#[derive(Debug, Deserialize)]
struct SyncHolidayRequest {
    year: Option<i32>,
    country: Option<String>,
    feed_url: Option<String>,
}

async fn list_holidays(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<HolidayQuery>,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:read")?;
    let country = q
        .country
        .unwrap_or_else(|| state.config.planner.holiday_country.clone())
        .to_uppercase();
    let rows = match q.year {
        Some(year) => {
            let prefix = format!("{year}-%");
            sqlx::query("SELECT id, date, name, country, is_national, source FROM holidays WHERE country = ? AND date LIKE ? ORDER BY date ASC")
                .bind(&country)
                .bind(&prefix)
                .fetch_all(&state.pool)
                .await?
        }
        None => {
            sqlx::query("SELECT id, date, name, country, is_national, source FROM holidays WHERE country = ? ORDER BY date ASC")
                .bind(&country)
                .fetch_all(&state.pool)
                .await?
        }
    };
    Ok(Json(
        rows.into_iter()
            .map(|r| {
                serde_json::json!({
                    "id": r.get::<String, _>("id"),
                    "date": r.get::<String, _>("date"),
                    "name": r.get::<String, _>("name"),
                    "country": r.get::<String, _>("country"),
                    "is_national": r.get::<i64, _>("is_national") != 0,
                    "source": r.get::<String, _>("source"),
                })
            })
            .collect(),
    ))
}

async fn create_holiday(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<CreateHolidayRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let country = req
        .country
        .unwrap_or_else(|| state.config.planner.holiday_country.clone())
        .to_uppercase();
    let entry = integrations::HolidayEntry {
        date: req.date,
        name: req.name,
        country,
        is_national: req.is_national,
        source: "manual".into(),
    };
    integrations::upsert_holidays(&state.pool, std::slice::from_ref(&entry)).await?;
    publish_planner_change(&state, "holidays", "create", entry.date.clone());
    Ok((StatusCode::CREATED, Json(serde_json::to_value(entry).unwrap())))
}

async fn delete_holiday(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<StatusCode> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let res = sqlx::query("DELETE FROM holidays WHERE id = ?")
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("holiday not found".into()));
    }
    publish_planner_change(&state, "holidays", "delete", id);
    Ok(StatusCode::NO_CONTENT)
}

async fn sync_holidays(
    State(state): State<AppState>,
    headers: HeaderMap,
    req: Option<Json<SyncHolidayRequest>>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    let req = req.map(|Json(r)| r).unwrap_or(SyncHolidayRequest {
        year: None,
        country: None,
        feed_url: None,
    });
    let country = req
        .country
        .unwrap_or_else(|| state.config.planner.holiday_country.clone());
    let feed_url = req
        .feed_url
        .unwrap_or_else(|| state.config.planner.holiday_feed_url.clone());
    let result = integrations::sync_holidays_from_url(&state.http, &state.pool, &feed_url, &country, req.year).await?;
    publish_planner_change(&state, "holidays", "sync", country);
    Ok(Json(result))
}

async fn sync_google_cal(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    Ok(Json(integrations::sync_google_calendar(&state.http, &state.pool).await?))
}

async fn sync_notion(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:write")?;
    Ok(Json(integrations::sync_notion_database(&state.http, &state.pool).await?))
}

async fn integrations_status(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("planner:read")?;
    let rows = sqlx::query("SELECT provider, cursor, last_status, last_synced_at FROM external_sync_state ORDER BY provider ASC")
        .fetch_all(&state.pool)
        .await?;
    Ok(Json(
        rows.into_iter()
            .map(|r| {
                serde_json::json!({
                    "provider": r.get::<String, _>("provider"),
                    "cursor": r.get::<Option<String>, _>("cursor"),
                    "last_status": r.get::<String, _>("last_status"),
                    "last_synced_at": r.get::<String, _>("last_synced_at"),
                })
            })
            .collect(),
    ))
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
    tracing::info!("shutdown signal received");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn notes_fts5_search_matches_and_updates() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();
        let now = Utc::now().to_rfc3339();
        sqlx::query("INSERT INTO notes (id, title, body, tags, pinned, created_at, updated_at) VALUES (?, ?, ?, ?, 0, ?, ?)")
            .bind("n1")
            .bind("Rencana Liburan")
            .bind("Pergi ke Yogyakarta saat libur nasional")
            .bind("travel,indonesia")
            .bind(&now)
            .bind(&now)
            .execute(&pool)
            .await
            .unwrap();

        let hits = search_notes_fts(&pool, "Yogyakarta").await.unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].get::<String, _>("id"), "n1");

        let miss = search_notes_fts(&pool, "Tokyo").await.unwrap();
        assert!(miss.is_empty());
    }

    #[test]
    fn validates_task_fields_and_goal_progress() {
        assert!(validate_task_priority("high").is_ok());
        assert!(validate_task_priority("urgent").is_err());
        assert!(validate_task_status("in_progress").is_ok());
        assert!(validate_task_status("archived").is_err());
        assert_eq!(compute_progress_pct(5.0, 10.0), 50.0);
        assert_eq!(compute_progress_pct(25.0, 10.0), 100.0);
        assert_eq!(compute_progress_pct(1.0, 0.0), 0.0);
    }

    #[tokio::test]
    async fn goal_rollup_computes_from_linked_todos_tasks_and_deadline() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();
        // Calling init_schema a second time must be idempotent
        init_schema(&pool).await.unwrap();

        let now = Utc::now().to_rfc3339();
        let past_deadline = (Utc::now().date_naive() - chrono::Duration::days(2)).format("%Y-%m-%d").to_string();
        sqlx::query("INSERT INTO goals (id, title, description, status, priority, category, progress_mode, cover_color, target_value, current_value, unit, deadline, created_at, updated_at) VALUES ('g1', 'Launch VPS', 'Deploy EEAAO', 'active', 'high', 'server', 'auto', '#3E46C9', 10, 0, 'item', ?, ?, ?)")
            .bind(&past_deadline).bind(&now).bind(&now).execute(&pool).await.unwrap();

        sqlx::query("INSERT INTO todos (id, title, done, goal_id, created_at, updated_at) VALUES ('td1', 'Install Arch', 1, 'g1', ?, ?), ('td2', 'Setup Tunnel', 0, 'g1', ?, ?)")
            .bind(&now).bind(&now).bind(&now).bind(&now).execute(&pool).await.unwrap();
        sqlx::query("INSERT INTO tasks (id, title, priority, status, goal_id, created_at, updated_at) VALUES ('tk1', 'Run Backup', 'high', 'done', 'g1', ?, ?), ('tk2', 'Smoke Test', 'medium', 'in_progress', 'g1', ?, ?)")
            .bind(&now).bind(&now).bind(&now).bind(&now).execute(&pool).await.unwrap();
        sqlx::query("INSERT INTO notes (id, title, body, tags, pinned, goal_id, created_at, updated_at) VALUES ('n1', 'Checklist Catatan', 'Info VPS', 'vps', 1, 'g1', ?, ?)")
            .bind(&now).bind(&now).execute(&pool).await.unwrap();
        sqlx::query("INSERT INTO alarms (id, title, trigger_at, enabled, goal_id, created_at, updated_at) VALUES ('a1', 'Cek server', ?, 1, 'g1', ?, ?)")
            .bind(&now).bind(&now).bind(&now).execute(&pool).await.unwrap();
        sqlx::query("INSERT INTO schedules (id, title, start_at, goal_id, created_at, updated_at) VALUES ('s1', 'Deploy Window', ?, 'g1', ?, ?)")
            .bind(&now).bind(&now).bind(&now).execute(&pool).await.unwrap();

        let row = sqlx::query("SELECT id, title, description, status, priority, category, progress_mode, cover_color, target_value, current_value, unit, deadline FROM goals WHERE id = 'g1'")
            .fetch_one(&pool).await.unwrap();
        let enriched = enrich_goal_row(&pool, &row).await.unwrap();
        assert_eq!(enriched["todos_total"], 2);
        assert_eq!(enriched["todos_done"], 1);
        assert_eq!(enriched["tasks_total"], 2);
        assert_eq!(enriched["tasks_done"], 1);
        assert_eq!(enriched["tasks_in_progress"], 1);
        assert_eq!(enriched["schedules_count"], 1);
        assert_eq!(enriched["alarms_count"], 1);
        assert_eq!(enriched["notes_count"], 1);
        assert_eq!(enriched["progress_pct"], 50.0);
        assert_eq!(enriched["is_overdue"], true);
        assert_eq!(enriched["health"], "overdue");
    }
}
