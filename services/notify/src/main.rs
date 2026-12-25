use std::{net::SocketAddr, time::Duration};

use axum::{
    extract::{Path, Query, State},
    http::{HeaderMap, StatusCode},
    routing::{delete, get, post},
    Json, Router,
};
use chrono::{DateTime, Utc};
use eeaao_common::{
    auth::{load_internal_token, verify_internal_request},
    config::EeaaoConfig,
    db::init_sqlite_pool,
    error::{AppError, AppResult},
    events::{EventEnvelope, HealthResponse, NotificationChannel, NotificationRequest},
    logging::init_logging,
};
use serde::{Deserialize, Serialize};
use sqlx::{Row, SqlitePool};
use uuid::Uuid;

#[derive(Clone)]
struct AppState {
    config: EeaaoConfig,
    pool: SqlitePool,
    http: reqwest::Client,
    internal_token: String,
    ntfy_token: Option<String>,
}

const MAX_ATTEMPTS: i64 = 5;

#[tokio::main(flavor = "multi_thread", worker_threads = 2)]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let config = EeaaoConfig::load()?;
    init_logging("eeaao-notify", &config.log_level);

    let pool = init_sqlite_pool(
        &config.db_path("notify"),
        config.sqlite.cache_size_kb,
        config.sqlite.busy_timeout_ms,
    )
    .await?;
    init_schema(&pool).await?;

    let internal_token = load_internal_token();
    let ntfy_token = std::env::var("EEAAO_NTFY_TOKEN").ok().filter(|s| !s.is_empty());
    let http = reqwest::Client::builder()
        .timeout(Duration::from_secs(10))
        .build()?;

    let bind_addr: SocketAddr = config.services.notify_bind.parse()?;
    let state = AppState {
        config,
        pool,
        http,
        internal_token,
        ntfy_token,
    };

    // Spawn lightweight persistent job scheduler loop
    let worker_state = state.clone();
    tokio::spawn(async move {
        scheduler_loop(worker_state).await;
    });

    let app = Router::new()
        .route("/healthz", get(healthz))
        .route("/jobs", get(list_jobs).post(create_job))
        .route("/jobs/:id", delete(cancel_job))
        .route("/send", post(send_now))
        .route("/logs", get(list_logs))
        .route("/internal/notify", post(internal_notify))
        .with_state(state);

    let listener = tokio::net::TcpListener::bind(bind_addr).await?;
    tracing::info!(%bind_addr, "eeaao-notify listening");
    axum::serve(listener, app)
        .with_graceful_shutdown(shutdown_signal())
        .await?;
    Ok(())
}

