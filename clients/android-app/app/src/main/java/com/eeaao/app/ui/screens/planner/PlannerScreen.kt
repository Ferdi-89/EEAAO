package com.eeaao.app.ui.screens.planner

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.vector.ImageVector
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
import java.time.YearMonth
import java.time.ZoneId

enum class PlannerSection(val label: String, val icon: ImageVector) {
    Calendar("Kalender", Icons.Outlined.CalendarMonth),
    Alarm("Alarm", Icons.Outlined.Alarm),
    Todo("Todo", Icons.Outlined.CheckBox),
    Notes("Catatan", Icons.Outlined.Description),
    Goals("Target", Icons.Outlined.Flag),
}

private enum class CalViewMode(val label: String) { Month("Bulan"), Day("Hari") }
private enum class TodoFilter(val label: String) { All("Semua"), Open("Terbuka"), Done("Selesai") }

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
    selectedSection: PlannerSection,
    onSelectSection: (PlannerSection) -> Unit,
    onRefresh: () -> Unit,
) {
    val p = EeaaoColors.current
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var visibleMonth by remember { mutableStateOf(YearMonth.from(LocalDate.now())) }
    var calViewMode by remember { mutableStateOf(CalViewMode.Month) }

    var showCreateSheet by remember { mutableStateOf(false) }
    var createInitialMode by remember { mutableStateOf("schedule") }
    var showDatePicker by remember { mutableStateOf(false) }
    var showSyncMenu by remember { mutableStateOf(false) }
    var selectedBlock by remember { mutableStateOf<TimelineBlock?>(null) }
    var editingTask by remember { mutableStateOf<TaskItem?>(null) }
    var editingNote by remember { mutableStateOf<NoteItem?>(null) }
    var showNewNoteSheet by remember { mutableStateOf(false) }
    var showNewGoalSheet by remember { mutableStateOf(false) }

    fun openCreateFor(section: PlannerSection) {
        when (section) {
            PlannerSection.Calendar -> { createInitialMode = "schedule"; showCreateSheet = true }
            PlannerSection.Alarm -> { createInitialMode = "alarm"; showCreateSheet = true }
            PlannerSection.Todo -> { createInitialMode = "task"; showCreateSheet = true }
            PlannerSection.Notes -> showNewNoteSheet = true
            PlannerSection.Goals -> showNewGoalSheet = true
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
            // Unmistakable top bar for Kalender, Alarm, Todo, Catatan, Target
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                shape = RoundedCornerShape(16.dp),
                color = p.subtle,
                border = BorderStroke(1.dp, p.border)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    PlannerSection.entries.forEach { sec ->
                        val active = sec == selectedSection
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) p.surface else Color.Transparent)
                                .clickable { onSelectSection(sec) }
                                .padding(vertical = 8.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                sec.icon,
                                contentDescription = sec.label,
                                tint = if (active) p.accent else p.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                sec.label,
                                fontSize = 10.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) p.accent else p.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            PullToRefreshBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f)
            ) {
                AnimatedContent(targetState = selectedSection, label = "plannerSection") { sec ->
                    when (sec) {
                        PlannerSection.Calendar -> CalendarTabContent(
                            uiState = uiState,
                            selectedDate = selectedDate,
                            visibleMonth = visibleMonth,
                            calViewMode = calViewMode,
                            showSyncMenu = showSyncMenu,
                            onToggleSyncMenu = { showSyncMenu = it },
                            onSync = { controller.syncExternal(it) },
                            onSelectDate = {
                                selectedDate = it
                                visibleMonth = YearMonth.from(it)
                            },
                            onChangeMonth = { visibleMonth = it },
                            onOpenDatePicker = { showDatePicker = true },
                            onToggleViewMode = {
                                calViewMode = if (calViewMode == CalViewMode.Month) CalViewMode.Day else CalViewMode.Month
                            },
                            onSelectBlock = { selectedBlock = it },
                            onToggleTask = { controller.toggleTask(it) },
                            onEditTask = { editingTask = it },
                            onToggleAlarm = { a, en -> controller.toggleAlarm(a, en) },
                            onDeleteSchedule = { controller.deleteSchedule(it) },
                        )

                        PlannerSection.Alarm -> AlarmTabContent(
                            alarms = uiState.alarms,
                            isLocalMode = uiState.isLocalMode,
                            onToggleAlarm = { a, en -> controller.toggleAlarm(a, en) },
                            onDeleteAlarm = { controller.deleteAlarm(it) },
                            onAddAlarmClick = { openCreateFor(PlannerSection.Alarm) },
                        )

                        PlannerSection.Todo -> TodoTabContent(
                            tasks = uiState.tasks,
                            todos = uiState.todos,
                            onAddTodoInline = { controller.addTodo(it) },
                            onToggleTask = { controller.toggleTask(it) },
                            onEditTask = { editingTask = it },
                            onDeleteTask = { controller.deleteTask(it) },
                            onToggleTodo = { controller.toggleTodo(it) },
                            onDeleteTodo = { controller.deleteTodo(it) },
                        )

                        PlannerSection.Notes -> NotesTabContent(
                            container = container,
                            isLocalMode = uiState.isLocalMode,
                            notes = uiState.notes,
                            onEditNote = { editingNote = it },
                            onDeleteNote = { controller.deleteNote(it) },
                            onAddNoteClick = { showNewNoteSheet = true },
                        )

                        PlannerSection.Goals -> GoalsTabContent(
                            goals = uiState.goals,
                            onUpdateValue = { g, v -> controller.updateGoalValue(g, v) },
                            onDelete = { controller.deleteGoal(it) },
                            onAddGoalClick = { showNewGoalSheet = true },
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { openCreateFor(selectedSection) },
            shape = RoundedCornerShape(16.dp),
            containerColor = p.accent,
            contentColor = p.onAccent,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 18.dp)
        ) {
            Icon(
                when (selectedSection) {
                    PlannerSection.Alarm -> Icons.Outlined.AlarmAdd
                    PlannerSection.Notes -> Icons.Outlined.EditNote
                    else -> Icons.Outlined.Add
                },
                contentDescription = "Tambah ${selectedSection.label}"
            )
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
                        val picked = Instant.ofEpochMilli(millis).atZone(ZoneId.of("UTC")).toLocalDate()
                        selectedDate = picked
                        visibleMonth = YearMonth.from(picked)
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
            Column(
                Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Edit Tugas", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                OutlinedSoftField(title, { title = it }, "Judul tugas...")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("low" to "Rendah", "medium" to "Sedang", "high" to "Tinggi").forEach { (k, lbl) ->
                        FilterChip(selected = prio == k, onClick = { prio = k }, label = { Text(lbl) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { controller.deleteTask(task.id); editingTask = null },
                        modifier = Modifier.weight(1f)
                    ) { Text("Hapus", color = p.err) }
                    Button(
                        onClick = {
                            if (title.isNotBlank()) {
                                controller.editTask(task.id, title.trim(), prio, task.status, task.dueAt)
                                editingTask = null
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Simpan") }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    // Note Create/Edit Sheet
    if (showNewNoteSheet || editingNote != null) {
        val current = editingNote
        ModalBottomSheet(
            onDismissRequest = { showNewNoteSheet = false; editingNote = null },
            containerColor = p.surface
        ) {
            var title by remember(current) { mutableStateOf(current?.title ?: "") }
            var body by remember(current) { mutableStateOf(current?.body ?: "") }
            var tags by remember(current) { mutableStateOf(current?.tags?.ifBlank { "umum" } ?: "umum") }
            Column(
                Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(if (current == null) "Catatan Baru" else "Edit Catatan", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                OutlinedSoftField(title, { title = it }, "Judul catatan...")
                OutlinedSoftField(body, { body = it }, "Tulis isi catatan...", singleLine = false, modifier = Modifier.heightIn(min = 120.dp))
                OutlinedSoftField(tags, { tags = it }, "Tag (mis. kerja, pribadi)")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (current != null) {
                        OutlinedButton(
                            onClick = { controller.deleteNote(current.id); editingNote = null },
                            modifier = Modifier.weight(1f)
                        ) { Text("Hapus", color = p.err) }
                    }
                    Button(
                        onClick = {
                            if (title.isBlank()) return@Button
                            if (current == null) controller.addNote(title.trim(), body.trim(), tags.trim())
                            else controller.updateNote(current.id, title.trim(), body.trim(), tags.trim())
                            showNewNoteSheet = false; editingNote = null
                        },
                        enabled = title.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) { Text(if (current == null) "Simpan" else "Perbarui") }
                }
                Spacer(Modifier.height(22.dp))
            }
        }
    }

    // Goal Create Sheet
    if (showNewGoalSheet) {
        ModalBottomSheet(onDismissRequest = { showNewGoalSheet = false }, containerColor = p.surface) {
            var title by remember { mutableStateOf("") }
            var target by remember { mutableStateOf("10") }
            var unit by remember { mutableStateOf("kali") }
            Column(
                Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Target Baru", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                OutlinedSoftField(title, { title = it }, "Nama target...")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedSoftField(target, { target = it }, "Angka target", Modifier.weight(1f))
                    OutlinedSoftField(unit, { unit = it }, "Satuan", Modifier.weight(1f))
                }
                Button(
                    onClick = {
                        val n = target.toDoubleOrNull()?.coerceAtLeast(1.0) ?: 10.0
                        if (title.isNotBlank()) {
                            controller.addGoal(title.trim(), n, unit.trim().ifBlank { "kali" })
                            showNewGoalSheet = false
                        }
                    },
                    enabled = title.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Tambah Target") }
                Spacer(Modifier.height(22.dp))
            }
        }
    }

    if (showCreateSheet) {
        ModalBottomSheet(onDismissRequest = { showCreateSheet = false }, containerColor = p.surface) {
            PlannerCreateSheet(
                initialMode = createInitialMode,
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

// ============================================================================
// 1. KALENDER (Full Month Grid + Day Timeline)
// ============================================================================
@Composable
private fun CalendarTabContent(
    uiState: WorkspaceUiState,
    selectedDate: LocalDate,
    visibleMonth: YearMonth,
    calViewMode: CalViewMode,
    showSyncMenu: Boolean,
    onToggleSyncMenu: (Boolean) -> Unit,
    onSync: (String) -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onChangeMonth: (YearMonth) -> Unit,
    onOpenDatePicker: () -> Unit,
    onToggleViewMode: () -> Unit,
    onSelectBlock: (TimelineBlock) -> Unit,
    onToggleTask: (TaskItem) -> Unit,
    onEditTask: (TaskItem) -> Unit,
    onToggleAlarm: (AlarmItem, Boolean) -> Unit,
    onDeleteSchedule: (String) -> Unit,
) {
    val p = EeaaoColors.current
    val daySchedules = remember(selectedDate, uiState.schedules) {
        uiState.schedules.filter { Formatters.matchesRruleOnDate(it.startAt, it.rrule, selectedDate) }
    }
    val dayAlarms = remember(selectedDate, uiState.alarms) {
        uiState.alarms.filter { Formatters.matchesRruleOnDate(it.triggerAt, it.rrule, selectedDate) }
    }
    val dayTasks = remember(selectedDate, uiState.tasks) {
        uiState.tasks.filter { Formatters.localDateOf(it.dueAt) == selectedDate }
    }
    val dayHolidays = remember(selectedDate, uiState.holidays) {
        uiState.holidays.filter { Formatters.localDateOf(it.date) == selectedDate }
    }
    val dayBlocks = remember(daySchedules, dayAlarms, dayTasks, p) {
        buildList {
            daySchedules.forEach { s ->
                val hm = Formatters.hourMinuteOf(s.startAt) ?: (9 to 0)
                val endHm = Formatters.hourMinuteOf(s.endAt)
                val startMin = hm.first * 60 + hm.second
                val dur = if (endHm != null) (endHm.first * 60 + endHm.second - startMin).coerceAtLeast(35) else 60
                add(TimelineBlock(s.id, s.title, "${Formatters.shortTime(s.startAt)} · ${Formatters.rruleLabelId(s.rrule)}", startMin, dur, p.infoSoft, p.info, "schedule"))
            }
            dayAlarms.forEach { a ->
                val hm = Formatters.hourMinuteOf(a.triggerAt) ?: (8 to 0)
                add(TimelineBlock(a.id, "Alarm · ${a.title}", "${Formatters.shortTime(a.triggerAt)} · ${Formatters.rruleLabelId(a.rrule)}", hm.first * 60 + hm.second, 42, p.warnSoft, p.warn, "alarm"))
            }
            dayTasks.forEach { t ->
                val hm = Formatters.hourMinuteOf(t.dueAt) ?: (15 to 0)
                val bg = if (t.priority == "high") p.errSoft else p.okSoft
                val ac = if (t.priority == "high") p.err else p.ok
                add(TimelineBlock(t.id, t.title, "${t.priority} · ${t.status}", hm.first * 60 + hm.second, 52, bg, ac, "task"))
            }
        }.sortedBy { it.startMin }
    }

    Column(Modifier.fillMaxSize()) {
        // Calendar Header
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable(onClick = onOpenDatePicker)
            ) {
                Text(
                    Formatters.monthLabelId(visibleMonth.atDay(1)),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.textPrimary
                )
                Icon(Icons.Outlined.ArrowDropDown, "Pilih tanggal", tint = p.textMuted)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = p.surface,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.clickable { onSelectDate(LocalDate.now()) }
                ) {
                    Text("Hari Ini", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                }
                Box {
                    IconButton(onClick = { onToggleSyncMenu(true) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Sync, "Sinkronisasi", tint = p.textPrimary, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = showSyncMenu, onDismissRequest = { onToggleSyncMenu(false) }) {
                        DropdownMenuItem(text = { Text("Sync Libur Nasional") }, onClick = { onToggleSyncMenu(false); onSync("Libur Nasional") })
                        DropdownMenuItem(text = { Text("Sync Google Calendar") }, onClick = { onToggleSyncMenu(false); onSync("Google Calendar") })
                        DropdownMenuItem(text = { Text("Sync Notion") }, onClick = { onToggleSyncMenu(false); onSync("Notion") })
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = p.accentSoft,
                    modifier = Modifier.clickable(onClick = onToggleViewMode)
                ) {
                    Text(
                        if (calViewMode == CalViewMode.Month) "Bulan ⇄ Hari" else "Hari ⇄ Bulan",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.accent,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        if (calViewMode == CalViewMode.Month) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    SoftCard(padding = 12.dp) {
                        MonthGridHeader(
                            visibleMonth = visibleMonth,
                            onPrev = { onChangeMonth(visibleMonth.minusMonths(1)) },
                            onNext = { onChangeMonth(visibleMonth.plusMonths(1)) },
                        )
                        Spacer(Modifier.height(6.dp))
                        MonthCalendarGrid(
                            visibleMonth = visibleMonth,
                            selectedDate = selectedDate,
                            uiState = uiState,
                            onSelectDate = onSelectDate
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            LegendDot(p.info, "Jadwal")
                            LegendDot(p.warn, "Alarm / Libur")
                            LegendDot(p.ok, "Tugas")
                        }
                    }
                }

                item {
                    SoftCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${Formatters.dayShortId(selectedDate)}, ${selectedDate.dayOfMonth} ${Formatters.monthLabelId(selectedDate)}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp
                            )
                            Text("${daySchedules.size + dayAlarms.size + dayTasks.size} item", fontSize = 12.sp, color = p.textMuted)
                        }
                        if (dayHolidays.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            dayHolidays.forEach { h -> StatusPill("Libur · ${h.name}", PillTone.Warn, showDot = true) }
                        }
                        Spacer(Modifier.height(10.dp))
                        if (daySchedules.isEmpty() && dayAlarms.isEmpty() && dayTasks.isEmpty()) {
                            EmptyState("Belum ada jadwal pada tanggal ini · ketuk + untuk menambah.")
                        } else {
                            daySchedules.forEach { s ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(Modifier.width(4.dp).height(34.dp).clip(RoundedCornerShape(4.dp)).background(p.info))
                                    Column(Modifier.weight(1f)) {
                                        Text(s.title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                        Text("${Formatters.shortTime(s.startAt)}–${Formatters.shortTime(s.endAt)} · ${Formatters.rruleLabelId(s.rrule)}", fontSize = 11.5.sp, color = p.textMuted)
                                    }
                                    IconButton(onClick = { onDeleteSchedule(s.id) }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.textSoft, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            dayAlarms.forEach { a ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(Modifier.width(4.dp).height(34.dp).clip(RoundedCornerShape(4.dp)).background(p.warn))
                                    Column(Modifier.weight(1f)) {
                                        Text("Alarm · ${a.title}", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                        Text("${Formatters.shortTime(a.triggerAt)} · ${Formatters.rruleLabelId(a.rrule)}", fontSize = 11.5.sp, color = p.textMuted)
                                    }
                                    Switch(checked = a.enabled, onCheckedChange = { onToggleAlarm(a, it) })
                                }
                            }
                            dayTasks.forEach { t ->
                                val done = t.status == "done"
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                        null, tint = if (done) p.ok else p.accent,
                                        modifier = Modifier.size(21.dp).clickable { onToggleTask(t) }
                                    )
                                    Column(Modifier.weight(1f).clickable { onEditTask(t) }) {
                                        Text(t.title, textDecoration = if (done) TextDecoration.LineThrough else null, color = if (done) p.textMuted else p.textPrimary, fontWeight = FontWeight.Medium)
                                        Text("Tugas · ${t.priority} · ${Formatters.shortTime(t.dueAt)}", fontSize = 11.5.sp, color = p.textMuted)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val weekDays = remember(selectedDate) {
                val monday = selectedDate.minusDays((selectedDate.dayOfWeek.value - 1).toLong())
                (0..6).map { monday.plusDays(it.toLong()) }
            }
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onSelectDate(selectedDate.minusWeeks(1)) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Outlined.ChevronLeft, "Minggu sebelumnya", tint = p.textMuted)
                }
                Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                    weekDays.forEach { d ->
                        val isSel = d == selectedDate
                        val isToday = d == LocalDate.now()
                        Column(
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { onSelectDate(d) }.padding(vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(Formatters.dayShortId(d), fontSize = 10.sp, color = if (isSel || isToday) p.accent else p.textMuted)
                            Spacer(Modifier.height(3.dp))
                            Box(
                                Modifier.size(29.dp).clip(CircleShape).background(when { isSel -> p.accent; isToday -> p.accentSoft; else -> Color.Transparent }),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("${d.dayOfMonth}", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = when { isSel -> p.onAccent; isToday -> p.accent; else -> p.textPrimary })
                            }
                        }
                    }
                }
                IconButton(onClick = { onSelectDate(selectedDate.plusWeeks(1)) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Outlined.ChevronRight, "Minggu berikutnya", tint = p.textMuted)
                }
            }
            HairlineDivider()
            DayTimelineGrid(
                blocks = dayBlocks,
                showNowLine = selectedDate == LocalDate.now(),
                onSelectBlock = onSelectBlock,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun MonthGridHeader(visibleMonth: YearMonth, onPrev: () -> Unit, onNext: () -> Unit) {
    val p = EeaaoColors.current
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(onClick = onPrev, modifier = Modifier.size(32.dp)) { Icon(Icons.Outlined.ChevronLeft, "Bulan sebelumnya") }
            Text(Formatters.monthLabelId(visibleMonth.atDay(1)), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            IconButton(onClick = onNext, modifier = Modifier.size(32.dp)) { Icon(Icons.Outlined.ChevronRight, "Bulan berikutnya") }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            listOf("Sen", "Sel", "Rab", "Kam", "Jum", "Sab", "Min").forEachIndexed { idx, d ->
                Text(
                    d,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (idx == 6) p.err else p.textMuted,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun MonthCalendarGrid(
    visibleMonth: YearMonth,
    selectedDate: LocalDate,
    uiState: WorkspaceUiState,
    onSelectDate: (LocalDate) -> Unit,
) {
    val p = EeaaoColors.current
    val firstOfMonth = visibleMonth.atDay(1)
    val leadingBlanks = firstOfMonth.dayOfWeek.value - 1
    val daysInMonth = visibleMonth.lengthOfMonth()
    val totalCells = ((leadingBlanks + daysInMonth + 6) / 7) * 7
    val today = LocalDate.now()

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (rowStart in 0 until totalCells step 7) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0..6) {
                    val idx = rowStart + col
                    val dayNum = idx - leadingBlanks + 1
                    if (dayNum < 1 || dayNum > daysInMonth) {
                        Spacer(Modifier.weight(1f).height(44.dp))
                    } else {
                        val date = visibleMonth.atDay(dayNum)
                        val isSel = date == selectedDate
                        val isToday = date == today
                        val hasSch = uiState.schedules.any { Formatters.matchesRruleOnDate(it.startAt, it.rrule, date) }
                        val hasAlm = uiState.alarms.any { Formatters.matchesRruleOnDate(it.triggerAt, it.rrule, date) }
                        val hasHol = uiState.holidays.any { Formatters.localDateOf(it.date) == date }
                        val hasTsk = uiState.tasks.any { Formatters.localDateOf(it.dueAt) == date }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(when { isSel -> p.accent; isToday -> p.accentSoft; else -> Color.Transparent })
                                .clickable { onSelectDate(date) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                "$dayNum",
                                fontSize = 13.sp,
                                fontWeight = if (isSel || isToday) FontWeight.Bold else FontWeight.Medium,
                                color = when {
                                    isSel -> p.onAccent
                                    isToday -> p.accent
                                    col == 6 || hasHol -> p.err
                                    else -> p.textPrimary
                                }
                            )
                            Spacer(Modifier.height(3.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                if (hasSch) Box(Modifier.size(4.dp).clip(CircleShape).background(if (isSel) Color.White else p.info))
                                if (hasAlm || hasHol) Box(Modifier.size(4.dp).clip(CircleShape).background(if (isSel) Color(0xFFFFE08A) else p.warn))
                                if (hasTsk) Box(Modifier.size(4.dp).clip(CircleShape).background(if (isSel) Color(0xFFA8F5C8) else p.ok))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    val p = EeaaoColors.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(label, fontSize = 10.5.sp, color = p.textMuted)
    }
}

// ============================================================================
// 2. ALARM (Google Clock-style dedicated view)
// ============================================================================
@Composable
private fun AlarmTabContent(
    alarms: List<AlarmItem>,
    isLocalMode: Boolean,
    onToggleAlarm: (AlarmItem, Boolean) -> Unit,
    onDeleteAlarm: (String) -> Unit,
    onAddAlarmClick: () -> Unit,
) {
    val p = EeaaoColors.current
    val activeCount = alarms.count { it.enabled }
    val nextAlarm = alarms.filter { it.enabled }.minByOrNull { it.triggerAt }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SoftCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Alarm", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = p.textPrimary)
                        Text(
                            if (activeCount == 0) "Tidak ada alarm aktif"
                            else "$activeCount alarm aktif${nextAlarm?.let { " · berikutnya ${Formatters.shortTime(it.triggerAt)}" } ?: ""}",
                            fontSize = 12.5.sp,
                            color = p.textMuted
                        )
                    }
                    StatusPill(if (isLocalMode) "Lokal" else "Server Sync", if (isLocalMode) PillTone.Warn else PillTone.Ok, showDot = true)
                }
            }
        }
        if (alarms.isEmpty()) {
            item {
                SoftCard {
                    Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Outlined.AlarmOff, null, tint = p.textSoft, modifier = Modifier.size(34.dp))
                        Text("Belum ada alarm", fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                        Text("Buat pengingat harian, mingguan, atau sekali bunyi.", fontSize = 12.5.sp, color = p.textMuted)
                        Button(onClick = onAddAlarmClick, shape = RoundedCornerShape(12.dp)) { Text("Buat Alarm") }
                    }
                }
            }
        } else {
            items(alarms, key = { it.id }) { a ->
                SoftCard(padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                Formatters.shortTime(a.triggerAt),
                                fontSize = 30.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (a.enabled) p.textPrimary else p.textSoft
                            )
                            Text(
                                a.title,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (a.enabled) p.textPrimary else p.textMuted
                            )
                            Spacer(Modifier.height(4.dp))
                            StatusPill(Formatters.rruleLabelId(a.rrule), if (a.enabled) PillTone.Accent else PillTone.Neutral)
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Switch(checked = a.enabled, onCheckedChange = { onToggleAlarm(a, it) })
                            IconButton(onClick = { onDeleteAlarm(a.id) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Outlined.DeleteOutline, "Hapus alarm", tint = p.textSoft, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 3. TODO & TUGAS (Inline quick-add + Filter chips)
// ============================================================================
@Composable
private fun TodoTabContent(
    tasks: List<TaskItem>,
    todos: List<TodoItem>,
    onAddTodoInline: (String) -> Unit,
    onToggleTask: (TaskItem) -> Unit,
    onEditTask: (TaskItem) -> Unit,
    onDeleteTask: (String) -> Unit,
    onToggleTodo: (TodoItem) -> Unit,
    onDeleteTodo: (String) -> Unit,
) {
    val p = EeaaoColors.current
    var quickTodo by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(TodoFilter.All) }

    val filteredTasks = remember(tasks, filter) {
        when (filter) {
            TodoFilter.All -> tasks
            TodoFilter.Open -> tasks.filter { it.status != "done" }
            TodoFilter.Done -> tasks.filter { it.status == "done" }
        }
    }
    val filteredTodos = remember(todos, filter) {
        when (filter) {
            TodoFilter.All -> todos
            TodoFilter.Open -> todos.filter { !it.done }
            TodoFilter.Done -> todos.filter { it.done }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SoftCard(padding = 12.dp) {
                Text("Todo & Tugas", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedSoftField(quickTodo, { quickTodo = it }, "Tambah todo cepat...", Modifier.weight(1f))
                    FilledIconButton(
                        onClick = {
                            if (quickTodo.isNotBlank()) {
                                onAddTodoInline(quickTodo.trim())
                                quickTodo = ""
                            }
                        },
                        enabled = quickTodo.isNotBlank(),
                        modifier = Modifier.size(50.dp)
                    ) { Icon(Icons.Outlined.Add, "Tambah todo") }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TodoFilter.entries.forEach { f ->
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                    }
                }
            }
        }

        item {
            SoftCard {
                Text("Checklist Todo (${filteredTodos.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Spacer(Modifier.height(8.dp))
                if (filteredTodos.isEmpty()) EmptyState("Tidak ada checklist todo.")
                filteredTodos.forEachIndexed { i, td ->
                    if (i > 0) HairlineDivider(Modifier.padding(vertical = 6.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            if (td.done) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                            null, tint = if (td.done) p.ok else p.textMuted,
                            modifier = Modifier.size(22.dp).clickable { onToggleTodo(td) }
                        )
                        Text(
                            td.title,
                            modifier = Modifier.weight(1f).clickable { onToggleTodo(td) },
                            textDecoration = if (td.done) TextDecoration.LineThrough else null,
                            color = if (td.done) p.textMuted else p.textPrimary
                        )
                        IconButton(onClick = { onDeleteTodo(td.id) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.textSoft, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        item {
            SoftCard {
                Text("Tugas (${filteredTasks.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Spacer(Modifier.height(8.dp))
                if (filteredTasks.isEmpty()) EmptyState("Tidak ada tugas. Ketuk + untuk menambah.")
                filteredTasks.forEachIndexed { i, t ->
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
                        StatusPill(
                            when (t.priority) { "high" -> "Tinggi"; "low" -> "Rendah"; else -> "Sedang" },
                            when (t.priority) { "high" -> PillTone.Error; "low" -> PillTone.Ok; else -> PillTone.Neutral }
                        )
                        IconButton(onClick = { onDeleteTask(t.id) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.textSoft, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 4. CATATAN (Google Keep-style full page + FTS5 search + tags)
// ============================================================================
@Composable
private fun NotesTabContent(
    container: AppContainer,
    isLocalMode: Boolean,
    notes: List<NoteItem>,
    onEditNote: (NoteItem) -> Unit,
    onDeleteNote: (String) -> Unit,
    onAddNoteClick: () -> Unit,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var serverResults by remember { mutableStateOf<List<NoteItem>?>(null) }

    val allTags = remember(notes) {
        notes.flatMap { it.tags.split(",") }.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(12)
    }
    val visibleNotes = remember(notes, serverResults, query, selectedTag) {
        val base = serverResults ?: notes
        base.filter { n ->
            val tagOk = selectedTag == null || n.tags.split(",").map { it.trim() }.contains(selectedTag)
            val qOk = query.isBlank() || serverResults != null ||
                n.title.contains(query, ignoreCase = true) ||
                n.body.contains(query, ignoreCase = true) ||
                n.tags.contains(query, ignoreCase = true)
            tagOk && qOk
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SoftCard(padding = 12.dp) {
                Text(if (isLocalMode) "Catatan" else "Catatan & FTS5", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedSoftField(query, { query = it; if (it.isBlank()) serverResults = null }, "Cari catatan...", Modifier.weight(1f))
                    Button(
                        onClick = {
                            if (!isLocalMode && query.isNotBlank()) {
                                scope.launch { serverResults = runCatching { container.api.searchNotes(query) }.getOrNull() }
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.height(54.dp)
                    ) { Text("Cari") }
                }
                if (allTags.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item { FilterChip(selected = selectedTag == null, onClick = { selectedTag = null }, label = { Text("Semua") }) }
                        items(allTags) { tag ->
                            FilterChip(selected = selectedTag == tag, onClick = { selectedTag = if (selectedTag == tag) null else tag }, label = { Text("#$tag") })
                        }
                    }
                }
            }
        }
        if (visibleNotes.isEmpty()) {
            item {
                SoftCard {
                    Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Outlined.Description, null, tint = p.textSoft, modifier = Modifier.size(34.dp))
                        Text("Tidak ada catatan", fontWeight = FontWeight.SemiBold)
                        Button(onClick = onAddNoteClick, shape = RoundedCornerShape(12.dp)) { Text("Tulis Catatan") }
                    }
                }
            }
        } else {
            items(visibleNotes, key = { it.id }) { n ->
                SoftCard(modifier = Modifier.clickable { onEditNote(n) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(n.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onDeleteNote(n.id) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.textSoft, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (n.body.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(n.body, fontSize = 13.sp, color = p.textMuted, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                    if (n.tags.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            n.tags.split(",").map { it.trim() }.filter { it.isNotBlank() }.take(3).forEach {
                                StatusPill("#$it", PillTone.Info)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 5. TARGET (Goals)
// ============================================================================
@Composable
private fun GoalsTabContent(
    goals: List<GoalItem>,
    onUpdateValue: (GoalItem, Double) -> Unit,
    onDelete: (String) -> Unit,
    onAddGoalClick: () -> Unit,
) {
    val p = EeaaoColors.current
    val avgPct = if (goals.isEmpty()) 0 else (goals.map { it.progressPct }.average()).toInt()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SoftCard {
                Text("Target (Goals)", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("${goals.size} target · rata-rata progres $avgPct%", fontSize = 12.5.sp, color = p.textMuted)
                Spacer(Modifier.height(8.dp))
                ThinProgressBar(avgPct / 100f, p.accent, height = 8.dp)
            }
        }
        if (goals.isEmpty()) {
            item {
                SoftCard {
                    Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Outlined.Flag, null, tint = p.textSoft, modifier = Modifier.size(34.dp))
                        Text("Belum ada target", fontWeight = FontWeight.SemiBold)
                        Button(onClick = onAddGoalClick, shape = RoundedCornerShape(12.dp)) { Text("Tambah Target") }
                    }
                }
            }
        } else {
            items(goals, key = { it.id }) { g ->
                SoftCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(g.title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("${g.currentValue.toInt()} / ${g.targetValue.toInt()} ${g.unit} · ${g.progressPct.toInt()}%", fontSize = 12.5.sp, color = p.textMuted)
                        }
                        IconButton(onClick = { onUpdateValue(g, g.currentValue - 1.0) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Outlined.Remove, "Kurang") }
                        IconButton(onClick = { onUpdateValue(g, g.currentValue + 1.0) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Outlined.Add, "Tambah") }
                        IconButton(onClick = { onDelete(g.id) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.err) }
                    }
                    Spacer(Modifier.height(8.dp))
                    ThinProgressBar((g.progressPct / 100.0).toFloat(), p.accent, height = 7.dp)
                }
            }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlannerCreateSheet(
    initialMode: String,
    selectedDate: LocalDate,
    onCreateSchedule: (String, Int, Int, String?) -> Unit,
    onCreateTask: (String, String, Int, Int) -> Unit,
    onCreateTodo: (String) -> Unit,
    onCreateAlarm: (String, Int, Int, String?) -> Unit,
) {
    val p = EeaaoColors.current
    var mode by remember(initialMode) { mutableStateOf(initialMode) }
    var title by remember { mutableStateOf("") }
    var prio by remember { mutableStateOf("medium") }
    var rrule by remember { mutableStateOf<String?>(null) }
    var showTimePicker by remember { mutableStateOf(false) }
    val timeState = rememberTimePickerState(initialHour = (LocalTime.now().hour + 1).coerceAtMost(23), initialMinute = 0, is24Hour = true)

    Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Tambah ke $selectedDate", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("schedule" to "Jadwal", "alarm" to "Alarm", "task" to "Tugas", "todo" to "Todo").forEach { (k, lbl) ->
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
