mod guardrails;
mod llm;
mod tools;

use std::{net::SocketAddr, sync::Arc, time::Duration};

use axum::{
    extract::{Path, Query, State},
    http::{HeaderMap, StatusCode},
    routing::{get, post},
    Json, Router,
};
use chrono::{DateTime, Utc};
use eeaao_common::{
    auth::{load_internal_token, verify_internal_request, HEADER_INTERNAL_TOKEN},
    config::{AiConfig, EeaaoConfig},
    crypto::SecretVault,
    db::init_sqlite_pool,
    error::{AppError, AppResult},
    events::{HealthResponse, NotificationChannel, NotificationRequest},
    logging::init_logging,
};
use guardrails::{evaluate_policy, redact_secrets, AiMode, PolicyDecision};
use llm::ChatMessage;
use serde::Deserialize;
use serde_json::{json, Value};
use sqlx::{Row, SqlitePool};
use tokio::sync::RwLock;
use uuid::Uuid;

#[derive(Debug, Clone)]
struct RuntimeAiConfig {
    base_url: String,
    model: String,
    api_key: Option<String>,
}

impl RuntimeAiConfig {
    fn to_ai_config(&self, base: &AiConfig) -> AiConfig {
        let mut cfg = base.clone();
        cfg.base_url = self.base_url.clone();
        cfg.model = self.model.clone();
        cfg
    }

    fn public_json(&self, mode: AiMode) -> Value {
        let has_key = self
            .api_key
            .as_deref()
            .map(|s| !s.trim().is_empty())
            .unwrap_or(false);
        let configured = !self.base_url.contains("api.example.com") && !self.model.trim().is_empty();
        json!({
            "mode": mode.as_str(),
            "base_url": self.base_url,
            "model": self.model,
            "has_api_key": has_key,
            "configured": configured,
        })
    }
}

#[derive(Clone)]
struct AppState {
    config: EeaaoConfig,
    pool: SqlitePool,
    vault: SecretVault,
    http: reqwest::Client,
    internal_token: String,
    runtime_ai: Arc<RwLock<RuntimeAiConfig>>,
    runtime_mode: Arc<RwLock<AiMode>>,
}

#[tokio::main(flavor = "multi_thread", worker_threads = 2)]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let config = EeaaoConfig::load()?;
    init_logging("eeaao-ai", &config.log_level);

    let pool = init_sqlite_pool(
        &config.db_path("ai"),
        config.sqlite.cache_size_kb,
        config.sqlite.busy_timeout_ms,
    )
    .await?;
    init_schema(&pool).await?;

    let vault = SecretVault::from_env()?;
    let saved_mode = read_setting(&pool, "ai_mode").await?;
    let initial_mode = saved_mode
        .as_deref()
        .map(AiMode::parse)
        .unwrap_or_else(|| AiMode::parse(&config.ai.mode));

    let saved_base_url = read_setting(&pool, "ai_base_url")
        .await?
        .filter(|s| !s.trim().is_empty())
        .unwrap_or_else(|| config.ai.base_url.clone());
    let saved_model = read_setting(&pool, "ai_model")
        .await?
        .filter(|s| !s.trim().is_empty())
        .unwrap_or_else(|| config.ai.model.clone());
    let saved_api_key = match read_setting(&pool, "ai_api_key_encrypted").await? {
        Some(enc) if !enc.is_empty() => match vault.decrypt(&enc) {
            Ok(key) if !key.is_empty() => Some(key),
            Ok(_) => None,
            Err(e) => {
                tracing::warn!(error = %e, "failed to decrypt saved AI API key; falling back to env");
                None
            }
        },
        _ => std::env::var("EEAAO_AI_API_KEY")
            .ok()
            .filter(|s| !s.is_empty()),
    };

    let http = reqwest::Client::builder()
        .timeout(Duration::from_secs(120))
        .build()?;
    let internal_token = load_internal_token();
    let bind_addr: SocketAddr = config.services.ai_bind.parse()?;

    let state = AppState {
        config,
        pool,
        vault,
        http,
        internal_token,
        runtime_ai: Arc::new(RwLock::new(RuntimeAiConfig {
            base_url: saved_base_url,
            model: saved_model,
            api_key: saved_api_key,
        })),
        runtime_mode: Arc::new(RwLock::new(initial_mode)),
    };

    let app = Router::new()
        .route("/healthz", get(healthz))
        .route("/config", get(get_ai_config).post(save_ai_config))
        .route("/models/fetch", post(fetch_ai_models))
        .route("/tools", get(list_tools))
        .route("/tools/:name/invoke", post(invoke_tool_http))
        .route("/approvals", get(list_approvals))
        .route("/approvals/:id/decision", post(decide_approval))
        .route("/audit", get(list_audit_logs))
        .route("/chat", post(ai_chat))
        .route("/reports/generate", post(generate_report))
        .route("/reports", get(list_reports))
        .route("/mcp", post(mcp_handler))
        .with_state(state);

    let listener = tokio::net::TcpListener::bind(bind_addr).await?;
    tracing::info!(%bind_addr, "eeaao-ai listening");
    axum::serve(listener, app)
        .with_graceful_shutdown(shutdown_signal())
        .await?;
    Ok(())
}

