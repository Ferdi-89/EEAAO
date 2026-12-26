package com.eeaao.app.core.data

import com.eeaao.app.AppContainer
import com.eeaao.app.core.network.ApiException
import com.eeaao.app.core.util.Formatters
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class WorkspaceUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLocalMode: Boolean = false,
    val lastSyncedLabel: String = "",
    val errorMessage: String? = null,
    val tasks: List<TaskItem> = emptyList(),
    val todos: List<TodoItem> = emptyList(),
    val alarms: List<AlarmItem> = emptyList(),
    val schedules: List<ScheduleItem> = emptyList(),
    val goals: List<GoalItem> = emptyList(),
    val notes: List<NoteItem> = emptyList(),
    val holidays: List<HolidayItem> = emptyList(),
    val geofences: List<GeofenceItem> = emptyList(),
    val approvals: List<AiApprovalItem> = emptyList(),
    val tools: List<AiToolItem> = emptyList(),
    val chatMessages: List<SavedChatMessage> = emptyList(),
) {
    val pendingApprovalCount: Int get() = approvals.count { it.status == "pending" }
    val openTaskCount: Int get() = tasks.count { it.status != "done" }
}

/**
 * Central reactive state holder for the EEAAO Android command center.
 * Preserves state across tab switches, supports full offline-first CRUD,
 * and seamlessly upgrades to live VPS sync when authenticated.
 */
