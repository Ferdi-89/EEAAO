package com.eeaao.app.core.network

import com.eeaao.app.core.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class ApiException(val statusCode: Int, message: String) : Exception(message)

class EeaaoApiClient {
    val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
    private val mediaType = "application/json; charset=utf-8".toMediaType()

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile var baseUrl: String = AppDefaults.DEFAULT_SERVER_URL
    @Volatile var token: String = ""

    private fun req(path: String): Request.Builder {
        val url = "${baseUrl.trimEnd('/')}$path"
        val b = Request.Builder().url(url)
        if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
        return b
    }

    private suspend inline fun <reified T> getJson(path: String): T = withContext(Dispatchers.IO) {
        executeText(req(path).get().build()).let { json.decodeFromString<T>(it) }
    }

    private suspend fun sendJson(method: String, path: String, body: String? = "{}"): String =
        withContext(Dispatchers.IO) {
            val builder = req(path)
            when (method) {
                "POST" -> builder.post((body ?: "{}").toRequestBody(mediaType))
                "PATCH" -> builder.patch((body ?: "{}").toRequestBody(mediaType))
                "DELETE" -> builder.delete()
                else -> builder.get()
            }
            executeText(builder.build())
        }

    private fun executeText(request: Request): String {
        http.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = runCatching {
                    json.decodeFromString<ApiErrorEnvelope>(raw).error?.message
                }.getOrNull() ?: "HTTP ${resp.code}"
                throw ApiException(resp.code, msg)
            }
            return raw
        }
    }

    // Auth & System
    suspend fun pingHealth(serverUrl: String): Long = withContext(Dispatchers.IO) {
        val normalized = com.eeaao.app.core.util.Formatters.normalizeServerUrl(serverUrl)
        val t0 = System.nanoTime()
        executeText(Request.Builder().url("$normalized/healthz").get().build())
        ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
    }

    suspend fun getRegistrationStatus(serverUrl: String): RegistrationStatusResponse {
        baseUrl = com.eeaao.app.core.util.Formatters.normalizeServerUrl(serverUrl)
        return getJson("/api/v1/auth/registration-status")
    }

    suspend fun login(serverUrl: String, username: String, password: String): LoginResponse {
        baseUrl = com.eeaao.app.core.util.Formatters.normalizeServerUrl(serverUrl)
        val body = buildJsonObject {
            put("username", username.trim())
            put("password", password)
        }.toString()
        val raw = sendJson("POST", "/api/v1/auth/login", body)
        return json.decodeFromString(raw)
    }

    suspend fun register(
        serverUrl: String,
        username: String,
        displayName: String,
        email: String,
        password: String,
        confirmPassword: String,
        inviteCode: String,
    ): LoginResponse {
        baseUrl = com.eeaao.app.core.util.Formatters.normalizeServerUrl(serverUrl)
        val body = buildJsonObject {
            put("username", username.trim())
            put("display_name", displayName.trim())
            put("email", email.trim())
            put("password", password)
            put("confirm_password", confirmPassword)
            put("invite_code", inviteCode.trim())
        }.toString()
        val raw = sendJson("POST", "/api/v1/auth/register", body)
        return json.decodeFromString(raw)
    }

    suspend fun logout() {
        runCatching { sendJson("POST", "/api/v1/auth/logout", "{}") }
    }

    suspend fun getMetrics(): GatewayMetrics = getJson("/metrics")
    suspend fun getServices(): ServicesResponse = getJson("/api/v1/system/services")
    suspend fun getConnections(): ConnectionsResponse = getJson("/api/v1/system/connections")
    suspend fun revokeConnection(id: String) { sendJson("POST", "/api/v1/system/connections/$id/revoke", "{}") }

    suspend fun createToken(name: String, scopes: List<String>): CreateTokenResponse {
        val body = buildJsonObject {
            put("name", name)
            put("scopes", buildJsonArray { scopes.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
        }.toString()
        return json.decodeFromString(sendJson("POST", "/api/v1/auth/tokens", body))
    }

    suspend fun revokeToken(id: String) { sendJson("DELETE", "/api/v1/auth/tokens/$id", null) }

    // Planner
    suspend fun listTasks(): List<TaskItem> = getJson("/api/v1/planner/tasks")
    suspend fun createTask(
        title: String,
        priority: String = "medium",
        dueAt: String? = null,
        description: String = "",
        tags: String = "",
        goalId: String? = null,
    ) {
        val body = buildJsonObject {
            put("title", title); put("priority", priority); put("description", description); put("tags", tags)
            if (dueAt != null) put("due_at", dueAt)
            if (!goalId.isNullOrBlank()) put("goal_id", goalId)
        }.toString()
        sendJson("POST", "/api/v1/planner/tasks", body)
    }
    suspend fun updateTaskStatus(id: String, status: String) {
        sendJson("PATCH", "/api/v1/planner/tasks/$id", buildJsonObject { put("status", status) }.toString())
    }
    suspend fun updateTask(
        id: String,
        title: String,
        priority: String,
        status: String,
        dueAt: String? = null,
        description: String = "",
        tags: String = "",
        goalId: String? = null,
    ) {
        val body = buildJsonObject {
            put("title", title); put("priority", priority); put("status", status)
            put("description", description); put("tags", tags)
            if (dueAt != null) put("due_at", dueAt)
            if (goalId != null) put("goal_id", goalId)
        }.toString()
        sendJson("PATCH", "/api/v1/planner/tasks/$id", body)
    }
    suspend fun setItemGoalLink(resource: String, id: String, goalId: String) {
        sendJson("PATCH", "/api/v1/planner/$resource/$id", buildJsonObject { put("goal_id", goalId) }.toString())
    }
    suspend fun deleteTask(id: String) { sendJson("DELETE", "/api/v1/planner/tasks/$id", null) }

    suspend fun listTodos(): List<TodoItem> = getJson("/api/v1/planner/todos")
    suspend fun createTodo(title: String, dueAt: String? = null, goalId: String? = null) {
        val body = buildJsonObject {
            put("title", title)
            if (dueAt != null) put("due_at", dueAt)
            if (!goalId.isNullOrBlank()) put("goal_id", goalId)
        }.toString()
        sendJson("POST", "/api/v1/planner/todos", body)
    }
    suspend fun toggleTodo(id: String, done: Boolean) { sendJson("PATCH", "/api/v1/planner/todos/$id", buildJsonObject { put("done", done) }.toString()) }
    suspend fun updateTodoTitle(id: String, title: String) { sendJson("PATCH", "/api/v1/planner/todos/$id", buildJsonObject { put("title", title) }.toString()) }
    suspend fun deleteTodo(id: String) { sendJson("DELETE", "/api/v1/planner/todos/$id", null) }

    suspend fun listAlarms(): List<AlarmItem> = getJson("/api/v1/planner/alarms")
    suspend fun createAlarm(title: String, triggerAtIso: String, rrule: String? = null, goalId: String? = null) {
        val body = buildJsonObject {
            put("title", title); put("trigger_at", triggerAtIso)
            if (!rrule.isNullOrBlank()) put("rrule", rrule)
            if (!goalId.isNullOrBlank()) put("goal_id", goalId)
        }.toString()
        sendJson("POST", "/api/v1/planner/alarms", body)
    }
    suspend fun updateAlarm(id: String, title: String, triggerAtIso: String, rrule: String?, enabled: Boolean, goalId: String? = null) {
        val body = buildJsonObject {
            put("title", title); put("trigger_at", triggerAtIso); put("enabled", enabled)
            put("rrule", rrule ?: "")
            if (goalId != null) put("goal_id", goalId)
        }.toString()
        sendJson("PATCH", "/api/v1/planner/alarms/$id", body)
    }
    suspend fun toggleAlarm(id: String, enabled: Boolean) {
        sendJson("PATCH", "/api/v1/planner/alarms/$id", buildJsonObject { put("enabled", enabled) }.toString())
    }
    suspend fun snoozeAlarm(id: String, minutes: Int = 5) {
        sendJson("POST", "/api/v1/planner/alarms/$id/snooze", buildJsonObject { put("minutes", minutes) }.toString())
    }
    suspend fun ringAlarm(id: String) {
        sendJson("POST", "/api/v1/planner/alarms/$id/ring", "{}")
    }
    suspend fun deleteAlarm(id: String) { sendJson("DELETE", "/api/v1/planner/alarms/$id", null) }

    suspend fun listSchedules(): List<ScheduleItem> = getJson("/api/v1/planner/schedules")
    suspend fun createSchedule(
        title: String,
        startAtIso: String,
        endAtIso: String? = null,
        rrule: String? = null,
        description: String = "",
        goalId: String? = null,
    ) {
        val body = buildJsonObject {
            put("title", title); put("start_at", startAtIso); put("description", description)
            if (!endAtIso.isNullOrBlank()) put("end_at", endAtIso)
            if (!rrule.isNullOrBlank()) put("rrule", rrule)
            if (!goalId.isNullOrBlank()) put("goal_id", goalId)
        }.toString()
        sendJson("POST", "/api/v1/planner/schedules", body)
    }
    suspend fun updateSchedule(
        id: String,
        title: String,
        startAtIso: String,
        endAtIso: String? = null,
        rrule: String? = null,
        description: String = "",
        goalId: String? = null,
    ) {
        val body = buildJsonObject {
            put("title", title); put("start_at", startAtIso); put("description", description)
            if (!endAtIso.isNullOrBlank()) put("end_at", endAtIso)
            put("rrule", rrule ?: "")
            if (goalId != null) put("goal_id", goalId)
        }.toString()
        sendJson("PATCH", "/api/v1/planner/schedules/$id", body)
    }

    suspend fun listGoals(): List<GoalItem> = getJson("/api/v1/planner/goals")
    suspend fun createGoal(
        title: String,
        target: Double = 10.0,
        unit: String = "item",
        description: String = "",
        deadline: String? = null,
        status: String = "active",
        priority: String = "medium",
        category: String = "umum",
        progressMode: String = "auto",
    ) {
        val body = buildJsonObject {
            put("title", title); put("target_value", target); put("unit", unit); put("description", description)
            put("status", status); put("priority", priority); put("category", category); put("progress_mode", progressMode)
            if (!deadline.isNullOrBlank()) put("deadline", deadline)
        }.toString()
        sendJson("POST", "/api/v1/planner/goals", body)
    }
    suspend fun updateGoal(id: String, currentValue: Double) {
        sendJson("PATCH", "/api/v1/planner/goals/$id", buildJsonObject { put("current_value", currentValue) }.toString())
    }
    suspend fun updateGoalFull(
        id: String,
        title: String,
        description: String,
        currentValue: Double,
        targetValue: Double,
        unit: String,
        deadline: String? = null,
        status: String = "active",
        priority: String = "medium",
        category: String = "umum",
        progressMode: String = "auto",
    ) {
        val body = buildJsonObject {
            put("title", title); put("description", description); put("current_value", currentValue)
            put("target_value", targetValue); put("unit", unit)
            put("status", status); put("priority", priority); put("category", category); put("progress_mode", progressMode)
            put("deadline", deadline ?: "")
        }.toString()
        sendJson("PATCH", "/api/v1/planner/goals/$id", body)
    }

    suspend fun deleteGoal(id: String, cascade: Boolean = false) {
        sendJson("DELETE", "/api/v1/planner/goals/$id${if (cascade) "?cascade=true" else ""}", null)
    }
    suspend fun deleteSchedule(id: String) { sendJson("DELETE", "/api/v1/planner/schedules/$id", null) }
    suspend fun deleteGeofence(id: String) { sendJson("DELETE", "/api/v1/fmp/geofences/$id", null) }
    suspend fun listNotes(): List<NoteItem> = getJson("/api/v1/planner/notes")
    suspend fun searchNotes(query: String): List<NoteItem> =
        getJson("/api/v1/planner/notes/search?q=${URLEncoder.encode(query, "UTF-8")}")
    suspend fun createNote(title: String, bodyText: String, tags: String, pinned: Boolean = false, goalId: String? = null) {
        val body = buildJsonObject {
            put("title", title); put("body", bodyText); put("tags", tags); put("pinned", pinned)
            if (!goalId.isNullOrBlank()) put("goal_id", goalId)
        }.toString()
        sendJson("POST", "/api/v1/planner/notes", body)
    }
    suspend fun updateNote(id: String, title: String, bodyText: String, tags: String, pinned: Boolean? = null, goalId: String? = null) {
        val body = buildJsonObject {
            put("title", title); put("body", bodyText); put("tags", tags)
            if (pinned != null) put("pinned", pinned)
            if (goalId != null) put("goal_id", goalId)
        }.toString()
        sendJson("PATCH", "/api/v1/planner/notes/$id", body)
    }
    suspend fun toggleNotePin(id: String, pinned: Boolean) {
        sendJson("PATCH", "/api/v1/planner/notes/$id", buildJsonObject { put("pinned", pinned) }.toString())
    }
    suspend fun deleteNote(id: String) { sendJson("DELETE", "/api/v1/planner/notes/$id", null) }

    suspend fun listHolidays(): List<HolidayItem> = getJson("/api/v1/planner/holidays")
    suspend fun createHoliday(date: String, name: String) {
        val body = buildJsonObject { put("date", date); put("name", name); put("country", "ID"); put("is_national", true) }.toString()
        sendJson("POST", "/api/v1/planner/holidays", body)
    }
    suspend fun deleteHoliday(id: String) { sendJson("DELETE", "/api/v1/planner/holidays/$id", null) }
    suspend fun syncHolidays(): String = sendJson("POST", "/api/v1/planner/holidays/sync", "{}")
    suspend fun syncGoogleCal(): String = sendJson("POST", "/api/v1/planner/integrations/google-calendar/sync", "{}")
    suspend fun syncNotion(): String = sendJson("POST", "/api/v1/planner/integrations/notion/sync", "{}")

    // Notify
    suspend fun listNotifyLogs(): List<NotifyLogItem> = getJson("/api/v1/notify/logs?limit=30")
    suspend fun sendNotify(title: String, bodyText: String, channels: List<String>, priority: Int = 3): String {
        val body = buildJsonObject {
            put("title", title); put("body", bodyText); put("priority", priority)
            put("channels", buildJsonArray { channels.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
        }.toString()
        return sendJson("POST", "/api/v1/notify/send", body)
    }

    // Telemetry & FMP
    suspend fun getTelemetrySummary(range: String = "7d"): TelemetrySummaryResponse =
        getJson("/api/v1/telemetry/summary?range=$range")
    suspend fun getLatestLocation(deviceId: String): LocationItem =
        getJson("/api/v1/fmp/${URLEncoder.encode(deviceId, "UTF-8")}/latest")
    suspend fun listGeofences(): List<GeofenceItem> = getJson("/api/v1/fmp/geofences")
    suspend fun createGeofence(name: String, lat: Double, lon: Double, radiusM: Double) {
        val body = buildJsonObject {
            put("name", name); put("latitude", lat); put("longitude", lon); put("radius_m", radiusM)
        }.toString()
        sendJson("POST", "/api/v1/fmp/geofences", body)
    }
    suspend fun listFmpCommands(deviceId: String): List<FmpCommandItem> =
        getJson("/api/v1/fmp/${URLEncoder.encode(deviceId, "UTF-8")}/commands?status=pending")
    suspend fun sendFmpCommand(deviceId: String, command: String): String =
        sendJson("POST", "/api/v1/fmp/${URLEncoder.encode(deviceId, "UTF-8")}/command", buildJsonObject { put("command", command) }.toString())
    suspend fun ackFmpCommand(deviceId: String, cmdId: String): String =
        sendJson("POST", "/api/v1/fmp/${URLEncoder.encode(deviceId, "UTF-8")}/commands/$cmdId/ack", "{}")

    // Accounts
    suspend fun listOauth(): List<OauthItem> = getJson("/api/v1/accounts/oauth")
    suspend fun listRegisteredDevices(): List<RegisteredDeviceItem> = getJson("/api/v1/accounts/devices")
    suspend fun listAlerts(): List<LoginAlertItem> = getJson("/api/v1/accounts/alerts")
    suspend fun ackAlert(id: String) { sendJson("POST", "/api/v1/accounts/alerts/$id/ack", "{}") }

    // AI & MCP
    suspend fun getAiConfig(): AiConfigResponse = getJson("/api/v1/ai/config")
    suspend fun fetchModels(baseUrlInput: String, apiKeyInput: String?): FetchModelsResponse {
        val body = buildJsonObject {
            put("base_url", baseUrlInput)
            if (!apiKeyInput.isNullOrBlank()) put("api_key", apiKeyInput)
        }.toString()
        return json.decodeFromString(sendJson("POST", "/api/v1/ai/models/fetch", body))
    }
    suspend fun saveAiConfig(baseUrlInput: String, model: String, apiKeyInput: String?): AiConfigResponse {
        val body = buildJsonObject {
            put("base_url", baseUrlInput); put("model", model)
            if (!apiKeyInput.isNullOrBlank()) put("api_key", apiKeyInput)
        }.toString()
        return json.decodeFromString(sendJson("POST", "/api/v1/ai/config", body))
    }
    suspend fun listAiTools(): AiToolsResponse = getJson("/api/v1/ai/tools")
    suspend fun listApprovals(): List<AiApprovalItem> = getJson("/api/v1/ai/approvals")
    suspend fun decideApproval(id: String, decision: String): String =
        sendJson("POST", "/api/v1/ai/approvals/$id/decision", buildJsonObject { put("decision", decision) }.toString())
    suspend fun listAudit(): List<AiAuditItem> = getJson("/api/v1/ai/audit?limit=30")
    suspend fun invokeTool(name: String, argsRawJson: String): String {
        val safeArgs = if (argsRawJson.isBlank()) "{}" else argsRawJson
        val body = "{\"arguments\":$safeArgs}"
        return sendJson("POST", "/api/v1/ai/tools/${URLEncoder.encode(name, "UTF-8")}/invoke", body)
    }
    suspend fun chatAi(message: String, history: List<AiHistoryMessage>): AiChatResponse {
        val body = buildJsonObject {
            put("message", message)
            put("history", json.decodeFromString<JsonArray>(json.encodeToString(history.takeLast(50))))
        }.toString()
        return json.decodeFromString(sendJson("POST", "/api/v1/ai/chat", body))
    }
    suspend fun generateReport(reportType: String): String =
        sendJson("POST", "/api/v1/ai/reports/generate", buildJsonObject {
            put("report_type", reportType); put("use_ai_summary", false); put("notify", false)
        }.toString())
    suspend fun mcpCall(method: String): String =
        sendJson("POST", "/api/v1/mcp", buildJsonObject {
            put("jsonrpc", "2.0"); put("id", 1); put("method", method)
        }.toString())
}