pub(crate) async fn init_schema(pool: &SqlitePool) -> AppResult<()> {
    sqlx::raw_sql(
        r#"
        CREATE TABLE IF NOT EXISTS ai_runtime_settings (
            key TEXT PRIMARY KEY,
            value TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS ai_action_logs (
            id TEXT PRIMARY KEY,
            actor TEXT NOT NULL,
            tool_name TEXT NOT NULL,
            risk_tier TEXT NOT NULL,
            args_redacted TEXT NOT NULL,
            status TEXT NOT NULL,
            result_redacted TEXT NOT NULL,
            latency_ms INTEGER NOT NULL DEFAULT 0,
            created_at TEXT NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_ai_audit_created ON ai_action_logs(created_at DESC);

        CREATE TABLE IF NOT EXISTS ai_pending_approvals (
            id TEXT PRIMARY KEY,
            actor TEXT NOT NULL,
            tool_name TEXT NOT NULL,
            risk_tier TEXT NOT NULL,
            args_json TEXT NOT NULL,
            status TEXT NOT NULL DEFAULT 'pending',
            decided_by TEXT,
            decision_note TEXT,
            expires_at TEXT NOT NULL,
            created_at TEXT NOT NULL,
            decided_at TEXT
        );
        CREATE INDEX IF NOT EXISTS idx_ai_approvals_status ON ai_pending_approvals(status, expires_at);

        CREATE TABLE IF NOT EXISTS ai_reports (
            id TEXT PRIMARY KEY,
            report_type TEXT NOT NULL,
            summary_text TEXT NOT NULL,
            data_json TEXT NOT NULL,
            created_at TEXT NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_ai_reports_created ON ai_reports(created_at DESC);
        "#,
    )
    .execute(pool)
    .await?;
    Ok(())
}

async fn healthz() -> Json<HealthResponse> {
    Json(HealthResponse::ok("eeaao-ai"))
}

async fn read_setting(pool: &SqlitePool, key: &str) -> AppResult<Option<String>> {
    let val = sqlx::query_scalar("SELECT value FROM ai_runtime_settings WHERE key = ?")
        .bind(key)
        .fetch_optional(pool)
        .await?;
    Ok(val)
}

async fn upsert_setting(pool: &SqlitePool, key: &str, value: &str) -> AppResult<()> {
    sqlx::query(
        "INSERT INTO ai_runtime_settings (key, value, updated_at) VALUES (?, ?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at",
    )
    .bind(key)
    .bind(value)
    .bind(Utc::now().to_rfc3339())
    .execute(pool)
    .await?;
    Ok(())
}

async fn get_ai_config(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("admin")?;
    let mode = *state.runtime_mode.read().await;
    let cfg = state.runtime_ai.read().await;
    Ok(Json(cfg.public_json(mode)))
}

#[derive(Debug, Deserialize)]
struct SaveAiConfigRequest {
    base_url: Option<String>,
    model: Option<String>,
    /// Empty or omitted preserves the existing encrypted key.
    api_key: Option<String>,
    #[serde(default)]
    clear_api_key: bool,
}

async fn save_ai_config(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<SaveAiConfigRequest>,
) -> AppResult<Json<Value>> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("admin")?;

    let mut cfg = state.runtime_ai.write().await;

    if let Some(raw_url) = req.base_url.as_deref() {
        let normalized = llm::normalize_base_url(raw_url)?;
        upsert_setting(&state.pool, "ai_base_url", &normalized).await?;
        cfg.base_url = normalized;
    }

    if let Some(raw_model) = req.model.as_deref() {
        let m = raw_model.trim();
        if m.is_empty() {
            return Err(AppError::BadRequest("model must not be empty".into()));
        }
        upsert_setting(&state.pool, "ai_model", m).await?;
        cfg.model = m.to_string();
    }

    if req.clear_api_key {
        upsert_setting(&state.pool, "ai_api_key_encrypted", "").await?;
        cfg.api_key = None;
    } else if let Some(key) = req.api_key.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        let enc = state.vault.encrypt(key)?;
        upsert_setting(&state.pool, "ai_api_key_encrypted", &enc).await?;
        cfg.api_key = Some(key.to_string());
    }

    let mode = *state.runtime_mode.read().await;
    let public = cfg.public_json(mode);
    drop(cfg);

    let safe_args = redact_secrets(&json!({
        "base_url": public["base_url"],
        "model": public["model"],
        "api_key": if req.api_key.as_deref().map(str::trim).filter(|s| !s.is_empty()).is_some() { "[UPDATED]" } else { "[UNCHANGED]" },
        "clear_api_key": req.clear_api_key,
    }));
    log_ai_action(
        &state.pool,
        &auth.subject,
        "config.update_provider",
        "confirm",
        &safe_args,
        "executed",
        &public,
        0,
    )
    .await;

    Ok(Json(public))
}

#[derive(Debug, Deserialize)]
struct FetchModelsRequest {
    base_url: Option<String>,
    api_key: Option<String>,
}

async fn fetch_ai_models(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<FetchModelsRequest>,
) -> AppResult<Json<Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("admin")?;

    let saved = state.runtime_ai.read().await;
    let base_url = req
        .base_url
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(&saved.base_url)
        .to_string();
    let api_key = req
        .api_key
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .or_else(|| saved.api_key.clone());
    drop(saved);

    let normalized = llm::normalize_base_url(&base_url)?;
    let models = llm::fetch_models(
        &state.http,
        &normalized,
        api_key.as_deref(),
        &state.config.ai.extra_headers,
        state.config.ai.timeout_ms,
    )
    .await?;

    Ok(Json(json!({
        "base_url": normalized,
        "count": models.len(),
        "models": models,
    })))
}

async fn list_tools(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Value>> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("ai:read")?;
    let mode = *state.runtime_mode.read().await;
    let visible: Vec<_> = tools::tool_catalog()
        .into_iter()
        .filter(|t| auth.has_scope(&t.required_scope))
        .collect();
    Ok(Json(json!({
        "ai_mode": mode.as_str(),
        "tools": visible,
    })))
}

#[derive(Debug, Deserialize)]
struct InvokeRequest {
    #[serde(default = "empty_obj")]
    arguments: Value,
}

fn empty_obj() -> Value {
    json!({})
}

