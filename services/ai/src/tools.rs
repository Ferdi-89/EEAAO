use eeaao_common::{
    auth::{HEADER_AUTH_SCOPES, HEADER_AUTH_SUBJECT, HEADER_INTERNAL_TOKEN},
    config::EeaaoConfig,
    error::{AppError, AppResult},
    events::{AiRiskTier, AiToolDescriptor},
};
use reqwest::Method;
use serde_json::{json, Value};

pub fn tool_catalog() -> Vec<AiToolDescriptor> {
    vec![
        // --- Read & Monitor ---
        tool(
            "system.services_status",
            "gateway",
            "Inspect health status of all EEAAO microservices.",
            AiRiskTier::Read,
            "admin",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "system.list_connections",
            "gateway",
            "List devices and sessions currently logged in or connected to the EEAAO server (live WebSocket clients, JWT sessions, device token activity).",
            AiRiskTier::Read,
            "accounts:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "planner.list_alarms",
            "planner",
            "List configured alarms.",
            AiRiskTier::Read,
            "planner:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "planner.list_schedules",
            "planner",
            "List schedules and calendar events.",
            AiRiskTier::Read,
            "planner:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "planner.list_tasks",
            "planner",
            "List all tasks.",
            AiRiskTier::Read,
            "planner:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "planner.list_todos",
            "planner",
            "List quick todos.",
            AiRiskTier::Read,
            "planner:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "planner.list_goals",
            "planner",
            "List goals and progress percentages.",
            AiRiskTier::Read,
            "planner:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "planner.search_notes",
            "planner",
            "Search notes using SQLite FTS5 full-text search.",
            AiRiskTier::Read,
            "planner:read",
            json!({
                "type": "object",
                "properties": { "q": { "type": "string", "description": "Search query" } },
                "required": ["q"]
            }),
        ),
        tool(
            "planner.list_holidays",
            "planner",
            "List national holidays.",
            AiRiskTier::Read,
            "planner:read",
            json!({
                "type": "object",
                "properties": {
                    "year": { "type": "integer" },
                    "country": { "type": "string" }
                }
            }),
        ),
        tool(
            "telemetry.get_summary",
            "telemetry",
            "Get aggregated device usage summary.",
            AiRiskTier::Read,
            "telemetry:read",
            json!({
                "type": "object",
                "properties": {
                    "device_id": { "type": "string" },
                    "range": { "type": "string", "description": "e.g. 7d or 30d" }
                }
            }),
        ),
        tool(
            "fmp.get_latest_location",
            "telemetry",
            "Get the latest recorded location of a device.",
            AiRiskTier::Read,
            "fmp:read",
            json!({
                "type": "object",
                "properties": { "device_id": { "type": "string" } },
                "required": ["device_id"]
            }),
        ),
        tool(
            "accounts.get_health",
            "accounts",
            "Get health overview of connected accounts, devices, sessions, and security alerts.",
            AiRiskTier::Read,
            "accounts:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "accounts.list_oauth",
            "accounts",
            "List connected OAuth account metadata (never exposes secrets).",
            AiRiskTier::Read,
            "accounts:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "accounts.list_alerts",
            "accounts",
            "List third-party login security alerts.",
            AiRiskTier::Read,
            "accounts:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "notify.list_logs",
            "notify",
            "List recent notification delivery logs.",
            AiRiskTier::Read,
            "notify:read",
            json!({ "type": "object", "properties": { "limit": { "type": "integer" } } }),
        ),
        tool(
            "health.get_summary",
            "health",
            "Get health and workout summary (available once Fase 4 is active).",
            AiRiskTier::Read,
            "health:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "spotify.get_now_playing",
            "spotify",
            "Get current Spotify playback state (Fase 4).",
            AiRiskTier::Read,
            "spotify:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "iot.list_devices",
            "iot",
            "List registered IoT devices (Fase 5).",
            AiRiskTier::Read,
            "iot:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "social.get_reports",
            "social",
            "Get social media views/trends report (Fase 6).",
            AiRiskTier::Read,
            "social:read",
            json!({ "type": "object", "properties": {} }),
        ),
        // --- Execute & Light Control (low_write) ---
        tool(
            "planner.create_alarm",
            "planner",
            "Create a new alarm.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "trigger_at": { "type": "string", "description": "RFC3339 timestamp" },
                    "rrule": { "type": "string" }
                },
                "required": ["title", "trigger_at"]
            }),
        ),
        tool(
            "planner.create_task",
            "planner",
            "Create a new task.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "description": { "type": "string" },
                    "priority": { "type": "string" },
                    "due_at": { "type": "string" }
                },
                "required": ["title"]
            }),
        ),
        tool(
            "planner.create_todo",
            "planner",
            "Create a quick todo item.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": { "title": { "type": "string" } },
                "required": ["title"]
            }),
        ),
        tool(
            "planner.create_note",
            "planner",
            "Save a new searchable note.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "body": { "type": "string" },
                    "tags": { "type": "string" }
                },
                "required": ["title"]
            }),
        ),
        tool(
            "planner.sync_holidays",
            "planner",
            "Trigger national holiday feed sync.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "year": { "type": "integer" },
                    "country": { "type": "string" }
                }
            }),
        ),
        tool(
            "notify.send",
            "notify",
            "Send an immediate notification via ntfy/WS.",
            AiRiskTier::LowWrite,
            "notify:write",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "body": { "type": "string" },
                    "priority": { "type": "integer" }
                },
                "required": ["title", "body"]
            }),
        ),
        tool(
            "spotify.control",
            "spotify",
            "Control Spotify playback (play, pause, next, previous).",
            AiRiskTier::LowWrite,
            "spotify:write",
            json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string" }
                },
                "required": ["action"]
            }),
        ),
        tool(
            "iot.send_command",
            "iot",
            "Send a non-critical command to an IoT device.",
            AiRiskTier::LowWrite,
            "iot:write",
            json!({
                "type": "object",
                "properties": {
                    "device_id": { "type": "string" },
                    "command": { "type": "string" },
                    "payload": { "type": "object" }
                },
                "required": ["device_id", "command"]
            }),
        ),
        // --- Connect Integrations (confirm) ---
        tool(
            "planner.sync_google_calendar",
            "planner",
            "Synchronize Google Calendar events into planner.",
            AiRiskTier::Confirm,
            "planner:write",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "planner.sync_notion",
            "planner",
            "Synchronize Notion database items into planner.",
            AiRiskTier::Confirm,
            "planner:write",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "accounts.register_device",
            "accounts",
            "Register a new client/IoT device entry.",
            AiRiskTier::Confirm,
            "accounts:write",
            json!({
                "type": "object",
                "properties": {
                    "name": { "type": "string" },
                    "platform": { "type": "string" },
                    "device_type": { "type": "string" },
                    "scopes": { "type": "array", "items": { "type": "string" } }
                },
                "required": ["name", "platform"]
            }),
        ),
        // --- Configure & High-Risk Control (high_risk -> ALWAYS needs approval) ---
        tool(
            "accounts.revoke_device",
            "accounts",
            "Revoke an EEAAO device and terminate all its active sessions.",
            AiRiskTier::HighRisk,
            "accounts:write",
            json!({
                "type": "object",
                "properties": { "device_id": { "type": "string" } },
                "required": ["device_id"]
            }),
        ),
        tool(
            "system.revoke_session",
            "gateway",
            "Force-disconnect and revoke an active login session or device token by ID.",
            AiRiskTier::HighRisk,
            "admin",
            json!({
                "type": "object",
                "properties": { "session_id": { "type": "string" } },
                "required": ["session_id"]
            }),
        ),
        tool(
            "fmp.send_command",
            "telemetry",
            "Send remote Find My Phone command (locate, ring, lost_mode, clear_lost_mode).",
            AiRiskTier::HighRisk,
            "fmp:write",
            json!({
                "type": "object",
                "properties": {
                    "device_id": { "type": "string" },
                    "command": { "type": "string" },
                    "payload": { "type": "object" }
                },
                "required": ["device_id", "command"]
            }),
        ),
        tool(
            "config.update_ai_mode",
            "ai",
            "Change runtime AI mode (off, read_only, confirm_high_risk). Requires approval.",
            AiRiskTier::HighRisk,
            "ai:write",
            json!({
                "type": "object",
                "properties": {
                    "mode": { "type": "string", "enum": ["off", "read_only", "confirm_high_risk"] }
                },
                "required": ["mode"]
            }),
        ),
    ]
}

