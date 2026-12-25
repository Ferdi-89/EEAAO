package com.eeaao.app.ui.screens.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.AppContainer
import com.eeaao.app.core.data.*
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.util.Formatters
import com.eeaao.app.ui.components.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private enum class CalViewMode(val label: String) { Day("Hari"), Agenda("Agenda") }
private data class TimelineBlock(
    val title: String,
    val subtitle: String,
    val startMin: Int,
    val durationMin: Int,
    val bg: Color,
    val accent: Color,
    val kind: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlannerScreen(container: AppContainer) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()

    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var viewMode by remember { mutableStateOf(CalViewMode.Day) }
    var schedules by remember { mutableStateOf<List<ScheduleItem>>(emptyList()) }
    var alarms by remember { mutableStateOf<List<AlarmItem>>(emptyList()) }
    var tasks by remember { mutableStateOf<List<TaskItem>>(emptyList()) }
    var todos by remember { mutableStateOf<List<TodoItem>>(emptyList()) }
    var goals by remember { mutableStateOf<List<GoalItem>>(emptyList()) }
    var notes by remember { mutableStateOf<List<NoteItem>>(emptyList()) }
    var holidays by remember { mutableStateOf<List<HolidayItem>>(emptyList()) }

    var showGoalsSheet by remember { mutableStateOf(false) }
    var showNotesSheet by remember { mutableStateOf(false) }
    var showCreateSheet by remember { mutableStateOf(false) }
    var showSyncMenu by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        runCatching {
            coroutineScope {
                val sc = async { runCatching { container.api.listSchedules() }.getOrDefault(emptyList()) }
                val al = async { runCatching { container.api.listAlarms() }.getOrDefault(emptyList()) }
                val tk = async { runCatching { container.api.listTasks() }.getOrDefault(emptyList()) }
                val td = async { runCatching { container.api.listTodos() }.getOrDefault(emptyList()) }
                val gl = async { runCatching { container.api.listGoals() }.getOrDefault(emptyList()) }
                val nt = async { runCatching { container.api.listNotes() }.getOrDefault(emptyList()) }
                val hl = async { runCatching { container.api.listHolidays() }.getOrDefault(emptyList()) }
                schedules = sc.await()
                alarms = al.await()
                tasks = tk.await()
                todos = td.await()
                goals = gl.await()
                notes = nt.await()
                holidays = hl.await()
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    val weekDays = remember(selectedDate) {
        val monday = selectedDate.minusDays((selectedDate.dayOfWeek.value - 1).toLong())
        (0..6).map { monday.plusDays(it.toLong()) }
    }
    val dayHolidays = holidays.filter { Formatters.localDateOf(it.date) == selectedDate }
    val dayBlocks = remember(selectedDate, schedules, alarms, tasks, p) {
        buildList {
            schedules.filter { Formatters.localDateOf(it.startAt) == selectedDate }.forEach { s ->
                val hm = Formatters.hourMinuteOf(s.startAt) ?: (9 to 0)
                val endHm = Formatters.hourMinuteOf(s.endAt)
                val startMin = hm.first * 60 + hm.second
                val dur = if (endHm != null) (endHm.first * 60 + endHm.second - startMin).coerceAtLeast(30) else 60
                add(TimelineBlock(s.title, "${Formatters.shortTime(s.startAt)} · ${s.source}", startMin, dur, p.infoSoft, p.info, "schedule"))
            }
            alarms.filter { Formatters.localDateOf(it.triggerAt) == selectedDate }.forEach { a ->
                val hm = Formatters.hourMinuteOf(a.triggerAt) ?: (8 to 0)
                add(TimelineBlock("Alarm · ${a.title}", Formatters.shortTime(a.triggerAt), hm.first * 60 + hm.second, 40, p.warnSoft, p.warn, "alarm"))
            }
            tasks.filter { Formatters.localDateOf(it.dueAt) == selectedDate }.forEach { t ->
                val hm = Formatters.hourMinuteOf(t.dueAt) ?: (15 to 0)
                val bg = if (t.priority == "high") p.errSoft else p.okSoft
                val ac = if (t.priority == "high") p.err else p.ok
                add(TimelineBlock(t.title, "${t.priority} · ${t.status}", hm.first * 60 + hm.second, 55, bg, ac, "task"))
            }
        }.sortedBy { it.startMin }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(top = 10.dp)) {
            // Google Calendar-style top bar
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    Formatters.monthLabelId(selectedDate),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = p.textPrimary
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = p.surface,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.clickable { selectedDate = LocalDate.now() }
                    ) {
                        Text("Hari Ini", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = p.textPrimary, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                    IconButton(onClick = { showNotesSheet = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.Search, "Search Notes", tint = p.textPrimary, modifier = Modifier.size(19.dp))
                    }
                    Box {
                        IconButton(onClick = { showSyncMenu = true }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Outlined.Sync, "Sync", tint = p.textPrimary, modifier = Modifier.size(19.dp))
                        }
                        DropdownMenu(expanded = showSyncMenu, onDismissRequest = { showSyncMenu = false }) {
                            DropdownMenuItem(text = { Text("Sync Libur Nasional") }, onClick = {
                                showSyncMenu = false
                                scope.launch { statusMsg = runCatching { container.api.syncHolidays(); "Libur nasional tersinkron" }.getOrElse { it.message }; refresh() }
                            })
                            DropdownMenuItem(text = { Text("Sync Google Calendar") }, onClick = {
                                showSyncMenu = false
                                scope.launch { statusMsg = runCatching { container.api.syncGoogleCal(); "Google Cal diproses" }.getOrElse { it.message }; refresh() }
                            })
                            DropdownMenuItem(text = { Text("Sync Notion") }, onClick = {
                                showSyncMenu = false
                                scope.launch { statusMsg = runCatching { container.api.syncNotion(); "Notion diproses" }.getOrElse { it.message }; refresh() }
                            })
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = p.subtle,
                        modifier = Modifier.clickable {
                            viewMode = if (viewMode == CalViewMode.Day) CalViewMode.Agenda else CalViewMode.Day
                        }
                    ) {
                        Text(viewMode.label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = p.accent, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Collapsible Google Calendar-style Week Strip
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                weekDays.forEach { d ->
                    val isSelected = d == selectedDate
                    val hasEvent = schedules.any { Formatters.localDateOf(it.startAt) == d } ||
                        alarms.any { Formatters.localDateOf(it.triggerAt) == d } ||
                        tasks.any { Formatters.localDateOf(it.dueAt) == d }
                    val isHol = holidays.any { Formatters.localDateOf(it.date) == d }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { selectedDate = d }
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(Formatters.dayShortId(d), fontSize = 11.sp, color = if (isSelected) p.accent else p.textMuted)
                        Spacer(Modifier.height(5.dp))
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(if (isSelected) p.accent else Color.Transparent),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "${d.dayOfMonth}",
                                fontSize = 13.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) p.onAccent else p.textPrimary
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            if (hasEvent) Box(Modifier.size(4.dp).clip(CircleShape).background(p.accent))
                            if (isHol) Box(Modifier.size(4.dp).clip(CircleShape).background(p.warn))
                        }
                    }
                }
            }

            // All-day holiday & sync chips
            if (dayHolidays.isNotEmpty() || statusMsg != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    dayHolidays.forEach { h -> StatusPill("Libur · ${h.name}", PillTone.Warn, showDot = true) }
                    statusMsg?.let { StatusPill(it, PillTone.Info) }
                }
            }

            HairlineDivider(Modifier.padding(top = 4.dp))

            // Main Calendar Canvas
            if (viewMode == CalViewMode.Day) {
                DayTimelineGrid(
                    blocks = dayBlocks,
                    showNowLine = selectedDate == LocalDate.now(),
                    modifier = Modifier.weight(1f)
                )
            } else {
                AgendaList(
                    tasks = tasks,
                    todos = todos,
                    alarms = alarms,
                    holidays = holidays,
                    onToggleTodo = { id, done -> scope.launch { container.api.toggleTodo(id, done); refresh() } },
                    onToggleTask = { id, st -> scope.launch { container.api.updateTaskStatus(id, st); refresh() } },
                    onToggleAlarm = { id, en -> scope.launch { container.api.toggleAlarm(id, en); refresh() } },
                    modifier = Modifier.weight(1f)
                )
            }

            // Subtle quick jump bar above bottom nav (Goals + Notes FTS5)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 84.dp, bottom = 86.dp, top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = p.surface,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.clickable { showGoalsSheet = true }
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.Flag, null, tint = p.accent, modifier = Modifier.size(15.dp))
                        Text("Goals (${goals.size})", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = p.textPrimary)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = p.surface,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.clickable { showNotesSheet = true }
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.Description, null, tint = p.ok, modifier = Modifier.size(15.dp))
                        Text("Notes FTS5 (${notes.size})", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = p.textPrimary)
                    }
                }
            }
        }

        // Google Calendar-style rounded square '+' FAB
        FloatingActionButton(
            onClick = { showCreateSheet = true },
            shape = RoundedCornerShape(16.dp),
            containerColor = p.accent,
            contentColor = p.onAccent,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 86.dp)
        ) {
            Icon(Icons.Outlined.Add, "Tambah Event")
        }
    }

    if (showGoalsSheet) {
        ModalBottomSheet(onDismissRequest = { showGoalsSheet = false }, containerColor = p.surface) {
            GoalsSheetContent(
                goals = goals,
                onBump = { id, nextVal -> scope.launch { container.api.updateGoal(id, nextVal); refresh() } },
                onCreate = { t, tgt, u -> scope.launch { container.api.createGoal(t, tgt, u); refresh() } }
            )
        }
    }

    if (showNotesSheet) {
        ModalBottomSheet(onDismissRequest = { showNotesSheet = false }, containerColor = p.surface) {
            NotesFtsSheetContent(
                container = container,
                initialNotes = notes,
                onChanged = { scope.launch { refresh() } }
            )
        }
    }

    if (showCreateSheet) {
        ModalBottomSheet(onDismissRequest = { showCreateSheet = false }, containerColor = p.surface) {
            QuickPlannerCreateSheet(
                selectedDate = selectedDate,
                onCreateSchedule = { title, hour ->
                    scope.launch {
                        val start = selectedDate.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toString()
                        val end = selectedDate.atTime((hour + 1).coerceAtMost(23), 0).atZone(ZoneId.systemDefault()).toInstant().toString()
                        container.api.createSchedule(title, start, end)
                        showCreateSheet = false
                        refresh()
                    }
                },
                onCreateTask = { title, prio ->
                    scope.launch {
                        val due = selectedDate.atTime(17, 0).atZone(ZoneId.systemDefault()).toInstant().toString()
                        container.api.createTask(title, prio, due)
                        showCreateSheet = false
                        refresh()
                    }
                },
                onCreateTodo = { title ->
                    scope.launch {
                        container.api.createTodo(title)
                        showCreateSheet = false
                        refresh()
                    }
                },
                onCreateAlarm = { title, hour ->
                    scope.launch {
                        val at = selectedDate.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toString()
                        container.api.createAlarm(title, at)
                        showCreateSheet = false
                        refresh()
                    }
                }
            )
        }
    }
}