async fn invoke_tool_http(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(name): Path<String>,
    Json(req): Json<InvokeRequest>,
) -> AppResult<(StatusCode, Json<Value>)> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("ai:write")?;
    let (code, body) = execute_tool_with_guardrails(&state, &auth, &name, req.arguments).await?;
    Ok((code, Json(body)))
}

async fn execute_tool_with_guardrails(
    state: &AppState,
    auth: &eeaao_common::auth::AuthContext,
    tool_name: &str,
    args: Value,
) -> AppResult<(StatusCode, Value)> {
    let actor = auth.subject.as_str();
    let started = std::time::Instant::now();
    let desc = tools::find_tool(tool_name)
        .ok_or_else(|| AppError::NotFound(format!("unknown AI tool: {tool_name}")))?;
    if !auth.has_scope(&desc.required_scope) {
        log_ai_action(
            &state.pool,
            actor,
            tool_name,
            &format!("{:?}", desc.risk_tier).to_ascii_lowercase(),
            &redact_secrets(&args),
            "forbidden",
            &json!({ "required_scope": desc.required_scope }),
            started.elapsed().as_millis() as i64,
        )
        .await;
        return Err(AppError::Forbidden(format!(
            "missing required scope: {}",
            desc.required_scope
        )));
    }
    tools::validate_required_args(&desc, &args)?;

    let mode = *state.runtime_mode.read().await;
    let decision = evaluate_policy(mode, desc.risk_tier);
    let tier_str = format!("{:?}", desc.risk_tier).to_ascii_lowercase();
    let safe_args = redact_secrets(&args);

    match decision {
        PolicyDecision::Deny(reason) => {
            log_ai_action(
                &state.pool,
                actor,
                tool_name,
                &tier_str,
                &safe_args,
                "denied",
                &json!({ "reason": reason }),
                started.elapsed().as_millis() as i64,
            )
            .await;
            Err(AppError::Forbidden(reason.to_string()))
        }
        PolicyDecision::RequireApproval => {
            let approval_id = create_pending_approval(state, actor, &desc.name, &tier_str, &args).await?;
            let resp = json!({
                "status": "pending_approval",
                "approval_id": approval_id,
                "tool": desc.name,
                "risk_tier": desc.risk_tier,
                "message": "Human approval required before execution"
            });
            log_ai_action(
                &state.pool,
                actor,
                tool_name,
                &tier_str,
                &safe_args,
                "pending_approval",
                &resp,
                started.elapsed().as_millis() as i64,
            )
            .await;
            Ok((StatusCode::ACCEPTED, resp))
        }
        PolicyDecision::Allow => {
            let outcome = run_tool_now(state, auth, &desc, &args).await;
            let elapsed = started.elapsed().as_millis() as i64;
            match outcome {
                Ok(result) => {
                    let safe_result = redact_secrets(&result);
                    log_ai_action(
                        &state.pool,
                        actor,
                        tool_name,
                        &tier_str,
                        &safe_args,
                        "executed",
                        &safe_result,
                        elapsed,
                    )
                    .await;
                    Ok((StatusCode::OK, json!({ "status": "executed", "tool": desc.name, "result": safe_result })))
                }
                Err(err) => {
                    log_ai_action(
                        &state.pool,
                        actor,
                        tool_name,
                        &tier_str,
                        &safe_args,
                        "error",
                        &json!({ "error": err.to_string() }),
                        elapsed,
                    )
                    .await;
                    Err(err)
                }
            }
        }
    }
}

async fn run_tool_now(
    state: &AppState,
    auth: &eeaao_common::auth::AuthContext,
    desc: &eeaao_common::events::AiToolDescriptor,
    args: &Value,
) -> AppResult<Value> {
    match desc.name.as_str() {
        "config.update_ai_mode" => {
            let mode_raw = args["mode"].as_str().unwrap_or("confirm_high_risk");
            if mode_raw == "full" {
                return Err(AppError::Forbidden(
                    "ai.mode='full' may only be set manually in local server config".into(),
                ));
            }
            let next = AiMode::parse(mode_raw);
            *state.runtime_mode.write().await = next;
            upsert_setting(&state.pool, "ai_mode", next.as_str()).await?;
            return Ok(json!({ "ai_mode": next.as_str() }));
        }
        "ai.get_config" => {
            let mode = *state.runtime_mode.read().await;
            let cfg = state.runtime_ai.read().await;
            return Ok(cfg.public_json(mode));
        }
        "ai.list_approvals" => return fetch_approvals(state, auth).await.map(Value::Array),
        "ai.list_reports" => return fetch_reports(state).await.map(Value::Array),
        "ai.list_audit" => {
            let limit = args.get("limit").and_then(|v| v.as_i64()).unwrap_or(50);
            return fetch_audit_logs(state, limit).await.map(Value::Array);
        }
        "ai.generate_report" => {
            let rtype = args
                .get("report_type")
                .and_then(|v| v.as_str())
                .unwrap_or("daily_digest");
            let notify = args.get("notify").and_then(|v| v.as_bool()).unwrap_or(false);
            return build_report(state, auth, rtype, false, notify).await;
        }
        _ => {}
    }

    tools::dispatch_http_tool(
        &state.http,
        &state.config,
        &state.internal_token,
        &auth.subject,
        desc,
        args,
    )
    .await
}

