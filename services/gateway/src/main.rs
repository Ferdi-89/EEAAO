use std::{
    collections::HashMap,
    net::SocketAddr,
    sync::{
        atomic::{AtomicU64, AtomicUsize, Ordering},
        Arc,
    },
    time::{Duration, Instant},
};

use axum::{
    body::Body,
    extract::{
        ws::{Message, WebSocket, WebSocketUpgrade},
        Path, Query, Request, State,
    },
    http::{HeaderMap, HeaderName, HeaderValue, Method, StatusCode},
    response::{Html, Response},
    routing::{delete, get, post},
    Json, Router,
};
use chrono::Utc;
use eeaao_common::{
    auth::{
        issue_jwt_with_jti, load_internal_token, load_jwt_secret, verify_jwt, AuthContext,
        HEADER_AUTH_SCOPES, HEADER_AUTH_SUBJECT, HEADER_INTERNAL_TOKEN,
    },
    config::EeaaoConfig,
    crypto::{constant_time_eq, hash_password, sha256_hex, verify_password},
    db::init_sqlite_pool,
    error::{AppError, AppResult},
    events::{EventEnvelope, HealthResponse},
    logging::init_logging,
};
use futures_util::{SinkExt, StreamExt};
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sqlx::{Row, SqlitePool};
use tokio::sync::{broadcast, Mutex};
use tower_http::cors::CorsLayer;
use uuid::Uuid;

#[derive(Debug, Clone, Serialize)]
struct LiveWsClient {
    conn_id: String,
    subject: String,
    session_id: Option<String>,
    auth_kind: String,
    ip: String,
    user_agent: String,
    connected_at: String,
}

#[derive(Clone)]
struct AppState {
    config: EeaaoConfig,
    pool: SqlitePool,
    http: reqwest::Client,
    jwt_secret: String,
    internal_token: String,
    admin_password: String,
    ws_tx: broadcast::Sender<String>,
    ws_kick_tx: broadcast::Sender<String>,
    live_ws: Arc<Mutex<HashMap<String, LiveWsClient>>>,
    rate_limiter: Arc<Mutex<HashMap<String, (u32, Instant)>>>,
    metrics: Arc<GatewayMetrics>,
}

struct GatewayMetrics {
    started_at: Instant,
    requests_total: AtomicU64,
    ws_clients: AtomicUsize,
}

#[tokio::main(flavor = "multi_thread", worker_threads = 2)]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let config = EeaaoConfig::load()?;
    if std::env::var("EEAAO_PRODUCTION").as_deref() == Ok("1") {
        let origin = std::env::var("EEAAO_ALLOWED_ORIGINS")?;
        let url = reqwest::Url::parse(&origin).map_err(|_| "invalid production origin")?;
        if url.scheme() != "https" || url.origin().ascii_serialization() != origin
            || std::env::var("EEAAO_ADMIN_PASSWORD")?.trim().len() < 16
            || std::env::var("EEAAO_JWT_SECRET")?.trim().len() < 32
        {
            return Err("invalid production gateway settings".into());
        }
    }
    init_logging("eeaao-gateway", &config.log_level);

    let db_path = config.db_path("gateway");
    let pool = init_sqlite_pool(
        &db_path,
        config.sqlite.cache_size_kb,
        config.sqlite.busy_timeout_ms,
    )
    .await?;
    init_schema(&pool).await?;

    let jwt_secret = load_jwt_secret();
    let internal_token = load_internal_token();
    let admin_password = std::env::var("EEAAO_ADMIN_PASSWORD").unwrap_or_else(|_| {
        tracing::warn!("using default development password for admin; override in production");
        "change-me-dev".to_string()
    });

    let http = reqwest::Client::builder()
        .timeout(Duration::from_secs(30))
        .build()?;

    let (ws_tx, _) = broadcast::channel::<String>(128);
    let (ws_kick_tx, _) = broadcast::channel::<String>(64);
    let bind_addr: SocketAddr = config.services.gateway_bind.parse()?;

    let state = AppState {
        config,
        pool,
        http,
        jwt_secret,
        internal_token,
        admin_password,
        ws_tx,
        ws_kick_tx,
        live_ws: Arc::new(Mutex::new(HashMap::new())),
        rate_limiter: Arc::new(Mutex::new(HashMap::new())),
        metrics: Arc::new(GatewayMetrics {
            started_at: Instant::now(),
            requests_total: AtomicU64::new(0),
            ws_clients: AtomicUsize::new(0),
        }),
    };

    let app = build_router(state);
    let listener = tokio::net::TcpListener::bind(bind_addr).await?;
    tracing::info!(%bind_addr, "eeaao-gateway listening");
    axum::serve(listener, app)
        .with_graceful_shutdown(shutdown_signal())
        .await?;
    Ok(())
}

async fn init_schema(pool: &SqlitePool) -> AppResult<()> {
    sqlx::raw_sql(
        r#"
        CREATE TABLE IF NOT EXISTS device_tokens (
            id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            scopes TEXT NOT NULL,
            token_hash TEXT NOT NULL UNIQUE,
            created_at TEXT NOT NULL,
            revoked_at TEXT,
            last_used_at TEXT,
            last_ip TEXT,
            last_user_agent TEXT
        );

        CREATE TABLE IF NOT EXISTS active_sessions (
            id TEXT PRIMARY KEY,
            subject TEXT NOT NULL,
            ip TEXT NOT NULL DEFAULT 'local',
            user_agent TEXT NOT NULL DEFAULT 'unknown',
            created_at TEXT NOT NULL,
            last_seen_at TEXT NOT NULL,
            expires_at TEXT NOT NULL,
            revoked_at TEXT
        );
        CREATE INDEX IF NOT EXISTS idx_active_sessions_seen ON active_sessions(last_seen_at DESC);

        CREATE TABLE IF NOT EXISTS users (
            id TEXT PRIMARY KEY,
            username TEXT NOT NULL UNIQUE,
            display_name TEXT NOT NULL,
            email TEXT NOT NULL DEFAULT '',
            password_hash TEXT NOT NULL,
            role TEXT NOT NULL DEFAULT 'user',
            scopes TEXT NOT NULL,
            created_at TEXT NOT NULL,
            last_login_at TEXT,
            disabled_at TEXT
        );
        CREATE INDEX IF NOT EXISTS idx_users_username ON users(username);
        "#,
    )
    .execute(pool)
    .await?;

    // Safe idempotent column additions for pre-existing gateway.db files
    for stmt in [
        "ALTER TABLE device_tokens ADD COLUMN last_used_at TEXT",
        "ALTER TABLE device_tokens ADD COLUMN last_ip TEXT",
        "ALTER TABLE device_tokens ADD COLUMN last_user_agent TEXT",
    ] {
        let _ = sqlx::query(stmt).execute(pool).await;
    }
    Ok(())
}

const PC_HTML: &str = include_str!("ui/pc.html");
const UI_HTML: &str = include_str!("ui/index.html");

