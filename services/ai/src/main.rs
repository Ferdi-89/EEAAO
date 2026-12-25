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
    config::EeaaoConfig,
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

#[derive(Clone)]
struct AppState {
    config: EeaaoConfig,
    pool: SqlitePool,
    http: reqwest::Client,
    internal_token: String,
    ai_api_key: Option<String>,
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

    let saved_mode: Option<String> =
        sqlx::query_scalar("SELECT value FROM ai_runtime_settings WHERE key = 'ai_mode'")
            .fetch_optional(&pool)
            .await?;
    let initial_mode = saved_mode
        .as_deref()
        .map(AiMode::parse)
        .unwrap_or_else(|| AiMode::parse(&config.ai.mode));

    let ai_api_key = std::env::var("EEAAO_AI_API_KEY").ok().filter(|s| !s.is_empty());
    let http = reqwest::Client::builder()
        .timeout(Duration::from_secs(30))
        .build()?;
    let internal_token = load_internal_token();
    let bind_addr: SocketAddr = config.services.ai_bind.parse()?;

    let state = AppState {
        config,
        pool,
        http,
        internal_token,
        ai_api_key,
        runtime_mode: Arc::new(RwLock::new(initial_mode)),
    };

    let app = Router::new()
        .route("/healthz", get(healthz))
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

async fn list_tools(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Value>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("ai:read")?;
    let mode = *state.runtime_mode.read().await;
    Ok(Json(json!({
        "ai_mode": mode.as_str(),
        "tools": tools::tool_catalog(),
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
    let (code, body) = execute_tool_with_guardrails(&state, &auth.subject, &name, req.arguments).await?;
    Ok((code, Json(body)))
}

async fn execute_tool_with_guardrails(
    state: &AppState,
    actor: &str,
    tool_name: &str,
    args: Value,
) -> AppResult<(StatusCode, Value)> {
    let started = std::time::Instant::now();
    let desc = tools::find_tool(tool_name)
        .ok_or_else(|| AppError::NotFound(format!("unknown AI tool: {tool_name}")))?;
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
            let outcome = run_tool_now(state, actor, &desc, &args).await;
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
    actor: &str,
    desc: &eeaao_common::events::AiToolDescriptor,
    args: &Value,
) -> AppResult<Value> {
    if desc.name == "config.update_ai_mode" {
        let mode_raw = args["mode"].as_str().unwrap_or("confirm_high_risk");
        if mode_raw == "full" {
            return Err(AppError::Forbidden(
                "ai.mode='full' may only be set manually in local server config".into(),
            ));
        }
        let next = AiMode::parse(mode_raw);
        *state.runtime_mode.write().await = next;
        sqlx::query(
            "INSERT INTO ai_runtime_settings (key, value, updated_at) VALUES ('ai_mode', ?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at",
        )
        .bind(next.as_str())
        .bind(Utc::now().to_rfc3339())
        .execute(&state.pool)
        .await?;
        return Ok(json!({ "ai_mode": next.as_str() }));
    }

    tools::dispatch_http_tool(
        &state.http,
        &state.config,
        &state.internal_token,
        actor,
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
    verify_internal_request(&headers, &state.internal_token)?.require_scope("ai:read")?;
    let rows = sqlx::query(
        "SELECT id, actor, tool_name, risk_tier, args_json, status, decided_by, expires_at, created_at, decided_at FROM ai_pending_approvals ORDER BY created_at DESC LIMIT 50",
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(
        rows.into_iter()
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
            .collect(),
    ))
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
    auth.require_scope("ai:write")?;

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
    let result = run_tool_now(&state, &actor, &desc, &args).await?;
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
    verify_internal_request(&headers, &state.internal_token)?.require_scope("ai:read")?;
    let limit = q.limit.unwrap_or(50).clamp(1, 200);
    let rows = sqlx::query(
        "SELECT id, actor, tool_name, risk_tier, args_redacted, status, result_redacted, latency_ms, created_at FROM ai_action_logs ORDER BY created_at DESC LIMIT ?",
    )
    .bind(limit)
    .fetch_all(&state.pool)
    .await?;

    Ok(Json(
        rows.into_iter()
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
            .collect(),
    ))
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

// --- Custom OpenAI-compatible Chat Endpoint (with bounded tool-calling loop) ---

#[derive(Debug, Deserialize)]
struct ChatRequest {
    message: String,
    #[serde(default)]
    system_prompt: Option<String>,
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

    let system = req.system_prompt.unwrap_or_else(|| {
        "You are EEAAO, a lightweight personal assistant controlling a microservice server. Use registered tools safely, never ask for or reveal raw secrets, and clearly report pending approvals.".into()
    });
    let mut messages = vec![
        ChatMessage {
            role: "system".into(),
            content: Some(system),
            tool_calls: None,
            tool_call_id: None,
        },
        ChatMessage {
            role: "user".into(),
            content: Some(req.message),
            tool_calls: None,
            tool_call_id: None,
        },
    ];

    let catalog = tools::tool_catalog();
    let mut executed_tools = Vec::new();
    let mut pending_approvals = Vec::new();

    for _ in 0..4 {
        let reply = llm::chat_completions(
            &state.http,
            &state.config.ai,
            state.ai_api_key.as_deref(),
            &messages,
            &catalog,
        )
        .await?;

        let Some(calls) = reply.tool_calls.clone().filter(|c| !c.is_empty()) else {
            return Ok(Json(json!({
                "reply": reply.content.unwrap_or_default(),
                "ai_mode": mode.as_str(),
                "executed_tools": executed_tools,
                "pending_approvals": pending_approvals,
            })));
        };

        messages.push(reply);
        for call in calls {
            let args: Value = serde_json::from_str(&call.function.arguments).unwrap_or_else(|_| json!({}));
            let tool_out = match execute_tool_with_guardrails(
                &state,
                &auth.subject,
                &call.function.name,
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
                    executed_tools.push(call.function.name.clone());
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
    }

    Ok(Json(json!({
        "reply": "Reached tool-calling step limit (4).",
        "executed_tools": executed_tools,
        "pending_approvals": pending_approvals,
    })))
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

    let mut sections = serde_json::Map::new();
    let targets: &[(&str, &str)] = match req.report_type.as_str() {
        "security_audit" => &[("accounts_health", "accounts.get_health"), ("alerts", "accounts.list_alerts")],
        "system_health" => &[("gateway", "system.services_status"), ("notify_logs", "notify.list_logs")],
        _ => &[
            ("tasks", "planner.list_tasks"),
            ("todos", "planner.list_todos"),
            ("goals", "planner.list_goals"),
            ("telemetry", "telemetry.get_summary"),
            ("accounts_health", "accounts.get_health"),
        ],
    };

    for (key, tool_name) in targets {
        if let Some(desc) = tools::find_tool(tool_name) {
            let val = run_tool_now(&state, &auth.subject, &desc, &json!({}))
                .await
                .unwrap_or_else(|e| json!({ "unavailable": e.to_string() }));
            sections.insert((*key).to_string(), redact_secrets(&val));
        }
    }

    let snapshot = Value::Object(sections);
    let mut summary = format!(
        "EEAAO {} generated at {}",
        req.report_type,
        Utc::now().to_rfc3339()
    );

    if req.use_ai_summary {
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
        if let Ok(msg) = llm::chat_completions(
            &state.http,
            &state.config.ai,
            state.ai_api_key.as_deref(),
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
    .bind(&req.report_type)
    .bind(&summary)
    .bind(snapshot.to_string())
    .bind(&now)
    .execute(&state.pool)
    .await?;

    if req.notify {
        let url = format!("http://{}/internal/notify", state.config.services.notify_bind);
        let nreq = NotificationRequest {
            title: format!("EEAAO Report: {}", req.report_type),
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

    Ok((
        StatusCode::CREATED,
        Json(json!({
            "id": id,
            "report_type": req.report_type,
            "summary": summary,
            "data": snapshot,
            "created_at": now,
        })),
    ))
}

async fn list_reports(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> AppResult<Json<Vec<Value>>> {
    verify_internal_request(&headers, &state.internal_token)?.require_scope("ai:read")?;
    let rows = sqlx::query(
        "SELECT id, report_type, summary_text, data_json, created_at FROM ai_reports ORDER BY created_at DESC LIMIT 30",
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(
        rows.into_iter()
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
            .collect(),
    ))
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
    let resp = handle_mcp_rpc(&state, &auth.subject, id, method, rpc.get("params")).await;
    Ok(Json(resp))
}

async fn handle_mcp_rpc(
    state: &AppState,
    actor: &str,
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
            "result": { "tools": build_mcp_tools_list() }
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
            match execute_tool_with_guardrails(state, actor, name, args).await {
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

pub(crate) fn build_mcp_tools_list() -> Vec<Value> {
    tools::tool_catalog()
        .into_iter()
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
}