async fn create_pending_approval(
    state: &AppState,
    actor: &str,
    tool_name: &str,
    risk_tier: &str,
    args: &Value,
) -> AppResult<String> {
    let id = Uuid::new_v4().to_string();
    let now = Utc::now();
    let expires = now + chrono::Duration::seconds(state.config.ai.approval_ttl_secs.max(60) as i64);
    sqlx::query(
        "INSERT INTO ai_pending_approvals (id, actor, tool_name, risk_tier, args_json, status, expires_at, created_at) VALUES (?, ?, ?, ?, ?, 'pending', ?, ?)",
    )
    .bind(&id)
    .bind(actor)
    .bind(tool_name)
    .bind(risk_tier)
    .bind(args.to_string())
    .bind(expires.to_rfc3339())
    .bind(now.to_rfc3339())
    .execute(&state.pool)
    .await?;

    // Notify human operator via ntfy + WS
    let url = format!("http://{}/internal/notify", state.config.services.notify_bind);
    let nreq = NotificationRequest {
        title: format!("AI Approval Required: {tool_name}"),
        body: format!("Approval ID: {id} (berlaku s.d. {})", expires.to_rfc3339()),
        priority: 4,
        channels: vec![NotificationChannel::Ntfy, NotificationChannel::Ws],
        topic: None,
        data: json!({ "kind": "ai_approval", "approval_id": id, "tool": tool_name }),
    };
    let _ = state
        .http
        .post(&url)
        .header(HEADER_INTERNAL_TOKEN, &state.internal_token)
        .json(&nreq)
        .send()
        .await;

    Ok(id)
}

async fn list_approvals(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<Value>>> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("ai:read")?;
    Ok(Json(fetch_approvals(&state, &auth).await?))
}

async fn fetch_approvals(
    state: &AppState,
    auth: &eeaao_common::auth::AuthContext,
) -> AppResult<Vec<Value>> {
    let rows = if auth.has_scope("admin") {
        sqlx::query(
            "SELECT id, actor, tool_name, risk_tier, args_json, status, decided_by, expires_at, created_at, decided_at FROM ai_pending_approvals ORDER BY created_at DESC LIMIT 50",
        )
        .fetch_all(&state.pool)
        .await?
    } else {
        sqlx::query(
            "SELECT id, actor, tool_name, risk_tier, args_json, status, decided_by, expires_at, created_at, decided_at FROM ai_pending_approvals WHERE actor = ? ORDER BY created_at DESC LIMIT 50",
        )
        .bind(&auth.subject)
        .fetch_all(&state.pool)
        .await?
    };
    Ok(rows
        .into_iter()
        .map(|r| {
            let raw_args: String = r.get("args_json");
            let parsed: Value = serde_json::from_str(&raw_args).unwrap_or(Value::Null);
            json!({
                "id": r.get::<String, _>("id"),
                "actor": r.get::<String, _>("actor"),
                "tool_name": r.get::<String, _>("tool_name"),
                "risk_tier": r.get::<String, _>("risk_tier"),
                "args": redact_secrets(&parsed),
                "status": r.get::<String, _>("status"),
                "decided_by": r.get::<Option<String>, _>("decided_by"),
                "expires_at": r.get::<String, _>("expires_at"),
                "created_at": r.get::<String, _>("created_at"),
                "decided_at": r.get::<Option<String>, _>("decided_at"),
            })
        })
        .collect())
}

#[derive(Debug, Deserialize)]
struct ApprovalDecisionRequest {
    decision: String,
    note: Option<String>,
}

async fn decide_approval(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(req): Json<ApprovalDecisionRequest>,
) -> AppResult<Json<Value>> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("admin")?;

    let row = sqlx::query(
        "SELECT actor, tool_name, risk_tier, args_json, status, expires_at FROM ai_pending_approvals WHERE id = ?",
    )
    .bind(&id)
    .fetch_optional(&state.pool)
    .await?
    .ok_or_else(|| AppError::NotFound("approval request not found".into()))?;

    let status: String = row.get("status");
    if status != "pending" {
        return Err(AppError::Conflict(format!("approval already {status}")));
    }

    let expires_raw: String = row.get("expires_at");
    let now = Utc::now();
    if is_expired(&expires_raw, now) {
        sqlx::query("UPDATE ai_pending_approvals SET status = 'expired', decided_at = ? WHERE id = ?")
            .bind(now.to_rfc3339())
            .bind(&id)
            .execute(&state.pool)
            .await?;
        return Err(AppError::Conflict("approval request has expired".into()));
    }

    let decision = req.decision.trim().to_ascii_lowercase();
    if decision != "approve" && decision != "reject" {
        return Err(AppError::BadRequest("decision must be 'approve' or 'reject'".into()));
    }

    let tool_name: String = row.get("tool_name");
    let actor: String = row.get("actor");
    let tier: String = row.get("risk_tier");
    let args_raw: String = row.get("args_json");
    let args: Value = serde_json::from_str(&args_raw).unwrap_or_else(|_| json!({}));

    if decision == "reject" {
        sqlx::query("UPDATE ai_pending_approvals SET status = 'rejected', decided_by = ?, decision_note = ?, decided_at = ? WHERE id = ?")
            .bind(&auth.subject)
            .bind(&req.note)
            .bind(now.to_rfc3339())
            .bind(&id)
            .execute(&state.pool)
            .await?;
        log_ai_action(
            &state.pool,
            &actor,
            &tool_name,
            &tier,
            &redact_secrets(&args),
            "rejected",
            &json!({ "decided_by": auth.subject }),
            0,
        )
        .await;
        return Ok(Json(json!({ "id": id, "status": "rejected" })));
    }

    let desc = tools::find_tool(&tool_name)
        .ok_or_else(|| AppError::NotFound("approved tool no longer exists".into()))?;
    let started = std::time::Instant::now();
    let result = run_tool_now(&state, &auth, &desc, &args).await?;
    let safe_result = redact_secrets(&result);

    sqlx::query("UPDATE ai_pending_approvals SET status = 'approved', decided_by = ?, decision_note = ?, decided_at = ? WHERE id = ?")
        .bind(&auth.subject)
        .bind(&req.note)
        .bind(Utc::now().to_rfc3339())
        .bind(&id)
        .execute(&state.pool)
        .await?;

    log_ai_action(
        &state.pool,
        &actor,
        &tool_name,
        &tier,
        &redact_secrets(&args),
        "approved_and_executed",
        &safe_result,
        started.elapsed().as_millis() as i64,
    )
    .await;

    Ok(Json(json!({
        "id": id,
        "status": "approved_and_executed",
        "tool": tool_name,
        "result": safe_result
    })))
}