fn build_router(state: AppState) -> Router {
    let cors = build_cors_layer();
    Router::new()
        .route("/", get(serve_pc))
        .route("/pc", get(serve_pc))
        .route("/ui", get(serve_pc))
        .route("/admin", get(serve_ui))
        .route("/assets/identity.css", get(|| async {
            ([("content-type", "text/css; charset=utf-8")], include_str!("ui/identity.css"))
        }))
        .route("/assets/orbit.svg", get(|| async {
            ([("content-type", "image/svg+xml")], include_str!("ui/orbit.svg"))
        }))
        .route("/healthz", get(healthz))
        .route("/metrics", get(metrics))
        .route("/api/v1/auth/registration-status", get(registration_status))
        .route("/api/v1/auth/register", post(auth_register))
        .route("/api/v1/auth/login", post(auth_login))
        .route("/api/v1/auth/me", get(auth_me))
        .route("/api/v1/auth/logout", post(auth_logout))
        .route("/api/v1/auth/users", get(list_users))
        .route("/api/v1/auth/users/:id/disable", post(disable_user))
        .route("/api/v1/auth/tokens", get(list_tokens).post(create_token))
        .route("/api/v1/auth/tokens/:id", delete(revoke_token))
        .route("/api/v1/system/services", get(system_services))
        .route("/api/v1/system/connections", get(system_connections))
        .route("/api/v1/system/connections/:id/revoke", post(revoke_connection))
        .route("/api/v1/ws", get(ws_upgrade))
        .route("/internal/events", post(internal_publish_event))
        .route("/internal/connections", get(internal_connections))
        .route("/internal/connections/:id/revoke", post(internal_revoke_connection))
        .route("/api/v1/mcp", post(proxy_mcp))
        .route("/api/v1/:service", axum::routing::any(proxy_root))
        .route("/api/v1/:service/*rest", axum::routing::any(proxy_nested))
        .layer(cors)
        .with_state(state)
}

fn build_cors_layer() -> CorsLayer {
    let raw = std::env::var("EEAAO_ALLOWED_ORIGINS").unwrap_or_default();
    let origins: Vec<HeaderValue> = raw
        .split(',')
        .map(|s| s.trim().trim_end_matches('/'))
        .filter(|s| !s.is_empty())
        .filter_map(|s| HeaderValue::from_str(s).ok())
        .collect();
    if origins.is_empty() {
        CorsLayer::permissive()
    } else {
        CorsLayer::new()
            .allow_origin(origins)
            .allow_methods([
                Method::GET,
                Method::POST,
                Method::PATCH,
                Method::PUT,
                Method::DELETE,
                Method::OPTIONS,
            ])
            .allow_headers([
                axum::http::header::AUTHORIZATION,
                axum::http::header::CONTENT_TYPE,
                HeaderName::from_static("x-api-key"),
            ])
    }
}

async fn serve_pc() -> Html<&'static str> {
    Html(PC_HTML)
}

async fn serve_ui() -> Html<&'static str> {
    Html(UI_HTML)
}

async fn healthz() -> Json<HealthResponse> {
    Json(HealthResponse::ok("eeaao-gateway"))
}

async fn metrics(State(state): State<AppState>, headers: HeaderMap) -> AppResult<Json<serde_json::Value>> {
    let auth = authenticate(&state, &headers, None).await?;
    auth.require_scope("admin")?;
    Ok(Json(serde_json::json!({
        "service": "eeaao-gateway",
        "uptime_secs": state.metrics.started_at.elapsed().as_secs(),
        "requests_total": state.metrics.requests_total.load(Ordering::Relaxed),
        "ws_clients": state.metrics.ws_clients.load(Ordering::Relaxed),
        "rss_kib": eeaao_common::events::resident_kib(),
    })))
}

const DEFAULT_USER_SCOPES: &[&str] = &[
    "planner:*",
    "notify:*",
    "telemetry:*",
    "fmp:*",
    "accounts:read",
    "ai:*",
    "mcp:access",
    "health:*",
    "spotify:*",
    "iot:*",
    "social:*",
];

fn validate_username(raw: &str) -> AppResult<String> {
    let u = raw.trim().to_ascii_lowercase();
    if u.len() < 3 || u.len() > 32 {
        return Err(AppError::BadRequest(
            "username harus 3-32 karakter".into(),
        ));
    }
    if !u
        .bytes()
        .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'.' | b'_' | b'-'))
    {
        return Err(AppError::BadRequest(
            "username hanya boleh huruf kecil, angka, titik, garis bawah, atau tanda hubung".into(),
        ));
    }
    Ok(u)
}

#[derive(Debug, Deserialize)]
struct RegisterRequest {
    username: String,
    #[serde(default)]
    display_name: String,
    #[serde(default)]
    email: String,
    password: String,
    #[serde(default)]
    confirm_password: Option<String>,
    #[serde(default)]
    invite_code: String,
}

#[derive(Debug, Deserialize)]
struct LoginRequest {
    username: String,
    password: String,
}

#[derive(Debug, Serialize)]
struct LoginResponse {
    access_token: String,
    token_type: &'static str,
    expires_in: u64,
    subject: String,
    display_name: String,
    email: String,
    role: String,
    scopes: Vec<String>,
    session_id: String,
}

#[derive(Debug, Serialize)]
struct UserSummary {
    id: String,
    username: String,
    display_name: String,
    email: String,
    role: String,
    scopes: Vec<String>,
    created_at: String,
    last_login_at: Option<String>,
    disabled_at: Option<String>,
}

async fn registration_status(State(state): State<AppState>) -> AppResult<Json<serde_json::Value>> {
    let user_count: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM users")
        .fetch_one(&state.pool)
        .await?;
    Ok(Json(serde_json::json!({
        "enabled": state.config.auth.allow_registration,
        "invite_required": !state.config.auth.registration_invite_code.is_empty(),
        "user_count": user_count,
    })))
}

async fn create_session_response(
    state: &AppState,
    headers: &HeaderMap,
    username: String,
    display_name: String,
    email: String,
    role: String,
    scopes: Vec<String>,
    event_kind: &str,
) -> AppResult<LoginResponse> {
    let session_id = Uuid::new_v4().to_string();
    let token = issue_jwt_with_jti(
        &username,
        scopes.clone(),
        &state.jwt_secret,
        state.config.auth.jwt_ttl_secs,
        Some(session_id.clone()),
    )?;

    let now = Utc::now();
    let expires_at =
        (now + chrono::Duration::seconds(state.config.auth.jwt_ttl_secs as i64)).to_rfc3339();
    let (ip, ua) = extract_client_meta(headers);
    let _ = sqlx::query(
        "INSERT INTO active_sessions (id, subject, ip, user_agent, created_at, last_seen_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
    )
    .bind(&session_id)
    .bind(&username)
    .bind(&ip)
    .bind(&ua)
    .bind(now.to_rfc3339())
    .bind(now.to_rfc3339())
    .bind(&expires_at)
    .execute(&state.pool)
    .await;

    emit_connection_event(
        state,
        event_kind,
        serde_json::json!({ "session_id": session_id, "subject": username, "role": role, "ip": ip, "user_agent": ua }),
    );

    Ok(LoginResponse {
        access_token: token,
        token_type: "Bearer",
        expires_in: state.config.auth.jwt_ttl_secs,
        subject: username,
        display_name,
        email,
        role,
        scopes,
        session_id,
    })
}

