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
    crypto::SecretVault,
    db::init_sqlite_pool,
    error::{AppError, AppResult},
    events::{HealthResponse, NotificationChannel, NotificationRequest},
    logging::init_logging,
};
use serde::Deserialize;
use sqlx::{Row, SqlitePool};
use uuid::Uuid;

#[derive(Clone)]
struct AppState {
    config: EeaaoConfig,
    pool: SqlitePool,
    vault: SecretVault,
    http: reqwest::Client,
    internal_token: String,
}

#[tokio::main(flavor = "multi_thread", worker_threads = 2)]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let config = EeaaoConfig::load()?;
    init_logging("eeaao-accounts", &config.log_level);

    let pool = init_sqlite_pool(
        &config.db_path("accounts"),
        config.sqlite.cache_size_kb,
        config.sqlite.busy_timeout_ms,
    )
    .await?;
    init_schema(&pool).await?;

    let vault = SecretVault::from_env()?;
    let http = reqwest::Client::builder()
        .timeout(Duration::from_secs(10))
        .build()?;
    let internal_token = load_internal_token();
    let bind_addr: SocketAddr = config.services.accounts_bind.parse()?;

    let state = AppState {
        config,
        pool,
        vault,
        http,
        internal_token,
    };

    let app = Router::new()
        .route("/healthz", get(healthz))
        .route("/devices", get(list_devices).post(register_device))
        .route("/devices/:id", delete(revoke_device))
        .route("/sessions", get(list_sessions).post(upsert_session))
        .route("/sessions/:id", delete(revoke_session))
        .route("/oauth", get(list_oauth).post(upsert_oauth))
        .route("/oauth/:id", delete(delete_oauth))
        .route("/health", get(accounts_health))
        .route("/alerts", get(list_alerts))
        .route("/alerts/ingest", post(ingest_alert))
        .route("/alerts/:id/ack", post(ack_alert))
        .with_state(state);

    let listener = tokio::net::TcpListener::bind(bind_addr).await?;
    tracing::info!(%bind_addr, "eeaao-accounts listening");
    axum::serve(listener, app)
        .with_graceful_shutdown(shutdown_signal())
        .await?;
    Ok(())
}