async fn init_schema(pool: &SqlitePool) -> AppResult<()> {
    sqlx::raw_sql(
        r#"
        CREATE TABLE IF NOT EXISTS scheduled_jobs (
            id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            body TEXT NOT NULL,
            priority INTEGER NOT NULL DEFAULT 3,
            channels_json TEXT NOT NULL,
            topic TEXT,
            data_json TEXT NOT NULL DEFAULT '{}',
            run_at TEXT NOT NULL,
            status TEXT NOT NULL DEFAULT 'pending',
            attempts INTEGER NOT NULL DEFAULT 0,
            last_error TEXT,
            created_at TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_jobs_due ON scheduled_jobs(status, run_at);

        CREATE TABLE IF NOT EXISTS notifications_log (
            id TEXT PRIMARY KEY,
            channel TEXT NOT NULL,
            title TEXT NOT NULL,
            body TEXT NOT NULL,
            status TEXT NOT NULL,
            error TEXT,
            created_at TEXT NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_logs_created ON notifications_log(created_at DESC);
        "#,
    )
    .execute(pool)
    .await?;
    Ok(())
}

async fn healthz() -> Json<HealthResponse> {
    Json(HealthResponse::ok("eeaao-notify"))
}

#[derive(Debug, Deserialize)]
struct CreateJobRequest {
    title: String,
    body: String,
    #[serde(default = "default_priority")]
    priority: u8,
    #[serde(default = "default_channels")]
    channels: Vec<NotificationChannel>,
    topic: Option<String>,
    #[serde(default)]
    data: serde_json::Value,
    run_at: DateTime<Utc>,
}

fn default_priority() -> u8 {
    3
}

fn default_channels() -> Vec<NotificationChannel> {
    vec![NotificationChannel::Ntfy, NotificationChannel::Ws]
}

#[derive(Debug, Serialize)]
struct JobItem {
    id: String,
    title: String,
    body: String,
    priority: i64,
    channels: Vec<NotificationChannel>,
    topic: Option<String>,
    run_at: String,
    status: String,
    attempts: i64,
    last_error: Option<String>,
    created_at: String,
}

async fn create_job(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<CreateJobRequest>,
) -> AppResult<(StatusCode, Json<JobItem>)> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("notify:write")?;
    let job = insert_job(&state.pool, req).await?;
    Ok((StatusCode::CREATED, Json(job)))
}

async fn insert_job(pool: &SqlitePool, req: CreateJobRequest) -> AppResult<JobItem> {
    if req.title.trim().is_empty() {
        return Err(AppError::BadRequest("title is required".into()));
    }
    let id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();
    let run_at = req.run_at.to_rfc3339();
    let channels_json = serde_json::to_string(&req.channels)
        .map_err(|e| AppError::Internal(format!("channels serialize error: {e}")))?;
    let data_json = serde_json::to_string(&req.data)
        .map_err(|e| AppError::Internal(format!("data serialize error: {e}")))?;

    sqlx::query(
        r#"
        INSERT INTO scheduled_jobs
        (id, title, body, priority, channels_json, topic, data_json, run_at, status, attempts, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'pending', 0, ?, ?)
        "#,
    )
    .bind(&id)
    .bind(req.title.trim())
    .bind(&req.body)
    .bind(req.priority.clamp(1, 5) as i64)
    .bind(&channels_json)
    .bind(&req.topic)
    .bind(&data_json)
    .bind(&run_at)
    .bind(&now)
    .bind(&now)
    .execute(pool)
    .await?;

    Ok(JobItem {
        id,
        title: req.title.trim().to_string(),
        body: req.body,
        priority: req.priority.clamp(1, 5) as i64,
        channels: req.channels,
        topic: req.topic,
        run_at,
        status: "pending".into(),
        attempts: 0,
        last_error: None,
        created_at: now,
    })
}

#[derive(Debug, Deserialize)]
struct ListQuery {
    status: Option<String>,
    limit: Option<i64>,
}

async fn list_jobs(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<ListQuery>,
) -> AppResult<Json<Vec<JobItem>>> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("notify:read")?;

    let limit = q.limit.unwrap_or(50).clamp(1, 200);
    let rows = match q.status {
        Some(status) => {
            sqlx::query(
                "SELECT id, title, body, priority, channels_json, topic, run_at, status, attempts, last_error, created_at FROM scheduled_jobs WHERE status = ? ORDER BY run_at ASC LIMIT ?",
            )
            .bind(status)
            .bind(limit)
            .fetch_all(&state.pool)
            .await?
        }
        None => {
            sqlx::query(
                "SELECT id, title, body, priority, channels_json, topic, run_at, status, attempts, last_error, created_at FROM scheduled_jobs ORDER BY run_at ASC LIMIT ?",
            )
            .bind(limit)
            .fetch_all(&state.pool)
            .await?
        }
    };

    let items = rows
        .into_iter()
        .map(|r| {
            let channels_raw: String = r.get("channels_json");
            JobItem {
                id: r.get("id"),
                title: r.get("title"),
                body: r.get("body"),
                priority: r.get("priority"),
                channels: serde_json::from_str(&channels_raw).unwrap_or_default(),
                topic: r.get("topic"),
                run_at: r.get("run_at"),
                status: r.get("status"),
                attempts: r.get("attempts"),
                last_error: r.get("last_error"),
                created_at: r.get("created_at"),
            }
        })
        .collect();
    Ok(Json(items))
}