async fn auth_register(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<RegisterRequest>,
) -> AppResult<(StatusCode, Json<LoginResponse>)> {
    check_rate_limit(&state, &headers, 12).await?;
    state.metrics.requests_total.fetch_add(1, Ordering::Relaxed);

    if !state.config.auth.allow_registration {
        return Err(AppError::Forbidden(
            "registrasi akun baru sedang dinonaktifkan oleh admin".into(),
        ));
    }

    let expected_invite = state.config.auth.registration_invite_code.trim();
    if !expected_invite.is_empty() && !constant_time_eq(req.invite_code.trim(), expected_invite) {
        return Err(AppError::Forbidden("kode undangan tidak valid".into()));
    }

    let username = validate_username(&req.username)?;
    if username == state.config.auth.admin_username.to_ascii_lowercase() {
        return Err(AppError::Conflict("username sudah digunakan".into()));
    }

    if req.password.len() < 8 || req.password.len() > 128 {
        return Err(AppError::BadRequest(
            "password minimal 8 dan maksimal 128 karakter".into(),
        ));
    }
    if let Some(confirm) = req.confirm_password.as_deref() {
        if !constant_time_eq(&req.password, confirm) {
            return Err(AppError::BadRequest("konfirmasi password tidak cocok".into()));
        }
    }

    let email = req.email.trim().to_ascii_lowercase();
    if !email.is_empty() && (!email.contains('@') || !email.contains('.')) {
        return Err(AppError::BadRequest("format email tidak valid".into()));
    }

    let display_name = {
        let trimmed = req.display_name.trim();
        if trimmed.is_empty() {
            username.clone()
        } else {
            trimmed.chars().take(64).collect()
        }
    };

    let exists: Option<String> = sqlx::query_scalar("SELECT id FROM users WHERE username = ?")
        .bind(&username)
        .fetch_optional(&state.pool)
        .await?;
    if exists.is_some() {
        return Err(AppError::Conflict("username sudah terdaftar".into()));
    }

    let id = Uuid::new_v4().to_string();
    let scopes: Vec<String> = DEFAULT_USER_SCOPES.iter().map(|s| s.to_string()).collect();
    let scopes_csv = scopes.join(",");
    let pw = req.password.clone();
    let pw_hash = tokio::task::spawn_blocking(move || hash_password(&pw))
        .await
        .map_err(|e| AppError::Internal(format!("password hash task failed: {e}")))?;
    let now = Utc::now().to_rfc3339();

    sqlx::query(
        "INSERT INTO users (id, username, display_name, email, password_hash, role, scopes, created_at, last_login_at) VALUES (?, ?, ?, ?, ?, 'user', ?, ?, ?)",
    )
    .bind(&id)
    .bind(&username)
    .bind(&display_name)
    .bind(&email)
    .bind(&pw_hash)
    .bind(&scopes_csv)
    .bind(&now)
    .bind(&now)
    .execute(&state.pool)
    .await?;

    let resp = create_session_response(
        &state,
        &headers,
        username,
        display_name,
        email,
        "user".to_string(),
        scopes,
        "server.register",
    )
    .await?;
    Ok((StatusCode::CREATED, Json(resp)))
}

async fn auth_login(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<LoginRequest>,
) -> AppResult<Json<LoginResponse>> {
    check_rate_limit(&state, &headers, 20).await?;
    state.metrics.requests_total.fetch_add(1, Ordering::Relaxed);

    let raw_user = req.username.trim();
    if raw_user == state.config.auth.admin_username
        && constant_time_eq(&req.password, &state.admin_password)
    {
        return Ok(Json(
            create_session_response(
                &state,
                &headers,
                raw_user.to_string(),
                "Administrator".to_string(),
                String::new(),
                "admin".to_string(),
                vec!["admin".to_string()],
                "server.login",
            )
            .await?,
        ));
    }

    let normalized = raw_user.to_ascii_lowercase();
    let row = sqlx::query(
        "SELECT id, username, display_name, email, password_hash, role, scopes, disabled_at FROM users WHERE username = ?",
    )
    .bind(&normalized)
    .fetch_optional(&state.pool)
    .await?
    .ok_or_else(|| AppError::Unauthorized("username atau password salah".into()))?;

    let disabled_at: Option<String> = row.get("disabled_at");
    if disabled_at.is_some() {
        return Err(AppError::Forbidden("akun ini telah dinonaktifkan".into()));
    }

    let stored_hash: String = row.get("password_hash");
    let pw = req.password.clone();
    let hash_for_check = stored_hash.clone();
    let pw_ok = tokio::task::spawn_blocking(move || verify_password(&pw, &hash_for_check))
        .await
        .map_err(|e| AppError::Internal(format!("password verify task failed: {e}")))?;
    if !pw_ok {
        return Err(AppError::Unauthorized("username atau password salah".into()));
    }

    let uid: String = row.get("id");
    let username: String = row.get("username");
    let display_name: String = row.get("display_name");
    let email: String = row.get("email");
    let role: String = row.get("role");
    let scopes_raw: String = row.get("scopes");
    let scopes: Vec<String> = scopes_raw
        .split(',')
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .collect();

    let _ = sqlx::query("UPDATE users SET last_login_at = ? WHERE id = ?")
        .bind(Utc::now().to_rfc3339())
        .bind(&uid)
        .execute(&state.pool)
        .await;

    Ok(Json(
        create_session_response(
            &state,
            &headers,
            username,
            display_name,
            email,
            role,
            scopes,
            "server.login",
        )
        .await?,
    ))
}