class WorkspaceController(private val container: AppContainer) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(WorkspaceUiState())
    val state: StateFlow<WorkspaceUiState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var activeSession: SessionState = SessionState()
    private var wsSyncStarted = false

    init {
        startWsSyncListener()
    }

    private fun startWsSyncListener() {
        if (wsSyncStarted) return
        wsSyncStarted = true
        scope.launch {
            var lastRefreshMs = 0L
            container.ws.events.collect { raw ->
                if (!activeSession.isLocalMode && activeSession.token.isNotBlank() && raw.contains("planner.changed")) {
                    val now = System.currentTimeMillis()
                    if (now - lastRefreshMs > 600L) {
                        lastRefreshMs = now
                        delay(150L)
                        refreshAll(userInitiated = false)
                    }
                }
            }
        }
    }

    fun bindSession(session: SessionState) {
        val modeChanged = activeSession.isLocalMode != session.isLocalMode ||
            activeSession.token != session.token ||
            activeSession.serverUrl != session.serverUrl
        activeSession = session
        if (!session.isLoggedIn) return
        if (modeChanged || _state.value.isLoading) {
            loadFromCache(session.isLocalMode)
            if (!session.isLocalMode) {
                refreshAll(userInitiated = false)
            }
        }
    }

    private fun loadFromCache(isLocalMode: Boolean) {
        val snap = container.localStore.load()
        _state.update {
            withRollups(
                it.copy(
                    isLoading = !isLocalMode && snap.tasks.isEmpty() && snap.notes.isEmpty(),
                    isLocalMode = isLocalMode,
                    lastSyncedLabel = if (isLocalMode) "Mode lokal" else it.lastSyncedLabel,
                    tasks = snap.tasks,
                    todos = snap.todos,
                    alarms = snap.alarms,
                    schedules = snap.schedules,
                    goals = snap.goals,
                    notes = snap.notes,
                    holidays = snap.holidays,
                    geofences = snap.geofences,
                    chatMessages = snap.chatHistory,
                )
            )
        }
    }

    private fun persistSnapshot() {
        val s = _state.value
        scope.launch(Dispatchers.IO) {
            container.localStore.save(
                LocalWorkspaceSnapshot(
                    tasks = s.tasks,
                    todos = s.todos,
                    alarms = s.alarms,
                    schedules = s.schedules,
                    goals = s.goals,
                    notes = s.notes,
                    holidays = s.holidays,
                    geofences = s.geofences,
                    chatHistory = s.chatMessages.takeLast(60),
                )
            )
        }
    }

    fun emitMessage(msg: String) {
        _messages.tryEmit(msg)
    }

    fun refreshAll(userInitiated: Boolean = true) {
        if (activeSession.isLocalMode) {
            loadFromCache(true)
            if (userInitiated) emitMessage("Data lokal dimuat ulang")
            return
        }
        if (activeSession.token.isBlank()) return
        scope.launch {
            _state.update {
                it.copy(
                    isRefreshing = userInitiated,
                    isLoading = it.tasks.isEmpty() && it.schedules.isEmpty() && it.notes.isEmpty(),
                    errorMessage = null
                )
            }
            val failed = mutableListOf<Pair<String, Throwable>>()
            coroutineScope {
                val tk = async { runCatching { container.api.listTasks() } }
                val td = async { runCatching { container.api.listTodos() } }
                val al = async { runCatching { container.api.listAlarms() } }
                val sc = async { runCatching { container.api.listSchedules() } }
                val gl = async { runCatching { container.api.listGoals() } }
                val nt = async { runCatching { container.api.listNotes() } }
                val hl = async { runCatching { container.api.listHolidays() } }
                val gf = async { runCatching { container.api.listGeofences() } }
                val ap = async { runCatching { container.api.listApprovals() } }
                val tl = async { runCatching { container.api.listAiTools().tools } }

                val rTk = tk.await(); val rTd = td.await(); val rAl = al.await()
                val rSc = sc.await(); val rGl = gl.await(); val rNt = nt.await()
                val rHl = hl.await(); val rGf = gf.await(); val rAp = ap.await(); val rTl = tl.await()

                _state.update { cur ->
                    val nextTasks = rTk.getOrElse { failed.add("tugas" to it); cur.tasks }
                    val nextTodos = rTd.getOrElse { failed.add("todo" to it); cur.todos }
                    val nextAlarms = rAl.getOrElse { failed.add("alarm" to it); cur.alarms }
                    val nextSchedules = rSc.getOrElse { failed.add("jadwal" to it); cur.schedules }
                    val nextGoals = rGl.getOrElse { failed.add("target" to it); cur.goals }
                    val nextNotes = rNt.getOrElse { failed.add("catatan" to it); cur.notes }
                    cur.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLocalMode = false,
                        lastSyncedLabel = if (failed.size < 6) Formatters.shortTime(java.time.Instant.now().toString()) else cur.lastSyncedLabel,
                        tasks = nextTasks,
                        todos = nextTodos,
                        alarms = nextAlarms,
                        schedules = nextSchedules,
                        goals = nextGoals,
                        notes = nextNotes,
                        holidays = rHl.getOrElse { cur.holidays },
                        geofences = rGf.getOrElse { cur.geofences },
                        approvals = rAp.getOrElse { cur.approvals },
                        tools = rTl.getOrElse { cur.tools },
                        errorMessage = if (failed.isEmpty()) null else describeLoadError(failed),
                    )
                }
            }
            persistSnapshot()
            if (userInitiated) {
                if (failed.isEmpty()) emitMessage("Tersinkron dengan server")
                else emitMessage(describeLoadError(failed))
            }
        }
    }

    private fun describeLoadError(errors: List<Pair<String, Throwable>>): String {
        val names = errors.joinToString { it.first }
        val api401 = errors.firstOrNull { (it.second as? ApiException)?.statusCode == 401 }
        if (api401 != null) {
            return "Sesi login kedaluwarsa (HTTP 401). Buka Pengaturan lalu masuk ulang."
        }
        val firstErr = errors.first().second
        val host = runCatching { URI(activeSession.serverUrl).host }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: activeSession.serverUrl
        return when (firstErr) {
            is UnknownHostException, is ConnectException, is SocketTimeoutException ->
                "Tidak bisa menghubungi $host. Periksa internet, Mode Pesawat, atau URL di Pengaturan."
            is SSLException ->
                "Koneksi HTTPS ke $host gagal (SSL). Periksa URL tunnel Cloudflare."
            is IOException ->
                "Jaringan terputus ke $host: ${firstErr.message?.take(60) ?: firstErr.javaClass.simpleName}"
            is ApiException ->
                "Gagal memuat ($names): HTTP ${firstErr.statusCode} · ${firstErr.message}"
            is SerializationException ->
                "Format data server tidak cocok ($names): ${firstErr.message?.take(70) ?: "JSON error"}"
            else ->
                "Sebagian belum termuat ($names): ${firstErr.message?.take(70) ?: firstErr.javaClass.simpleName}"
        }
    }

    // ---- TASKS ----
    fun addTask(title: String, priority: String, dueAt: String? = null, description: String = "", tags: String = "", goalId: String? = null) = mutate("Tugas ditambahkan") {
        val cleanGid = goalId?.takeIf { it.isNotBlank() }
        if (activeSession.isLocalMode) {
            val item = TaskItem(LocalWorkspaceStore.newId("task"), title, description, priority, "pending", dueAt, tags, cleanGid, "local")
            _state.update { withRollups(it.copy(tasks = listOf(item) + it.tasks)) }
        } else {
            container.api.createTask(title, priority, dueAt, description, tags, cleanGid)
            val list = container.api.listTasks()
            val goals = container.api.listGoals()
            _state.update { it.copy(tasks = list, goals = goals) }
        }
    }

    fun toggleTask(task: TaskItem) = mutate(if (task.status == "done") "Tugas dibuka kembali" else "Tugas selesai") {
        val next = if (task.status == "done") "pending" else "done"
        _state.update { s -> withRollups(s.copy(tasks = s.tasks.map { if (it.id == task.id) it.copy(status = next) else it })) }
        if (!activeSession.isLocalMode) {
            container.api.updateTaskStatus(task.id, next)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun setTaskStatus(task: TaskItem, status: String) = mutate("Status tugas diperbarui") {
        _state.update { s -> withRollups(s.copy(tasks = s.tasks.map { if (it.id == task.id) it.copy(status = status) else it })) }
        if (!activeSession.isLocalMode) {
            container.api.updateTaskStatus(task.id, status)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun editTask(id: String, title: String, priority: String, status: String, dueAt: String?, description: String = "", tags: String = "", goalId: String? = null) = mutate("Tugas diperbarui") {
        val cleanGid = goalId?.takeIf { it.isNotBlank() }
        if (activeSession.isLocalMode) {
            _state.update { s ->
                withRollups(s.copy(tasks = s.tasks.map {
                    if (it.id == id) it.copy(title = title, description = description, priority = priority, status = status, dueAt = dueAt, tags = tags, goalId = goalId?.let { g -> g.ifBlank { null } } ?: it.goalId) else it
                }))
            }
        } else {
            container.api.updateTask(id, title, priority, status, dueAt, description, tags, goalId)
            _state.update { it.copy(tasks = container.api.listTasks(), goals = container.api.listGoals()) }
        }
    }

    fun deleteTask(id: String) = mutate("Tugas dihapus") {
        val backup = _state.value.tasks
        _state.update { s -> withRollups(s.copy(tasks = s.tasks.filterNot { it.id == id })) }
        if (!activeSession.isLocalMode) {
            runCatching { container.api.deleteTask(id) }.onFailure {
                _state.update { s -> withRollups(s.copy(tasks = backup)) }
                throw it
            }
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    // ---- TODOS ----
    fun addTodo(title: String, dueAt: String? = null, goalId: String? = null) = mutate("Checklist ditambahkan") {
        val cleanGid = goalId?.takeIf { it.isNotBlank() }
        if (activeSession.isLocalMode) {
            val item = TodoItem(LocalWorkspaceStore.newId("todo"), title, false, dueAt, cleanGid)
            _state.update { withRollups(it.copy(todos = listOf(item) + it.todos)) }
        } else {
            container.api.createTodo(title, dueAt, cleanGid)
            _state.update { it.copy(todos = container.api.listTodos(), goals = container.api.listGoals()) }
        }
    }

    fun toggleTodo(todo: TodoItem) = mutate(if (todo.done) "Ditandai belum selesai" else "Selesai") {
        val next = !todo.done
        _state.update { s -> withRollups(s.copy(todos = s.todos.map { if (it.id == todo.id) it.copy(done = next) else it })) }
        if (!activeSession.isLocalMode) {
            container.api.toggleTodo(todo.id, next)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun deleteTodo(id: String) = mutate("Todo dihapus") {
        _state.update { s -> withRollups(s.copy(todos = s.todos.filterNot { it.id == id })) }
        if (!activeSession.isLocalMode) {
            container.api.deleteTodo(id)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun editTodoTitle(id: String, title: String) = mutate("Todo diperbarui") {
        _state.update { s -> s.copy(todos = s.todos.map { if (it.id == id) it.copy(title = title) else it }) }
        if (!activeSession.isLocalMode) container.api.updateTodoTitle(id, title)
    }

    fun clearDoneTodos() = mutate("Todo selesai dibersihkan") {
        val toRemove = _state.value.todos.filter { it.done }
        _state.update { s -> withRollups(s.copy(todos = s.todos.filterNot { it.done })) }
        if (!activeSession.isLocalMode) {
            toRemove.forEach { runCatching { container.api.deleteTodo(it.id) } }
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun clearDoneTasks() = mutate("Tugas selesai dibersihkan") {
        val toRemove = _state.value.tasks.filter { it.status == "done" }
        _state.update { s -> withRollups(s.copy(tasks = s.tasks.filterNot { it.status == "done" })) }
        if (!activeSession.isLocalMode) {
            toRemove.forEach { runCatching { container.api.deleteTask(it.id) } }
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun completeAllOpenTodos() = mutate("Semua todo ditandai selesai") {
        val open = _state.value.todos.filter { !it.done }
        _state.update { s -> withRollups(s.copy(todos = s.todos.map { it.copy(done = true) })) }
        if (!activeSession.isLocalMode) {
            open.forEach { runCatching { container.api.toggleTodo(it.id, true) } }
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    // ---- ALARMS ----
    fun addAlarm(title: String, triggerAtIso: String, rrule: String? = null, goalId: String? = null) = mutate("Alarm dibuat") {
        val cleanGid = goalId?.takeIf { it.isNotBlank() }
        if (activeSession.isLocalMode) {
            val item = AlarmItem(LocalWorkspaceStore.newId("alm"), title, triggerAtIso, rrule, true, cleanGid)
            _state.update { withRollups(it.copy(alarms = (it.alarms + item).sortedBy { a -> a.triggerAt })) }
        } else {
            container.api.createAlarm(title, triggerAtIso, rrule, cleanGid)
            _state.update { it.copy(alarms = container.api.listAlarms(), goals = container.api.listGoals()) }
        }
    }

    fun editAlarm(id: String, title: String, triggerAtIso: String, rrule: String?, enabled: Boolean, goalId: String? = null) = mutate("Alarm diperbarui") {
        _state.update { s ->
            withRollups(s.copy(alarms = s.alarms.map {
                if (it.id == id) it.copy(title = title, triggerAt = triggerAtIso, rrule = rrule, enabled = enabled, goalId = goalId?.let { g -> g.ifBlank { null } } ?: it.goalId) else it
            }.sortedBy { it.triggerAt }))
        }
        if (!activeSession.isLocalMode) {
            container.api.updateAlarm(id, title, triggerAtIso, rrule, enabled, goalId)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun toggleAlarm(alarm: AlarmItem, enabled: Boolean) = mutate(if (enabled) "Alarm aktif" else "Alarm nonaktif") {
        _state.update { s -> withRollups(s.copy(alarms = s.alarms.map { if (it.id == alarm.id) it.copy(enabled = enabled) else it })) }
        if (!activeSession.isLocalMode) {
            container.api.toggleAlarm(alarm.id, enabled)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun snoozeAlarm(alarm: AlarmItem, minutes: Int = 5) = mutate("Ditunda $minutes menit") {
        val next = java.time.Instant.now().plusSeconds(minutes * 60L).toString()
        _state.update { s ->
            withRollups(s.copy(alarms = s.alarms.map {
                if (it.id == alarm.id) it.copy(triggerAt = next, enabled = true) else it
            }.sortedBy { it.triggerAt }))
        }
        if (!activeSession.isLocalMode) container.api.snoozeAlarm(alarm.id, minutes)
    }

    fun ringAlarm(alarm: AlarmItem) = mutate("Tes dering alarm dikirim") {
        if (activeSession.isLocalMode) {
            emitMessage("Tes alarm lokal: ${alarm.title}")
        } else {
            container.api.ringAlarm(alarm.id)
        }
    }

    fun setAllAlarmsEnabled(enabled: Boolean) = mutate(if (enabled) "Semua alarm aktif" else "Semua alarm nonaktif") {
        val targets = _state.value.alarms.filter { it.enabled != enabled }
        _state.update { s -> withRollups(s.copy(alarms = s.alarms.map { it.copy(enabled = enabled) })) }
        if (!activeSession.isLocalMode) {
            targets.forEach { runCatching { container.api.toggleAlarm(it.id, enabled) } }
        }
    }

    fun deleteAlarm(id: String) = mutate("Alarm dihapus") {
        _state.update { s -> withRollups(s.copy(alarms = s.alarms.filterNot { it.id == id })) }
        if (!activeSession.isLocalMode) {
            container.api.deleteAlarm(id)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    // ---- SCHEDULES ----
    fun addSchedule(title: String, startIso: String, endIso: String, rrule: String? = null, description: String = "", goalId: String? = null) = mutate("Jadwal disimpan") {
        val cleanGid = goalId?.takeIf { it.isNotBlank() }
        if (activeSession.isLocalMode) {
            val item = ScheduleItem(LocalWorkspaceStore.newId("sch"), title, description, startIso, endIso, rrule, cleanGid, "local")
            _state.update { withRollups(it.copy(schedules = (it.schedules + item).sortedBy { sc -> sc.startAt })) }
        } else {
            container.api.createSchedule(title, startIso, endIso, rrule, description, cleanGid)
            _state.update { it.copy(schedules = container.api.listSchedules(), goals = container.api.listGoals()) }
        }
    }

    fun editSchedule(id: String, title: String, startIso: String, endIso: String?, rrule: String?, description: String = "", goalId: String? = null) = mutate("Jadwal diperbarui") {
        _state.update { s ->
            withRollups(s.copy(schedules = s.schedules.map {
                if (it.id == id) it.copy(title = title, description = description, startAt = startIso, endAt = endIso, rrule = rrule, goalId = goalId?.let { g -> g.ifBlank { null } } ?: it.goalId) else it
            }.sortedBy { it.startAt }))
        }
        if (!activeSession.isLocalMode) {
            container.api.updateSchedule(id, title, startIso, endIso, rrule, description, goalId)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun deleteSchedule(id: String) = mutate("Jadwal dihapus") {
        _state.update { s -> withRollups(s.copy(schedules = s.schedules.filterNot { it.id == id })) }
        if (!activeSession.isLocalMode) {
            container.api.deleteSchedule(id)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    // ---- HOLIDAYS ----
    fun addHoliday(date: String, name: String) = mutate("Hari libur ditambahkan") {
        if (activeSession.isLocalMode) {
            val item = HolidayItem(LocalWorkspaceStore.newId("hol"), date, name, "ID", true, "manual")
            _state.update { it.copy(holidays = (it.holidays + item).sortedBy { h -> h.date }) }
        } else {
            container.api.createHoliday(date, name)
            _state.update { it.copy(holidays = container.api.listHolidays()) }
        }
    }

    fun deleteHoliday(id: String) = mutate("Hari libur dihapus") {
        _state.update { s -> s.copy(holidays = s.holidays.filterNot { it.id == id }) }
        if (!activeSession.isLocalMode) container.api.deleteHoliday(id)
    }

    // ---- GOALS (Notion-style Target hubs) ----
    fun addGoal(
        title: String,
        target: Double = 10.0,
        unit: String = "item",
        description: String = "",
        deadline: String? = null,
        status: String = "active",
        priority: String = "medium",
        category: String = "umum",
        progressMode: String = "auto",
    ) = mutate("Target dibuat") {
        val safeTarget = target.coerceAtLeast(1.0)
        if (activeSession.isLocalMode) {
            val item = GoalItem(
                id = LocalWorkspaceStore.newId("goal"),
                title = title,
                description = description,
                status = status,
                priority = priority,
                category = category,
                progressMode = progressMode,
                targetValue = safeTarget,
                unit = unit.ifBlank { "item" },
                deadline = deadline,
            )
            _state.update { withRollups(it.copy(goals = listOf(item) + it.goals)) }
        } else {
            container.api.createGoal(title, safeTarget, unit.ifBlank { "item" }, description, deadline, status, priority, category, progressMode)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun editGoal(
        id: String,
        title: String,
        description: String,
        currentValue: Double,
        targetValue: Double,
        unit: String,
        deadline: String?,
        status: String = "active",
        priority: String = "medium",
        category: String = "umum",
        progressMode: String = "auto",
    ) = mutate("Target diperbarui") {
        val safeTarget = targetValue.coerceAtLeast(1.0)
        val clamped = currentValue.coerceAtLeast(0.0)
        _state.update { s ->
            withRollups(s.copy(goals = s.goals.map {
                if (it.id == id) it.copy(
                    title = title, description = description, status = status, priority = priority,
                    category = category, progressMode = progressMode, currentValue = clamped,
                    targetValue = safeTarget, unit = unit, deadline = deadline
                ) else it
            }))
        }
        if (!activeSession.isLocalMode) {
            container.api.updateGoalFull(id, title, description, clamped, safeTarget, unit, deadline, status, priority, category, progressMode)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun updateGoalValue(goal: GoalItem, newValue: Double) = mutate("Progres target diperbarui") {
        val clamped = newValue.coerceAtLeast(0.0)
        _state.update { s ->
            withRollups(s.copy(goals = s.goals.map {
                if (it.id == goal.id) it.copy(currentValue = clamped) else it
            }))
        }
        if (!activeSession.isLocalMode) {
            container.api.updateGoal(goal.id, clamped)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun linkItemToGoal(resource: String, itemId: String, goalId: String) = mutate(
        if (goalId.isBlank()) "Item dilepas dari target" else "Item ditambahkan ke target"
    ) {
        val clean = goalId.ifBlank { null }
        _state.update { s ->
            withRollups(
                when (resource) {
                    "todos" -> s.copy(todos = s.todos.map { if (it.id == itemId) it.copy(goalId = clean) else it })
                    "tasks" -> s.copy(tasks = s.tasks.map { if (it.id == itemId) it.copy(goalId = clean) else it })
                    "schedules" -> s.copy(schedules = s.schedules.map { if (it.id == itemId) it.copy(goalId = clean) else it })
                    "alarms" -> s.copy(alarms = s.alarms.map { if (it.id == itemId) it.copy(goalId = clean) else it })
                    "notes" -> s.copy(notes = s.notes.map { if (it.id == itemId) it.copy(goalId = clean) else it })
                    else -> s
                }
            )
        }
        if (!activeSession.isLocalMode) {
            container.api.setItemGoalLink(resource, itemId, goalId)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun deleteGoal(id: String, cascade: Boolean = false) = mutate(
        if (cascade) "Target & seluruh item terkait dihapus" else "Target dihapus (item dilepas)"
    ) {
        _state.update { s ->
            val nextGoals = s.goals.filterNot { it.id == id }
            if (cascade) {
                s.copy(
                    goals = nextGoals,
                    todos = s.todos.filterNot { it.goalId == id },
                    tasks = s.tasks.filterNot { it.goalId == id },
                    schedules = s.schedules.filterNot { it.goalId == id },
                    alarms = s.alarms.filterNot { it.goalId == id },
                    notes = s.notes.filterNot { it.goalId == id },
                )
            } else {
                s.copy(
                    goals = nextGoals,
                    todos = s.todos.map { if (it.goalId == id) it.copy(goalId = null) else it },
                    tasks = s.tasks.map { if (it.goalId == id) it.copy(goalId = null) else it },
                    schedules = s.schedules.map { if (it.goalId == id) it.copy(goalId = null) else it },
                    alarms = s.alarms.map { if (it.goalId == id) it.copy(goalId = null) else it },
                    notes = s.notes.map { if (it.goalId == id) it.copy(goalId = null) else it },
                )
            }
        }
        if (!activeSession.isLocalMode) container.api.deleteGoal(id, cascade)
    }

    // ---- NOTES ----
    fun addNote(title: String, body: String, tags: String, pinned: Boolean = false, goalId: String? = null) = mutate("Catatan disimpan") {
        val now = java.time.Instant.now().toString()
        val cleanGid = goalId?.takeIf { it.isNotBlank() }
        if (activeSession.isLocalMode) {
            val item = NoteItem(LocalWorkspaceStore.newId("note"), title, body, tags, pinned, cleanGid, now)
            _state.update { withRollups(it.copy(notes = (listOf(item) + it.notes).sortedByDescending { n -> n.pinned })) }
        } else {
            container.api.createNote(title, body, tags, pinned, cleanGid)
            _state.update { it.copy(notes = container.api.listNotes(), goals = container.api.listGoals()) }
        }
    }

    fun updateNote(id: String, title: String, body: String, tags: String, pinned: Boolean? = null, goalId: String? = null) = mutate("Catatan diperbarui") {
        val now = java.time.Instant.now().toString()
        if (activeSession.isLocalMode) {
            _state.update { s ->
                withRollups(s.copy(notes = s.notes.map {
                    if (it.id == id) it.copy(title = title, body = body, tags = tags, pinned = pinned ?: it.pinned, goalId = goalId?.let { g -> g.ifBlank { null } } ?: it.goalId, updatedAt = now) else it
                }.sortedByDescending { it.pinned }))
            }
        } else {
            container.api.updateNote(id, title, body, tags, pinned, goalId)
            _state.update { it.copy(notes = container.api.listNotes(), goals = container.api.listGoals()) }
        }
    }

    fun toggleNotePin(note: NoteItem) = mutate(if (note.pinned) "Pin dilepas" else "Catatan disematkan") {
        val next = !note.pinned
        _state.update { s ->
            s.copy(notes = s.notes.map {
                if (it.id == note.id) it.copy(pinned = next) else it
            }.sortedByDescending { it.pinned })
        }
        if (!activeSession.isLocalMode) container.api.toggleNotePin(note.id, next)
    }

    fun deleteNote(id: String) = mutate("Catatan dihapus") {
        _state.update { s -> withRollups(s.copy(notes = s.notes.filterNot { it.id == id })) }
        if (!activeSession.isLocalMode) {
            container.api.deleteNote(id)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    private fun withRollups(s: WorkspaceUiState): WorkspaceUiState {
        val today = java.time.LocalDate.now()
        val updatedGoals = s.goals.map { g ->
            val gTodos = s.todos.filter { it.goalId == g.id }
            val gTasks = s.tasks.filter { it.goalId == g.id }
            val gSch = s.schedules.count { it.goalId == g.id }
            val gAlm = s.alarms.filter { it.goalId == g.id }
            val gNotes = s.notes.count { it.goalId == g.id }
            val tdDone = gTodos.count { it.done }
            val tkDone = gTasks.count { it.status == "done" }
            val tkProg = gTasks.count { it.status == "in_progress" }
            val ckTot = gTodos.size + gTasks.size
            val ckDone = tdDone + tkDone
            val pct = if (g.progressMode == "auto" && ckTot > 0) {
                (ckDone.toDouble() / ckTot.toDouble() * 100.0).coerceIn(0.0, 100.0)
            } else {
                (g.currentValue / g.targetValue.coerceAtLeast(1.0) * 100.0).coerceIn(0.0, 100.0)
            }
            val daysRem = g.deadline?.take(10)?.let { runCatching { java.time.temporal.ChronoUnit.DAYS.between(today, java.time.LocalDate.parse(it)) }.getOrNull() }
            val overdue = daysRem != null && daysRem < 0 && pct < 100.0
            val health = when {
                pct >= 100.0 -> "completed"
                overdue -> "overdue"
                daysRem != null && daysRem <= 3 && pct < 70.0 -> "at_risk"
                pct > 0.0 -> "on_track"
                else -> "not_started"
            }
            g.copy(
                progressPct = pct,
                daysRemaining = daysRem,
                isOverdue = overdue,
                health = health,
                todosTotal = gTodos.size,
                todosDone = tdDone,
                tasksTotal = gTasks.size,
                tasksDone = tkDone,
                tasksInProgress = tkProg,
                checklistTotal = ckTot,
                checklistDone = ckDone,
                schedulesCount = gSch,
                alarmsCount = gAlm.size,
                alarmsActiveCount = gAlm.count { it.enabled },
                notesCount = gNotes,
            )
        }
        return s.copy(goals = updatedGoals)
    }

    // ---- GEOFENCES ----
    fun addGeofence(name: String, lat: Double, lon: Double, radiusM: Double) = mutate("Geofence ditambahkan") {
        if (activeSession.isLocalMode) {
            val item = GeofenceItem(LocalWorkspaceStore.newId("gf"), name, null, lat, lon, radiusM)
            _state.update { it.copy(geofences = it.geofences + item) }
        } else {
            container.api.createGeofence(name, lat, lon, radiusM)
            _state.update { it.copy(geofences = container.api.listGeofences()) }
        }
    }

    fun deleteGeofence(id: String) = mutate("Geofence dihapus") {
        _state.update { s -> s.copy(geofences = s.geofences.filterNot { it.id == id }) }
        if (!activeSession.isLocalMode) container.api.deleteGeofence(id)
    }

    // ---- SYNC ----
    fun syncExternal(kind: String) = mutate("Sinkronisasi $kind diproses") {
        if (activeSession.isLocalMode) {
            emitMessage("Sinkronisasi $kind memerlukan koneksi ke server VPS")
            return@mutate
        }
        when (kind) {
            "Libur Nasional" -> {
                container.api.syncHolidays()
                _state.update { it.copy(holidays = container.api.listHolidays()) }
            }
            "Google Calendar" -> container.api.syncGoogleCal()
            "Notion" -> container.api.syncNotion()
        }
    }

    // ---- APPROVALS ----
    fun decideApproval(id: String, decision: String) = mutate(
        if (decision == "approve") "Aksi AI disetujui" else "Aksi AI ditolak"
    ) {
        container.api.decideApproval(id, decision)
        _state.update { it.copy(approvals = container.api.listApprovals()) }
    }

    // ---- CHAT ----
    fun appendChat(msg: SavedChatMessage) {
        _state.update { it.copy(chatMessages = (it.chatMessages + msg).takeLast(60)) }
        persistSnapshot()
    }

    fun clearChat() {
        _state.update { it.copy(chatMessages = emptyList()) }
        persistSnapshot()
    }

    fun answerLocally(prompt: String): String {
        val s = _state.value
        val q = prompt.lowercase()
        val open = s.tasks.filter { it.status != "done" }
        return when {
            q.contains("tugas") || q.contains("agenda") || q.contains("ringkas") -> buildString {
                appendLine("**Ringkasan Mode Lokal**")
                appendLine("• Tugas terbuka: **${open.size}** dari ${s.tasks.size}")
                open.take(4).forEach { appendLine("  - ${it.title} (${it.priority})") }
                appendLine("• Alarm aktif: **${s.alarms.count { it.enabled }}**")
                appendLine("• Target: **${s.goals.size}** · Catatan: **${s.notes.size}**")
                append("\nHubungkan VPS di **Pengaturan → Masuk ke Server** untuk mengaktifkan LLM penuh.")
            }
            q.contains("alarm") -> buildString {
                appendLine("**Alarm Aktif (${s.alarms.count { it.enabled }})**")
                if (s.alarms.isEmpty()) append("Belum ada alarm tersimpan.")
                s.alarms.forEach { appendLine("• ${it.title} — ${Formatters.shortTime(it.triggerAt)}") }
            }
            q.contains("libur") -> buildString {
                appendLine("**Hari Libur Tersimpan**")
                if (s.holidays.isEmpty()) append("Belum ada data hari libur.")
                s.holidays.forEach { appendLine("• ${it.date} — ${it.name}") }
            }
            else -> "Anda sedang berada di **Mode Lokal (Offline)**.\n\nSaya bisa meringkas **tugas**, **alarm**, atau **hari libur** lokal sekarang. Untuk percakapan AI penuh, MCP, dan kontrol perangkat jarak jauh, sambungkan server VPS HTTPS Cloudflare Tunnel lewat **Pengaturan → Masuk ke Server**."
        }
    }

    private fun mutate(successMsg: String, block: suspend () -> Unit) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { block() }
            }.onSuccess {
                persistSnapshot()
                emitMessage(successMsg)
            }.onFailure { err ->
                emitMessage("Gagal: ${err.message ?: "kesalahan jaringan"}")
            }
        }
    }
}
