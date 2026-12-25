package com.eeaao.app.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class ApiErrorEnvelope(val error: ApiErrorBody? = null)

@Serializable
data class ApiErrorBody(val code: String = "error", val message: String = "Request failed")

@Serializable
data class LoginResponse(
    @SerialName("access_token") val accessToken: String,
    val subject: String = "admin",
    @SerialName("display_name") val displayName: String = "",
    val email: String = "",
    val role: String = "user",
    @SerialName("session_id") val sessionId: String = "",
    val scopes: List<String> = emptyList(),
)

@Serializable
data class RegistrationStatusResponse(
    val enabled: Boolean = true,
    @SerialName("invite_required") val inviteRequired: Boolean = false,
    @SerialName("user_count") val userCount: Int = 0,
)

@Serializable
data class GatewayMetrics(
    @SerialName("uptime_secs") val uptimeSecs: Long = 0,
    @SerialName("requests_total") val requestsTotal: Long = 0,
    @SerialName("ws_clients") val wsClients: Int = 0,
)

@Serializable
data class ServiceStatusItem(val status: String = "down", val bind: String = "")

@Serializable
data class ServicesResponse(
    val gateway: String = "up",
    val services: Map<String, ServiceStatusItem> = emptyMap(),
)

@Serializable
data class ConnectionsSummary(
    @SerialName("live_ws_count") val liveWsCount: Int = 0,
    @SerialName("active_sessions_count") val activeSessionsCount: Int = 0,
    @SerialName("active_tokens_count") val activeTokensCount: Int = 0,
)

@Serializable
data class LiveWsClient(
    @SerialName("conn_id") val connId: String = "",
    val subject: String = "",
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("auth_kind") val authKind: String = "",
    val ip: String = "",
    @SerialName("user_agent") val userAgent: String = "",
    @SerialName("connected_at") val connectedAt: String = "",
)

@Serializable
data class ActiveSession(
    val id: String = "",
    val subject: String = "",
    val ip: String = "",
    @SerialName("user_agent") val userAgent: String = "",
    @SerialName("last_seen_at") val lastSeenAt: String = "",
    val active: Boolean = false,
    @SerialName("online_ws") val onlineWs: Boolean = false,
    @SerialName("is_current") val isCurrent: Boolean = false,
)

@Serializable
data class DeviceTokenItem(
    val id: String = "",
    val name: String = "",
    val scopes: List<String> = emptyList(),
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("revoked_at") val revokedAt: String? = null,
    @SerialName("last_used_at") val lastUsedAt: String? = null,
    @SerialName("last_ip") val lastIp: String? = null,
    @SerialName("online_ws") val onlineWs: Boolean = false,
)

@Serializable
data class ConnectionsResponse(
    val summary: ConnectionsSummary = ConnectionsSummary(),
    @SerialName("live_ws") val liveWs: List<LiveWsClient> = emptyList(),
    val sessions: List<ActiveSession> = emptyList(),
    @SerialName("device_tokens") val deviceTokens: List<DeviceTokenItem> = emptyList(),
)

@Serializable
data class CreateTokenResponse(
    val id: String = "",
    val name: String = "",
    val token: String = "",
)

// Planner
@Serializable
data class TaskItem(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val priority: String = "medium",
    val status: String = "pending",
    @SerialName("due_at") val dueAt: String? = null,
    val tags: String = "",
    @SerialName("goal_id") val goalId: String? = null,
    val source: String = "local",
)

@Serializable
data class TodoItem(
    val id: String = "",
    val title: String = "",
    val done: Boolean = false,
    @SerialName("due_at") val dueAt: String? = null,
    @SerialName("goal_id") val goalId: String? = null,
)

@Serializable
data class AlarmItem(
    val id: String = "",
    val title: String = "",
    @SerialName("trigger_at") val triggerAt: String = "",
    val rrule: String? = null,
    val enabled: Boolean = true,
    @SerialName("goal_id") val goalId: String? = null,
)

@Serializable
data class ScheduleItem(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    @SerialName("start_at") val startAt: String = "",
    @SerialName("end_at") val endAt: String? = null,
    val rrule: String? = null,
    @SerialName("goal_id") val goalId: String? = null,
    val source: String = "local",
)

@Serializable
data class GoalItem(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val status: String = "active",
    val priority: String = "medium",
    val category: String = "umum",
    @SerialName("progress_mode") val progressMode: String = "auto",
    @SerialName("cover_color") val coverColor: String = "#3E46C9",
    @SerialName("target_value") val targetValue: Double = 10.0,
    @SerialName("current_value") val currentValue: Double = 0.0,
    @SerialName("progress_pct") val progressPct: Double = 0.0,
    val unit: String = "item",
    val deadline: String? = null,
    @SerialName("days_remaining") val daysRemaining: Long? = null,
    @SerialName("is_overdue") val isOverdue: Boolean = false,
    val health: String = "not_started",
    @SerialName("todos_total") val todosTotal: Int = 0,
    @SerialName("todos_done") val todosDone: Int = 0,
    @SerialName("tasks_total") val tasksTotal: Int = 0,
    @SerialName("tasks_done") val tasksDone: Int = 0,
    @SerialName("tasks_in_progress") val tasksInProgress: Int = 0,
    @SerialName("checklist_total") val checklistTotal: Int = 0,
    @SerialName("checklist_done") val checklistDone: Int = 0,
    @SerialName("schedules_count") val schedulesCount: Int = 0,
    @SerialName("alarms_count") val alarmsCount: Int = 0,
    @SerialName("alarms_active_count") val alarmsActiveCount: Int = 0,
    @SerialName("notes_count") val notesCount: Int = 0,
)

