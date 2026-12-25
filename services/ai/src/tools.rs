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
        // =====================================================================
        // SYSTEM & GATEWAY
        // =====================================================================
        tool(
            "system.services_status",
            "gateway",
            "Inspect health status and RAM usage of all EEAAO microservices.",
            AiRiskTier::Read,
            "admin",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "system.list_connections",
            "gateway",
            "List devices and sessions currently logged in or connected to EEAAO (live WebSocket clients, JWT sessions, device token activity).",
            AiRiskTier::Read,
            "admin",
            json!({ "type": "object", "properties": {} }),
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
        // =====================================================================
        // PLANNER — ALARMS (Full CRUD + Snooze + Test Ring)
        // =====================================================================
        tool(
            "planner.list_alarms",
            "planner",
            "List all configured alarms.",
            AiRiskTier::Read,
            "planner:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "planner.create_alarm",
            "planner",
            "Create a new alarm with optional RRULE recurrence and optional goal_id to attach it to a Target/Goal.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "trigger_at": { "type": "string", "description": "RFC3339 timestamp, e.g. 2026-12-26T00:00:00Z" },
                    "rrule": { "type": "string", "description": "Optional RRULE like FREQ=DAILY, FREQ=WEEKLY, FREQ=MONTHLY" },
                    "enabled": { "type": "boolean" },
                    "goal_id": { "type": "string", "description": "Optional Target/Goal ID this alarm belongs to" }
                },
                "required": ["title", "trigger_at"]
            }),
        ),
        tool(
            "planner.update_alarm",
            "planner",
            "Update an existing alarm (title, trigger_at, rrule, enabled, goal_id; pass empty goal_id to unlink).",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "id": { "type": "string" },
                    "title": { "type": "string" },
                    "trigger_at": { "type": "string" },
                    "rrule": { "type": "string" },
                    "enabled": { "type": "boolean" },
                    "goal_id": { "type": "string" }
                },
                "required": ["id"]
            }),
        ),
        tool(
            "planner.delete_alarm",
            "planner",
            "Delete an alarm by ID.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
            }),
        ),
        tool(
            "planner.snooze_alarm",
            "planner",
            "Snooze an alarm forward by N minutes (default 5) and re-enable it.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "id": { "type": "string" },
                    "minutes": { "type": "integer", "description": "Snooze duration in minutes (1..1440)" }
                },
                "required": ["id"]
            }),
        ),
        tool(
            "planner.ring_alarm",
            "planner",
            "Trigger an immediate test notification ring for an alarm via ntfy/WS.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
            }),
        ),
        // =====================================================================
        // PLANNER — SCHEDULES / KALENDER (Full CRUD + RRULE Expand)
        // =====================================================================
        tool(
            "planner.list_schedules",
            "planner",
            "List all calendar schedules and events.",
            AiRiskTier::Read,
            "planner:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "planner.expand_schedules",
            "planner",
            "Expand recurring RRULE calendar schedules between two RFC3339 timestamps.",
            AiRiskTier::Read,
            "planner:read",
            json!({
                "type": "object",
                "properties": {
                    "from": { "type": "string", "description": "RFC3339 start timestamp" },
                    "to": { "type": "string", "description": "RFC3339 end timestamp" }
                },
                "required": ["from", "to"]
            }),
        ),
        tool(
            "planner.create_schedule",
            "planner",
            "Create a new calendar event / schedule with optional end_at, description, timezone, RRULE, and goal_id.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "description": { "type": "string" },
                    "start_at": { "type": "string", "description": "RFC3339 timestamp" },
                    "end_at": { "type": "string", "description": "Optional RFC3339 timestamp >= start_at" },
                    "rrule": { "type": "string", "description": "Optional RRULE like FREQ=DAILY, FREQ=WEEKLY, FREQ=MONTHLY, FREQ=YEARLY" },
                    "timezone": { "type": "string" },
                    "goal_id": { "type": "string" }
                },
                "required": ["title", "start_at"]
            }),
        ),
        tool(
            "planner.update_schedule",
            "planner",
            "Update an existing calendar schedule by ID (supports linking/unlinking goal_id).",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "id": { "type": "string" },
                    "title": { "type": "string" },
                    "description": { "type": "string" },
                    "start_at": { "type": "string" },
                    "end_at": { "type": "string" },
                    "rrule": { "type": "string" },
                    "goal_id": { "type": "string" }
                },
                "required": ["id"]
            }),
        ),
        tool(
            "planner.delete_schedule",
            "planner",
            "Delete a calendar schedule by ID.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
            }),
        ),
        // =====================================================================
        // PLANNER — TASKS (Full CRUD)
        // =====================================================================
        tool(
            "planner.list_tasks",
            "planner",
            "List all tasks.",
            AiRiskTier::Read,
            "planner:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "planner.create_task",
            "planner",
            "Create a new task with optional description, priority, due_at, tags, and goal_id.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "description": { "type": "string" },
                    "priority": { "type": "string", "enum": ["low", "medium", "high"] },
                    "due_at": { "type": "string", "description": "Optional RFC3339 deadline" },
                    "tags": { "type": "string" },
                    "goal_id": { "type": "string" }
                },
                "required": ["title"]
            }),
        ),
        tool(
            "planner.update_task",
            "planner",
            "Update an existing task (title, description, priority, status, due_at, tags, goal_id).",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "id": { "type": "string" },
                    "title": { "type": "string" },
                    "description": { "type": "string" },
                    "priority": { "type": "string", "enum": ["low", "medium", "high"] },
                    "status": { "type": "string", "enum": ["pending", "in_progress", "done"] },
                    "due_at": { "type": "string" },
                    "tags": { "type": "string" },
                    "goal_id": { "type": "string" }
                },
                "required": ["id"]
            }),
        ),
        tool(
            "planner.delete_task",
            "planner",
            "Delete a task by ID.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
            }),
        ),
        // =====================================================================
        // PLANNER — TODOS (Full CRUD)
        // =====================================================================
        tool(
            "planner.list_todos",
            "planner",
            "List all quick checklist todos.",
            AiRiskTier::Read,
            "planner:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "planner.create_todo",
            "planner",
            "Create a quick checklist todo item with optional due_at and goal_id (checked todos auto-drive Target progress).",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "due_at": { "type": "string" },
                    "goal_id": { "type": "string" }
                },
                "required": ["title"]
            }),
        ),
        tool(
            "planner.update_todo",
            "planner",
            "Update a todo item (rename title, toggle done boolean, or change/unlink goal_id).",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "id": { "type": "string" },
                    "title": { "type": "string" },
                    "done": { "type": "boolean" },
                    "goal_id": { "type": "string" }
                },
                "required": ["id"]
            }),
        ),
        tool(
            "planner.delete_todo",
            "planner",
            "Delete a todo item by ID.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
            }),
        ),
        // =====================================================================
        // PLANNER — GOALS / TARGET (Notion-style grouped workspace hubs)
        // =====================================================================
        tool(
            "planner.list_goals",
            "planner",
            "List all Targets/Goals with automatic rollup stats (todos_done/total, tasks_done/total, schedules_count, alarms_count, notes_count, progress_pct, days_remaining, health).",
            AiRiskTier::Read,
            "planner:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "planner.get_goal_detail",
            "planner",
            "Get a complete Notion-style Target/Goal page with properties, rollups, and all grouped todos, tasks, schedules, alarms, and notes.",
            AiRiskTier::Read,
            "planner:read",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
            }),
        ),
        tool(
            "planner.create_goal",
            "planner",
            "Create a new Notion-style Target/Goal container that groups alarms, schedules, tasks, todos, and notes. Defaults to progress_mode='auto' (computed from checked todos & done tasks).",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "description": { "type": "string" },
                    "status": { "type": "string", "enum": ["not_started", "active", "on_track", "at_risk", "completed", "archived"] },
                    "priority": { "type": "string", "enum": ["low", "medium", "high"] },
                    "category": { "type": "string" },
                    "progress_mode": { "type": "string", "enum": ["auto", "manual"] },
                    "target_value": { "type": "number" },
                    "current_value": { "type": "number" },
                    "unit": { "type": "string" },
                    "deadline": { "type": "string", "description": "YYYY-MM-DD" }
                },
                "required": ["title"]
            }),
        ),
        tool(
            "planner.update_goal",
            "planner",
            "Update a Target/Goal's title, description, status, priority, category, progress_mode, deadline, or manual values.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "id": { "type": "string" },
                    "title": { "type": "string" },
                    "description": { "type": "string" },
                    "status": { "type": "string", "enum": ["not_started", "active", "on_track", "at_risk", "completed", "archived"] },
                    "priority": { "type": "string", "enum": ["low", "medium", "high"] },
                    "category": { "type": "string" },
                    "progress_mode": { "type": "string", "enum": ["auto", "manual"] },
                    "current_value": { "type": "number" },
                    "target_value": { "type": "number" },
                    "unit": { "type": "string" },
                    "deadline": { "type": "string" }
                },
                "required": ["id"]
            }),
        ),
        tool(
            "planner.delete_goal",
            "planner",
            "Delete a Target/Goal by ID (set cascade=true to also delete grouped items; default unlinks items cleanly).",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "id": { "type": "string" },
                    "cascade": { "type": "boolean" }
                },
                "required": ["id"]
            }),
        ),
        // =====================================================================
        // PLANNER — NOTES / CATATAN (Full CRUD + FTS5)
        // =====================================================================
        tool(
            "planner.list_notes",
            "planner",
            "List all notes (pinned first, newest updated).",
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
            "planner.create_note",
            "planner",
            "Create a new searchable note with optional body, comma-separated tags, pinned flag, and goal_id.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "body": { "type": "string" },
                    "tags": { "type": "string" },
                    "pinned": { "type": "boolean" },
                    "goal_id": { "type": "string" }
                },
                "required": ["title"]
            }),
        ),
        tool(
            "planner.update_note",
            "planner",
            "Update an existing note (title, body, tags, pinned, goal_id).",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "id": { "type": "string" },
                    "title": { "type": "string" },
                    "body": { "type": "string" },
                    "tags": { "type": "string" },
                    "pinned": { "type": "boolean" },
                    "goal_id": { "type": "string" }
                },
                "required": ["id"]
            }),
        ),
        tool(
            "planner.delete_note",
            "planner",
            "Delete a note by ID.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
            }),
        ),
        // =====================================================================
        // PLANNER — HOLIDAYS & INTEGRATIONS
        // =====================================================================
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
            "planner.create_holiday",
            "planner",
            "Add a custom holiday entry (date YYYY-MM-DD, name, optional country default ID).",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": {
                    "date": { "type": "string", "description": "YYYY-MM-DD" },
                    "name": { "type": "string" },
                    "country": { "type": "string" },
                    "is_national": { "type": "boolean" }
                },
                "required": ["date", "name"]
            }),
        ),
        tool(
            "planner.delete_holiday",
            "planner",
            "Delete a holiday entry by ID.",
            AiRiskTier::LowWrite,
            "planner:write",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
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
                    "country": { "type": "string" },
                    "feed_url": { "type": "string" }
                }
            }),
        ),
        tool(
            "planner.integrations_status",
            "planner",
            "Get sync state and last status for external calendar/workspace integrations.",
            AiRiskTier::Read,
            "planner:read",
            json!({ "type": "object", "properties": {} }),
        ),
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
        // =====================================================================
        // NOTIFICATIONS (Send + Persistent Jobs + Logs)
        // =====================================================================
        tool(
            "notify.list_logs",
            "notify",
            "List recent notification delivery logs.",
            AiRiskTier::Read,
            "notify:read",
            json!({ "type": "object", "properties": { "limit": { "type": "integer" } } }),
        ),
        tool(
            "notify.list_jobs",
            "notify",
            "List scheduled notification jobs.",
            AiRiskTier::Read,
            "notify:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "notify.create_job",
            "notify",
            "Schedule a future notification job via ntfy/WS at an RFC3339 run_at timestamp.",
            AiRiskTier::LowWrite,
            "notify:write",
            json!({
                "type": "object",
                "properties": {
                    "title": { "type": "string" },
                    "body": { "type": "string" },
                    "run_at": { "type": "string", "description": "RFC3339 timestamp" },
                    "priority": { "type": "integer" },
                    "channels": { "type": "array", "items": { "type": "string" } },
                    "topic": { "type": "string" }
                },
                "required": ["title", "body", "run_at"]
            }),
        ),
        tool(
            "notify.cancel_job",
            "notify",
            "Cancel and delete a scheduled notification job by ID.",
            AiRiskTier::LowWrite,
            "notify:write",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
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
                    "priority": { "type": "integer" },
                    "channels": { "type": "array", "items": { "type": "string" } },
                    "topic": { "type": "string" }
                },
                "required": ["title", "body"]
            }),
        ),
        // =====================================================================
        // TELEMETRY & FIND MY PHONE / GEOFENCES
        // =====================================================================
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
            "telemetry.get_usage",
            "telemetry",
            "Get detailed device usage telemetry rows.",
            AiRiskTier::Read,
            "telemetry:read",
            json!({
                "type": "object",
                "properties": {
                    "device_id": { "type": "string" },
                    "limit": { "type": "integer" }
                }
            }),
        ),
        tool(
            "telemetry.run_retention",
            "telemetry",
            "Run telemetry and location retention cleanup job.",
            AiRiskTier::HighRisk,
            "telemetry:write",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "fmp.get_latest_location",
            "telemetry",
            "Get the latest recorded GPS location of a device.",
            AiRiskTier::Read,
            "fmp:read",
            json!({
                "type": "object",
                "properties": { "device_id": { "type": "string" } },
                "required": ["device_id"]
            }),
        ),
        tool(
            "fmp.get_history",
            "telemetry",
            "Get location history trail of a device.",
            AiRiskTier::Read,
            "fmp:read",
            json!({
                "type": "object",
                "properties": {
                    "device_id": { "type": "string" },
                    "limit": { "type": "integer" }
                },
                "required": ["device_id"]
            }),
        ),
        tool(
            "fmp.list_commands",
            "telemetry",
            "List queued and acknowledged Find My Phone commands for a device.",
            AiRiskTier::Read,
            "fmp:read",
            json!({
                "type": "object",
                "properties": { "device_id": { "type": "string" } },
                "required": ["device_id"]
            }),
        ),
        tool(
            "fmp.send_command",
            "telemetry",
            "Send remote Find My Phone command (locate, ring, lost_mode, clear_lost_mode). Requires approval.",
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
            "fmp.list_geofences",
            "telemetry",
            "List configured Find My Phone geofences.",
            AiRiskTier::Read,
            "fmp:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "fmp.create_geofence",
            "telemetry",
            "Create a geofence zone with enter/exit alerts.",
            AiRiskTier::LowWrite,
            "fmp:write",
            json!({
                "type": "object",
                "properties": {
                    "name": { "type": "string" },
                    "device_id": { "type": "string" },
                    "latitude": { "type": "number" },
                    "longitude": { "type": "number" },
                    "radius_m": { "type": "number" },
                    "alert_on_enter": { "type": "boolean" },
                    "alert_on_exit": { "type": "boolean" }
                },
                "required": ["name", "latitude", "longitude", "radius_m"]
            }),
        ),
        tool(
            "fmp.delete_geofence",
            "telemetry",
            "Delete a geofence by ID.",
            AiRiskTier::LowWrite,
            "fmp:write",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
            }),
        ),
        // =====================================================================
        // ACCOUNTS, DEVICES, SESSIONS & SECURITY ALERTS
        // =====================================================================
        tool(
            "accounts.get_health",
            "accounts",
            "Get health overview of connected accounts, devices, sessions, and security alerts.",
            AiRiskTier::Read,
            "accounts:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "accounts.list_devices",
            "accounts",
            "List registered EEAAO client/IoT devices.",
            AiRiskTier::Read,
            "accounts:read",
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
            "accounts.list_sessions",
            "accounts",
            "List tracked device login sessions.",
            AiRiskTier::Read,
            "accounts:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "accounts.revoke_session",
            "accounts",
            "Revoke a tracked device session by ID.",
            AiRiskTier::HighRisk,
            "accounts:write",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
            }),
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
            "accounts.delete_oauth",
            "accounts",
            "Disconnect/delete an OAuth connection entry by ID.",
            AiRiskTier::HighRisk,
            "accounts:write",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
            }),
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
            "accounts.ingest_alert",
            "accounts",
            "Record a new login security alert event.",
            AiRiskTier::LowWrite,
            "accounts:write",
            json!({
                "type": "object",
                "properties": {
                    "provider": { "type": "string" },
                    "title": { "type": "string" },
                    "message": { "type": "string" },
                    "severity": { "type": "string" },
                    "device_hint": { "type": "string" },
                    "location_hint": { "type": "string" }
                },
                "required": ["provider", "title", "message"]
            }),
        ),
        tool(
            "accounts.ack_alert",
            "accounts",
            "Acknowledge a login security alert by ID.",
            AiRiskTier::LowWrite,
            "accounts:write",
            json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
            }),
        ),
        // =====================================================================
        // AI SELF-MANAGEMENT (Handled in-process; never exposes API keys)
        // =====================================================================
        tool(
            "ai.list_approvals",
            "ai",
            "List pending/recent AI approval requests (scoped to caller unless admin).",
            AiRiskTier::Read,
            "ai:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "ai.list_reports",
            "ai",
            "List previously generated AI system reports.",
            AiRiskTier::Read,
            "ai:read",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "ai.generate_report",
            "ai",
            "Generate a structured report (daily_digest, security_audit, system_health).",
            AiRiskTier::LowWrite,
            "ai:read",
            json!({
                "type": "object",
                "properties": {
                    "report_type": { "type": "string", "enum": ["daily_digest", "security_audit", "system_health"] },
                    "notify": { "type": "boolean" }
                }
            }),
        ),
        tool(
            "ai.get_config",
            "ai",
            "Inspect runtime AI configuration metadata (base_url, model, mode, has_api_key; never exposes secrets).",
            AiRiskTier::Read,
            "admin",
            json!({ "type": "object", "properties": {} }),
        ),
        tool(
            "ai.list_audit",
            "ai",
            "List recent AI tool audit logs (redacted).",
            AiRiskTier::Read,
            "admin",
            json!({ "type": "object", "properties": { "limit": { "type": "integer" } } }),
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
        // =====================================================================
        // FUTURE PHASE STUBS (Fase 4–6)
        // =====================================================================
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
            "spotify.control",
            "spotify",
            "Control Spotify playback (play, pause, next, previous) (Fase 4).",
            AiRiskTier::LowWrite,
            "spotify:write",
            json!({
                "type": "object",
                "properties": { "action": { "type": "string" } },
                "required": ["action"]
            }),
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
            "iot.send_command",
            "iot",
            "Send a non-critical command to an IoT device (Fase 5).",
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
        tool(
            "social.get_reports",
            "social",
            "Get social media views/trends report (Fase 6).",
            AiRiskTier::Read,
            "social:read",
            json!({ "type": "object", "properties": {} }),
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
                if !obj.contains_key(key) || obj.get(key).is_some_and(Value::is_null) {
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

fn body_without_id(args: &Value) -> Value {
    let mut map = args.as_object().cloned().unwrap_or_default();
    map.remove("id");
    Value::Object(map)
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
    let id_enc = || urlencoding_minimal(args["id"].as_str().unwrap_or(""));
    let dev_enc = || urlencoding_minimal(args["device_id"].as_str().unwrap_or(""));

    let (method, url, body) = match desc.name.as_str() {
        // System & Gateway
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
            let sid = urlencoding_minimal(args["session_id"].as_str().unwrap_or(""));
            (
                Method::POST,
                format!("http://{}/internal/connections/{sid}/revoke", s.gateway_bind),
                Some(json!({})),
            )
        }
        // Planner — Alarms
        "planner.list_alarms" => (Method::GET, format!("http://{}/alarms", s.planner_bind), None),
        "planner.create_alarm" => (Method::POST, format!("http://{}/alarms", s.planner_bind), Some(args.clone())),
        "planner.update_alarm" => (
            Method::PATCH,
            format!("http://{}/alarms/{}", s.planner_bind, id_enc()),
            Some(body_without_id(args)),
        ),
        "planner.delete_alarm" => (
            Method::DELETE,
            format!("http://{}/alarms/{}", s.planner_bind, id_enc()),
            None,
        ),
        "planner.snooze_alarm" => (
            Method::POST,
            format!("http://{}/alarms/{}/snooze", s.planner_bind, id_enc()),
            Some(json!({ "minutes": args.get("minutes").and_then(|v| v.as_i64()).unwrap_or(5) })),
        ),
        "planner.ring_alarm" => (
            Method::POST,
            format!("http://{}/alarms/{}/ring", s.planner_bind, id_enc()),
            Some(json!({})),
        ),
        // Planner — Schedules
        "planner.list_schedules" => (Method::GET, format!("http://{}/schedules", s.planner_bind), None),
        "planner.expand_schedules" => {
            let from = urlencoding_minimal(args["from"].as_str().unwrap_or(""));
            let to = urlencoding_minimal(args["to"].as_str().unwrap_or(""));
            (
                Method::GET,
                format!("http://{}/schedules/expand?from={from}&to={to}", s.planner_bind),
                None,
            )
        }
        "planner.create_schedule" => (
            Method::POST,
            format!("http://{}/schedules", s.planner_bind),
            Some(args.clone()),
        ),
        "planner.update_schedule" => (
            Method::PATCH,
            format!("http://{}/schedules/{}", s.planner_bind, id_enc()),
            Some(body_without_id(args)),
        ),
        "planner.delete_schedule" => (
            Method::DELETE,
            format!("http://{}/schedules/{}", s.planner_bind, id_enc()),
            None,
        ),
        // Planner — Tasks
        "planner.list_tasks" => (Method::GET, format!("http://{}/tasks", s.planner_bind), None),
        "planner.create_task" => (Method::POST, format!("http://{}/tasks", s.planner_bind), Some(args.clone())),
        "planner.update_task" => (
            Method::PATCH,
            format!("http://{}/tasks/{}", s.planner_bind, id_enc()),
            Some(body_without_id(args)),
        ),
        "planner.delete_task" => (
            Method::DELETE,
            format!("http://{}/tasks/{}", s.planner_bind, id_enc()),
            None,
        ),
        // Planner — Todos
        "planner.list_todos" => (Method::GET, format!("http://{}/todos", s.planner_bind), None),
        "planner.create_todo" => (Method::POST, format!("http://{}/todos", s.planner_bind), Some(args.clone())),
        "planner.update_todo" => (
            Method::PATCH,
            format!("http://{}/todos/{}", s.planner_bind, id_enc()),
            Some(body_without_id(args)),
        ),
        "planner.delete_todo" => (
            Method::DELETE,
            format!("http://{}/todos/{}", s.planner_bind, id_enc()),
            None,
        ),
        // Planner — Goals
        "planner.list_goals" => (Method::GET, format!("http://{}/goals", s.planner_bind), None),
        "planner.get_goal_detail" => (
            Method::GET,
            format!("http://{}/goals/{}", s.planner_bind, id_enc()),
            None,
        ),
        "planner.create_goal" => (Method::POST, format!("http://{}/goals", s.planner_bind), Some(args.clone())),
        "planner.update_goal" => (
            Method::PATCH,
            format!("http://{}/goals/{}", s.planner_bind, id_enc()),
            Some(body_without_id(args)),
        ),
        "planner.delete_goal" => {
            let cascade = args.get("cascade").and_then(|v| v.as_bool()).unwrap_or(false);
            let q = if cascade { "?cascade=true" } else { "" };
            (
                Method::DELETE,
                format!("http://{}/goals/{}{q}", s.planner_bind, id_enc()),
                None,
            )
        }
        // Planner — Notes
        "planner.list_notes" => (Method::GET, format!("http://{}/notes", s.planner_bind), None),
        "planner.search_notes" => {
            let q = args["q"].as_str().unwrap_or("");
            (
                Method::GET,
                format!("http://{}/notes/search?q={}", s.planner_bind, urlencoding_minimal(q)),
                None,
            )
        }
        "planner.create_note" => (Method::POST, format!("http://{}/notes", s.planner_bind), Some(args.clone())),
        "planner.update_note" => (
            Method::PATCH,
            format!("http://{}/notes/{}", s.planner_bind, id_enc()),
            Some(body_without_id(args)),
        ),
        "planner.delete_note" => (
            Method::DELETE,
            format!("http://{}/notes/{}", s.planner_bind, id_enc()),
            None,
        ),
        // Planner — Holidays & Integrations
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
        "planner.create_holiday" => (
            Method::POST,
            format!("http://{}/holidays", s.planner_bind),
            Some(args.clone()),
        ),
        "planner.delete_holiday" => (
            Method::DELETE,
            format!("http://{}/holidays/{}", s.planner_bind, id_enc()),
            None,
        ),
        "planner.sync_holidays" => (
            Method::POST,
            format!("http://{}/holidays/sync", s.planner_bind),
            Some(args.clone()),
        ),
        "planner.integrations_status" => (
            Method::GET,
            format!("http://{}/integrations/status", s.planner_bind),
            None,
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
        // Notify
        "notify.list_logs" => {
            let limit = args.get("limit").and_then(|v| v.as_i64()).unwrap_or(25);
            (Method::GET, format!("http://{}/logs?limit={limit}", s.notify_bind), None)
        }
        "notify.list_jobs" => (Method::GET, format!("http://{}/jobs", s.notify_bind), None),
        "notify.create_job" => (Method::POST, format!("http://{}/jobs", s.notify_bind), Some(args.clone())),
        "notify.cancel_job" => (
            Method::DELETE,
            format!("http://{}/jobs/{}", s.notify_bind, id_enc()),
            None,
        ),
        "notify.send" => (Method::POST, format!("http://{}/send", s.notify_bind), Some(args.clone())),
        // Telemetry & FMP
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
        "telemetry.get_usage" => {
            let mut qs = Vec::new();
            if let Some(d) = args.get("device_id").and_then(|v| v.as_str()) {
                qs.push(format!("device_id={}", urlencoding_minimal(d)));
            }
            if let Some(l) = args.get("limit").and_then(|v| v.as_i64()) {
                qs.push(format!("limit={l}"));
            }
            let suffix = if qs.is_empty() { String::new() } else { format!("?{}", qs.join("&")) };
            (Method::GET, format!("http://{}/usage{suffix}", s.telemetry_bind), None)
        }
        "telemetry.run_retention" => (
            Method::POST,
            format!("http://{}/retention/run", s.telemetry_bind),
            Some(json!({})),
        ),
        "fmp.get_latest_location" => (
            Method::GET,
            format!("http://{}/fmp/{}/latest", s.telemetry_bind, dev_enc()),
            None,
        ),
        "fmp.get_history" => {
            let limit = args.get("limit").and_then(|v| v.as_i64()).unwrap_or(50);
            (
                Method::GET,
                format!("http://{}/fmp/{}/history?limit={limit}", s.telemetry_bind, dev_enc()),
                None,
            )
        }
        "fmp.list_commands" => (
            Method::GET,
            format!("http://{}/fmp/{}/commands", s.telemetry_bind, dev_enc()),
            None,
        ),
        "fmp.send_command" => {
            let cmd_body = json!({
                "command": args.get("command").cloned().unwrap_or(Value::Null),
                "payload": args.get("payload").cloned().unwrap_or_else(|| json!({})),
            });
            (
                Method::POST,
                format!("http://{}/fmp/{}/command", s.telemetry_bind, dev_enc()),
                Some(cmd_body),
            )
        }
        "fmp.list_geofences" => (
            Method::GET,
            format!("http://{}/fmp/geofences", s.telemetry_bind),
            None,
        ),
        "fmp.create_geofence" => (
            Method::POST,
            format!("http://{}/fmp/geofences", s.telemetry_bind),
            Some(args.clone()),
        ),
        "fmp.delete_geofence" => (
            Method::DELETE,
            format!("http://{}/fmp/geofences/{}", s.telemetry_bind, id_enc()),
            None,
        ),
        // Accounts & Security
        "accounts.get_health" => (Method::GET, format!("http://{}/health", s.accounts_bind), None),
        "accounts.list_devices" => (Method::GET, format!("http://{}/devices", s.accounts_bind), None),
        "accounts.register_device" => (
            Method::POST,
            format!("http://{}/devices", s.accounts_bind),
            Some(args.clone()),
        ),
        "accounts.revoke_device" => (
            Method::DELETE,
            format!("http://{}/devices/{}", s.accounts_bind, dev_enc()),
            None,
        ),
        "accounts.list_sessions" => (Method::GET, format!("http://{}/sessions", s.accounts_bind), None),
        "accounts.revoke_session" => (
            Method::DELETE,
            format!("http://{}/sessions/{}", s.accounts_bind, id_enc()),
            None,
        ),
        "accounts.list_oauth" => (Method::GET, format!("http://{}/oauth", s.accounts_bind), None),
        "accounts.delete_oauth" => (
            Method::DELETE,
            format!("http://{}/oauth/{}", s.accounts_bind, id_enc()),
            None,
        ),
        "accounts.list_alerts" => (Method::GET, format!("http://{}/alerts", s.accounts_bind), None),
        "accounts.ingest_alert" => (
            Method::POST,
            format!("http://{}/alerts/ingest", s.accounts_bind),
            Some(args.clone()),
        ),
        "accounts.ack_alert" => (
            Method::POST,
            format!("http://{}/alerts/{}/ack", s.accounts_bind, id_enc()),
            Some(json!({})),
        ),
        // Future Phase Stubs
        "health.get_summary" => (Method::GET, format!("http://{}/summary", s.health_bind), None),
        "spotify.get_now_playing" => (Method::GET, format!("http://{}/now-playing", s.spotify_bind), None),
        "spotify.control" => (Method::POST, format!("http://{}/control", s.spotify_bind), Some(args.clone())),
        "iot.list_devices" => (Method::GET, format!("http://{}/devices", s.iot_bind), None),
        "iot.send_command" => (
            Method::POST,
            format!("http://{}/devices/{}/command", s.iot_bind, dev_enc()),
            Some(args.clone()),
        ),
        "social.get_reports" => (Method::GET, format!("http://{}/reports/views", s.social_bind), None),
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
    if status == reqwest::StatusCode::NO_CONTENT {
        return Ok(json!({ "ok": true, "deleted": true, "http_status": 204 }));
    }
    let payload: Value = resp
        .json()
        .await
        .unwrap_or_else(|_| json!({ "ok": status.is_success(), "http_status": status.as_u16() }));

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
    fn catalog_contains_full_planner_crud_and_high_risk_guards() {
        let required = [
            "planner.list_alarms", "planner.create_alarm", "planner.update_alarm", "planner.delete_alarm", "planner.snooze_alarm", "planner.ring_alarm",
            "planner.list_schedules", "planner.expand_schedules", "planner.create_schedule", "planner.update_schedule", "planner.delete_schedule",
            "planner.list_tasks", "planner.create_task", "planner.update_task", "planner.delete_task",
            "planner.list_todos", "planner.create_todo", "planner.update_todo", "planner.delete_todo",
            "planner.list_goals", "planner.get_goal_detail", "planner.create_goal", "planner.update_goal", "planner.delete_goal",
            "planner.list_notes", "planner.search_notes", "planner.create_note", "planner.update_note", "planner.delete_note",
            "planner.list_holidays", "planner.create_holiday", "planner.delete_holiday", "planner.sync_holidays",
            "notify.list_jobs", "notify.create_job", "notify.cancel_job", "notify.send",
            "fmp.list_geofences", "fmp.create_geofence", "fmp.delete_geofence",
            "ai.list_approvals", "ai.list_reports", "ai.generate_report", "ai.get_config", "ai.list_audit",
        ];
        for name in required {
            assert!(find_tool(name).is_some(), "missing expected tool: {name}");
        }
        assert_eq!(find_tool("accounts.revoke_device").unwrap().risk_tier, AiRiskTier::HighRisk);
        assert_eq!(find_tool("accounts.revoke_session").unwrap().risk_tier, AiRiskTier::HighRisk);
        assert_eq!(find_tool("accounts.delete_oauth").unwrap().risk_tier, AiRiskTier::HighRisk);
        assert_eq!(find_tool("fmp.send_command").unwrap().risk_tier, AiRiskTier::HighRisk);
        assert_eq!(find_tool("telemetry.run_retention").unwrap().risk_tier, AiRiskTier::HighRisk);
    }
}