async fn cancel_job(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> AppResult<Json<serde_json::Value>> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("notify:write")?;

    let now = Utc::now().to_rfc3339();
    let res = sqlx::query(
        "UPDATE scheduled_jobs SET status = 'cancelled', updated_at = ? WHERE id = ? AND status = 'pending'",
    )
    .bind(&now)
    .bind(&id)
    .execute(&state.pool)
    .await?;

    if res.rows_affected() == 0 {
        return Err(AppError::NotFound("pending job not found".into()));
    }
    Ok(Json(serde_json::json!({ "id": id, "status": "cancelled" })))
}

async fn send_now(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<NotificationRequest>,
) -> AppResult<Json<serde_json::Value>> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("notify:write")?;
    let report = dispatch_notification(&state, &req).await;
    Ok(Json(report))
}

async fn internal_notify(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<NotificationRequest>,
) -> AppResult<Json<serde_json::Value>> {
    let _auth = verify_internal_request(&headers, &state.internal_token)?;
    let report = dispatch_notification(&state, &req).await;
    Ok(Json(report))
}

async fn list_logs(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<ListQuery>,
) -> AppResult<Json<Vec<serde_json::Value>>> {
    let auth = verify_internal_request(&headers, &state.internal_token)?;
    auth.require_scope("notify:read")?;

    let limit = q.limit.unwrap_or(50).clamp(1, 200);
    let rows = sqlx::query(
        "SELECT id, channel, title, body, status, error, created_at FROM notifications_log ORDER BY created_at DESC LIMIT ?",
    )
    .bind(limit)
    .fetch_all(&state.pool)
    .await?;

    let items = rows
        .into_iter()
        .map(|r| {
            serde_json::json!({
                "id": r.get::<String, _>("id"),
                "channel": r.get::<String, _>("channel"),
                "title": r.get::<String, _>("title"),
                "body": r.get::<String, _>("body"),
                "status": r.get::<String, _>("status"),
                "error": r.get::<Option<String>, _>("error"),
                "created_at": r.get::<String, _>("created_at"),
            })
        })
        .collect();
    Ok(Json(items))
}

async fn scheduler_loop(state: AppState) {
    let interval_ms = state.config.notify.scheduler_poll_ms.max(500);
    let mut ticker = tokio::time::interval(Duration::from_millis(interval_ms));
    ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
    loop {
        ticker.tick().await;
        if let Err(err) = process_due_jobs(&state).await {
            tracing::warn!(error = %err, "scheduler tick failed");
        }
    }
}