pub(crate) async fn init_schema(pool: &SqlitePool) -> AppResult<()> {
    sqlx::raw_sql(
        r#"
        CREATE TABLE IF NOT EXISTS devices (
            id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            platform TEXT NOT NULL,
            device_type TEXT NOT NULL,
            scopes TEXT NOT NULL DEFAULT '',
            last_seen_at TEXT,
            revoked_at TEXT,
            created_at TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS sessions (
            id TEXT PRIMARY KEY,
            device_id TEXT NOT NULL,
            ip_address TEXT,
            user_agent TEXT,
            location_hint TEXT,
            active INTEGER NOT NULL DEFAULT 1,
            last_active_at TEXT NOT NULL,
            created_at TEXT NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_sessions_device ON sessions(device_id, active);

        CREATE TABLE IF NOT EXISTS oauth_connections (
            id TEXT PRIMARY KEY,
            provider TEXT NOT NULL,
            account_label TEXT NOT NULL,
            scopes TEXT NOT NULL DEFAULT '',
            encrypted_secret TEXT,
            expires_at TEXT,
            status TEXT NOT NULL DEFAULT 'connected',
            last_error TEXT,
            updated_at TEXT NOT NULL,
            UNIQUE(provider, account_label)
        );

        CREATE TABLE IF NOT EXISTS login_alerts (
            id TEXT PRIMARY KEY,
            provider TEXT NOT NULL,
            severity TEXT NOT NULL DEFAULT 'medium',
            title TEXT NOT NULL,
            message TEXT NOT NULL,
            device_hint TEXT,
            location_hint TEXT,
            acknowledged INTEGER NOT NULL DEFAULT 0,
            occurred_at TEXT NOT NULL,
            created_at TEXT NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_alerts_ack ON login_alerts(acknowledged, occurred_at DESC);
        "#,
    )
    .execute(pool)
    .await?;
    Ok(())
}

async fn healthz() -> Json<HealthResponse> {
    Json(HealthResponse::ok("eeaao-accounts"))
}

// --- EEAAO Devices ---

#[derive(Debug, Deserialize)]
struct RegisterDeviceRequest {
    id: Option<String>,
    name: String,
    platform: String,
    #[serde(default = "default_device_type")]
    device_type: String,
    #[serde(default)]
    scopes: Vec<String>,
}

fn default_device_type() -> String {
    "client".to_string()
}

async fn list_devices(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:read")?;
    let rows = sqlx::query(
        "SELECT id, name, platform, device_type, scopes, last_seen_at, revoked_at, created_at FROM devices ORDER BY created_at DESC",
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(
        rows.into_iter()
            .map(|r| {
                let scopes_raw: String = r.get("scopes");
                serde_json::json!({
                    "id": r.get::<String, _>("id"),
                    "name": r.get::<String, _>("name"),
                    "platform": r.get::<String, _>("platform"),
                    "device_type": r.get::<String, _>("device_type"),
                    "scopes": scopes_raw.split(',').filter(|s| !s.is_empty()).collect::<Vec<_>>(),
                    "last_seen_at": r.get::<Option<String>, _>("last_seen_at"),
                    "revoked_at": r.get::<Option<String>, _>("revoked_at"),
                    "created_at": r.get::<String, _>("created_at"),
                })
            })
            .collect(),
    ))
}

async fn register_device(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<RegisterDeviceRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:write")?;
    if req.name.trim().is_empty() {
        return Err(AppError::BadRequest("name is required".into()));
    }
    let id = req.id.unwrap_or_else(|| Uuid::new_v4().to_string());
    let now = Utc::now().to_rfc3339();
    let scopes_csv = req.scopes.join(",");

    sqlx::query(
        r#"
        INSERT INTO devices (id, name, platform, device_type, scopes, last_seen_at, created_at)
        VALUES (?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT(id) DO UPDATE SET
            name = excluded.name,
            platform = excluded.platform,
            device_type = excluded.device_type,
            scopes = excluded.scopes,
            last_seen_at = excluded.last_seen_at
        "#,
    )
    .bind(&id)
    .bind(req.name.trim())
    .bind(req.platform.trim())
    .bind(req.device_type.trim())
    .bind(&scopes_csv)
    .bind(&now)
    .bind(&now)
    .execute(&state.pool)
    .await?;

    Ok((
        StatusCode::CREATED,
        Json(serde_json::json!({
            "id": id,
            "name": req.name.trim(),
            "platform": req.platform.trim(),
            "device_type": req.device_type.trim(),
            "scopes": req.scopes,
            "created_at": now,
        })),
    ))
}

async fn revoke_device(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:write")?;
    let now = Utc::now().to_rfc3339();
    let res = sqlx::query("UPDATE devices SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL")
        .bind(&now)
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("device not found or already revoked".into()));
    }
    sqlx::query("UPDATE sessions SET active = 0 WHERE device_id = ?")
        .bind(&id)
        .execute(&state.pool)
        .await?;
    Ok(Json(serde_json::json!({ "id": id, "revoked_at": now })))
}

// --- Active Sessions ---

#[derive(Debug, Deserialize)]
struct UpsertSessionRequest {
    id: Option<String>,
    device_id: String,
    ip_address: Option<String>,
    user_agent: Option<String>,
    location_hint: Option<String>,
}

async fn list_sessions(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:read")?;
    let rows = sqlx::query(
        "SELECT id, device_id, ip_address, user_agent, location_hint, active, last_active_at, created_at FROM sessions ORDER BY last_active_at DESC LIMIT 100",
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(
        rows.into_iter()
            .map(|r| {
                serde_json::json!({
                    "id": r.get::<String, _>("id"),
                    "device_id": r.get::<String, _>("device_id"),
                    "ip_address": r.get::<Option<String>, _>("ip_address"),
                    "user_agent": r.get::<Option<String>, _>("user_agent"),
                    "location_hint": r.get::<Option<String>, _>("location_hint"),
                    "active": r.get::<i64, _>("active") != 0,
                    "last_active_at": r.get::<String, _>("last_active_at"),
                })
            })
            .collect(),
    ))
}

async fn upsert_session(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<UpsertSessionRequest>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:write")?;
    let id = req.id.unwrap_or_else(|| Uuid::new_v4().to_string());
    let now = Utc::now().to_rfc3339();
    sqlx::query(
        r#"
        INSERT INTO sessions (id, device_id, ip_address, user_agent, location_hint, active, last_active_at, created_at)
        VALUES (?, ?, ?, ?, ?, 1, ?, ?)
        ON CONFLICT(id) DO UPDATE SET
            ip_address = excluded.ip_address,
            user_agent = excluded.user_agent,
            location_hint = excluded.location_hint,
            active = 1,
            last_active_at = excluded.last_active_at
        "#,
    )
    .bind(&id)
    .bind(&req.device_id)
    .bind(&req.ip_address)
    .bind(&req.user_agent)
    .bind(&req.location_hint)
    .bind(&now)
    .bind(&now)
    .execute(&state.pool)
    .await?;

    let _ = sqlx::query("UPDATE devices SET last_seen_at = ? WHERE id = ?")
        .bind(&now)
        .bind(&req.device_id)
        .execute(&state.pool)
        .await;

    Ok(Json(serde_json::json!({ "id": id, "device_id": req.device_id, "active": true, "last_active_at": now })))
}

async fn revoke_session(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:write")?;
    let res = sqlx::query("UPDATE sessions SET active = 0 WHERE id = ?")
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("session not found".into()));
    }
    Ok(Json(serde_json::json!({ "id": id, "active": false })))
}