async fn auth_me(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<serde_json::Value>> {
    let auth = authenticate(&state, &headers, None).await?;
    if auth.subject == state.config.auth.admin_username {
        return Ok(Json(serde_json::json!({
            "username": auth.subject,
            "display_name": "Administrator",
            "email": "",
            "role": "admin",
            "scopes": auth.scopes,
            "session_id": auth.session_id,
        })));
    }
    let row = sqlx::query("SELECT id, username, display_name, email, role FROM users WHERE username = ?")
        .bind(&auth.subject)
        .fetch_optional(&state.pool)
        .await?;
    if let Some(r) = row {
        Ok(Json(serde_json::json!({
            "id": r.get::<String, _>("id"),
            "username": r.get::<String, _>("username"),
            "display_name": r.get::<String, _>("display_name"),
            "email": r.get::<String, _>("email"),
            "role": r.get::<String, _>("role"),
            "scopes": auth.scopes,
            "session_id": auth.session_id,
        })))
    } else {
        Ok(Json(serde_json::json!({
            "username": auth.subject,
            "display_name": auth.subject,
            "email": "",
            "role": "device",
            "scopes": auth.scopes,
            "session_id": auth.session_id,
        })))
    }
}

async fn auth_logout(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<serde_json::Value>> {
    let auth = authenticate(&state, &headers, None).await?;
    if let Some(sid) = auth.session_id.as_deref() {
        let now = Utc::now().to_rfc3339();
        let _ = sqlx::query(
            "UPDATE active_sessions SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL",
        )
        .bind(&now)
        .bind(sid)
        .execute(&state.pool)
        .await;
        let _ = state.ws_kick_tx.send(sid.to_string());
        emit_connection_event(
            &state,
            "server.logout",
            serde_json::json!({ "session_id": sid, "subject": auth.subject }),
        );
    }
    Ok(Json(serde_json::json!({ "ok": true })))
}

async fn list_users(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<UserSummary>>> {
    let auth = authenticate(&state, &headers, None).await?;
    auth.require_scope("admin")?;
    let rows = sqlx::query(
        "SELECT id, username, display_name, email, role, scopes, created_at, last_login_at, disabled_at FROM users ORDER BY created_at DESC",
    )
    .fetch_all(&state.pool)
    .await?;
    let items = rows
        .into_iter()
        .map(|r| {
            let scopes_raw: String = r.get("scopes");
            UserSummary {
                id: r.get("id"),
                username: r.get("username"),
                display_name: r.get("display_name"),
                email: r.get("email"),
                role: r.get("role"),
                scopes: scopes_raw
                    .split(',')
                    .map(|s| s.trim().to_string())
                    .filter(|s| !s.is_empty())
                    .collect(),
                created_at: r.get("created_at"),
                last_login_at: r.get("last_login_at"),
                disabled_at: r.get("disabled_at"),
            }
        })
        .collect();
    Ok(Json(items))
}

async fn disable_user(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<Json<serde_json::Value>> {
    let auth = authenticate(&state, &headers, None).await?;
    auth.require_scope("admin")?;
    let username: Option<String> = sqlx::query_scalar("SELECT username FROM users WHERE id = ?")
        .bind(&id)
        .fetch_optional(&state.pool)
        .await?;
    let username = username.ok_or_else(|| AppError::NotFound("user not found".into()))?;
    let now = Utc::now().to_rfc3339();
    sqlx::query("UPDATE users SET disabled_at = ? WHERE id = ?")
        .bind(&now)
        .bind(&id)
        .execute(&state.pool)
        .await?;
    let sess_ids: Vec<String> =
        sqlx::query_scalar("SELECT id FROM active_sessions WHERE subject = ? AND revoked_at IS NULL")
            .bind(&username)
            .fetch_all(&state.pool)
            .await?;
    sqlx::query("UPDATE active_sessions SET revoked_at = ? WHERE subject = ? AND revoked_at IS NULL")
        .bind(&now)
        .bind(&username)
        .execute(&state.pool)
        .await?;
    for sid in sess_ids {
        let _ = state.ws_kick_tx.send(sid);
    }
    Ok(Json(serde_json::json!({ "id": id, "username": username, "disabled_at": now })))
}

#[derive(Debug, Deserialize)]
struct CreateTokenRequest {
    name: String,
    scopes: Vec<String>,
}

#[derive(Debug, Serialize)]
struct CreateTokenResponse {
    id: String,
    name: String,
    scopes: Vec<String>,
    token: String,
    created_at: String,
}

#[derive(Debug, Serialize)]
struct TokenSummary {
    id: String,
    name: String,
    scopes: Vec<String>,
    created_at: String,
    revoked_at: Option<String>,
    last_used_at: Option<String>,
    last_ip: Option<String>,
    last_user_agent: Option<String>,
}

async fn create_token(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<CreateTokenRequest>,
) -> AppResult<(StatusCode, Json<CreateTokenResponse>)> {
    let auth = authenticate(&state, &headers, None).await?;
    auth.require_scope("admin")?;

    if req.name.trim().is_empty() || req.scopes.is_empty() {
        return Err(AppError::BadRequest("name and scopes are required".into()));
    }

    let id = Uuid::new_v4().to_string();
    let mut secret_bytes = [0u8; 24];
    rand::thread_rng().fill_bytes(&mut secret_bytes);
    let plaintext_token = format!("eeaao_dev_{}.{}", id.replace('-', ""), hex::encode(secret_bytes));
    let token_hash = sha256_hex(&plaintext_token);
    let scopes_csv = req.scopes.join(",");
    let created_at = Utc::now().to_rfc3339();

    sqlx::query(
        "INSERT INTO device_tokens (id, name, scopes, token_hash, created_at) VALUES (?, ?, ?, ?, ?)",
    )
    .bind(&id)
    .bind(req.name.trim())
    .bind(&scopes_csv)
    .bind(&token_hash)
    .bind(&created_at)
    .execute(&state.pool)
    .await?;

    Ok((
        StatusCode::CREATED,
        Json(CreateTokenResponse {
            id,
            name: req.name.trim().to_string(),
            scopes: req.scopes,
            token: plaintext_token,
            created_at,
        }),
    ))
}

async fn list_tokens(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<TokenSummary>>> {
    let auth = authenticate(&state, &headers, None).await?;
    auth.require_scope("admin")?;

    let rows = sqlx::query(
        "SELECT id, name, scopes, created_at, revoked_at, last_used_at, last_ip, last_user_agent FROM device_tokens ORDER BY created_at DESC",
    )
    .fetch_all(&state.pool)
    .await?;

    let items = rows
        .into_iter()
        .map(|r| {
            let scopes_raw: String = r.get("scopes");
            TokenSummary {
                id: r.get("id"),
                name: r.get("name"),
                scopes: scopes_raw
                    .split(',')
                    .map(|s| s.trim().to_string())
                    .filter(|s| !s.is_empty())
                    .collect(),
                created_at: r.get("created_at"),
                revoked_at: r.get("revoked_at"),
                last_used_at: r.get("last_used_at"),
                last_ip: r.get("last_ip"),
                last_user_agent: r.get("last_user_agent"),
            }
        })
        .collect();
    Ok(Json(items))
}

async fn revoke_token(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<Json<serde_json::Value>> {
    let auth = authenticate(&state, &headers, None).await?;
    auth.require_scope("admin")?;

    let now = Utc::now().to_rfc3339();
    let res = sqlx::query(
        "UPDATE device_tokens SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL",
    )
    .bind(&now)
    .bind(&id)
    .execute(&state.pool)
    .await?;

    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("token not found or already revoked".into()));
    }
    let _ = state.ws_kick_tx.send(id.clone());
    Ok(Json(serde_json::json!({ "id": id, "revoked_at": now })))
}

async fn system_services(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<serde_json::Value>> {
    let auth = authenticate(&state, &headers, None).await?;
    auth.require_scope("admin")?;

    let targets = [
        ("planner", &state.config.services.planner_bind),
        ("notify", &state.config.services.notify_bind),
        ("telemetry", &state.config.services.telemetry_bind),
        ("accounts", &state.config.services.accounts_bind),
        ("ai", &state.config.services.ai_bind),
        ("health", &state.config.services.health_bind),
        ("spotify", &state.config.services.spotify_bind),
        ("iot", &state.config.services.iot_bind),
        ("social", &state.config.services.social_bind),
    ];

    // Poll the fixed service list concurrently so timeouts do not accumulate.
    let http = &state.http;
    let checks = targets.into_iter().map(|(name, bind)| async move {
        let url = format!("http://{bind}/healthz");
        let (status, rss_kib) = match http
            .get(&url)
            .timeout(Duration::from_secs(2))
            .send()
            .await
        {
            Ok(resp) if resp.status().is_success() => {
                let data = resp.json::<serde_json::Value>().await.unwrap_or_default();
                if data["status"] == "ok" {
                    ("up", data["rss_kib"].as_u64())
                } else {
                    ("degraded", None)
                }
            }
            Ok(_) => ("degraded", None),
            Err(_) => ("down", None),
        };
        (name.to_string(), serde_json::json!({ "status": status, "bind": bind, "rss_kib": rss_kib }))
    });
    let statuses: serde_json::Map<_, _> = futures_util::future::join_all(checks)
        .await
        .into_iter()
        .collect();

    Ok(Json(serde_json::json!({
        "gateway": "up",
        "gateway_bind": state.config.services.gateway_bind,
        "services": statuses
    })))
}

fn extract_client_meta(headers: &HeaderMap) -> (String, String) {
    let ip = headers
        .get("cf-connecting-ip")
        .or_else(|| headers.get("x-forwarded-for"))
        .and_then(|v| v.to_str().ok())
        .map(|s| s.split(',').next().unwrap_or(s).trim().to_string())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "local".to_string());
    let ua = headers
        .get(axum::http::header::USER_AGENT)
        .and_then(|v| v.to_str().ok())
        .map(|s| s.chars().take(120).collect::<String>())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "unknown".to_string());
    (ip, ua)
}

fn emit_connection_event(state: &AppState, event_kind: &str, payload: serde_json::Value) {
    let env = EventEnvelope {
        id: Uuid::new_v4().to_string(),
        topic: "server".into(),
        source: "eeaao-gateway".into(),
        timestamp: Utc::now(),
        payload: serde_json::json!({ "kind": event_kind, "data": payload }),
    };
    if let Ok(text) = serde_json::to_string(&env) {
        let _ = state.ws_tx.send(text);
    }
}

async fn build_connections_snapshot(
    state: &AppState,
    current_session_id: Option<&str>,
) -> AppResult<serde_json::Value> {
    let live_ws: Vec<LiveWsClient> = {
        let map = state.live_ws.lock().await;
        map.values().cloned().collect()
    };
    let live_sessions: std::collections::HashSet<String> = live_ws
        .iter()
        .filter_map(|c| c.session_id.clone())
        .collect();

    let sess_rows = sqlx::query(
        "SELECT id, subject, ip, user_agent, created_at, last_seen_at, expires_at, revoked_at FROM active_sessions ORDER BY last_seen_at DESC LIMIT 50",
    )
    .fetch_all(&state.pool)
    .await?;

    let now = Utc::now().to_rfc3339();
    let mut active_sessions_count = 0usize;
    let sessions: Vec<serde_json::Value> = sess_rows
        .into_iter()
        .map(|r| {
            let id: String = r.get("id");
            let revoked_at: Option<String> = r.get("revoked_at");
            let expires_at: String = r.get("expires_at");
            let active = revoked_at.is_none() && expires_at > now;
            if active {
                active_sessions_count += 1;
            }
            serde_json::json!({
                "id": id,
                "subject": r.get::<String, _>("subject"),
                "ip": r.get::<String, _>("ip"),
                "user_agent": r.get::<String, _>("user_agent"),
                "created_at": r.get::<String, _>("created_at"),
                "last_seen_at": r.get::<String, _>("last_seen_at"),
                "expires_at": expires_at,
                "revoked_at": revoked_at,
                "active": active,
                "online_ws": live_sessions.contains(&id),
                "is_current": current_session_id == Some(id.as_str()),
            })
        })
        .collect();

    let tok_rows = sqlx::query(
        "SELECT id, name, scopes, created_at, revoked_at, last_used_at, last_ip, last_user_agent FROM device_tokens ORDER BY COALESCE(last_used_at, created_at) DESC LIMIT 50",
    )
    .fetch_all(&state.pool)
    .await?;

    let mut active_tokens_count = 0usize;
    let tokens: Vec<serde_json::Value> = tok_rows
        .into_iter()
        .map(|r| {
            let id: String = r.get("id");
            let revoked_at: Option<String> = r.get("revoked_at");
            if revoked_at.is_none() {
                active_tokens_count += 1;
            }
            let scopes_raw: String = r.get("scopes");
            serde_json::json!({
                "id": id,
                "name": r.get::<String, _>("name"),
                "scopes": scopes_raw.split(',').filter(|s| !s.is_empty()).collect::<Vec<_>>(),
                "created_at": r.get::<String, _>("created_at"),
                "revoked_at": revoked_at,
                "last_used_at": r.get::<Option<String>, _>("last_used_at"),
                "last_ip": r.get::<Option<String>, _>("last_ip"),
                "last_user_agent": r.get::<Option<String>, _>("last_user_agent"),
                "online_ws": live_sessions.contains(&id),
            })
        })
        .collect();

    Ok(serde_json::json!({
        "summary": {
            "live_ws_count": live_ws.len(),
            "active_sessions_count": active_sessions_count,
            "active_tokens_count": active_tokens_count,
        },
        "live_ws": live_ws,
        "sessions": sessions,
        "device_tokens": tokens,
    }))
}

async fn system_connections(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<serde_json::Value>> {
    let auth = authenticate(&state, &headers, None).await?;
    auth.require_scope("admin")?;
    Ok(Json(
        build_connections_snapshot(&state, auth.session_id.as_deref()).await?,
    ))
}

async fn internal_connections(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<serde_json::Value>> {
    let provided = headers
        .get(HEADER_INTERNAL_TOKEN)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("");
    if !constant_time_eq(provided, &state.internal_token) {
        return Err(AppError::Unauthorized("invalid internal service token".into()));
    }
    Ok(Json(build_connections_snapshot(&state, None).await?))
}

async fn perform_revoke_connection(state: &AppState, id: &str) -> AppResult<serde_json::Value> {
    let now = Utc::now().to_rfc3339();
    let s_res = sqlx::query(
        "UPDATE active_sessions SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL",
    )
    .bind(&now)
    .bind(id)
    .execute(&state.pool)
    .await?;

    let t_res = sqlx::query(
        "UPDATE device_tokens SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL",
    )
    .bind(&now)
    .bind(id)
    .execute(&state.pool)
    .await?;

    if s_res.rows_affected() == 0 && t_res.rows_affected() == 0 {
        return Err(AppError::NotFound(
            "active session or device token not found".into(),
        ));
    }

    let _ = state.ws_kick_tx.send(id.to_string());
    emit_connection_event(
        state,
        "server.connection_revoked",
        serde_json::json!({ "id": id }),
    );
    Ok(serde_json::json!({ "id": id, "revoked_at": now }))
}

async fn revoke_connection(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<Json<serde_json::Value>> {
    let auth = authenticate(&state, &headers, None).await?;
    auth.require_scope("admin")?;
    Ok(Json(perform_revoke_connection(&state, &id).await?))
}

async fn internal_revoke_connection(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<Json<serde_json::Value>> {
    let provided = headers
        .get(HEADER_INTERNAL_TOKEN)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("");
    if !constant_time_eq(provided, &state.internal_token) {
        return Err(AppError::Unauthorized("invalid internal service token".into()));
    }
    Ok(Json(perform_revoke_connection(&state, &id).await?))
}

#[derive(Debug, Deserialize)]
struct WsQuery {
    token: Option<String>,
}

async fn ws_upgrade(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<WsQuery>,
    ws: WebSocketUpgrade,
) -> AppResult<Response> {
    let auth = authenticate(&state, &headers, query.token.as_deref()).await?;
    let (ip, user_agent) = extract_client_meta(&headers);
    let auth_kind = if auth.subject.starts_with("device:") {
        "device_token".to_string()
    } else {
        "jwt".to_string()
    };
    Ok(ws.on_upgrade(move |socket| handle_ws(socket, state, auth, auth_kind, ip, user_agent)))
}

async fn handle_ws(
    socket: WebSocket,
    state: AppState,
    auth: AuthContext,
    auth_kind: String,
    ip: String,
    user_agent: String,
) {
    let conn_id = Uuid::new_v4().to_string();
    let client = LiveWsClient {
        conn_id: conn_id.clone(),
        subject: auth.subject.clone(),
        session_id: auth.session_id.clone(),
        auth_kind,
        ip: ip.clone(),
        user_agent: user_agent.clone(),
        connected_at: Utc::now().to_rfc3339(),
    };
    state.live_ws.lock().await.insert(conn_id.clone(), client);
    state.metrics.ws_clients.fetch_add(1, Ordering::Relaxed);
    emit_connection_event(
        &state,
        "server.client_connected",
        serde_json::json!({ "conn_id": conn_id, "subject": auth.subject, "ip": ip }),
    );

    let mut rx = state.ws_tx.subscribe();
    let mut kick_rx = state.ws_kick_tx.subscribe();
    let my_session_id = auth.session_id.clone();
    let (mut sender, mut receiver) = socket.split();

    let send_task = tokio::spawn(async move {
        let mut ping_interval = tokio::time::interval(Duration::from_secs(30));
        ping_interval.tick().await;
        loop {
            tokio::select! {
                _ = ping_interval.tick() => {
                    // Keep WebSocket alive across Cloudflare Tunnel (~100s idle timeout)
                    if sender.send(Message::Ping(Vec::new())).await.is_err() {
                        break;
                    }
                }
                msg = rx.recv() => {
                    match msg {
                        Ok(text) => {
                            if sender.send(Message::Text(text)).await.is_err() {
                                break;
                            }
                        }
                        Err(_) => break,
                    }
                }
                kicked = kick_rx.recv() => {
                    if let Ok(revoked_id) = kicked {
                        if my_session_id.as_deref() == Some(revoked_id.as_str()) {
                            let _ = sender.send(Message::Close(None)).await;
                            break;
                        }
                    }
                }
            }
        }
    });

    while let Some(Ok(msg)) = receiver.next().await {
        if matches!(msg, Message::Close(_)) {
            break;
        }
    }

    send_task.abort();
    state.live_ws.lock().await.remove(&conn_id);
    state.metrics.ws_clients.fetch_sub(1, Ordering::Relaxed);
    emit_connection_event(
        &state,
        "server.client_disconnected",
        serde_json::json!({ "conn_id": conn_id, "subject": auth.subject }),
    );
}

async fn internal_publish_event(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(event): Json<EventEnvelope>,
) -> AppResult<StatusCode> {
    let provided = headers
        .get(HEADER_INTERNAL_TOKEN)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("");
    if !constant_time_eq(provided, &state.internal_token) {
        return Err(AppError::Unauthorized("invalid internal service token".into()));
    }
    let payload = serde_json::to_string(&event)
        .map_err(|e| AppError::Internal(format!("event serialize failed: {e}")))?;
    let _ = state.ws_tx.send(payload);
    Ok(StatusCode::ACCEPTED)
}

async fn proxy_mcp(State(state): State<AppState>, req: Request) -> AppResult<Response> {
    forward_to_service(state, "mcp", "/mcp", req).await
}

async fn proxy_root(
    State(state): State<AppState>,
    Path(service): Path<String>,
    req: Request,
) -> AppResult<Response> {
    forward_to_service(state, &service, "", req).await
}

async fn proxy_nested(
    State(state): State<AppState>,
    Path((service, rest)): Path<(String, String)>,
    req: Request,
) -> AppResult<Response> {
    let path = format!("/{rest}");
    forward_to_service(state, &service, &path, req).await
}

fn resolve_target<'a>(config: &'a EeaaoConfig, service: &str) -> Option<(&'a str, &'static str, bool)> {
    // Returns (bind_addr, scope_namespace, preserve_service_prefix)
    match service {
        "planner" => Some((&config.services.planner_bind, "planner", false)),
        "notify" => Some((&config.services.notify_bind, "notify", false)),
        "telemetry" => Some((&config.services.telemetry_bind, "telemetry", false)),
        "fmp" => Some((&config.services.telemetry_bind, "fmp", true)),
        "accounts" => Some((&config.services.accounts_bind, "accounts", false)),
        "ai" => Some((&config.services.ai_bind, "ai", false)),
        "mcp" => Some((&config.services.ai_bind, "mcp", false)),
        "health" => Some((&config.services.health_bind, "health", false)),
        "spotify" => Some((&config.services.spotify_bind, "spotify", false)),
        "iot" => Some((&config.services.iot_bind, "iot", false)),
        "social" => Some((&config.services.social_bind, "social", false)),
        _ => None,
    }
}

async fn forward_to_service(
    state: AppState,
    service: &str,
    subpath: &str,
    req: Request,
) -> AppResult<Response> {
    state.metrics.requests_total.fetch_add(1, Ordering::Relaxed);
    let auth = authenticate(&state, req.headers(), None).await?;
    // Keep brute-force limits on login/register & auth; remove tool-request limits on authenticated AI/MCP.
    if !matches!(service, "ai" | "mcp") {
        check_rate_limit(&state, req.headers(), 600).await?;
    }

    let (bind, scope_ns, keep_prefix) = resolve_target(&state.config, service)
        .ok_or_else(|| AppError::NotFound(format!("unknown service route: {service}")))?;
    if service == "ai" && matches!(subpath.trim_end_matches('/'), "/config" | "/models/fetch" | "/audit") {
        auth.require_scope("admin")?;
    }
    let required_scope = if service == "mcp" {
        "mcp:access".to_string()
    } else if matches!(req.method(), &Method::GET | &Method::HEAD) {
        format!("{scope_ns}:read")
    } else {
        format!("{scope_ns}:write")
    };
    auth.require_scope(&required_scope)?;

    let query = req
        .uri()
        .query()
        .map(|q| format!("?{q}"))
        .unwrap_or_default();
    let target_path = if keep_prefix {
        format!("/{service}{subpath}")
    } else if subpath.is_empty() {
        "/".to_string()
    } else {
        subpath.to_string()
    };
    let target_url = format!("http://{bind}{target_path}{query}");

    let method = req.method().clone();
    let content_type = req
        .headers()
        .get(axum::http::header::CONTENT_TYPE)
        .cloned();
    let body_bytes = axum::body::to_bytes(req.into_body(), 4 * 1024 * 1024)
        .await
        .map_err(|_| AppError::BadRequest("request body too large (max 4 MB)".into()))?;

    let mut outgoing = state
        .http
        .request(method, &target_url)
        .header(HEADER_INTERNAL_TOKEN, &state.internal_token)
        .header(HEADER_AUTH_SUBJECT, &auth.subject)
        .header(HEADER_AUTH_SCOPES, auth.scopes.join(","))
        .body(body_bytes);

    if let Some(ct) = content_type {
        outgoing = outgoing.header(axum::http::header::CONTENT_TYPE, ct);
    }

    let upstream = outgoing.send().await.map_err(|e| {
        tracing::warn!(service, error = %e, "upstream service unreachable");
        AppError::ServiceUnavailable(format!("service '{service}' is unavailable"))
    })?;

    let status = upstream.status();
    let resp_ct = upstream
        .headers()
        .get(axum::http::header::CONTENT_TYPE)
        .and_then(|v| HeaderValue::from_bytes(v.as_bytes()).ok());
    let resp_bytes = upstream
        .bytes()
        .await
        .map_err(|_| AppError::BadGateway(format!("failed reading response from '{service}'")))?;

    let mut builder = Response::builder().status(status);
    if let Some(ct) = resp_ct {
        builder = builder.header(HeaderName::from_static("content-type"), ct);
    }
    builder
        .body(Body::from(resp_bytes))
        .map_err(|e| AppError::Internal(format!("response build failed: {e}")))
}

async fn authenticate(
    state: &AppState,
    headers: &HeaderMap,
    query_token: Option<&str>,
) -> AppResult<AuthContext> {
    let raw_token = headers
        .get(axum::http::header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.strip_prefix("Bearer "))
        .or_else(|| headers.get("x-api-key").and_then(|v| v.to_str().ok()))
        .or(query_token)
        .ok_or_else(|| AppError::Unauthorized("missing authentication token".into()))?;

    let (client_ip, user_agent) = extract_client_meta(headers);
    let now = Utc::now().to_rfc3339();

    if raw_token.starts_with("eeaao_dev_") {
        let token_hash = sha256_hex(raw_token);
        let row = sqlx::query(
            "SELECT id, name, scopes FROM device_tokens WHERE token_hash = ? AND revoked_at IS NULL",
        )
        .bind(&token_hash)
        .fetch_optional(&state.pool)
        .await?
        .ok_or_else(|| AppError::Unauthorized("invalid or revoked device token".into()))?;

        let id: String = row.get("id");
        let name: String = row.get("name");
        let scopes_raw: String = row.get("scopes");
        let _ = sqlx::query(
            "UPDATE device_tokens SET last_used_at = ?, last_ip = ?, last_user_agent = ? WHERE id = ?
             AND (last_used_at IS NULL OR last_used_at < ? OR last_ip IS NOT ? OR last_user_agent IS NOT ?)",
        )
        .bind(&now)
        .bind(&client_ip)
        .bind(&user_agent)
        .bind(&id)
        .bind((Utc::now() - chrono::Duration::seconds(30)).to_rfc3339())
        .bind(&client_ip)
        .bind(&user_agent)
        .execute(&state.pool)
        .await;

        let scopes = scopes_raw
            .split(',')
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .collect();
        return Ok(AuthContext {
            subject: format!("device:{name}"),
            scopes,
            session_id: Some(id),
        });
    }

    let claims = verify_jwt(raw_token, &state.jwt_secret)?;
    if let Some(jti) = claims.jti.as_deref() {
        let revoked: Option<Option<String>> =
            sqlx::query_scalar("SELECT revoked_at FROM active_sessions WHERE id = ?")
                .bind(jti)
                .fetch_optional(&state.pool)
                .await?;
        if let Some(Some(_)) = revoked {
            return Err(AppError::Unauthorized("session has been revoked".into()));
        }
        let _ = sqlx::query(
            "UPDATE active_sessions SET last_seen_at = ?, ip = ?, user_agent = ? WHERE id = ?
             AND (last_seen_at IS NULL OR last_seen_at < ? OR ip IS NOT ? OR user_agent IS NOT ?)",
        )
        .bind(&now)
        .bind(&client_ip)
        .bind(&user_agent)
        .bind(jti)
        .bind((Utc::now() - chrono::Duration::seconds(30)).to_rfc3339())
        .bind(&client_ip)
        .bind(&user_agent)
        .execute(&state.pool)
        .await;
    }

    Ok(AuthContext {
        subject: claims.sub,
        scopes: claims.scopes,
        session_id: claims.jti,
    })
}

async fn check_rate_limit(state: &AppState, headers: &HeaderMap, max_per_min: u32) -> AppResult<()> {
    let (ip, _) = extract_client_meta(headers);
    let ip = ip.parse::<std::net::IpAddr>().map(|v| v.to_string()).unwrap_or_default();
    // Separate the login, registration and API quotas.
    let client_ip = format!("{max_per_min}:{ip}");

    let mut map = state.rate_limiter.lock().await;
    if map.len() >= 1024 && !map.contains_key(&client_ip) {
        map.retain(|_, (_, ts)| ts.elapsed() < Duration::from_secs(60));
        if map.len() >= 2048 {
            return Err(AppError::RateLimited("too many clients; retry later".into()));
        }
    }
    let entry = map.entry(client_ip).or_insert((0, Instant::now()));
    if entry.1.elapsed() >= Duration::from_secs(60) {
        *entry = (0, Instant::now());
    }
    entry.0 += 1;
    if entry.0 > max_per_min {
        return Err(AppError::RateLimited("too many requests; try again later".into()));
    }
    Ok(())
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
    tracing::info!("shutdown signal received");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resolve_target_maps_all_known_services() {
        let cfg = EeaaoConfig::default();
        assert_eq!(resolve_target(&cfg, "planner").unwrap().1, "planner");
        assert_eq!(resolve_target(&cfg, "fmp").unwrap().2, true);
        assert_eq!(resolve_target(&cfg, "mcp").unwrap().0, "127.0.0.1:5560");
        assert!(resolve_target(&cfg, "unknown").is_none());
    }

    #[tokio::test]
    async fn device_token_auth_and_revocation_flow() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();
        let token = "eeaao_dev_test.secret";
        sqlx::query(
            "INSERT INTO device_tokens (id, name, scopes, token_hash, created_at) VALUES (?, ?, ?, ?, ?)",
        )
        .bind("tok-1")
        .bind("pixel")
        .bind("telemetry:write,fmp:*")
        .bind(sha256_hex(token))
        .bind(Utc::now().to_rfc3339())
        .execute(&pool)
        .await
        .unwrap();

        let (ws_tx, _) = broadcast::channel(8);
        let (ws_kick_tx, _) = broadcast::channel(8);
        let state = AppState {
            config: EeaaoConfig::default(),
            pool: pool.clone(),
            http: reqwest::Client::new(),
            jwt_secret: "secret".into(),
            internal_token: "internal".into(),
            admin_password: "pw".into(),
            ws_tx,
            ws_kick_tx,
            live_ws: Arc::new(Mutex::new(HashMap::new())),
            rate_limiter: Arc::new(Mutex::new(HashMap::new())),
            metrics: Arc::new(GatewayMetrics {
                started_at: Instant::now(),
                requests_total: AtomicU64::new(0),
                ws_clients: AtomicUsize::new(0),
            }),
        };

        let mut headers = HeaderMap::new();
        headers.insert(
            axum::http::header::AUTHORIZATION,
            HeaderValue::from_str(&format!("Bearer {token}")).unwrap(),
        );
        let auth = authenticate(&state, &headers, None).await.unwrap();
        assert_eq!(auth.subject, "device:pixel");
        assert!(auth.has_scope("fmp:write"));
        assert!(!auth.has_scope("planner:write"));

        sqlx::query("UPDATE device_tokens SET revoked_at = ? WHERE id = ?")
            .bind(Utc::now().to_rfc3339())
            .bind("tok-1")
            .execute(&pool)
            .await
            .unwrap();
        assert!(authenticate(&state, &headers, None).await.is_err());
    }

    #[tokio::test]
    async fn jwt_session_tracking_and_revoke_blocks_reuse() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();
        let (ws_tx, _) = broadcast::channel(8);
        let (ws_kick_tx, _) = broadcast::channel(8);
        let state = AppState {
            config: EeaaoConfig::default(),
            pool: pool.clone(),
            http: reqwest::Client::new(),
            jwt_secret: "secret".into(),
            internal_token: "internal".into(),
            admin_password: "pw".into(),
            ws_tx,
            ws_kick_tx,
            live_ws: Arc::new(Mutex::new(HashMap::new())),
            rate_limiter: Arc::new(Mutex::new(HashMap::new())),
            metrics: Arc::new(GatewayMetrics {
                started_at: Instant::now(),
                requests_total: AtomicU64::new(0),
                ws_clients: AtomicUsize::new(0),
            }),
        };

        let sid = "sess-123".to_string();
        let now = Utc::now();
        sqlx::query(
            "INSERT INTO active_sessions (id, subject, ip, user_agent, created_at, last_seen_at, expires_at) VALUES (?, 'admin', '10.0.0.2', 'Mozilla/Test', ?, ?, ?)",
        )
        .bind(&sid)
        .bind(now.to_rfc3339())
        .bind(now.to_rfc3339())
        .bind((now + chrono::Duration::hours(1)).to_rfc3339())
        .execute(&pool)
        .await
        .unwrap();

        let jwt = issue_jwt_with_jti("admin", vec!["admin".into()], "secret", 3600, Some(sid.clone())).unwrap();
        let mut headers = HeaderMap::new();
        headers.insert(
            axum::http::header::AUTHORIZATION,
            HeaderValue::from_str(&format!("Bearer {jwt}")).unwrap(),
        );

        let auth = authenticate(&state, &headers, None).await.unwrap();
        assert_eq!(auth.session_id.as_deref(), Some("sess-123"));

        let snap = build_connections_snapshot(&state, Some(&sid)).await.unwrap();
        assert_eq!(snap["summary"]["active_sessions_count"], 1);
        assert_eq!(snap["sessions"][0]["is_current"], true);

        perform_revoke_connection(&state, &sid).await.unwrap();
        assert!(authenticate(&state, &headers, None).await.is_err());
    }

    #[tokio::test]
    async fn register_login_me_logout_and_invite_guard() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();
        let (ws_tx, _) = broadcast::channel(8);
        let (ws_kick_tx, _) = broadcast::channel(8);
        let mut cfg = EeaaoConfig::default();
        cfg.auth.registration_invite_code = "INV-2026".into();
        let state = AppState {
            config: cfg,
            pool: pool.clone(),
            http: reqwest::Client::new(),
            jwt_secret: "secret-reg-test".into(),
            internal_token: "internal".into(),
            admin_password: "pw".into(),
            ws_tx,
            ws_kick_tx,
            live_ws: Arc::new(Mutex::new(HashMap::new())),
            rate_limiter: Arc::new(Mutex::new(HashMap::new())),
            metrics: Arc::new(GatewayMetrics {
                started_at: Instant::now(),
                requests_total: AtomicU64::new(0),
                ws_clients: AtomicUsize::new(0),
            }),
        };

        let headers = HeaderMap::new();
        // Wrong invite rejected
        let bad = auth_register(
            State(state.clone()),
            headers.clone(),
            Json(RegisterRequest {
                username: "budi_01".into(),
                display_name: "Budi".into(),
                email: "budi@example.com".into(),
                password: "password123".into(),
                confirm_password: Some("password123".into()),
                invite_code: "WRONG".into(),
            }),
        )
        .await;
        assert!(bad.is_err());

        // Valid registration auto-issues JWT + session
        let (_, Json(reg)) = auth_register(
            State(state.clone()),
            headers.clone(),
            Json(RegisterRequest {
                username: "Budi_01".into(),
                display_name: "Budi Santoso".into(),
                email: "budi@example.com".into(),
                password: "password123".into(),
                confirm_password: Some("password123".into()),
                invite_code: "INV-2026".into(),
            }),
        )
        .await
        .unwrap();
        assert_eq!(reg.subject, "budi_01");
        assert_eq!(reg.role, "user");

        // Duplicate username rejected
        assert!(auth_register(
            State(state.clone()),
            headers.clone(),
            Json(RegisterRequest {
                username: "budi_01".into(),
                display_name: "".into(),
                email: "".into(),
                password: "password123".into(),
                confirm_password: None,
                invite_code: "INV-2026".into(),
            }),
        )
        .await
        .is_err());

        // Login works with newly registered password
        let Json(login_res) = auth_login(
            State(state.clone()),
            headers.clone(),
            Json(LoginRequest {
                username: "budi_01".into(),
                password: "password123".into(),
            }),
        )
        .await
        .unwrap();
        assert_eq!(login_res.display_name, "Budi Santoso");

        // Me & logout revoke session
        let mut auth_h = HeaderMap::new();
        auth_h.insert(
            axum::http::header::AUTHORIZATION,
            HeaderValue::from_str(&format!("Bearer {}", login_res.access_token)).unwrap(),
        );
        let Json(me) = auth_me(State(state.clone()), auth_h.clone()).await.unwrap();
        assert_eq!(me["username"], "budi_01");
        let _ = auth_logout(State(state.clone()), auth_h.clone()).await.unwrap();
        assert!(authenticate(&state, &auth_h, None).await.is_err());
    }
}