async fn process_due_jobs(state: &AppState) -> AppResult<()> {
    let now = Utc::now();
    let now_str = now.to_rfc3339();
    let rows = sqlx::query(
        "SELECT id, title, body, priority, channels_json, topic, data_json, attempts FROM scheduled_jobs WHERE status = 'pending' AND run_at <= ? ORDER BY run_at ASC LIMIT 20",
    )
    .bind(&now_str)
    .fetch_all(&state.pool)
    .await?;

    for row in rows {
        let id: String = row.get("id");
        let title: String = row.get("title");
        let body: String = row.get("body");
        let priority: i64 = row.get("priority");
        let channels_raw: String = row.get("channels_json");
        let topic: Option<String> = row.get("topic");
        let data_raw: String = row.get("data_json");
        let attempts: i64 = row.get("attempts");

        let channels: Vec<NotificationChannel> = serde_json::from_str(&channels_raw)
            .unwrap_or_else(|_| vec![NotificationChannel::Ntfy, NotificationChannel::Ws]);
        let data: serde_json::Value = serde_json::from_str(&data_raw).unwrap_or(serde_json::Value::Null);

        let req = NotificationRequest {
            title,
            body,
            priority: priority.clamp(1, 5) as u8,
            channels,
            topic,
            data,
        };

        let result = dispatch_notification(state, &req).await;
        let all_ok = result["ok"].as_bool().unwrap_or(false);
        let updated_at = Utc::now().to_rfc3339();

            if all_ok {
                sqlx::query("UPDATE scheduled_jobs SET status = 'sent', attempts = ?, updated_at = ?, last_error = NULL WHERE id = ?")
                    .bind(attempts + 1)
                    .bind(&updated_at)
                    .bind(&id)
                    .execute(&state.pool)
                    .await?;
            } else {
                let next_attempts = attempts + 1;
                let err_msg = result["errors"].to_string();
                let remaining_channels = result["failed_channels"]
                    .as_array()
                    .filter(|arr| !arr.is_empty())
                    .map(|arr| serde_json::to_string(arr).unwrap_or_else(|_| channels_raw.clone()))
                    .unwrap_or_else(|| channels_raw.clone());
                if next_attempts >= MAX_ATTEMPTS {
                    sqlx::query("UPDATE scheduled_jobs SET status = 'failed', attempts = ?, channels_json = ?, last_error = ?, updated_at = ? WHERE id = ?")
                        .bind(next_attempts)
                        .bind(&remaining_channels)
                        .bind(&err_msg)
                        .bind(&updated_at)
                        .bind(&id)
                        .execute(&state.pool)
                        .await?;
                } else {
                    let backoff = compute_backoff_secs(next_attempts);
                    let next_run = (now + chrono::Duration::seconds(backoff)).to_rfc3339();
                    sqlx::query("UPDATE scheduled_jobs SET attempts = ?, channels_json = ?, run_at = ?, last_error = ?, updated_at = ? WHERE id = ?")
                        .bind(next_attempts)
                        .bind(&remaining_channels)
                        .bind(&next_run)
                        .bind(&err_msg)
                        .bind(&updated_at)
                        .bind(&id)
                        .execute(&state.pool)
                        .await?;
                }
            }
    }

    Ok(())
}

fn compute_backoff_secs(attempts: i64) -> i64 {
    let shift = (attempts.saturating_sub(1)).clamp(0, 8) as u32;
    (5_i64 * (1_i64 << shift)).min(900)
}

async fn dispatch_notification(state: &AppState, req: &NotificationRequest) -> serde_json::Value {
    let channels = if req.channels.is_empty() {
        vec![NotificationChannel::Ntfy, NotificationChannel::Ws]
    } else {
        req.channels.clone()
    };

    let mut results = Vec::new();
    let mut errors = Vec::new();
    let mut failed_channels = Vec::new();

    for ch in channels {
        match ch {
            NotificationChannel::Ntfy if !state.config.notify.ntfy_enabled => {
                results.push("ntfy:skipped");
                record_log(&state.pool, "ntfy", &req.title, &req.body, "skipped_disabled", None).await;
            }
            NotificationChannel::Ntfy => match send_ntfy(state, req).await {
                Ok(_) => {
                    record_log(&state.pool, "ntfy", &req.title, &req.body, "sent", None).await;
                    results.push("ntfy:sent");
                }
                Err(e) => {
                    record_log(&state.pool, "ntfy", &req.title, &req.body, "failed", Some(&e)).await;
                    errors.push(format!("ntfy:{e}"));
                    failed_channels.push(NotificationChannel::Ntfy);
                }
            },
            NotificationChannel::Ws => match send_ws_event(state, req).await {
                Ok(_) => {
                    record_log(&state.pool, "ws", &req.title, &req.body, "sent", None).await;
                    results.push("ws:sent");
                }
                Err(e) => {
                    record_log(&state.pool, "ws", &req.title, &req.body, "failed", Some(&e)).await;
                    errors.push(format!("ws:{e}"));
                    failed_channels.push(NotificationChannel::Ws);
                }
            },
            NotificationChannel::Fcm => {
                // Adapter placeholder ready for FCM service account configuration
                let status = if state.config.notify.fcm_enabled {
                    "pending_adapter"
                } else {
                    "skipped_disabled"
                };
                record_log(&state.pool, "fcm", &req.title, &req.body, status, None).await;
                results.push("fcm:skipped");
            }
            NotificationChannel::WebPush => {
                let status = if state.config.notify.web_push_enabled {
                    "pending_adapter"
                } else {
                    "skipped_disabled"
                };
                record_log(&state.pool, "web_push", &req.title, &req.body, status, None).await;
                results.push("web_push:skipped");
            }
        }
    }

    delivery_result_with_failed(results, errors, failed_channels)
}