// --- OAuth Connections (Encrypted at rest, Metadata-only on read!) ---

#[derive(Debug, Deserialize)]
struct UpsertOauthRequest {
    provider: String,
    account_label: String,
    #[serde(default)]
    scopes: Vec<String>,
    /// Optional raw secret/token to encrypt immediately via AES-256-GCM vault.
    secret_payload: Option<String>,
    expires_at: Option<DateTime<Utc>>,
    #[serde(default = "default_connected")]
    status: String,
    last_error: Option<String>,
}

fn default_connected() -> String {
    "connected".to_string()
}

async fn list_oauth(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:read")?;
    let rows = list_oauth_metadata(&state.pool).await?;
    Ok(Json(rows))
}

/// Strictly returns metadata only; NEVER returns `encrypted_secret` or decrypted tokens.
pub(crate) async fn list_oauth_metadata(pool: &SqlitePool) -> AppResult<Vec<serde_json::Value>> {
    let rows = sqlx::query(
        "SELECT id, provider, account_label, scopes, encrypted_secret IS NOT NULL AS has_secret, expires_at, status, last_error, updated_at FROM oauth_connections ORDER BY provider ASC",
    )
    .fetch_all(pool)
    .await?;

    let now = Utc::now();
    Ok(rows
        .into_iter()
        .map(|r| {
            let scopes_raw: String = r.get("scopes");
            let expires_at: Option<String> = r.get("expires_at");
            let status: String = r.get("status");
            let health = classify_oauth_health(&status, expires_at.as_deref(), now);
            serde_json::json!({
                "id": r.get::<String, _>("id"),
                "provider": r.get::<String, _>("provider"),
                "account_label": r.get::<String, _>("account_label"),
                "scopes": scopes_raw.split(',').filter(|s| !s.is_empty()).collect::<Vec<_>>(),
                "has_secret": r.get::<i64, _>("has_secret") != 0,
                "expires_at": expires_at,
                "status": status,
                "health": health,
                "last_error": r.get::<Option<String>, _>("last_error"),
                "updated_at": r.get::<String, _>("updated_at"),
            })
        })
        .collect())
}

pub(crate) fn classify_oauth_health(
    status: &str,
    expires_at: Option<&str>,
    now: DateTime<Utc>,
) -> &'static str {
    if status != "connected" {
        return "degraded";
    }
    if let Some(exp_raw) = expires_at {
        if let Ok(exp) = DateTime::parse_from_rfc3339(exp_raw) {
            let exp_utc = exp.with_timezone(&Utc);
            if exp_utc <= now {
                return "expired";
            }
            if exp_utc <= now + chrono::Duration::days(7) {
                return "expiring_soon";
            }
        }
    }
    "healthy"
}

