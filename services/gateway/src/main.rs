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
        issue_jwt, load_internal_token, load_jwt_secret, verify_jwt, AuthContext,
        HEADER_AUTH_SCOPES, HEADER_AUTH_SUBJECT, HEADER_INTERNAL_TOKEN,
    },
    config::EeaaoConfig,
    crypto::{constant_time_eq, sha256_hex},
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

#[derive(Clone)]
struct AppState {
    config: EeaaoConfig,
    pool: SqlitePool,
    http: reqwest::Client,
    jwt_secret: String,
    internal_token: String,
    admin_password: String,
    ws_tx: broadcast::Sender<String>,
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
        tracing::warn!("using default dev EEAAO_ADMIN_PASSWORD='change-me-dev'; override in production");
        "change-me-dev".to_string()
    });

    let http = reqwest::Client::builder()
        .timeout(Duration::from_secs(30))
        .build()?;

    let (ws_tx, _) = broadcast::channel::<String>(128);
    let bind_addr: SocketAddr = config.services.gateway_bind.parse()?;

    let state = AppState {
        config,
        pool,
        http,
        jwt_secret,
        internal_token,
        admin_password,
        ws_tx,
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
    sqlx::query(
        r#"
        CREATE TABLE IF NOT EXISTS device_tokens (
            id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            scopes TEXT NOT NULL,
            token_hash TEXT NOT NULL UNIQUE,
            created_at TEXT NOT NULL,
            revoked_at TEXT
        );
        "#,
    )
    .execute(pool)
    .await?;
    Ok(())
}

const UI_HTML: &str = include_str!("ui/index.html");

fn build_router(state: AppState) -> Router {
    Router::new()
        .route("/", get(serve_ui))
        .route("/ui", get(serve_ui))
        .route("/healthz", get(healthz))
        .route("/metrics", get(metrics))
        .route("/api/v1/auth/login", post(auth_login))
        .route("/api/v1/auth/tokens", get(list_tokens).post(create_token))
        .route("/api/v1/auth/tokens/:id", delete(revoke_token))
        .route("/api/v1/system/services", get(system_services))
        .route("/api/v1/ws", get(ws_upgrade))
        .route("/internal/events", post(internal_publish_event))
        .route("/api/v1/mcp", post(proxy_mcp))
        .route("/api/v1/:service", axum::routing::any(proxy_root))
        .route("/api/v1/:service/*rest", axum::routing::any(proxy_nested))
        .layer(CorsLayer::permissive())
        .with_state(state)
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
    })))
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
    scopes: Vec<String>,
}

async fn auth_login(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<LoginRequest>,
) -> AppResult<Json<LoginResponse>> {
    check_rate_limit(&state, &headers, 20).await?;
    state.metrics.requests_total.fetch_add(1, Ordering::Relaxed);

    if req.username != state.config.auth.admin_username
        || !constant_time_eq(&req.password, &state.admin_password)
    {
        return Err(AppError::Unauthorized("invalid credentials".into()));
    }

    let scopes = vec!["admin".to_string()];
    let token = issue_jwt(
        &req.username,
        scopes.clone(),
        &state.jwt_secret,
        state.config.auth.jwt_ttl_secs,
    )?;
    Ok(Json(LoginResponse {
        access_token: token,
        token_type: "Bearer",
        expires_in: state.config.auth.jwt_ttl_secs,
        subject: req.username,
        scopes,
    }))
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
        "SELECT id, name, scopes, created_at, revoked_at FROM device_tokens ORDER BY created_at DESC",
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
    Ok(Json(serde_json::json!({ "id": id, "revoked_at": now })))
}

async fn system_services(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<serde_json::Value>> {
    let auth = authenticate(&state, &headers, None).await?;
    if !auth.has_scope("admin") && !auth.has_scope("ai:read") {
        return Err(AppError::Forbidden("missing required scope: admin or ai:read".into()));
    }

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

    let mut statuses = serde_json::Map::new();
    for (name, bind) in targets {
        let url = format!("http://{bind}/healthz");
        let status = match state
            .http
            .get(&url)
            .timeout(Duration::from_secs(2))
            .send()
            .await
        {
            Ok(resp) if resp.status().is_success() => "up",
            Ok(_) => "degraded",
            Err(_) => "down",
        };
        statuses.insert(name.to_string(), serde_json::json!({ "status": status, "bind": bind }));
    }

    Ok(Json(serde_json::json!({
        "gateway": "up",
        "services": statuses
    })))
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
    let _auth = authenticate(&state, &headers, query.token.as_deref()).await?;
    Ok(ws.on_upgrade(move |socket| handle_ws(socket, state)))
}

async fn handle_ws(socket: WebSocket, state: AppState) {
    state.metrics.ws_clients.fetch_add(1, Ordering::Relaxed);
    let mut rx = state.ws_tx.subscribe();
    let (mut sender, mut receiver) = socket.split();

    let send_task = tokio::spawn(async move {
        while let Ok(msg) = rx.recv().await {
            if sender.send(Message::Text(msg)).await.is_err() {
                break;
            }
        }
    });

    while let Some(Ok(msg)) = receiver.next().await {
        if matches!(msg, Message::Close(_)) {
            break;
        }
    }

    send_task.abort();
    state.metrics.ws_clients.fetch_sub(1, Ordering::Relaxed);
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
    check_rate_limit(&state, req.headers(), 180).await?;

    let (bind, scope_ns, keep_prefix) = resolve_target(&state.config, service)
        .ok_or_else(|| AppError::NotFound(format!("unknown service route: {service}")))?;

    let auth = authenticate(&state, req.headers(), None).await?;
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

    if raw_token.starts_with("eeaao_dev_") {
        let token_hash = sha256_hex(raw_token);
        let row = sqlx::query(
            "SELECT name, scopes FROM device_tokens WHERE token_hash = ? AND revoked_at IS NULL",
        )
        .bind(&token_hash)
        .fetch_optional(&state.pool)
        .await?
        .ok_or_else(|| AppError::Unauthorized("invalid or revoked device token".into()))?;

        let name: String = row.get("name");
        let scopes_raw: String = row.get("scopes");
        let scopes = scopes_raw
            .split(',')
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .collect();
        return Ok(AuthContext {
            subject: format!("device:{name}"),
            scopes,
        });
    }

    let claims = verify_jwt(raw_token, &state.jwt_secret)?;
    Ok(AuthContext {
        subject: claims.sub,
        scopes: claims.scopes,
    })
}

async fn check_rate_limit(state: &AppState, headers: &HeaderMap, max_per_min: u32) -> AppResult<()> {
    let client_ip = headers
        .get("cf-connecting-ip")
        .or_else(|| headers.get("x-forwarded-for"))
        .and_then(|v| v.to_str().ok())
        .unwrap_or("local")
        .to_string();

    let mut map = state.rate_limiter.lock().await;
    if map.len() > 2048 {
        map.retain(|_, (_, ts)| ts.elapsed() < Duration::from_secs(60));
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
        assert_eq!(resolve_target(&cfg, "mcp").unwrap().0, "127.0.0.1:8085");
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
        let state = AppState {
            config: EeaaoConfig::default(),
            pool: pool.clone(),
            http: reqwest::Client::new(),
            jwt_secret: "secret".into(),
            internal_token: "internal".into(),
            admin_password: "pw".into(),
            ws_tx,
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
}