#[cfg(test)]
fn delivery_result(results: Vec<&str>, errors: Vec<String>) -> serde_json::Value {
    delivery_result_with_failed(results, errors, Vec::new())
}

fn delivery_result_with_failed(
    results: Vec<&str>,
    mut errors: Vec<String>,
    failed_channels: Vec<NotificationChannel>,
) -> serde_json::Value {
    if errors.is_empty() && !results.iter().any(|result| result.ends_with(":sent")) {
        errors.push("no_available_channel".into());
    }
    serde_json::json!({
        "ok": errors.is_empty(),
        "results": results,
        "errors": errors,
        "failed_channels": failed_channels,
    })
}

async fn send_ntfy(state: &AppState, req: &NotificationRequest) -> Result<(), String> {
    let topic = req
        .topic
        .as_deref()
        .unwrap_or(&state.config.notify.ntfy_topic);
    let base = state.config.notify.ntfy_base_url.trim_end_matches('/');
    let url = format!("{base}/{topic}");

    let mut builder = state
        .http
        .post(&url)
        .header("Title", &req.title)
        .header("Priority", req.priority.clamp(1, 5).to_string())
        .body(req.body.clone());

    if let Some(token) = &state.ntfy_token {
        builder = builder.bearer_auth(token);
    }

    let resp = builder.send().await.map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("http {}", resp.status()));
    }
    Ok(())
}

async fn send_ws_event(state: &AppState, req: &NotificationRequest) -> Result<(), String> {
    let url = format!("http://{}/internal/events", state.config.services.gateway_bind);
    let env = EventEnvelope {
        id: Uuid::new_v4().to_string(),
        topic: req.topic.clone().unwrap_or_else(|| "notification".into()),
        source: "eeaao-notify".into(),
        timestamp: Utc::now(),
        payload: serde_json::json!({
            "title": req.title,
            "body": req.body,
            "priority": req.priority,
            "data": req.data,
        }),
    };

    let resp = state
        .http
        .post(&url)
        .header(eeaao_common::auth::HEADER_INTERNAL_TOKEN, &state.internal_token)
        .json(&env)
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("http {}", resp.status()));
    }
    Ok(())
}