async fn upsert_oauth(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<UpsertOauthRequest>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:write")?;
    if req.provider.trim().is_empty() || req.account_label.trim().is_empty() {
        return Err(AppError::BadRequest("provider and account_label are required".into()));
    }

    let encrypted = match req.secret_payload.as_deref() {
        Some(secret) if !secret.is_empty() => Some(state.vault.encrypt(secret)?),
        _ => None,
    };
    let id = Uuid::new_v4().to_string();
    let scopes_csv = req.scopes.join(",");
    let expires_at = req.expires_at.map(|d| d.to_rfc3339());
    let now = Utc::now().to_rfc3339();

    sqlx::query(
        r#"
        INSERT INTO oauth_connections
        (id, provider, account_label, scopes, encrypted_secret, expires_at, status, last_error, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT(provider, account_label) DO UPDATE SET
            scopes = excluded.scopes,
            encrypted_secret = COALESCE(excluded.encrypted_secret, oauth_connections.encrypted_secret),
            expires_at = excluded.expires_at,
            status = excluded.status,
            last_error = excluded.last_error,
            updated_at = excluded.updated_at
        "#,
    )
    .bind(&id)
    .bind(req.provider.trim().to_ascii_lowercase())
    .bind(req.account_label.trim())
    .bind(&scopes_csv)
    .bind(&encrypted)
    .bind(&expires_at)
    .bind(&req.status)
    .bind(&req.last_error)
    .bind(&now)
    .execute(&state.pool)
    .await?;

    Ok(Json(serde_json::json!({
        "provider": req.provider.trim().to_ascii_lowercase(),
        "account_label": req.account_label.trim(),
        "status": req.status,
        "has_secret": encrypted.is_some(),
        "expires_at": expires_at,
        "updated_at": now,
    })))
}

async fn delete_oauth(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<StatusCode> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:write")?;
    let res = sqlx::query("DELETE FROM oauth_connections WHERE id = ?")
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("oauth connection not found".into()));
    }
    Ok(StatusCode::NO_CONTENT)
}

async fn accounts_health(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:read")?;
    let oauth_items = list_oauth_metadata(&state.pool).await?;
    let active_devices: i64 =
        sqlx::query_scalar("SELECT COUNT(*) FROM devices WHERE revoked_at IS NULL")
            .fetch_one(&state.pool)
            .await?;
    let active_sessions: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM sessions WHERE active = 1")
        .fetch_one(&state.pool)
        .await?;
    let unack_alerts: i64 =
        sqlx::query_scalar("SELECT COUNT(*) FROM login_alerts WHERE acknowledged = 0")
            .fetch_one(&state.pool)
            .await?;

    let issues: Vec<_> = oauth_items
        .iter()
        .filter(|o| o["health"].as_str() != Some("healthy"))
        .cloned()
        .collect();

    Ok(Json(serde_json::json!({
        "active_devices": active_devices,
        "active_sessions": active_sessions,
        "unacknowledged_alerts": unack_alerts,
        "oauth_total": oauth_items.len(),
        "oauth_issues": issues,
    })))
}

// --- External Login Alerts (Webhook / Email Parser Ingest) ---

#[derive(Debug, Deserialize)]
struct IngestAlertRequest {
    provider: String,
    title: String,
    message: String,
    severity: Option<String>,
    device_hint: Option<String>,
    location_hint: Option<String>,
    occurred_at: Option<DateTime<Utc>>,
}

#[derive(Debug, Deserialize)]
struct AlertQuery {
    acknowledged: Option<bool>,
}

async fn list_alerts(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<AlertQuery>,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:read")?;
    let rows = match q.acknowledged {
        Some(ack) => {
            sqlx::query("SELECT id, provider, severity, title, message, device_hint, location_hint, acknowledged, occurred_at FROM login_alerts WHERE acknowledged = ? ORDER BY occurred_at DESC LIMIT 100")
                .bind(if ack { 1_i64 } else { 0_i64 })
                .fetch_all(&state.pool)
                .await?
        }
        None => {
            sqlx::query("SELECT id, provider, severity, title, message, device_hint, location_hint, acknowledged, occurred_at FROM login_alerts ORDER BY occurred_at DESC LIMIT 100")
                .fetch_all(&state.pool)
                .await?
        }
    };
    Ok(Json(
        rows.into_iter()
            .map(|r| {
                serde_json::json!({
                    "id": r.get::<String, _>("id"),
                    "provider": r.get::<String, _>("provider"),
                    "severity": r.get::<String, _>("severity"),
                    "title": r.get::<String, _>("title"),
                    "message": r.get::<String, _>("message"),
                    "device_hint": r.get::<Option<String>, _>("device_hint"),
                    "location_hint": r.get::<Option<String>, _>("location_hint"),
                    "acknowledged": r.get::<i64, _>("acknowledged") != 0,
                    "occurred_at": r.get::<String, _>("occurred_at"),
                })
            })
            .collect(),
    ))
}