fn is_expired(expires_at_rfc3339: &str, now: DateTime<Utc>) -> bool {
    DateTime::parse_from_rfc3339(expires_at_rfc3339)
        .map(|dt| dt.with_timezone(&Utc) <= now)
        .unwrap_or(true)
}

#[derive(Debug, Deserialize)]
struct AuditQuery {
    limit: Option<i64>,
}

async fn list_audit_logs(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<AuditQuery>,
) -> AppResult<Json<Vec<Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("admin")?;
    Ok(Json(fetch_audit_logs(&state, q.limit.unwrap_or(50)).await?))
}

async fn fetch_audit_logs(state: &AppState, raw_limit: i64) -> AppResult<Vec<Value>> {
    let limit = raw_limit.clamp(1, 200);
    let rows = sqlx::query(
        "SELECT id, actor, tool_name, risk_tier, args_redacted, status, result_redacted, latency_ms, created_at FROM ai_action_logs ORDER BY created_at DESC LIMIT ?",
    )
    .bind(limit)
    .fetch_all(&state.pool)
    .await?;

    Ok(rows
        .into_iter()
        .map(|r| {
            let args_raw: String = r.get("args_redacted");
            let res_raw: String = r.get("result_redacted");
            json!({
                "id": r.get::<String, _>("id"),
                "actor": r.get::<String, _>("actor"),
                "tool_name": r.get::<String, _>("tool_name"),
                "risk_tier": r.get::<String, _>("risk_tier"),
                "args": serde_json::from_str::<Value>(&args_raw).unwrap_or(Value::Null),
                "status": r.get::<String, _>("status"),
                "result": serde_json::from_str::<Value>(&res_raw).unwrap_or(Value::Null),
                "latency_ms": r.get::<i64, _>("latency_ms"),
                "created_at": r.get::<String, _>("created_at"),
            })
        })
        .collect())
}

#[allow(clippy::too_many_arguments)]
async fn log_ai_action(
    pool: &SqlitePool,
    actor: &str,
    tool_name: &str,
    risk_tier: &str,
    args_redacted: &Value,
    status: &str,
    result_redacted: &Value,
    latency_ms: i64,
) {
    let _ = sqlx::query(
        "INSERT INTO ai_action_logs (id, actor, tool_name, risk_tier, args_redacted, status, result_redacted, latency_ms, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
    )
    .bind(Uuid::new_v4().to_string())
    .bind(actor)
    .bind(tool_name)
    .bind(risk_tier)
    .bind(args_redacted.to_string())
    .bind(status)
    .bind(result_redacted.to_string())
    .bind(latency_ms)
    .bind(Utc::now().to_rfc3339())
    .execute(pool)
    .await;
}

// --- Custom OpenAI-compatible Chat Endpoint (unlimited multi-step tool loop with duplicate-call guard) ---

#[derive(Debug, Deserialize)]
struct HistoryItem {
    role: String,
    content: String,
}

#[derive(Debug, Deserialize)]
struct ChatRequest {
    message: String,
    #[serde(default)]
    history: Vec<HistoryItem>,
    #[serde(default)]
    system_prompt: Option<String>,
    /// Optional explicit round cap; 0 or omitted = unlimited (protected only against identical loop stalls).
    #[serde(default)]
    max_tool_rounds: Option<usize>,
}

fn sanitize_history(items: &[HistoryItem]) -> Vec<ChatMessage> {
    items
        .iter()
        .filter(|m| m.role == "user" || m.role == "assistant")
        .filter(|m| !m.content.trim().is_empty())
        .rev()
        .take(60)
        .collect::<Vec<_>>()
        .into_iter()
        .rev()
        .map(|m| ChatMessage {
            role: m.role.clone(),
            content: Some(m.content.clone()),
            tool_calls: None,
            tool_call_id: None,
        })
        .collect()
}

fn build_default_system_prompt(mode: AiMode, tool_count: usize, tz: &str) -> String {
    let now = Utc::now().to_rfc3339();
    format!(
        "You are EEAAO, the central personal assistant with full management tools over the user's server ({tool_count} tools available, ai_mode={}, current_utc={now}, default_timezone={tz}). A Target/Goal in EEAAO is a Notion-style grouped container linking alarms, schedules, tasks, todos, and notes via `goal_id`, with automatic progress rollup computed from checked todos and completed tasks plus deadline countdown and attached notes. When asked to create a Target/Goal with steps/reminders/schedules/notes, create the Goal first and attach all grouped items using its `goal_id`. You have FULL CRUD tools (list, create, update, delete) for: Kalender/Schedules, Alarms (incl. snooze & test ring), Tasks (pending|in_progress|done), Todos, Goals/Target (incl. planner.get_goal_detail & delete cascade option), Notes/Catatan (list, FTS5 search, create, update, delete, pin), Holidays & Integrations, Notifications, Telemetry & FMP/Geofences, Accounts/Devices/Sessions/Alerts, and Reports. Always invoke tools directly—never claim you only have read tools. Never ask for or reveal raw secrets/API keys/tokens. HighRisk tools queue for human approval. Respond concisely in the user's language (Indonesian by default).",
        mode.as_str()
    )
}