@Composable
private fun DayTimelineGrid(
    blocks: List<TimelineBlock>,
    showNowLine: Boolean,
    modifier: Modifier = Modifier,
) {
    val p = EeaaoColors.current
    val hourHeightDp = 64.dp
    val startHour = 6
    val endHour = 22
    val totalHeight = hourHeightDp * (endHour - startHour + 1)
    val nowMin = LocalTime.now().hour * 60 + LocalTime.now().minute

    Box(modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Box(modifier = Modifier.fillMaxWidth().height(totalHeight).padding(end = 16.dp)) {
            // Hour gridlines
            for (h in startHour..endHour) {
                val y = hourHeightDp * (h - startHour)
                Row(
                    modifier = Modifier.fillMaxWidth().offset(y = y),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "%02d:00".format(h),
                        fontSize = 11.sp,
                        color = p.textSoft,
                        modifier = Modifier.width(54.dp).padding(start = 12.dp)
                    )
                    HairlineDivider(Modifier.weight(1f))
                }
            }

            // Positioned pastel event blocks
            blocks.forEach { b ->
                val offsetMin = (b.startMin - startHour * 60).coerceAtLeast(0)
                val topY = hourHeightDp * (offsetMin / 60f)
                val blockH = (hourHeightDp * (b.durationMin / 60f)).coerceAtLeast(38.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 60.dp)
                        .offset(y = topY)
                        .height(blockH)
                        .clip(RoundedCornerShape(10.dp))
                        .background(b.bg)
                ) {
                    Box(Modifier.width(4.dp).fillMaxHeight().background(b.accent))
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
                        Text(b.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = b.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(b.subtitle, fontSize = 11.sp, color = b.accent.copy(alpha = 0.8f), maxLines = 1)
                    }
                }
            }

            // Live current time indicator line
            if (showNowLine && nowMin in (startHour * 60)..(endHour * 60)) {
                val nowY = hourHeightDp * ((nowMin - startHour * 60) / 60f)
                Row(
                    modifier = Modifier.fillMaxWidth().offset(y = nowY - 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(Modifier.width(50.dp))
                    Box(Modifier.size(9.dp).clip(CircleShape).background(p.accent))
                    Box(Modifier.weight(1f).height(2.dp).background(p.accent))
                }
            }
        }
        if (blocks.isEmpty()) {
            EmptyState("Tidak ada jadwal di hari ini · ketuk + untuk menambah", Modifier.align(Alignment.Center).padding(top = 80.dp))
        }
    }
}