fn tool(
    name: &str,
    service: &str,
    description: &str,
    risk_tier: AiRiskTier,
    required_scope: &str,
    input_schema: Value,
) -> AiToolDescriptor {
    AiToolDescriptor {
        name: name.to_string(),
        service: service.to_string(),
        description: description.to_string(),
        risk_tier,
        required_scope: required_scope.to_string(),
        input_schema,
    }
}

pub fn find_tool(name: &str) -> Option<AiToolDescriptor> {
    tool_catalog().into_iter().find(|t| t.name == name)
}

/// Validates required properties declared in `input_schema`.
pub fn validate_required_args(desc: &AiToolDescriptor, args: &Value) -> AppResult<()> {
    let obj = args
        .as_object()
        .ok_or_else(|| AppError::BadRequest("tool arguments must be a JSON object".into()))?;
    if let Some(reqs) = desc.input_schema.get("required").and_then(|v| v.as_array()) {
        for r in reqs {
            if let Some(key) = r.as_str() {
                if !obj.contains_key(key) {
                    return Err(AppError::BadRequest(format!(
                        "missing required argument '{key}' for tool '{}'",
                        desc.name
                    )));
                }
            }
        }
    }
    Ok(())
}

/// Executes an HTTP call to the target internal microservice for a given tool.
pub async fn dispatch_http_tool(
    http: &reqwest::Client,
    config: &EeaaoConfig,
    internal_token: &str,
    actor: &str,
    desc: &AiToolDescriptor,
    args: &Value,
) -> AppResult<Value> {
    let s = &config.services;
    let (method, url, body) = match desc.name.as_str() {
        "system.services_status" => (
            Method::GET,
            format!("http://{}/healthz", s.gateway_bind),
            None,
        ),
        "system.list_connections" => (
            Method::GET,
            format!("http://{}/internal/connections", s.gateway_bind),
            None,
        ),
        "system.revoke_session" => {
            let sid = args["session_id"].as_str().unwrap_or("");
            (
                Method::POST,
                format!("http://{}/internal/connections/{}/revoke", s.gateway_bind, urlencoding_minimal(sid)),
                Some(json!({})),
            )
        }
        "planner.list_alarms" => (Method::GET, format!("http://{}/alarms", s.planner_bind), None),
        "planner.list_schedules" => (Method::GET, format!("http://{}/schedules", s.planner_bind), None),
        "planner.list_tasks" => (Method::GET, format!("http://{}/tasks", s.planner_bind), None),
        "planner.list_todos" => (Method::GET, format!("http://{}/todos", s.planner_bind), None),
        "planner.list_goals" => (Method::GET, format!("http://{}/goals", s.planner_bind), None),
        "planner.search_notes" => {
            let q = args["q"].as_str().unwrap_or("");
            (
                Method::GET,
                format!("http://{}/notes/search?q={}", s.planner_bind, urlencoding_minimal(q)),
                None,
            )
        }
        "planner.list_holidays" => {
            let mut qs = Vec::new();
            if let Some(y) = args.get("year").and_then(|v| v.as_i64()) {
                qs.push(format!("year={y}"));
            }
            if let Some(c) = args.get("country").and_then(|v| v.as_str()) {
                qs.push(format!("country={}", urlencoding_minimal(c)));
            }
            let suffix = if qs.is_empty() { String::new() } else { format!("?{}", qs.join("&")) };
            (Method::GET, format!("http://{}/holidays{suffix}", s.planner_bind), None)
        }
        "telemetry.get_summary" => {
            let mut qs = Vec::new();
            if let Some(d) = args.get("device_id").and_then(|v| v.as_str()) {
                qs.push(format!("device_id={}", urlencoding_minimal(d)));
            }
            if let Some(r) = args.get("range").and_then(|v| v.as_str()) {
                qs.push(format!("range={}", urlencoding_minimal(r)));
            }
            let suffix = if qs.is_empty() { String::new() } else { format!("?{}", qs.join("&")) };
            (Method::GET, format!("http://{}/summary{suffix}", s.telemetry_bind), None)
        }
        "fmp.get_latest_location" => {
            let dev = args["device_id"].as_str().unwrap_or("");
            (
                Method::GET,
                format!("http://{}/fmp/{dev}/latest", s.telemetry_bind),
                None,
            )
        }
        "accounts.get_health" => (Method::GET, format!("http://{}/health", s.accounts_bind), None),
        "accounts.list_oauth" => (Method::GET, format!("http://{}/oauth", s.accounts_bind), None),
        "accounts.list_alerts" => (Method::GET, format!("http://{}/alerts", s.accounts_bind), None),
        "notify.list_logs" => {
            let limit = args.get("limit").and_then(|v| v.as_i64()).unwrap_or(20);
            (Method::GET, format!("http://{}/logs?limit={limit}", s.notify_bind), None)
        }
        "health.get_summary" => (Method::GET, format!("http://{}/summary", s.health_bind), None),
        "spotify.get_now_playing" => (Method::GET, format!("http://{}/now-playing", s.spotify_bind), None),
        "iot.list_devices" => (Method::GET, format!("http://{}/devices", s.iot_bind), None),
        "social.get_reports" => (Method::GET, format!("http://{}/reports/views", s.social_bind), None),
        "planner.create_alarm" => (Method::POST, format!("http://{}/alarms", s.planner_bind), Some(args.clone())),
        "planner.create_task" => (Method::POST, format!("http://{}/tasks", s.planner_bind), Some(args.clone())),
        "planner.create_todo" => (Method::POST, format!("http://{}/todos", s.planner_bind), Some(args.clone())),
        "planner.create_note" => (Method::POST, format!("http://{}/notes", s.planner_bind), Some(args.clone())),
        "planner.sync_holidays" => (
            Method::POST,
            format!("http://{}/holidays/sync", s.planner_bind),
            Some(args.clone()),
        ),
        "planner.sync_google_calendar" => (
            Method::POST,
            format!("http://{}/integrations/google-calendar/sync", s.planner_bind),
            Some(json!({})),
        ),
        "planner.sync_notion" => (
            Method::POST,
            format!("http://{}/integrations/notion/sync", s.planner_bind),
            Some(json!({})),
        ),
        "notify.send" => (Method::POST, format!("http://{}/send", s.notify_bind), Some(args.clone())),
        "spotify.control" => (Method::POST, format!("http://{}/control", s.spotify_bind), Some(args.clone())),
        "iot.send_command" => {
            let dev = args["device_id"].as_str().unwrap_or("");
            (
                Method::POST,
                format!("http://{}/devices/{dev}/command", s.iot_bind),
                Some(args.clone()),
            )
        }
        "accounts.register_device" => (
            Method::POST,
            format!("http://{}/devices", s.accounts_bind),
            Some(args.clone()),
        ),
        "accounts.revoke_device" => {
            let dev = args["device_id"].as_str().unwrap_or("");
            (
                Method::DELETE,
                format!("http://{}/devices/{dev}", s.accounts_bind),
                None,
            )
        }
        "fmp.send_command" => {
            let dev = args["device_id"].as_str().unwrap_or("");
            let cmd_body = json!({
                "command": args.get("command").cloned().unwrap_or(Value::Null),
                "payload": args.get("payload").cloned().unwrap_or_else(|| json!({})),
            });
            (
                Method::POST,
                format!("http://{}/fmp/{dev}/command", s.telemetry_bind),
                Some(cmd_body),
            )
        }
        other => {
            return Err(AppError::NotFound(format!(
                "no dispatcher bound for tool '{other}'"
            )))
        }
    };

    let mut req = http
        .request(method, &url)
        .header(HEADER_INTERNAL_TOKEN, internal_token)
        .header(HEADER_AUTH_SUBJECT, format!("ai:{actor}"))
        .header(HEADER_AUTH_SCOPES, &desc.required_scope);
    if let Some(b) = body {
        req = req.json(&b);
    }

    let resp = req
        .send()
        .await
        .map_err(|e| AppError::ServiceUnavailable(format!("tool target unreachable: {e}")))?;
    let status = resp.status();
    let payload: Value = resp
        .json()
        .await
        .unwrap_or_else(|_| json!({ "http_status": status.as_u16() }));

    if !status.is_success() {
        return Err(AppError::BadGateway(format!(
            "tool '{}' failed with HTTP {}: {}",
            desc.name, status, payload
        )));
    }
    Ok(payload)
}

fn urlencoding_minimal(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for b in input.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char);
            }
            b' ' => out.push_str("%20"),
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_required_tool_args() {
        let desc = find_tool("planner.search_notes").unwrap();
        assert!(validate_required_args(&desc, &json!({})).is_err());
        assert!(validate_required_args(&desc, &json!({ "q": "libur" })).is_ok());
    }

    #[test]
    fn catalog_contains_high_risk_guards() {
        assert_eq!(
            find_tool("accounts.revoke_device").unwrap().risk_tier,
            AiRiskTier::HighRisk
        );
        assert_eq!(
            find_tool("fmp.send_command").unwrap().risk_tier,
            AiRiskTier::HighRisk
        );
    }
}