async fn ai_chat(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<ChatRequest>,
) -> AppResult<Json<Value>> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("ai:write")?;

    let mode = *state.runtime_mode.read().await;
    if mode == AiMode::Off {
        return Err(AppError::Forbidden("AI control plane is disabled".into()));
    }

    let catalog: Vec<_> = tools::tool_catalog()
        .into_iter()
        .filter(|t| auth.has_scope(&t.required_scope))
        .collect();
    let system = req.system_prompt.unwrap_or_else(|| {
        build_default_system_prompt(mode, catalog.len(), &state.config.planner.default_timezone)
    });
    let mut messages = vec![ChatMessage {
        role: "system".into(),
        content: Some(system),
        tool_calls: None,
        tool_call_id: None,
    }];
    messages.extend(sanitize_history(&req.history));
    messages.push(ChatMessage {
        role: "user".into(),
        content: Some(req.message),
        tool_calls: None,
        tool_call_id: None,
    });

    let (ai_cfg, api_key) = {
        let rt = state.runtime_ai.read().await;
        (rt.to_ai_config(&state.config.ai), rt.api_key.clone())
    };
    let explicit_cap = req.max_tool_rounds.unwrap_or(0);
    let mut executed_tools = Vec::new();
    let mut pending_approvals = Vec::new();
    let mut tool_rounds: usize = 0;
    let mut last_round_sig = String::new();
    let mut repeat_sig_count: usize = 0;

    loop {
        let reply = llm::chat_completions(
            &state.http,
            &ai_cfg,
            api_key.as_deref(),
            &messages,
            &catalog,
        )
        .await?;

        let Some(calls) = reply.tool_calls.clone().filter(|c| !c.is_empty()) else {
            return Ok(Json(json!({
                "reply": reply.content.unwrap_or_default(),
                "ai_mode": mode.as_str(),
                "tool_rounds": tool_rounds,
                "executed_tools": executed_tools,
                "pending_approvals": pending_approvals,
            })));
        };

        let round_sig = calls
            .iter()
            .map(|c| format!("{}:{}", c.function.name, c.function.arguments))
            .collect::<Vec<_>>()
            .join("|");
        if round_sig == last_round_sig {
            repeat_sig_count += 1;
            if repeat_sig_count >= 3 {
                return Ok(Json(json!({
                    "reply": "Dihentikan otomatis karena model mengulangi pemanggilan tool yang persis sama 3 kali berturut-turut.",
                    "ai_mode": mode.as_str(),
                    "tool_rounds": tool_rounds,
                    "executed_tools": executed_tools,
                    "pending_approvals": pending_approvals,
                })));
            }
        } else {
            last_round_sig = round_sig;
            repeat_sig_count = 1;
        }

        tool_rounds += 1;
        messages.push(reply);
        for call in calls {
            let canonical_name = llm::decode_llm_tool_name(&call.function.name, &catalog);
            let args: Value = serde_json::from_str(&call.function.arguments).unwrap_or_else(|_| json!({}));
            let tool_out = match execute_tool_with_guardrails(
                &state,
                &auth,
                &canonical_name,
                args,
            )
            .await
            {
                Ok((StatusCode::ACCEPTED, body)) => {
                    if let Some(aid) = body.get("approval_id").and_then(|v| v.as_str()) {
                        pending_approvals.push(aid.to_string());
                    }
                    body
                }
                Ok((_, body)) => {
                    executed_tools.push(canonical_name);
                    body
                }
                Err(e) => json!({ "status": "error", "message": e.to_string() }),
            };

            messages.push(ChatMessage {
                role: "tool".into(),
                content: Some(redact_secrets(&tool_out).to_string()),
                tool_calls: None,
                tool_call_id: Some(call.id),
            });
        }

        if explicit_cap > 0 && tool_rounds >= explicit_cap {
            return Ok(Json(json!({
                "reply": format!("Batas max_tool_rounds ({explicit_cap}) tercapai."),
                "ai_mode": mode.as_str(),
                "tool_rounds": tool_rounds,
                "executed_tools": executed_tools,
                "pending_approvals": pending_approvals,
            })));
        }
    }
}

// --- Automated Reports ---

#[derive(Debug, Deserialize)]
struct GenerateReportRequest {
    #[serde(default = "default_report_type")]
    report_type: String,
    #[serde(default)]
    use_ai_summary: bool,
    #[serde(default)]
    notify: bool,
}

fn default_report_type() -> String {
    "daily_digest".to_string()
}

async fn generate_report(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<GenerateReportRequest>,
) -> AppResult<(StatusCode, Json<Value>)> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("ai:read")?;
    let report = build_report(&state, &auth, &req.report_type, req.use_ai_summary, req.notify).await?;
    Ok((StatusCode::CREATED, Json(report)))
}