@Composable
private fun AgendaList(
    tasks: List<TaskItem>,
    todos: List<TodoItem>,
    alarms: List<AlarmItem>,
    holidays: List<HolidayItem>,
    onToggleTodo: (String, Boolean) -> Unit,
    onToggleTask: (String, String) -> Unit,
    onToggleAlarm: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = EeaaoColors.current
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SoftCard {
                Text("Tasks (${tasks.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                if (tasks.isEmpty()) EmptyState("Belum ada tugas.")
                tasks.forEachIndexed { i, t ->
                    if (i > 0) HairlineDivider(Modifier.padding(vertical = 8.dp))
                    val done = t.status == "done"
                    Row(
                        Modifier.fillMaxWidth().clickable { onToggleTask(t.id, if (done) "pending" else "done") },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            null, tint = if (done) p.ok else p.accent, modifier = Modifier.size(20.dp)
                        )
                        Column(Modifier.weight(1f)) {
                            Text(t.title, textDecoration = if (done) TextDecoration.LineThrough else null, color = if (done) p.textMuted else p.textPrimary)
                            Text("${t.priority} · ${t.source}", fontSize = 11.5.sp, color = p.textSoft)
                        }
                    }
                }
            }
        }
        item {
            SoftCard {
                Text("Todos Cepat (${todos.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                if (todos.isEmpty()) EmptyState("Belum ada todo.")
                todos.forEachIndexed { i, td ->
                    if (i > 0) HairlineDivider(Modifier.padding(vertical = 8.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable { onToggleTodo(td.id, !td.done) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            if (td.done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            null, tint = if (td.done) p.ok else p.textMuted, modifier = Modifier.size(19.dp)
                        )
                        Text(td.title, textDecoration = if (td.done) TextDecoration.LineThrough else null, color = if (td.done) p.textMuted else p.textPrimary)
                    }
                }
            }
        }
        item {
            SoftCard {
                Text("Alarms (${alarms.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                if (alarms.isEmpty()) EmptyState("Belum ada alarm.")
                alarms.forEach { a ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.title, fontWeight = FontWeight.Medium)
                            MonoText(a.triggerAt)
                        }
                        Switch(checked = a.enabled, onCheckedChange = { onToggleAlarm(a.id, it) })
                    }
                }
            }
        }
        if (holidays.isNotEmpty()) {
            item {
                SoftCard {
                    Text("Libur Nasional (${holidays.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    holidays.take(10).forEach { h ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(h.name, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            StatusPill(h.date, PillTone.Warn)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GoalsSheetContent(
    goals: List<GoalItem>,
    onBump: (String, Double) -> Unit,
    onCreate: (String, Double, String) -> Unit,
) {
    val p = EeaaoColors.current
    var title by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("10") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Target (Goals)", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedSoftField(title, { title = it }, "Target baru...", Modifier.weight(1f))
            OutlinedSoftField(target, { target = it }, "Angka", Modifier.width(80.dp))
            Button(onClick = {
                val n = target.toDoubleOrNull() ?: 10.0
                if (title.isNotBlank()) { onCreate(title.trim(), n, "unit"); title = "" }
            }, shape = RoundedCornerShape(10.dp)) { Text("+") }
        }
        goals.forEach { g ->
            SoftCard(padding = 12.dp) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(g.title, fontWeight = FontWeight.SemiBold)
                        Text("${g.currentValue.toInt()} / ${g.targetValue.toInt()} ${g.unit} · ${g.progressPct.toInt()}%", fontSize = 12.sp, color = p.textMuted)
                    }
                    TextButton(onClick = { onBump(g.id, g.currentValue + 1.0) }) { Text("+1") }
                }
                Spacer(Modifier.height(6.dp))
                ThinProgressBar((g.progressPct / 100.0).toFloat(), p.accent)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun NotesFtsSheetContent(
    container: AppContainer,
    initialNotes: List<NoteItem>,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember(initialNotes) { mutableStateOf(initialNotes) }
    var newTitle by remember { mutableStateOf("") }
    var newBody by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Catatan & Pencarian FTS5", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedSoftField(query, { query = it }, "Cari catatan (FTS5)...", Modifier.weight(1f))
            Button(onClick = {
                scope.launch {
                    results = if (query.isBlank()) container.api.listNotes() else container.api.searchNotes(query)
                }
            }, shape = RoundedCornerShape(10.dp)) { Text("Cari") }
        }
        OutlinedSoftField(newTitle, { newTitle = it }, "Judul catatan baru...")
        OutlinedSoftField(newBody, { newBody = it }, "Isi catatan...", singleLine = false)
        Button(onClick = {
            if (newTitle.isNotBlank()) {
                scope.launch {
                    container.api.createNote(newTitle.trim(), newBody, "android")
                    newTitle = ""; newBody = ""
                    results = container.api.listNotes()
                    onChanged()
                }
            }
        }, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) { Text("Simpan Catatan") }
        results.take(8).forEach { n ->
            SoftCard(padding = 12.dp) {
                Text(n.title, fontWeight = FontWeight.SemiBold)
                if (n.body.isNotBlank()) Text(n.body, fontSize = 12.5.sp, color = EeaaoColors.current.textMuted, maxLines = 3)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun QuickPlannerCreateSheet(
    selectedDate: LocalDate,
    onCreateSchedule: (String, Int) -> Unit,
    onCreateTask: (String, String) -> Unit,
    onCreateTodo: (String) -> Unit,
    onCreateAlarm: (String, Int) -> Unit,
) {
    var mode by remember { mutableStateOf("schedule") }
    var title by remember { mutableStateOf("") }
    var hourText by remember { mutableStateOf("10") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Tambah ke ${selectedDate}", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("schedule" to "Jadwal", "task" to "Task", "todo" to "Todo", "alarm" to "Alarm").forEach { (k, lbl) ->
                FilterChip(selected = mode == k, onClick = { mode = k }, label = { Text(lbl) })
            }
        }
        OutlinedSoftField(title, { title = it }, "Judul...")
        if (mode == "schedule" || mode == "alarm") {
            OutlinedSoftField(hourText, { hourText = it }, "Jam (0-23, mis. 14)")
        }
        Button(
            onClick = {
                if (title.isBlank()) return@Button
                val h = hourText.toIntOrNull()?.coerceIn(0, 23) ?: 10
                when (mode) {
                    "schedule" -> onCreateSchedule(title.trim(), h)
                    "task" -> onCreateTask(title.trim(), "medium")
                    "todo" -> onCreateTodo(title.trim())
                    "alarm" -> onCreateAlarm(title.trim(), h)
                }
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Simpan") }
        Spacer(Modifier.height(24.dp))
    }
}
