package com.eeaao.app.core.data

import com.eeaao.app.AppContainer
import com.eeaao.app.core.util.Formatters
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
            val failed = mutableListOf<String>()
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
                    cur.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLocalMode = false,
                        lastSyncedLabel = Formatters.shortTime(java.time.Instant.now().toString()),
                        tasks = rTk.getOrElse { failed.add("tugas"); cur.tasks },
                        todos = rTd.getOrElse { failed.add("todo"); cur.todos },
                        alarms = rAl.getOrElse { failed.add("alarm"); cur.alarms },
                        schedules = rSc.getOrElse { failed.add("jadwal"); cur.schedules },
                        goals = rGl.getOrElse { failed.add("target"); cur.goals },
                        notes = rNt.getOrElse { failed.add("catatan"); cur.notes },
                        holidays = rHl.getOrElse { cur.holidays },
                        geofences = rGf.getOrElse { cur.geofences },
                        approvals = rAp.getOrElse { cur.approvals },
                        tools = rTl.getOrElse { cur.tools },
                        errorMessage = if (failed.isEmpty()) null else "Sebagian belum termuat: ${failed.joinToString()}",
                    )
                }
            }
            persistSnapshot()
            if (userInitiated && failed.isEmpty()) emitMessage("Tersinkron dengan server")
        }
    }

    // ---- TASKS ----
    fun addTask(title: String, priority: String, dueAt: String? = null, description: String = "", tags: String = "") = mutate("Tugas ditambahkan") {
        if (activeSession.isLocalMode) {
            val item = TaskItem(LocalWorkspaceStore.newId("task"), title, description, priority, "pending", dueAt, tags, "local")
            _state.update { it.copy(tasks = listOf(item) + it.tasks) }
        } else {
            container.api.createTask(title, priority, dueAt, description, tags)
            val list = container.api.listTasks()
            _state.update { it.copy(tasks = list) }
        }
    }

    fun toggleTask(task: TaskItem) = mutate(if (task.status == "done") "Tugas dibuka kembali" else "Tugas selesai") {
        val next = if (task.status == "done") "pending" else "done"
        _state.update { s -> s.copy(tasks = s.tasks.map { if (it.id == task.id) it.copy(status = next) else it }) }
        if (!activeSession.isLocalMode) {
            container.api.updateTaskStatus(task.id, next)
        }
    }

    fun setTaskStatus(task: TaskItem, status: String) = mutate("Status tugas diperbarui") {
        _state.update { s -> s.copy(tasks = s.tasks.map { if (it.id == task.id) it.copy(status = status) else it }) }
        if (!activeSession.isLocalMode) container.api.updateTaskStatus(task.id, status)
    }

    fun editTask(id: String, title: String, priority: String, status: String, dueAt: String?, description: String = "", tags: String = "") = mutate("Tugas diperbarui") {
        if (activeSession.isLocalMode) {
            _state.update { s ->
                s.copy(tasks = s.tasks.map {
                    if (it.id == id) it.copy(title = title, description = description, priority = priority, status = status, dueAt = dueAt, tags = tags) else it
                })
            }
        } else {
            container.api.updateTask(id, title, priority, status, dueAt, description, tags)
            _state.update { it.copy(tasks = container.api.listTasks()) }
        }
    }

    fun deleteTask(id: String) = mutate("Tugas dihapus") {
        val backup = _state.value.tasks
        _state.update { s -> s.copy(tasks = s.tasks.filterNot { it.id == id }) }
        if (!activeSession.isLocalMode) {
            runCatching { container.api.deleteTask(id) }.onFailure {
                _state.update { s -> s.copy(tasks = backup) }
                throw it
            }
        }
    }

    // ---- TODOS ----
    fun addTodo(title: String) = mutate("Daftar cek ditambahkan") {
        if (activeSession.isLocalMode) {
            val item = TodoItem(LocalWorkspaceStore.newId("todo"), title, false)
            _state.update { it.copy(todos = listOf(item) + it.todos) }
        } else {
            container.api.createTodo(title)
            _state.update { it.copy(todos = container.api.listTodos()) }
        }
    }

    fun toggleTodo(todo: TodoItem) = mutate(if (todo.done) "Ditandai belum selesai" else "Selesai") {
        val next = !todo.done
        _state.update { s -> s.copy(todos = s.todos.map { if (it.id == todo.id) it.copy(done = next) else it }) }
        if (!activeSession.isLocalMode) container.api.toggleTodo(todo.id, next)
    }

    fun deleteTodo(id: String) = mutate("Todo dihapus") {
        _state.update { s -> s.copy(todos = s.todos.filterNot { it.id == id }) }
        if (!activeSession.isLocalMode) container.api.deleteTodo(id)
    }

    fun editTodoTitle(id: String, title: String) = mutate("Todo diperbarui") {
        _state.update { s -> s.copy(todos = s.todos.map { if (it.id == id) it.copy(title = title) else it }) }
        if (!activeSession.isLocalMode) container.api.updateTodoTitle(id, title)
    }

    fun clearDoneTodos() = mutate("Todo selesai dibersihkan") {
        val toRemove = _state.value.todos.filter { it.done }
        _state.update { s -> s.copy(todos = s.todos.filterNot { it.done }) }
        if (!activeSession.isLocalMode) {
            toRemove.forEach { runCatching { container.api.deleteTodo(it.id) } }
        }
    }

    fun clearDoneTasks() = mutate("Tugas selesai dibersihkan") {
        val toRemove = _state.value.tasks.filter { it.status == "done" }
        _state.update { s -> s.copy(tasks = s.tasks.filterNot { it.status == "done" }) }
        if (!activeSession.isLocalMode) {
            toRemove.forEach { runCatching { container.api.deleteTask(it.id) } }
        }
    }

    fun completeAllOpenTodos() = mutate("Semua todo ditandai selesai") {
        val open = _state.value.todos.filter { !it.done }
        _state.update { s -> s.copy(todos = s.todos.map { it.copy(done = true) }) }
        if (!activeSession.isLocalMode) {
            open.forEach { runCatching { container.api.toggleTodo(it.id, true) } }
        }
    }

    // ---- ALARMS ----
    fun addAlarm(title: String, triggerAtIso: String, rrule: String? = null) = mutate("Alarm dibuat") {
        if (activeSession.isLocalMode) {
            val item = AlarmItem(LocalWorkspaceStore.newId("alm"), title, triggerAtIso, rrule, true)
            _state.update { it.copy(alarms = (it.alarms + item).sortedBy { a -> a.triggerAt }) }
        } else {
            container.api.createAlarm(title, triggerAtIso, rrule)
            _state.update { it.copy(alarms = container.api.listAlarms()) }
        }
    }

    fun editAlarm(id: String, title: String, triggerAtIso: String, rrule: String?, enabled: Boolean) = mutate("Alarm diperbarui") {
        _state.update { s ->
            s.copy(alarms = s.alarms.map {
                if (it.id == id) it.copy(title = title, triggerAt = triggerAtIso, rrule = rrule, enabled = enabled) else it
            }.sortedBy { it.triggerAt })
        }
        if (!activeSession.isLocalMode) container.api.updateAlarm(id, title, triggerAtIso, rrule, enabled)
    }

    fun toggleAlarm(alarm: AlarmItem, enabled: Boolean) = mutate(if (enabled) "Alarm aktif" else "Alarm nonaktif") {
        _state.update { s -> s.copy(alarms = s.alarms.map { if (it.id == alarm.id) it.copy(enabled = enabled) else it }) }
        if (!activeSession.isLocalMode) container.api.toggleAlarm(alarm.id, enabled)
    }

    fun snoozeAlarm(alarm: AlarmItem, minutes: Int = 5) = mutate("Ditunda $minutes menit") {
        val next = java.time.Instant.now().plusSeconds(minutes * 60L).toString()
        _state.update { s ->
            s.copy(alarms = s.alarms.map {
                if (it.id == alarm.id) it.copy(triggerAt = next, enabled = true) else it
            }.sortedBy { it.triggerAt })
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
        _state.update { s -> s.copy(alarms = s.alarms.map { it.copy(enabled = enabled) }) }
        if (!activeSession.isLocalMode) {
            targets.forEach { runCatching { container.api.toggleAlarm(it.id, enabled) } }
        }
    }

    fun deleteAlarm(id: String) = mutate("Alarm dihapus") {
        _state.update { s -> s.copy(alarms = s.alarms.filterNot { it.id == id }) }
        if (!activeSession.isLocalMode) container.api.deleteAlarm(id)
    }

    // ---- SCHEDULES ----
    fun addSchedule(title: String, startIso: String, endIso: String, rrule: String? = null, description: String = "") = mutate("Jadwal disimpan") {
        if (activeSession.isLocalMode) {
            val item = ScheduleItem(LocalWorkspaceStore.newId("sch"), title, description, startIso, endIso, rrule, "local")
            _state.update { it.copy(schedules = (it.schedules + item).sortedBy { sc -> sc.startAt }) }
        } else {
            container.api.createSchedule(title, startIso, endIso, rrule, description)
            _state.update { it.copy(schedules = container.api.listSchedules()) }
        }
    }

    fun editSchedule(id: String, title: String, startIso: String, endIso: String?, rrule: String?, description: String = "") = mutate("Jadwal diperbarui") {
        _state.update { s ->
            s.copy(schedules = s.schedules.map {
                if (it.id == id) it.copy(title = title, description = description, startAt = startIso, endAt = endIso, rrule = rrule) else it
            }.sortedBy { it.startAt })
        }
        if (!activeSession.isLocalMode) container.api.updateSchedule(id, title, startIso, endIso, rrule, description)
    }

    fun deleteSchedule(id: String) = mutate("Jadwal dihapus") {
        _state.update { s -> s.copy(schedules = s.schedules.filterNot { it.id == id }) }
        if (!activeSession.isLocalMode) container.api.deleteSchedule(id)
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

    // ---- GOALS ----
    fun addGoal(title: String, target: Double, unit: String, description: String = "", deadline: String? = null) = mutate("Target dibuat") {
        val safeTarget = target.coerceAtLeast(1.0)
        if (activeSession.isLocalMode) {
            val item = GoalItem(LocalWorkspaceStore.newId("goal"), title, description, safeTarget, 0.0, 0.0, unit.ifBlank { "unit" }, deadline)
            _state.update { it.copy(goals = listOf(item) + it.goals) }
        } else {
            container.api.createGoal(title, safeTarget, unit.ifBlank { "unit" }, description, deadline)
            _state.update { it.copy(goals = container.api.listGoals()) }
        }
    }

    fun editGoal(id: String, title: String, description: String, currentValue: Double, targetValue: Double, unit: String, deadline: String?) = mutate("Target diperbarui") {
        val safeTarget = targetValue.coerceAtLeast(1.0)
        val clamped = currentValue.coerceAtLeast(0.0)
        val pct = (clamped / safeTarget * 100.0).coerceIn(0.0, 100.0)
        _state.update { s ->
            s.copy(goals = s.goals.map {
                if (it.id == id) it.copy(title = title, description = description, currentValue = clamped, targetValue = safeTarget, progressPct = pct, unit = unit, deadline = deadline) else it
            })
        }
        if (!activeSession.isLocalMode) container.api.updateGoalFull(id, title, description, clamped, safeTarget, unit, deadline)
    }

    fun updateGoalValue(goal: GoalItem, newValue: Double) = mutate("Progres target diperbarui") {
        val clamped = newValue.coerceAtLeast(0.0)
        val pct = (clamped / goal.targetValue.coerceAtLeast(1.0) * 100.0).coerceIn(0.0, 100.0)
        _state.update { s ->
            s.copy(goals = s.goals.map {
                if (it.id == goal.id) it.copy(currentValue = clamped, progressPct = pct) else it
            })
        }
        if (!activeSession.isLocalMode) container.api.updateGoal(goal.id, clamped)
    }

    fun deleteGoal(id: String) = mutate("Target dihapus") {
        _state.update { s -> s.copy(goals = s.goals.filterNot { it.id == id }) }
        if (!activeSession.isLocalMode) container.api.deleteGoal(id)
    }

    // ---- NOTES ----
    fun addNote(title: String, body: String, tags: String, pinned: Boolean = false) = mutate("Catatan disimpan") {
        val now = java.time.Instant.now().toString()
        if (activeSession.isLocalMode) {
            val item = NoteItem(LocalWorkspaceStore.newId("note"), title, body, tags, pinned, now)
            _state.update { it.copy(notes = (listOf(item) + it.notes).sortedByDescending { n -> n.pinned }) }
        } else {
            container.api.createNote(title, body, tags, pinned)
            _state.update { it.copy(notes = container.api.listNotes()) }
        }
    }

    fun updateNote(id: String, title: String, body: String, tags: String, pinned: Boolean? = null) = mutate("Catatan diperbarui") {
        val now = java.time.Instant.now().toString()
        if (activeSession.isLocalMode) {
            _state.update { s ->
                s.copy(notes = s.notes.map {
                    if (it.id == id) it.copy(title = title, body = body, tags = tags, pinned = pinned ?: it.pinned, updatedAt = now) else it
                }.sortedByDescending { it.pinned })
            }
        } else {
            container.api.updateNote(id, title, body, tags, pinned)
            _state.update { it.copy(notes = container.api.listNotes()) }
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
        _state.update { s -> s.copy(notes = s.notes.filterNot { it.id == id }) }
        if (!activeSession.isLocalMode) container.api.deleteNote(id)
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