async fn build_report(
    state: &AppState,
    auth: &eeaao_common::auth::AuthContext,
    report_type: &str,
    use_ai_summary: bool,
    notify: bool,
) -> AppResult<Value> {
    let mut sections = serde_json::Map::new();
    let targets: &[(&str, &str)] = match report_type {
        "security_audit" => &[("accounts_health", "accounts.get_health"), ("alerts", "accounts.list_alerts")],
        "system_health" => &[("gateway", "system.services_status"), ("notify_logs", "notify.list_logs")],
        _ => &[
            ("schedules", "planner.list_schedules"),
            ("alarms", "planner.list_alarms"),
            ("tasks", "planner.list_tasks"),
            ("todos", "planner.list_todos"),
            ("goals", "planner.list_goals"),
            ("notes", "planner.list_notes"),
            ("telemetry", "telemetry.get_summary"),
            ("accounts_health", "accounts.get_health"),
        ],
    };

    for (key, tool_name) in targets {
        if let Some(desc) = tools::find_tool(tool_name) {
            if !auth.has_scope(&desc.required_scope) {
                sections.insert(
                    (*key).to_string(),
                    json!({ "unavailable": format!("missing required scope: {}", desc.required_scope) }),
                );
                continue;
            }
            let val = tools::dispatch_http_tool(
                &state.http,
                &state.config,
                &state.internal_token,
                &auth.subject,
                &desc,
                &json!({}),
            )
            .await
            .unwrap_or_else(|e| json!({ "unavailable": e.to_string() }));
            sections.insert((*key).to_string(), redact_secrets(&val));
        }
    }

    let snapshot = Value::Object(sections);
    let mut summary = format!(
        "EEAAO {} generated at {}",
        report_type,
        Utc::now().to_rfc3339()
    );

    if use_ai_summary {
        let messages = vec![
            ChatMessage {
                role: "system".into(),
                content: Some("Summarize the provided EEAAO system JSON snapshot concisely in Indonesian.".into()),
                tool_calls: None,
                tool_call_id: None,
            },
            ChatMessage {
                role: "user".into(),
                content: Some(snapshot.to_string()),
                tool_calls: None,
                tool_call_id: None,
            },
        ];
        let (ai_cfg, api_key) = {
            let rt = state.runtime_ai.read().await;
            (rt.to_ai_config(&state.config.ai), rt.api_key.clone())
        };
        if let Ok(msg) = llm::chat_completions(
            &state.http,
            &ai_cfg,
            api_key.as_deref(),
            &messages,
            &[],
        )
        .await
        {
            if let Some(text) = msg.content.filter(|s| !s.trim().is_empty()) {
                summary = text;
            }
        }
    }

    let id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();
    sqlx::query(
        "INSERT INTO ai_reports (id, report_type, summary_text, data_json, created_at) VALUES (?, ?, ?, ?, ?)",
    )
    .bind(&id)
    .bind(report_type)
    .bind(&summary)
    .bind(snapshot.to_string())
    .bind(&now)
    .execute(&state.pool)
    .await?;

    if notify {
        let url = format!("http://{}/internal/notify", state.config.services.notify_bind);
        let nreq = NotificationRequest {
            title: format!("EEAAO Report: {report_type}"),
            body: summary.chars().take(350).collect(),
            priority: 3,
            channels: vec![NotificationChannel::Ntfy, NotificationChannel::Ws],
            topic: None,
            data: json!({ "kind": "ai_report", "report_id": id }),
        };
        let _ = state
            .http
            .post(&url)
            .header(HEADER_INTERNAL_TOKEN, &state.internal_token)
            .json(&nreq)
            .send()
            .await;
    }

    Ok(json!({
        "id": id,
        "report_type": report_type,
        "summary": summary,
        "data": snapshot,
        "created_at": now,
    }))
}

async fn list_reports(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("ai:read")?;
    Ok(Json(fetch_reports(&state).await?))
}

async fn fetch_reports(state: &AppState) -> AppResult<Vec<Value>> {
    let rows = sqlx::query(
        "SELECT id, report_type, summary_text, data_json, created_at FROM ai_reports ORDER BY created_at DESC LIMIT 30",
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(rows
        .into_iter()
        .map(|r| {
            let raw: String = r.get("data_json");
            json!({
                "id": r.get::<String, _>("id"),
                "report_type": r.get::<String, _>("report_type"),
                "summary": r.get::<String, _>("summary_text"),
                "data": serde_json::from_str::<Value>(&raw).unwrap_or(Value::Null),
                "created_at": r.get::<String, _>("created_at"),
            })
        })
        .collect())
}

// --- Built-in MCP Server (JSON-RPC 2.0 Streamable HTTP) ---

async fn mcp_handler(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(rpc): Json<Value>,
) -> AppResult<Json<Value>> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("mcp:access")?;

    let id = rpc.get("id").cloned().unwrap_or(Value::Null);
    let method = rpc.get("method").and_then(|v| v.as_str()).unwrap_or("");
    let resp = handle_mcp_rpc(&state, &auth, id, method, rpc.get("params")).await;
    Ok(Json(resp))
}

async fn handle_mcp_rpc(
    state: &AppState,
    auth: &eeaao_common::auth::AuthContext,
    id: Value,
    method: &str,
    params: Option<&Value>,
) -> Value {
    match method {
        "initialize" => json!({
            "jsonrpc": "2.0",
            "id": id,
            "result": {
                "protocolVersion": "2024-11-05",
                "capabilities": { "tools": {} },
                "serverInfo": { "name": "eeaao-mcp", "version": env!("CARGO_PKG_VERSION") }
            }
        }),
        "notifications/initialized" => json!({ "jsonrpc": "2.0", "id": id, "result": {} }),
        "tools/list" => json!({
            "jsonrpc": "2.0",
            "id": id,
            "result": { "tools": build_mcp_tools_list_for_auth(Some(auth)) }
        }),
        "tools/call" => {
            let name = params
                .and_then(|p| p.get("name"))
                .and_then(|v| v.as_str())
                .unwrap_or("");
            let args = params
                .and_then(|p| p.get("arguments"))
                .cloned()
                .unwrap_or_else(|| json!({}));
            match execute_tool_with_guardrails(state, auth, name, args).await {
                Ok((_, body)) => json!({
                    "jsonrpc": "2.0",
                    "id": id,
                    "result": {
                        "content": [{ "type": "text", "text": body.to_string() }]
                    }
                }),
                Err(e) => json!({
                    "jsonrpc": "2.0",
                    "id": id,
                    "error": { "code": -32000, "message": e.to_string() }
                }),
            }
        }
        _ => json!({
            "jsonrpc": "2.0",
            "id": id,
            "error": { "code": -32601, "message": format!("method not found: {method}") }
        }),
    }
}

#[cfg(test)]
pub(crate) fn build_mcp_tools_list() -> Vec<Value> {
    build_mcp_tools_list_for_auth(None)
}