async fn record_log(
    pool: &SqlitePool,
    channel: &str,
    title: &str,
    body: &str,
    status: &str,
    error: Option<&str>,
) {
    let _ = sqlx::query(
        "INSERT INTO notifications_log (id, channel, title, body, status, error, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
    )
    .bind(Uuid::new_v4().to_string())
    .bind(channel)
    .bind(title)
    .bind(body)
    .bind(status)
    .bind(error)
    .bind(Utc::now().to_rfc3339())
    .execute(pool)
    .await;
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
    tracing::info!("shutdown signal received");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn backoff_scales_exponentially_and_caps() {
        assert_eq!(compute_backoff_secs(1), 5);
        assert_eq!(compute_backoff_secs(2), 10);
        assert_eq!(compute_backoff_secs(3), 20);
        assert_eq!(compute_backoff_secs(20), 900);
    }

    #[tokio::test]
    async fn skipped_channels_never_mark_jobs_sent() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();
        let state = AppState {
            pool,
            config: EeaaoConfig::default(),
            http: reqwest::Client::new(),
            internal_token: String::new(),
            ntfy_token: None,
        };
        for channel in [NotificationChannel::Fcm, NotificationChannel::WebPush] {
            let job = insert_job(
                &state.pool,
                CreateJobRequest {
                    title: "Test".into(),
                    body: "Test".into(),
                    priority: 3,
                    channels: vec![channel],
                    topic: None,
                    data: serde_json::json!({}),
                    run_at: Utc::now() - chrono::Duration::seconds(1),
                },
            )
            .await
            .unwrap();
            process_due_jobs(&state).await.unwrap();
            let row = sqlx::query("SELECT status, attempts, last_error FROM scheduled_jobs WHERE id = ?")
                .bind(job.id)
                .fetch_one(&state.pool)
                .await
                .unwrap();
            assert_eq!(row.get::<String, _>("status"), "pending");
            assert_eq!(row.get::<i64, _>("attempts"), 1);
            assert!(row.get::<String, _>("last_error").contains("no_available_channel"));
        }
    }

    #[test]
    fn skipped_channels_do_not_retry_successful_sends() {
        let result = delivery_result(vec!["ws:sent", "fcm:skipped"], vec![]);
        assert_eq!(result["ok"], true);
        assert_eq!(delivery_result(vec!["ws:sent"], vec!["ntfy:failed".into()])["ok"], false);
    }

    #[tokio::test]
    async fn partial_failure_retries_only_failed_channels() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let gw_addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            let app = Router::new().route("/internal/events", post(|| async { StatusCode::ACCEPTED }));
            axum::serve(listener, app).await.unwrap();
        });
        let mut cfg = EeaaoConfig::default();
        cfg.services.gateway_bind = gw_addr.to_string();
        cfg.notify.ntfy_enabled = true;
        cfg.notify.ntfy_base_url = "http://127.0.0.1:1".into();
        let state = AppState {
            pool,
            config: cfg,
            http: reqwest::Client::builder().timeout(Duration::from_secs(2)).build().unwrap(),
            internal_token: String::new(),
            ntfy_token: None,
        };
        let job = insert_job(
            &state.pool,
            CreateJobRequest {
                title: "Mixed".into(),
                body: "Body".into(),
                priority: 3,
                channels: vec![NotificationChannel::Ws, NotificationChannel::Ntfy],
                topic: None,
                data: serde_json::json!({}),
                run_at: Utc::now() - chrono::Duration::seconds(1),
            },
        )
        .await
        .unwrap();
        process_due_jobs(&state).await.unwrap();
        let row = sqlx::query("SELECT status, attempts, channels_json FROM scheduled_jobs WHERE id = ?")
            .bind(&job.id)
            .fetch_one(&state.pool)
            .await
            .unwrap();
        assert_eq!(row.get::<String, _>("status"), "pending");
        assert_eq!(row.get::<i64, _>("attempts"), 1);
        let remaining: Vec<NotificationChannel> =
            serde_json::from_str(&row.get::<String, _>("channels_json")).unwrap();
        assert_eq!(remaining, vec![NotificationChannel::Ntfy]);
        server.abort();
    }

    #[tokio::test]
    async fn insert_job_persists_pending_status() {
        let pool = init_sqlite_pool(":memory:", 2000, 5000).await.unwrap();
        init_schema(&pool).await.unwrap();
        let job = insert_job(
            &pool,
            CreateJobRequest {
                title: "Alarm Pagi".into(),
                body: "Bangun!".into(),
                priority: 5,
                channels: vec![NotificationChannel::Ntfy],
                topic: None,
                data: serde_json::json!({}),
                run_at: Utc::now() + chrono::Duration::minutes(5),
            },
        )
        .await
        .unwrap();
        assert_eq!(job.status, "pending");
        assert_eq!(job.priority, 5);
    }
}
