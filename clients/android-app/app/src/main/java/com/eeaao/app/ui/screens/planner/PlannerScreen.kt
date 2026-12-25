package com.eeaao.app.ui.screens.planner

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private enum class CalViewMode(val label: String) { Day("Hari"), Agenda("Agenda") }
private data class TimelineBlock(
    val id: String,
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
fun PlannerScreen(
    container: AppContainer,
    uiState: WorkspaceUiState,
    controller: WorkspaceController,
    onRefresh: () -> Unit,
) {
    val p = EeaaoColors.current
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var viewMode by remember { mutableStateOf(CalViewMode.Day) }

    var showGoalsSheet by remember { mutableStateOf(false) }
    var showNotesSheet by remember { mutableStateOf(false) }
    var showCreateSheet by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showSyncMenu by remember { mutableStateOf(false) }
    var selectedBlock by remember { mutableStateOf<TimelineBlock?>(null) }
    var editingTask by remember { mutableStateOf<TaskItem?>(null) }

    val weekDays = remember(selectedDate) {
        val monday = selectedDate.minusDays((selectedDate.dayOfWeek.value - 1).toLong())
        (0..6).map { monday.plusDays(it.toLong()) }
    }
    val dayHolidays = uiState.holidays.filter { Formatters.localDateOf(it.date) == selectedDate }
    val dayBlocks = remember(selectedDate, uiState.schedules, uiState.alarms, uiState.tasks, p) {
        buildList {
            uiState.schedules.filter { Formatters.localDateOf(it.startAt) == selectedDate }.forEach { s ->
                val hm = Formatters.hourMinuteOf(s.startAt) ?: (9 to 0)
                val endHm = Formatters.hourMinuteOf(s.endAt)
                val startMin = hm.first * 60 + hm.second
                val dur = if (endHm != null) (endHm.first * 60 + endHm.second - startMin).coerceAtLeast(30) else 60
                add(TimelineBlock(s.id, s.title, "${Formatters.shortTime(s.startAt)}${s.rrule?.let { " · $it" } ?: ""}", startMin, dur, p.infoSoft, p.info, "schedule"))
            }
            uiState.alarms.filter { Formatters.localDateOf(it.triggerAt) == selectedDate }.forEach { a ->
                val hm = Formatters.hourMinuteOf(a.triggerAt) ?: (8 to 0)
                add(TimelineBlock(a.id, "Alarm · ${a.title}", "${Formatters.shortTime(a.triggerAt)}${if (a.enabled) " · aktif" else " · nonaktif"}", hm.first * 60 + hm.second, 42, p.warnSoft, p.warn, "alarm"))
            }
            uiState.tasks.filter { Formatters.localDateOf(it.dueAt) == selectedDate }.forEach { t ->
                val hm = Formatters.hourMinuteOf(t.dueAt) ?: (15 to 0)
                val bg = if (t.priority == "high") p.errSoft else p.okSoft
                val ac = if (t.priority == "high") p.err else p.ok
                add(TimelineBlock(t.id, t.title, "${t.priority} · ${t.status}", hm.first * 60 + hm.second, 55, bg, ac, "task"))
            }
        }.sortedBy { it.startMin }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(top = 10.dp)) {
            // Google Calendar-style header
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.clickable { showDatePicker = true }
                ) {
                    Text(Formatters.monthLabelId(selectedDate), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = p.textPrimary)
                    Icon(Icons.Outlined.ArrowDropDown, "Pilih tanggal", tint = p.textMuted)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = p.surface,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.clickable { selectedDate = LocalDate.now() }
                    ) {
                        Text("Hari Ini", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                    Box {
                        IconButton(onClick = { showSyncMenu = true }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Outlined.Sync, "Sinkronisasi", tint = p.textPrimary, modifier = Modifier.size(19.dp))
                        }
                        DropdownMenu(expanded = showSyncMenu, onDismissRequest = { showSyncMenu = false }) {
                            DropdownMenuItem(text = { Text("Sync Libur Nasional") }, onClick = { showSyncMenu = false; controller.syncExternal("Libur Nasional") })
                            DropdownMenuItem(text = { Text("Sync Google Calendar") }, onClick = { showSyncMenu = false; controller.syncExternal("Google Calendar") })
                            DropdownMenuItem(text = { Text("Sync Notion") }, onClick = { showSyncMenu = false; controller.syncExternal("Notion") })
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = p.accentSoft,
                        modifier = Modifier.clickable { viewMode = if (viewMode == CalViewMode.Day) CalViewMode.Agenda else CalViewMode.Day }
                    ) {
                        Text(viewMode.label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = p.accent, modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp))
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Week Strip with < / > arrows
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { selectedDate = selectedDate.minusWeeks(1) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Outlined.ChevronLeft, "Minggu sebelumnya", tint = p.textMuted)
                }
                Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                    weekDays.forEach { d ->
                        val isSelected = d == selectedDate
                        val isToday = d == LocalDate.now()
                        val hasEvent = uiState.schedules.any { Formatters.localDateOf(it.startAt) == d } ||
                            uiState.alarms.any { Formatters.localDateOf(it.triggerAt) == d } ||
                            uiState.tasks.any { Formatters.localDateOf(it.dueAt) == d }
                        val isHol = uiState.holidays.any { Formatters.localDateOf(it.date) == d }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { selectedDate = d }
                                .padding(vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(Formatters.dayShortId(d), fontSize = 10.5.sp, color = if (isSelected || isToday) p.accent else p.textMuted)
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            isSelected -> p.accent
                                            isToday -> p.accentSoft
                                            else -> Color.Transparent
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "${d.dayOfMonth}",
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Medium,
                                    color = when {
                                        isSelected -> p.onAccent
                                        isToday -> p.accent
                                        else -> p.textPrimary
                                    }
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                if (hasEvent) Box(Modifier.size(4.dp).clip(CircleShape).background(p.accent))
                                if (isHol) Box(Modifier.size(4.dp).clip(CircleShape).background(p.warn))
                            }
                        }
                    }
                }
                IconButton(onClick = { selectedDate = selectedDate.plusWeeks(1) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Outlined.ChevronRight, "Minggu berikutnya", tint = p.textMuted)
                }
            }

            if (dayHolidays.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    dayHolidays.forEach { h -> StatusPill("Libur · ${h.name}", PillTone.Warn, showDot = true) }
                }
            }

            // Quick pill row: Target & Catatan FTS5
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = p.surface,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.clickable { showGoalsSheet = true }
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.Flag, null, tint = p.accent, modifier = Modifier.size(15.dp))
                        Text("Target (${uiState.goals.size})", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = p.surface,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.clickable { showNotesSheet = true }
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.Description, null, tint = p.ok, modifier = Modifier.size(15.dp))
                        Text("Catatan (${uiState.notes.size})", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            HairlineDivider()

            PullToRefreshBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f)
            ) {
                AnimatedContent(targetState = viewMode, label = "calView") { mode ->
                    if (mode == CalViewMode.Day) {
                        DayTimelineGrid(
                            blocks = dayBlocks,
                            showNowLine = selectedDate == LocalDate.now(),
                            onSelectBlock = { selectedBlock = it },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        AgendaList(
                            tasks = uiState.tasks,
                            todos = uiState.todos,
                            alarms = uiState.alarms,
                            holidays = uiState.holidays,
                            onToggleTask = { controller.toggleTask(it) },
                            onEditTask = { editingTask = it },
                            onDeleteTask = { controller.deleteTask(it.id) },
                            onToggleTodo = { controller.toggleTodo(it) },
                            onDeleteTodo = { controller.deleteTodo(it.id) },
                            onToggleAlarm = { a, en -> controller.toggleAlarm(a, en) },
                            onDeleteAlarm = { controller.deleteAlarm(it.id) },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { showCreateSheet = true },
            shape = RoundedCornerShape(16.dp),
            containerColor = p.accent,
            contentColor = p.onAccent,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 18.dp)
        ) {
            Icon(Icons.Outlined.Add, "Tambah ke Agenda")
        }
    }

    // Native M3 DatePickerDialog
    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = selectedDate.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { millis ->
                        selectedDate = Instant.ofEpochMilli(millis).atZone(ZoneId.of("UTC")).toLocalDate()
                    }
                    showDatePicker = false
                }) { Text("Pilih") }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("Batal") } }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    // Timeline block detail dialog
    selectedBlock?.let { blk ->
        AlertDialog(
            onDismissRequest = { selectedBlock = null },
            title = { Text(blk.title) },
            text = { Text("${blk.kind.uppercase()} · ${blk.subtitle}") },
            confirmButton = {
                TextButton(onClick = {
                    when (blk.kind) {
                        "schedule" -> controller.deleteSchedule(blk.id)
                        "alarm" -> controller.deleteAlarm(blk.id)
                        "task" -> controller.deleteTask(blk.id)
                    }
                    selectedBlock = null
                }) { Text("Hapus", color = p.err) }
            },
            dismissButton = {
                TextButton(onClick = {
                    if (blk.kind == "task") {
                        editingTask = uiState.tasks.firstOrNull { it.id == blk.id }
                    }
                    selectedBlock = null
                }) { Text(if (blk.kind == "task") "Edit" else "Tutup") }
            }
        )
    }

    // Task Edit Sheet
    editingTask?.let { task ->
        ModalBottomSheet(onDismissRequest = { editingTask = null }, containerColor = p.surface) {
            var title by remember(task) { mutableStateOf(task.title) }
            var prio by remember(task) { mutableStateOf(task.priority) }
            Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Edit Tugas", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                OutlinedSoftField(title, { title = it }, "Judul tugas...")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("low" to "Rendah", "medium" to "Sedang", "high" to "Tinggi").forEach { (k, lbl) ->
                        FilterChip(selected = prio == k, onClick = { prio = k }, label = { Text(lbl) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { controller.deleteTask(task.id); editingTask = null }, modifier = Modifier.weight(1f)) {
                        Text("Hapus", color = p.err)
                    }
                    Button(onClick = {
                        if (title.isNotBlank()) {
                            controller.editTask(task.id, title.trim(), prio, task.status, task.dueAt)
                            editingTask = null
                        }
                    }, modifier = Modifier.weight(1f)) { Text("Simpan") }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    if (showGoalsSheet) {
        ModalBottomSheet(onDismissRequest = { showGoalsSheet = false }, containerColor = p.surface) {
            GoalsSheetContent(
                goals = uiState.goals,
                onUpdateValue = { g, v -> controller.updateGoalValue(g, v) },
                onCreate = { t, tgt, u -> controller.addGoal(t, tgt, u) },
                onDelete = { controller.deleteGoal(it) }
            )
        }
    }

    if (showNotesSheet) {
        ModalBottomSheet(onDismissRequest = { showNotesSheet = false }, containerColor = p.surface) {
            NotesSheetContent(
                container = container,
                isLocalMode = uiState.isLocalMode,
                notes = uiState.notes,
                onCreate = { t, b, tg -> controller.addNote(t, b, tg) },
                onUpdate = { id, t, b, tg -> controller.updateNote(id, t, b, tg) },
                onDelete = { controller.deleteNote(it) }
            )
        }
    }

    if (showCreateSheet) {
        ModalBottomSheet(onDismissRequest = { showCreateSheet = false }, containerColor = p.surface) {
            PlannerCreateSheet(
                selectedDate = selectedDate,
                onCreateSchedule = { title, hour, min, rrule ->
                    val start = selectedDate.atTime(hour, min).atZone(ZoneId.systemDefault()).toInstant().toString()
                    val end = selectedDate.atTime(hour, min).plusHours(1).atZone(ZoneId.systemDefault()).toInstant().toString()
                    controller.addSchedule(title, start, end, rrule)
                    showCreateSheet = false
                },
                onCreateTask = { title, prio, hour, min ->
                    val due = selectedDate.atTime(hour, min).atZone(ZoneId.systemDefault()).toInstant().toString()
                    controller.addTask(title, prio, due)
                    showCreateSheet = false
                },
                onCreateTodo = { title ->
                    controller.addTodo(title)
                    showCreateSheet = false
                },
                onCreateAlarm = { title, hour, min, rrule ->
                    val at = selectedDate.atTime(hour, min).atZone(ZoneId.systemDefault()).toInstant().toString()
                    controller.addAlarm(title, at, rrule)
                    showCreateSheet = false
                }
            )
        }
    }
}

@Composable
private fun DayTimelineGrid(
    blocks: List<TimelineBlock>,
    showNowLine: Boolean,
    onSelectBlock: (TimelineBlock) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = EeaaoColors.current
    val hourHeightDp = 64.dp
    val startHour = 6
    val endHour = 22
    val totalHeight = hourHeightDp * (endHour - startHour + 1)
    val nowMin = LocalTime.now().hour * 60 + LocalTime.now().minute

    Box(modifier = modifier.verticalScroll(rememberScrollState())) {
        Box(modifier = Modifier.fillMaxWidth().height(totalHeight).padding(end = 16.dp, bottom = 24.dp)) {
            for (h in startHour..endHour) {
                val y = hourHeightDp * (h - startHour)
                Row(modifier = Modifier.fillMaxWidth().offset(y = y), verticalAlignment = Alignment.CenterVertically) {
                    Text("%02d:00".format(h), fontSize = 11.sp, color = p.textSoft, modifier = Modifier.width(54.dp).padding(start = 12.dp))
                    HairlineDivider(Modifier.weight(1f))
                }
            }
            blocks.forEach { b ->
                val offsetMin = (b.startMin - startHour * 60).coerceAtLeast(0)
                val topY = hourHeightDp * (offsetMin / 60f)
                val blockH = (hourHeightDp * (b.durationMin / 60f)).coerceAtLeast(42.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 60.dp)
                        .offset(y = topY)
                        .height(blockH)
                        .clip(RoundedCornerShape(10.dp))
                        .background(b.bg)
                        .clickable { onSelectBlock(b) }
                ) {
                    Box(Modifier.width(4.dp).fillMaxHeight().background(b.accent))
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
                        Text(b.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = b.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(b.subtitle, fontSize = 11.sp, color = b.accent.copy(alpha = 0.8f), maxLines = 1)
                    }
                }
            }
            if (showNowLine && nowMin in (startHour * 60)..(endHour * 60)) {
                val nowY = hourHeightDp * ((nowMin - startHour * 60) / 60f)
                Row(modifier = Modifier.fillMaxWidth().offset(y = nowY - 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(50.dp))
                    Box(Modifier.size(9.dp).clip(CircleShape).background(p.accent))
                    Box(Modifier.weight(1f).height(2.dp).background(p.accent))
                }
            }
        }
        if (blocks.isEmpty()) {
            EmptyState("Tidak ada jadwal di hari ini · ketuk + untuk menambah", Modifier.align(Alignment.Center).padding(top = 72.dp))
        }
    }
}

@Composable
private fun AgendaList(
    tasks: List<TaskItem>,
    todos: List<TodoItem>,
    alarms: List<AlarmItem>,
    holidays: List<HolidayItem>,
    onToggleTask: (TaskItem) -> Unit,
    onEditTask: (TaskItem) -> Unit,
    onDeleteTask: (TaskItem) -> Unit,
    onToggleTodo: (TodoItem) -> Unit,
    onDeleteTodo: (TodoItem) -> Unit,
    onToggleAlarm: (AlarmItem, Boolean) -> Unit,
    onDeleteAlarm: (AlarmItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = EeaaoColors.current
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SoftCard {
                Text("Tugas (${tasks.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Spacer(Modifier.height(8.dp))
                if (tasks.isEmpty()) EmptyState("Belum ada tugas.")
                tasks.forEachIndexed { i, t ->
                    if (i > 0) HairlineDivider(Modifier.padding(vertical = 8.dp))
                    val done = t.status == "done"
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            null, tint = if (done) p.ok else p.accent,
                            modifier = Modifier.size(22.dp).clickable { onToggleTask(t) }
                        )
                        Column(Modifier.weight(1f).clickable { onEditTask(t) }) {
                            Text(t.title, textDecoration = if (done) TextDecoration.LineThrough else null, color = if (done) p.textMuted else p.textPrimary, fontWeight = FontWeight.Medium)
                            Text("${t.priority} · ${Formatters.shortTime(t.dueAt)}", fontSize = 11.5.sp, color = p.textSoft)
                        }
                        IconButton(onClick = { onDeleteTask(t) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.textSoft, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        item {
            SoftCard {
                Text("Checklist Todo (${todos.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Spacer(Modifier.height(8.dp))
                if (todos.isEmpty()) EmptyState("Belum ada todo.")
                todos.forEachIndexed { i, td ->
                    if (i > 0) HairlineDivider(Modifier.padding(vertical = 6.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            if (td.done) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                            null, tint = if (td.done) p.ok else p.textMuted,
                            modifier = Modifier.size(21.dp).clickable { onToggleTodo(td) }
                        )
                        Text(td.title, modifier = Modifier.weight(1f).clickable { onToggleTodo(td) }, textDecoration = if (td.done) TextDecoration.LineThrough else null, color = if (td.done) p.textMuted else p.textPrimary)
                        IconButton(onClick = { onDeleteTodo(td) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.textSoft, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        item {
            SoftCard {
                Text("Alarm (${alarms.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Spacer(Modifier.height(8.dp))
                if (alarms.isEmpty()) EmptyState("Belum ada alarm.")
                alarms.forEachIndexed { i, a ->
                    if (i > 0) HairlineDivider(Modifier.padding(vertical = 6.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.title, fontWeight = FontWeight.Medium)
                            Text("${Formatters.shortTime(a.triggerAt)}${a.rrule?.let { " · $it" } ?: ""}", fontSize = 11.5.sp, color = p.textSoft)
                        }
                        Switch(checked = a.enabled, onCheckedChange = { onToggleAlarm(a, it) })
                        IconButton(onClick = { onDeleteAlarm(a) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.textSoft, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        if (holidays.isNotEmpty()) {
            item {
                SoftCard {
                    Text("Libur Nasional (${holidays.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                    Spacer(Modifier.height(8.dp))
                    holidays.take(12).forEach { h ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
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
    onUpdateValue: (GoalItem, Double) -> Unit,
    onCreate: (String, Double, String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val p = EeaaoColors.current
    var title by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("10") }
    var unit by remember { mutableStateOf("kali") }
    Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Target (Goals)", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        OutlinedSoftField(title, { title = it }, "Target baru...")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedSoftField(target, { target = it }, "Target", Modifier.weight(1f))
            OutlinedSoftField(unit, { unit = it }, "Satuan", Modifier.weight(1f))
            Button(onClick = {
                val n = target.toDoubleOrNull() ?: 10.0
                if (title.isNotBlank()) { onCreate(title.trim(), n, unit.trim()); title = "" }
            }, shape = RoundedCornerShape(10.dp), modifier = Modifier.height(54.dp)) { Text("Tambah") }
        }
        if (goals.isEmpty()) EmptyState("Belum ada target.")
        goals.forEach { g ->
            SoftCard(padding = 12.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(g.title, fontWeight = FontWeight.SemiBold)
                        Text("${g.currentValue.toInt()} / ${g.targetValue.toInt()} ${g.unit} · ${g.progressPct.toInt()}%", fontSize = 12.sp, color = p.textMuted)
                    }
                    IconButton(onClick = { onUpdateValue(g, g.currentValue - 1.0) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Outlined.Remove, "Kurang") }
                    IconButton(onClick = { onUpdateValue(g, g.currentValue + 1.0) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Outlined.Add, "Tambah") }
                    IconButton(onClick = { onDelete(g.id) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.err) }
                }
                Spacer(Modifier.height(6.dp))
                ThinProgressBar((g.progressPct / 100.0).toFloat(), p.accent)
            }
        }
        Spacer(Modifier.height(22.dp))
    }
}

@Composable
private fun NotesSheetContent(
    container: AppContainer,
    isLocalMode: Boolean,
    notes: List<NoteItem>,
    onCreate: (String, String, String) -> Unit,
    onUpdate: (String, String, String, String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var serverResults by remember { mutableStateOf<List<NoteItem>?>(null) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var noteTitle by remember { mutableStateOf("") }
    var noteBody by remember { mutableStateOf("") }
    var noteTags by remember { mutableStateOf("umum") }

    val visibleNotes = remember(notes, serverResults, query) {
        serverResults ?: if (query.isBlank()) notes else notes.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.body.contains(query, ignoreCase = true) ||
                it.tags.contains(query, ignoreCase = true)
        }
    }

    Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (isLocalMode) "Catatan (Pencarian Lokal)" else "Catatan & Pencarian FTS5", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedSoftField(query, { query = it; if (it.isBlank()) serverResults = null }, "Cari catatan...", Modifier.weight(1f))
            Button(onClick = {
                if (!isLocalMode && query.isNotBlank()) {
                    scope.launch { serverResults = runCatching { container.api.searchNotes(query) }.getOrNull() }
                }
            }, shape = RoundedCornerShape(10.dp), modifier = Modifier.height(54.dp)) { Text("Cari") }
        }
        OutlinedSoftField(noteTitle, { noteTitle = it }, if (editingId != null) "Edit judul..." else "Judul catatan baru...")
        OutlinedSoftField(noteBody, { noteBody = it }, "Isi catatan...", singleLine = false)
        OutlinedSoftField(noteTags, { noteTags = it }, "Tag (pisah koma)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (editingId != null) {
                OutlinedButton(onClick = { editingId = null; noteTitle = ""; noteBody = ""; noteTags = "umum" }, modifier = Modifier.weight(1f)) { Text("Batal") }
            }
            Button(onClick = {
                if (noteTitle.isNotBlank()) {
                    val eid = editingId
                    if (eid != null) onUpdate(eid, noteTitle.trim(), noteBody, noteTags)
                    else onCreate(noteTitle.trim(), noteBody, noteTags)
                    editingId = null; noteTitle = ""; noteBody = ""; noteTags = "umum"; serverResults = null
                }
            }, shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f)) {
                Text(if (editingId != null) "Perbarui Catatan" else "Simpan Catatan")
            }
        }
        if (visibleNotes.isEmpty()) EmptyState("Tidak ada catatan yang cocok.")
        visibleNotes.forEach { n ->
            SoftCard(padding = 12.dp, modifier = Modifier.clickable {
                editingId = n.id; noteTitle = n.title; noteBody = n.body; noteTags = n.tags
            }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(n.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onDelete(n.id) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.err, modifier = Modifier.size(18.dp))
                    }
                }
                if (n.body.isNotBlank()) Text(n.body, fontSize = 12.5.sp, color = p.textMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (n.tags.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    StatusPill(n.tags, PillTone.Info)
                }
            }
        }
        Spacer(Modifier.height(22.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlannerCreateSheet(
    selectedDate: LocalDate,
    onCreateSchedule: (String, Int, Int, String?) -> Unit,
    onCreateTask: (String, String, Int, Int) -> Unit,
    onCreateTodo: (String) -> Unit,
    onCreateAlarm: (String, Int, Int, String?) -> Unit,
) {
    val p = EeaaoColors.current
    var mode by remember { mutableStateOf("schedule") }
    var title by remember { mutableStateOf("") }
    var prio by remember { mutableStateOf("medium") }
    var rrule by remember { mutableStateOf<String?>(null) }
    var showTimePicker by remember { mutableStateOf(false) }
    val timeState = rememberTimePickerState(initialHour = (LocalTime.now().hour + 1).coerceAtMost(23), initialMinute = 0, is24Hour = true)

    Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Tambah ke $selectedDate", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("schedule" to "Jadwal", "task" to "Tugas", "todo" to "Todo", "alarm" to "Alarm").forEach { (k, lbl) ->
                FilterChip(selected = mode == k, onClick = { mode = k }, label = { Text(lbl) })
            }
        }
        OutlinedSoftField(title, { title = it }, "Judul...")

        if (mode != "todo") {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = p.subtle,
                border = BorderStroke(1.dp, p.border),
                modifier = Modifier.fillMaxWidth().clickable { showTimePicker = true }
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Schedule, null, tint = p.accent)
                        Text("Waktu", fontWeight = FontWeight.Medium)
                    }
                    Text("%02d:%02d".format(timeState.hour, timeState.minute), fontWeight = FontWeight.Bold, color = p.accent, fontSize = 16.sp)
                }
            }
        }
        if (mode == "task") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("low" to "Rendah", "medium" to "Sedang", "high" to "Tinggi").forEach { (k, lbl) ->
                    FilterChip(selected = prio == k, onClick = { prio = k }, label = { Text(lbl) })
                }
            }
        }
        if (mode == "schedule" || mode == "alarm") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(null to "Sekali", "FREQ=DAILY" to "Harian", "FREQ=WEEKLY" to "Mingguan", "FREQ=MONTHLY" to "Bulanan").forEach { (k, lbl) ->
                    FilterChip(selected = rrule == k, onClick = { rrule = k }, label = { Text(lbl, fontSize = 11.5.sp) })
                }
            }
        }
        Button(
            onClick = {
                if (title.isBlank()) return@Button
                when (mode) {
                    "schedule" -> onCreateSchedule(title.trim(), timeState.hour, timeState.minute, rrule)
                    "task" -> onCreateTask(title.trim(), prio, timeState.hour, timeState.minute)
                    "todo" -> onCreateTodo(title.trim())
                    "alarm" -> onCreateAlarm(title.trim(), timeState.hour, timeState.minute, rrule)
                }
            },
            enabled = title.isNotBlank(),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) { Text("Simpan") }
        Spacer(Modifier.height(22.dp))
    }

    if (showTimePicker) {
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            confirmButton = { TextButton(onClick = { showTimePicker = false }) { Text("OK") } },
            text = { TimePicker(state = timeState) }
        )
    }
}