@Serializable
data class NoteItem(
    val id: String = "",
    val title: String = "",
    val body: String = "",
    val tags: String = "",
    val pinned: Boolean = false,
    @SerialName("goal_id") val goalId: String? = null,
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class HolidayItem(
    val id: String = "",
    val date: String = "",
    val name: String = "",
    val country: String = "ID",
    @SerialName("is_national") val isNational: Boolean = true,
    val source: String = "manual",
)

// Notify
@Serializable
data class NotifyLogItem(
    val id: String = "",
    val channel: String = "",
    val title: String = "",
    val body: String = "",
    val status: String = "",
    @SerialName("created_at") val createdAt: String = "",
)

// Telemetry & FMP
@Serializable
data class TelemetrySummaryItem(
    @SerialName("device_id") val deviceId: String = "",
    val day: String = "",
    @SerialName("app_package") val appPackage: String = "",
    @SerialName("total_duration_secs") val totalDurationSecs: Long = 0,
    @SerialName("sample_count") val sampleCount: Int = 0,
    @SerialName("avg_battery_pct") val avgBatteryPct: Double? = null,
)

@Serializable
data class TelemetrySummaryResponse(
    @SerialName("total_duration_secs") val totalDurationSecs: Long = 0,
    val items: List<TelemetrySummaryItem> = emptyList(),
)

@Serializable
data class LocationItem(
    val id: String = "",
    @SerialName("device_id") val deviceId: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    @SerialName("accuracy_m") val accuracyM: Double? = null,
    @SerialName("battery_pct") val batteryPct: Int? = null,
    val provider: String? = null,
    @SerialName("recorded_at") val recordedAt: String = "",
)

@Serializable
data class FmpCommandItem(
    val id: String = "",
    @SerialName("device_id") val deviceId: String = "",
    val command: String = "",
    val status: String = "pending",
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class GeofenceItem(
    val id: String = "",
    val name: String = "",
    @SerialName("device_id") val deviceId: String? = null,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    @SerialName("radius_m") val radiusM: Double = 200.0,
)

// Accounts
@Serializable
data class OauthItem(
    val id: String = "",
    val provider: String = "",
    @SerialName("account_label") val accountLabel: String = "",
    @SerialName("has_secret") val hasSecret: Boolean = false,
    val status: String = "",
    val health: String = "healthy",
)

@Serializable
data class RegisteredDeviceItem(
    val id: String = "",
    val name: String = "",
    val platform: String = "",
    @SerialName("device_type") val deviceType: String = "",
    @SerialName("revoked_at") val revokedAt: String? = null,
)

@Serializable
data class LoginAlertItem(
    val id: String = "",
    val provider: String = "",
    val severity: String = "medium",
    val title: String = "",
    val message: String = "",
    val acknowledged: Boolean = false,
    @SerialName("occurred_at") val occurredAt: String = "",
)

// AI & MCP
@Serializable
data class AiConfigResponse(
    val mode: String = "confirm_high_risk",
    @SerialName("base_url") val baseUrl: String = "",
    val model: String = "",
    @SerialName("has_api_key") val hasApiKey: Boolean = false,
    val configured: Boolean = false,
)

@Serializable
data class FetchModelsResponse(
    @SerialName("base_url") val baseUrl: String = "",
    val count: Int = 0,
    val models: List<String> = emptyList(),
)

@Serializable
data class AiToolItem(
    val name: String = "",
    val service: String = "",
    val description: String = "",
    @SerialName("risk_tier") val riskTier: String = "read",
    @SerialName("required_scope") val requiredScope: String = "",
)

@Serializable
data class AiToolsResponse(
    @SerialName("ai_mode") val aiMode: String = "confirm_high_risk",
    val tools: List<AiToolItem> = emptyList(),
)

@Serializable
data class AiApprovalItem(
    val id: String = "",
    val actor: String = "",
    @SerialName("tool_name") val toolName: String = "",
    @SerialName("risk_tier") val riskTier: String = "highrisk",
    val args: JsonElement? = null,
    val status: String = "pending",
    @SerialName("expires_at") val expiresAt: String = "",
)

@Serializable
data class AiAuditItem(
    val id: String = "",
    val actor: String = "",
    @SerialName("tool_name") val toolName: String = "",
    val status: String = "",
    @SerialName("latency_ms") val latencyMs: Long = 0,
    val args: JsonElement? = null,
)

@Serializable
data class AiChatResponse(
    val reply: String = "",
    @SerialName("ai_mode") val aiMode: String = "",
    @SerialName("executed_tools") val executedTools: List<String> = emptyList(),
    @SerialName("pending_approvals") val pendingApprovals: List<String> = emptyList(),
)

@Serializable
data class AiHistoryMessage(val role: String, val content: String)