pub(crate) fn build_mcp_tools_list_for_auth(
    auth: Option<&eeaao_common::auth::AuthContext>,
) -> Vec<Value> {
    tools::tool_catalog()
        .into_iter()
        .filter(|t| auth.is_none_or(|a| a.has_scope(&t.required_scope)))
        .map(|t| {
            json!({
                "name": t.name,
                "description": format!("[risk:{:?}] {}", t.risk_tier, t.description),
                "inputSchema": t.input_schema,
            })
        })
        .collect()
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
    tracing::info!("shutdown signal received");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mcp_tools_list_exposes_schema_and_risk_labels() {
        let list = build_mcp_tools_list();
        assert!(!list.is_empty());
        assert!(list.iter().any(|t| t["name"] == "planner.search_notes"));
        let revoke = list.iter().find(|t| t["name"] == "accounts.revoke_device").unwrap();
        assert!(revoke["description"].as_str().unwrap().contains("HighRisk"));
    }

    #[test]
    fn approval_expiry_check_works() {
        let now = Utc::now();
        let past = (now - chrono::Duration::seconds(1)).to_rfc3339();
        let future = (now + chrono::Duration::seconds(60)).to_rfc3339();
        assert!(is_expired(&past, now));
        assert!(!is_expired(&future, now));
    }

    #[tokio::test]
    async fn audit_log_persists_redacted_arguments() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();
        let safe = redact_secrets(&json!({ "api_key": "top-secret", "q": "halo" }));
        log_ai_action(
            &pool,
            "mcp:test",
            "planner.search_notes",
            "read",
            &safe,
            "executed",
            &json!({ "ok": true }),
            5,
        )
        .await;
        let stored: String = sqlx::query_scalar("SELECT args_redacted FROM ai_action_logs LIMIT 1")
            .fetch_one(&pool)
            .await
            .unwrap();
        assert!(!stored.contains("top-secret"));
        assert!(stored.contains("[REDACTED]"));
    }

    #[test]
    fn sanitize_history_drops_system_and_caps_count() {
        let mut raw = vec![HistoryItem {
            role: "system".into(),
            content: "inject".into(),
        }];
        for i in 0..75 {
            raw.push(HistoryItem {
                role: if i % 2 == 0 { "user".into() } else { "assistant".into() },
                content: format!("msg {i}"),
            });
        }
        let clean = sanitize_history(&raw);
        assert_eq!(clean.len(), 60);
        assert!(clean.iter().all(|m| m.role == "user" || m.role == "assistant"));
        assert_eq!(clean[0].content.as_deref(), Some("msg 15"));
    }

    #[test]
    fn runtime_ai_public_json_never_exposes_api_key() {
        let rt = RuntimeAiConfig {
            base_url: "https://openrouter.ai/api/v1".into(),
            model: "demo/model".into(),
            api_key: Some("sk-secret-key-xyz".into()),
        };
        let pub_json = rt.public_json(AiMode::ConfirmHighRisk);
        let serialized = pub_json.to_string();
        assert!(!serialized.contains("sk-secret-key-xyz"));
        assert_eq!(pub_json["has_api_key"], true);
        assert_eq!(pub_json["configured"], true);
    }

    #[tokio::test]
    async fn non_admin_blocked_from_admin_tools_and_list() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();
        let state = AppState {
            config: EeaaoConfig::default(),
            pool,
            http: reqwest::Client::new(),
            internal_token: "tok".into(),
            vault: SecretVault::from_master_key("unit-test-key").unwrap(),
            runtime_mode: Arc::new(RwLock::new(AiMode::ConfirmHighRisk)),
            runtime_ai: Arc::new(RwLock::new(RuntimeAiConfig {
                base_url: "http://127.0.0.1:1/v1".into(),
                model: "test".into(),
                api_key: None,
            })),
        };
        let user_auth = eeaao_common::auth::AuthContext {
            subject: "pcuser".into(),
            scopes: vec!["planner:*".into(), "ai:*".into(), "mcp:access".into()],
            session_id: None,
        };
        let list = build_mcp_tools_list_for_auth(Some(&user_auth));
        assert!(!list.iter().any(|t| t["name"] == "system.list_connections"));
        assert!(!list.iter().any(|t| t["name"] == "system.revoke_session"));
        assert!(list.iter().any(|t| t["name"] == "planner.list_tasks"));

        assert!(execute_tool_with_guardrails(
            &state,
            &user_auth,
            "system.list_connections",
            json!({})
        )
        .await
        .is_err());
        assert!(execute_tool_with_guardrails(
            &state,
            &user_auth,
            "system.revoke_session",
            json!({ "session_id": "s1" })
        )
        .await
        .is_err());
    }

    #[tokio::test]
    async fn self_tool_get_config_never_leaks_api_key() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();
        let state = AppState {
            config: EeaaoConfig::default(),
            pool,
            http: reqwest::Client::new(),
            internal_token: "tok".into(),
            vault: SecretVault::from_master_key("unit-test-key").unwrap(),
            runtime_mode: Arc::new(RwLock::new(AiMode::ConfirmHighRisk)),
            runtime_ai: Arc::new(RwLock::new(RuntimeAiConfig {
                base_url: "https://example.org/v1".into(),
                model: "m1".into(),
                api_key: Some("sk-never-leak-this".into()),
            })),
        };
        let admin_auth = eeaao_common::auth::AuthContext {
            subject: "admin".into(),
            scopes: vec!["admin".into(), "ai:*".into()],
            session_id: None,
        };
        let (_, body) = execute_tool_with_guardrails(&state, &admin_auth, "ai.get_config", json!({}))
            .await
            .unwrap();
        assert!(!body.to_string().contains("sk-never-leak-this"));
        assert_eq!(body["result"]["has_api_key"], true);
    }
}