async fn ingest_alert(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<IngestAlertRequest>,
) -> AppResult<(StatusCode, Json<serde_json::Value>)> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:write")?;
    let severity = req
        .severity
        .unwrap_or_else(|| infer_alert_severity(&req.title, &req.message).to_string());
    let id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();
    let occurred = req.occurred_at.unwrap_or_else(Utc::now).to_rfc3339();

    sqlx::query(
        "INSERT INTO login_alerts (id, provider, severity, title, message, device_hint, location_hint, acknowledged, occurred_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, ?)",
    )
    .bind(&id)
    .bind(req.provider.trim().to_ascii_lowercase())
    .bind(&severity)
    .bind(req.title.trim())
    .bind(&req.message)
    .bind(&req.device_hint)
    .bind(&req.location_hint)
    .bind(&occurred)
    .bind(&now)
    .execute(&state.pool)
    .await?;

    if severity == "high" || severity == "critical" {
        let url = format!("http://{}/internal/notify", state.config.services.notify_bind);
        let notify = NotificationRequest {
            title: format!("Security Alert ({}): {}", req.provider, req.title),
            body: req.message.clone(),
            priority: 5,
            channels: vec![NotificationChannel::Ntfy, NotificationChannel::Ws],
            topic: None,
            data: serde_json::json!({ "kind": "login_alert", "alert_id": id }),
        };
        let _ = state
            .http
            .post(&url)
            .header(HEADER_INTERNAL_TOKEN, &state.internal_token)
            .json(&notify)
            .send()
            .await;
    }

    Ok((StatusCode::CREATED, Json(serde_json::json!({
        "id": id,
        "provider": req.provider,
        "severity": severity,
        "occurred_at": occurred,
    }))))
}

async fn ack_alert(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<Json<serde_json::Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("accounts:write")?;
    let res = sqlx::query("UPDATE login_alerts SET acknowledged = 1 WHERE id = ?")
        .bind(&id)
        .execute(&state.pool)
        .await?;
    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("alert not found".into()));
    }
    Ok(Json(serde_json::json!({ "id": id, "acknowledged": true })))
}

fn infer_alert_severity(title: &str, message: &str) -> &'static str {
    let text = format!("{title} {message}").to_ascii_lowercase();
    if text.contains("suspicious") || text.contains("blocked") || text.contains("unrecognized") {
        "critical"
    } else if text.contains("new sign-in") || text.contains("new login") || text.contains("password") {
        "high"
    } else {
        "medium"
    }
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
    tracing::info!("shutdown signal received");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn oauth_health_classifies_expiry_and_status() {
        let now = Utc::now();
        assert_eq!(classify_oauth_health("revoked", None, now), "degraded");
        let past = (now - chrono::Duration::hours(1)).to_rfc3339();
        assert_eq!(classify_oauth_health("connected", Some(&past), now), "expired");
        let soon = (now + chrono::Duration::days(3)).to_rfc3339();
        assert_eq!(classify_oauth_health("connected", Some(&soon), now), "expiring_soon");
        let later = (now + chrono::Duration::days(30)).to_rfc3339();
        assert_eq!(classify_oauth_health("connected", Some(&later), now), "healthy");
    }

    #[tokio::test]
    async fn oauth_metadata_never_leaks_secret() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();
        let vault = SecretVault::from_master_key("unit-test-key").unwrap();
        let enc = vault.encrypt("super-secret-oauth-refresh").unwrap();
        sqlx::query(
            "INSERT INTO oauth_connections (id, provider, account_label, scopes, encrypted_secret, status, updated_at) VALUES (?, ?, ?, ?, ?, 'connected', ?)",
        )
        .bind("o1")
        .bind("spotify")
        .bind("main")
        .bind("user-read-playback-state")
        .bind(&enc)
        .bind(Utc::now().to_rfc3339())
        .execute(&pool)
        .await
        .unwrap();

        let meta = list_oauth_metadata(&pool).await.unwrap();
        let serialized = serde_json::to_string(&meta).unwrap();
        assert!(!serialized.contains("super-secret-oauth-refresh"));
        assert!(!serialized.contains(&enc));
        assert_eq!(meta[0]["has_secret"], true);
    }

    #[test]
    fn infers_alert_severity() {
        assert_eq!(infer_alert_severity("Suspicious sign-in", "Blocked"), "critical");
        assert_eq!(infer_alert_severity("New sign-in detected", "Chrome"), "high");
        assert_eq!(infer_alert_severity("Notice", "Profile updated"), "medium");
    }
}
