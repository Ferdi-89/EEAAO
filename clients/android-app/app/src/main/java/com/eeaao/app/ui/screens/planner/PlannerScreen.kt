package com.eeaao.app.ui.screens.planner

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.AppContainer
import com.eeaao.app.core.data.*
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.util.Formatters
import com.eeaao.app.ui.components.*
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

    var showCreateSheet by remember { mutableStateOf(false) }
    var createInitialMode by remember { mutableStateOf("schedule") }
    var createInitialHour by remember { mutableStateOf((LocalTime.now().hour + 1).coerceAtMost(23)) }
    var createGoalId by remember { mutableStateOf<String?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }
    var selectedBlock by remember { mutableStateOf<TimelineBlock?>(null) }

    var editingTask by remember { mutableStateOf<TaskItem?>(null) }
    var editingSchedule by remember { mutableStateOf<ScheduleItem?>(null) }
    var editingAlarm by remember { mutableStateOf<AlarmItem?>(null) }
    var editingNote by remember { mutableStateOf<NoteItem?>(null) }
    var showNewNoteSheet by remember { mutableStateOf(false) }
    var editingGoal by remember { mutableStateOf<GoalItem?>(null) }
    var showNewGoalSheet by remember { mutableStateOf(false) }
    var showHolidaySheet by remember { mutableStateOf(false) }

    fun openCreateFor(section: PlannerSection, hour: Int? = null, goalId: String? = null) {
        if (hour != null) createInitialHour = hour
        createGoalId = goalId
        when (section) {
            PlannerSection.Calendar -> { createInitialMode = "schedule"; showCreateSheet = true }
            PlannerSection.Alarm -> { createInitialMode = "alarm"; showCreateSheet = true }
            PlannerSection.Todo -> { createInitialMode = "task"; showCreateSheet = true }
            PlannerSection.Notes -> showNewNoteSheet = true
            PlannerSection.Goals -> showNewGoalSheet = true
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Main content area fills top cleanly; sub-tabs sit ergonomically at the BOTTOM!
        Box(Modifier.weight(1f).fillMaxWidth()) {
            PullToRefreshBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize()
            ) {
                AnimatedContent(targetState = selectedSection, label = "plannerSection") { sec ->
                    when (sec) {
                        PlannerSection.Calendar -> CalendarTabContent(
                            uiState = uiState,
                            selectedDate = selectedDate,
                            visibleMonth = visibleMonth,
                            onSelectDate = {
                                selectedDate = it
                                visibleMonth = YearMonth.from(it)
                            },
                            onChangeMonth = { visibleMonth = it },
                            onOpenDatePicker = { showDatePicker = true },
                            onSync = { controller.syncExternal(it) },
                            onQuickCreateAtHour = { h -> openCreateFor(PlannerSection.Calendar, h) },
                            onAddHolidayClick = { showHolidaySheet = true },
                            onDeleteHoliday = { controller.deleteHoliday(it) },
                            onEditSchedule = { editingSchedule = it },
                            onDeleteSchedule = { controller.deleteSchedule(it) },
                            onEditTask = { editingTask = it },
                            onToggleTask = { controller.toggleTask(it) },
                            onEditAlarm = { editingAlarm = it },
                            onToggleAlarm = { a, en -> controller.toggleAlarm(a, en) },
                            onSelectBlock = { selectedBlock = it },
                        )

                        PlannerSection.Alarm -> AlarmTabContent(
                            alarms = uiState.alarms,
                            isLocalMode = uiState.isLocalMode,
                            onToggleAlarm = { a, en -> controller.toggleAlarm(a, en) },
                            onEditAlarm = { editingAlarm = it },
                            onSnoozeAlarm = { a, m -> controller.snoozeAlarm(a, m) },
                            onRingAlarm = { controller.ringAlarm(it) },
                            onDuplicateAlarm = { a -> controller.addAlarm("${a.title} (Salinan)", a.triggerAt, a.rrule) },
                            onDeleteAlarm = { controller.deleteAlarm(it) },
                            onQuickPreset = { title, iso, rrule -> controller.addAlarm(title, iso, rrule) },
                            onSetAllEnabled = { controller.setAllAlarmsEnabled(it) },
                            onAddAlarmClick = { openCreateFor(PlannerSection.Alarm) },
                        )

                        PlannerSection.Todo -> TodoTabContent(
                            tasks = uiState.tasks,
                            todos = uiState.todos,
                            onAddTodoInline = { controller.addTodo(it) },
                            onEditTodoTitle = { id, t -> controller.editTodoTitle(id, t) },
                            onToggleTodo = { controller.toggleTodo(it) },
                            onDeleteTodo = { controller.deleteTodo(it) },
                            onCompleteAllTodos = { controller.completeAllOpenTodos() },
                            onClearDoneTodos = { controller.clearDoneTodos() },
                            onToggleTask = { controller.toggleTask(it) },
                            onCycleTaskStatus = { t, st -> controller.setTaskStatus(t, st) },
                            onEditTask = { editingTask = it },
                            onDeleteTask = { controller.deleteTask(it) },
                            onClearDoneTasks = { controller.clearDoneTasks() },
                        )

                        PlannerSection.Notes -> NotesTabContent(
                            container = container,
                            isLocalMode = uiState.isLocalMode,
                            notes = uiState.notes,
                            onTogglePin = { controller.toggleNotePin(it) },
                            onEditNote = { editingNote = it },
                            onDuplicateNote = { n -> controller.addNote("${n.title} (Salinan)", n.body, n.tags, false) },
                            onDeleteNote = { controller.deleteNote(it) },
                            onAddNoteClick = { showNewNoteSheet = true },
                            onNotify = { controller.emitMessage(it) },
                        )

                        PlannerSection.Goals -> GoalsTabContent(
                            uiState = uiState,
                            controller = controller,
                            onEditGoal = { editingGoal = it },
                            onEditTask = { editingTask = it },
                            onEditSchedule = { editingSchedule = it },
                            onEditAlarm = { editingAlarm = it },
                            onEditNote = { editingNote = it },
                            onCreateInGoal = { gid, kind ->
                                createGoalId = gid
                                if (kind == "note") showNewNoteSheet = true
                                else { createInitialMode = kind; showCreateSheet = true }
                            },
                            onAddGoalClick = { showNewGoalSheet = true },
                        )
                    }
                }
            }

            FloatingActionButton(
                onClick = { openCreateFor(selectedSection) },
                shape = RoundedCornerShape(10.dp),
                containerColor = p.accent,
                contentColor = p.onAccent,
                elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp),
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 14.dp)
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

        // Docked BOTTOM Sub-Tab Bar (Kalender | Alarm | Todo | Catatan | Target) — flat Stitch hairline dock
        HairlineDivider()
        Surface(
            color = p.surface,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                PlannerSection.entries.forEach { sec ->
                    val active = sec == selectedSection
                    val badge = when (sec) {
                        PlannerSection.Alarm -> uiState.alarms.count { it.enabled }
                        PlannerSection.Todo -> uiState.todos.count { !it.done } + uiState.tasks.count { it.status != "done" }
                        PlannerSection.Notes -> uiState.notes.size
                        PlannerSection.Goals -> uiState.goals.count { it.progressPct < 100.0 }
                        PlannerSection.Calendar -> uiState.schedules.size
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (active) p.accentSoft else Color.Transparent,
                        modifier = Modifier.weight(1f).clickable { onSelectSection(sec) }
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Box {
                                Icon(sec.icon, sec.label, tint = if (active) p.accent else p.textMuted, modifier = Modifier.size(18.dp))
                                if (badge > 0) {
                                    Text(
                                        badge.coerceAtMost(99).toString(),
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (active) p.accent else p.textSoft,
                                        modifier = Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-3).dp)
                                    )
                                }
                            }
                            Text(
                                sec.label,
                                fontSize = 10.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) p.accent else p.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- SHARED DIALOGS & SHEETS ----
    if (showDatePicker) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = selectedDate.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val picked = Instant.ofEpochMilli(ms).atZone(ZoneId.of("UTC")).toLocalDate()
                        selectedDate = picked
                        visibleMonth = YearMonth.from(picked)
                    }
                    showDatePicker = false
                }) { Text("Pilih") }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("Batal") } }
        ) { DatePicker(state = state) }
    }

    selectedBlock?.let { blk ->
        AlertDialog(
            onDismissRequest = { selectedBlock = null },
            title = { Text(blk.title) },
            text = { Text("${blk.kind.uppercase()} · ${blk.subtitle}") },
            confirmButton = {
                TextButton(onClick = {
                    when (blk.kind) {
                        "schedule" -> editingSchedule = uiState.schedules.firstOrNull { it.id == blk.id }
                        "alarm" -> editingAlarm = uiState.alarms.firstOrNull { it.id == blk.id }
                        "task" -> editingTask = uiState.tasks.firstOrNull { it.id == blk.id }
                    }
                    selectedBlock = null
                }) { Text("Edit") }
            },
            dismissButton = {
                TextButton(onClick = {
                    when (blk.kind) {
                        "schedule" -> controller.deleteSchedule(blk.id)
                        "alarm" -> controller.deleteAlarm(blk.id)
                        "task" -> controller.deleteTask(blk.id)
                    }
                    selectedBlock = null
                }) { Text("Hapus", color = p.err) }
            }
        )
    }

    // Schedule Edit Sheet
    editingSchedule?.let { sch ->
        val startHm = Formatters.hourMinuteOf(sch.startAt) ?: (9 to 0)
        val endHm = Formatters.hourMinuteOf(sch.endAt) ?: (((startHm.first + 1).coerceAtMost(23)) to startHm.second)
        val baseDate = Formatters.localDateOf(sch.startAt) ?: selectedDate
        ModalBottomSheet(onDismissRequest = { editingSchedule = null }, containerColor = p.surface) {
            var title by remember(sch) { mutableStateOf(sch.title) }
            var desc by remember(sch) { mutableStateOf(sch.description) }
            var rrule by remember(sch) { mutableStateOf(sch.rrule) }
            var selectedGoalId by remember(sch) { mutableStateOf(sch.goalId ?: "") }
            val tStart = rememberTimePickerState(startHm.first, startHm.second, true)
            val tEnd = rememberTimePickerState(endHm.first, endHm.second, true)
            var pickWhich by remember { mutableStateOf<String?>(null) }
            Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text("Edit Jadwal", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                OutlinedSoftField(title, { title = it }, "Judul jadwal...")
                OutlinedSoftField(desc, { desc = it }, "Deskripsi / lokasi...", singleLine = false)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickWhich = "start" }, modifier = Modifier.weight(1f)) { Text("Mulai %02d:%02d".format(tStart.hour, tStart.minute)) }
                    OutlinedButton(onClick = { pickWhich = "end" }, modifier = Modifier.weight(1f)) { Text("Selesai %02d:%02d".format(tEnd.hour, tEnd.minute)) }
                }
                RruleSelector(rrule) { rrule = it }
                GoalLinkSelector(uiState.goals, selectedGoalId) { selectedGoalId = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { controller.deleteSchedule(sch.id); editingSchedule = null }, modifier = Modifier.weight(1f)) { Text("Hapus", color = p.err) }
                    Button(onClick = {
                        if (title.isBlank()) return@Button
                        val sIso = baseDate.atTime(tStart.hour, tStart.minute).atZone(ZoneId.systemDefault()).toInstant().toString()
                        val eIso = baseDate.atTime(tEnd.hour, tEnd.minute).atZone(ZoneId.systemDefault()).toInstant().toString()
                        controller.editSchedule(sch.id, title.trim(), sIso, eIso, rrule, desc.trim(), selectedGoalId)
                        editingSchedule = null
                    }, modifier = Modifier.weight(1f)) { Text("Simpan") }
                }
                Spacer(Modifier.height(22.dp))
            }
            if (pickWhich != null) {
                AlertDialog(
                    onDismissRequest = { pickWhich = null },
                    confirmButton = { TextButton(onClick = { pickWhich = null }) { Text("OK") } },
                    text = { TimePicker(state = if (pickWhich == "start") tStart else tEnd) }
                )
            }
        }
    }

    // Alarm Edit Sheet
    editingAlarm?.let { alm ->
        val hm = Formatters.hourMinuteOf(alm.triggerAt) ?: (7 to 0)
        val baseDate = Formatters.localDateOf(alm.triggerAt) ?: LocalDate.now()
        ModalBottomSheet(onDismissRequest = { editingAlarm = null }, containerColor = p.surface) {
            var title by remember(alm) { mutableStateOf(alm.title) }
            var rrule by remember(alm) { mutableStateOf(alm.rrule) }
            var enabled by remember(alm) { mutableStateOf(alm.enabled) }
            var selectedGoalId by remember(alm) { mutableStateOf(alm.goalId ?: "") }
            val tState = rememberTimePickerState(hm.first, hm.second, true)
            Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Edit Alarm", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                TimePicker(state = tState, modifier = Modifier.align(Alignment.CenterHorizontally))
                OutlinedSoftField(title, { title = it }, "Label alarm...")
                RruleSelector(rrule) { rrule = it }
                GoalLinkSelector(uiState.goals, selectedGoalId) { selectedGoalId = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { controller.deleteAlarm(alm.id); editingAlarm = null }, modifier = Modifier.weight(1f)) { Text("Hapus", color = p.err) }
                    Button(onClick = {
                        if (title.isBlank()) return@Button
                        val iso = baseDate.atTime(tState.hour, tState.minute).atZone(ZoneId.systemDefault()).toInstant().toString()
                        controller.editAlarm(alm.id, title.trim(), iso, rrule, enabled, selectedGoalId)
                        editingAlarm = null
                    }, modifier = Modifier.weight(1f)) { Text("Simpan") }
                }
                Spacer(Modifier.height(22.dp))
            }
        }
    }

    // Task Edit Sheet (Full description, priority, status, tags)
    editingTask?.let { task ->
        ModalBottomSheet(onDismissRequest = { editingTask = null }, containerColor = p.surface) {
            var title by remember(task) { mutableStateOf(task.title) }
            var desc by remember(task) { mutableStateOf(task.description) }
            var prio by remember(task) { mutableStateOf(task.priority) }
            var status by remember(task) { mutableStateOf(task.status) }
            var tags by remember(task) { mutableStateOf(task.tags) }
            var selectedGoalId by remember(task) { mutableStateOf(task.goalId ?: "") }
            Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text("Edit Tugas", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                OutlinedSoftField(title, { title = it }, "Judul tugas...")
                OutlinedSoftField(desc, { desc = it }, "Deskripsi detail...", singleLine = false)
                OutlinedSoftField(tags, { tags = it }, "Tag (pisah koma, mis. kerja,vps)")
                GoalLinkSelector(uiState.goals, selectedGoalId) { selectedGoalId = it }
                Text("Status", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.textMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("pending" to "Menunggu", "in_progress" to "Proses", "done" to "Selesai").forEach { (k, lbl) ->
                        FilterChip(selected = status == k, onClick = { status = k }, label = { Text(lbl, fontSize = 11.5.sp) })
                    }
                }
                Text("Prioritas", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.textMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("low" to "Rendah", "medium" to "Sedang", "high" to "Tinggi").forEach { (k, lbl) ->
                        FilterChip(selected = prio == k, onClick = { prio = k }, label = { Text(lbl) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { controller.deleteTask(task.id); editingTask = null }, modifier = Modifier.weight(1f)) { Text("Hapus", color = p.err) }
                    Button(onClick = {
                        if (title.isNotBlank()) {
                            controller.editTask(task.id, title.trim(), prio, status, task.dueAt, desc.trim(), tags.trim(), selectedGoalId)
                            editingTask = null
                        }
                    }, modifier = Modifier.weight(1f)) { Text("Simpan") }
                }
                Spacer(Modifier.height(22.dp))
            }
        }
    }

    // Rich Full Note Editor Sheet (Markdown toolbar + Preview + Word count + Pin + Target link)
    if (showNewNoteSheet || editingNote != null) {
        val current = editingNote
        ModalBottomSheet(onDismissRequest = { showNewNoteSheet = false; editingNote = null; createGoalId = null }, containerColor = p.surface) {
            var title by remember(current) { mutableStateOf(current?.title ?: "") }
            var body by remember(current) { mutableStateOf(current?.body ?: "") }
            var tags by remember(current) { mutableStateOf(current?.tags?.ifBlank { "umum" } ?: "umum") }
            var pinned by remember(current) { mutableStateOf(current?.pinned ?: false) }
            var selectedGoalId by remember(current, createGoalId) { mutableStateOf(current?.goalId ?: createGoalId ?: "") }
            var preview by remember { mutableStateOf(false) }
            val words = remember(body) { body.trim().split(Regex("\\s+")).count { it.isNotBlank() } }

            Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (current == null) "Catatan Baru" else "Edit Catatan", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Row {
                        IconButton(onClick = { pinned = !pinned }) { Icon(Icons.Outlined.PushPin, "Pin", tint = if (pinned) p.accent else p.textSoft) }
                        FilterChip(selected = preview, onClick = { preview = !preview }, label = { Text(if (preview) "Edit" else "Pratinjau", fontSize = 11.5.sp) })
                    }
                }
                OutlinedSoftField(title, { title = it }, "Judul catatan...")
                if (!preview) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("# " to "H1", "**teks**" to "B", "- [ ] " to "Cek", "- " to "List", "`kode`" to "</>", "\n---\n" to "―").forEach { (ins, lbl) ->
                            AssistChip(onClick = { body += if (body.isEmpty() || body.endsWith("\n")) ins else "\n$ins" }, label = { Text(lbl, fontSize = 10.5.sp) })
                        }
                    }
                    OutlinedSoftField(body, { body = it }, "Tulis catatan (mendukung Markdown)...", singleLine = false, modifier = Modifier.heightIn(min = 180.dp))
                } else {
                    SoftCard(padding = 14.dp, modifier = Modifier.heightIn(min = 180.dp)) {
                        Text(if (body.isBlank()) "(kosong)" else body.replace("**", ""), fontSize = 13.5.sp, color = p.textPrimary)
                    }
                }
                OutlinedSoftField(tags, { tags = it }, "Tag (mis. kerja, ide, jurnal)")
                GoalLinkSelector(uiState.goals, selectedGoalId) { selectedGoalId = it }
                Text("$words kata · ${body.length} karakter", fontSize = 11.sp, color = p.textSoft)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (current != null) {
                        OutlinedButton(onClick = { controller.deleteNote(current.id); editingNote = null }, modifier = Modifier.weight(1f)) { Text("Hapus", color = p.err) }
                    }
                    Button(
                        onClick = {
                            if (title.isBlank()) return@Button
                            if (current == null) controller.addNote(title.trim(), body.trim(), tags.trim(), pinned, selectedGoalId.ifBlank { null })
                            else controller.updateNote(current.id, title.trim(), body.trim(), tags.trim(), pinned, selectedGoalId)
                            showNewNoteSheet = false; editingNote = null; createGoalId = null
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

    // Goal Create / Edit Sheet (Notion properties)
    if (showNewGoalSheet || editingGoal != null) {
        val current = editingGoal
        ModalBottomSheet(onDismissRequest = { showNewGoalSheet = false; editingGoal = null }, containerColor = p.surface) {
            var title by remember(current) { mutableStateOf(current?.title ?: "") }
            var desc by remember(current) { mutableStateOf(current?.description ?: "") }
            var status by remember(current) { mutableStateOf(current?.status ?: "active") }
            var prio by remember(current) { mutableStateOf(current?.priority ?: "medium") }
            var category by remember(current) { mutableStateOf(current?.category ?: "umum") }
            var progressMode by remember(current) { mutableStateOf(current?.progressMode ?: "auto") }
            var curVal by remember(current) { mutableStateOf(current?.currentValue?.toInt()?.toString() ?: "0") }
            var tgtVal by remember(current) { mutableStateOf(current?.targetValue?.toInt()?.toString() ?: "10") }
            var unit by remember(current) { mutableStateOf(current?.unit ?: "item") }
            var deadline by remember(current) { mutableStateOf(current?.deadline ?: "") }
            Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (current == null) "Target Baru" else "Properti Target", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                OutlinedSoftField(title, { title = it }, "Nama target...")
                OutlinedSoftField(desc, { desc = it }, "Ringkasan / tujuan target...", singleLine = false)
                OutlinedSoftField(category, { category = it }, "Kategori (mis. karier, server, pribadi)")
                OutlinedSoftField(deadline, { deadline = it }, "Deadline (YYYY-MM-DD)")
                Text("Prioritas", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.textMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("low" to "Rendah", "medium" to "Sedang", "high" to "Tinggi").forEach { (k, lbl) ->
                        FilterChip(selected = prio == k, onClick = { prio = k }, label = { Text(lbl) })
                    }
                }
                Text("Status", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.textMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("active" to "Aktif", "on_track" to "Sesuai", "at_risk" to "Berisiko", "archived" to "Arsip").forEach { (k, lbl) ->
                        FilterChip(selected = status == k, onClick = { status = k }, label = { Text(lbl, fontSize = 11.sp) })
                    }
                }
                Text("Mode Progres", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.textMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = progressMode == "auto", onClick = { progressMode = "auto" }, label = { Text("Otomatis (Todo+Tugas)") })
                    FilterChip(selected = progressMode == "manual", onClick = { progressMode = "manual" }, label = { Text("Manual") })
                }
                if (progressMode == "manual") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedSoftField(curVal, { curVal = it }, "Saat ini", Modifier.weight(1f))
                        OutlinedSoftField(tgtVal, { tgtVal = it }, "Target", Modifier.weight(1f))
                        OutlinedSoftField(unit, { unit = it }, "Satuan", Modifier.weight(1f))
                    }
                }
                Button(
                    onClick = {
                        if (title.isBlank()) return@Button
                        val t = tgtVal.toDoubleOrNull()?.coerceAtLeast(1.0) ?: 10.0
                        val c = curVal.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                        val u = unit.trim().ifBlank { "item" }
                        val dl = deadline.trim().ifBlank { null }
                        val cat = category.trim().ifBlank { "umum" }
                        if (current == null) controller.addGoal(title.trim(), t, u, desc.trim(), dl, status, prio, cat, progressMode)
                        else controller.editGoal(current.id, title.trim(), desc.trim(), c, t, u, dl, status, prio, cat, progressMode)
                        showNewGoalSheet = false; editingGoal = null
                    },
                    enabled = title.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text(if (current == null) "Buat Target" else "Simpan Properti") }
                Spacer(Modifier.height(22.dp))
            }
        }
    }

    // Custom Holiday Sheet
    if (showHolidaySheet) {
        ModalBottomSheet(onDismissRequest = { showHolidaySheet = false }, containerColor = p.surface) {
            var name by remember { mutableStateOf("") }
            var dateStr by remember { mutableStateOf(selectedDate.toString()) }
            Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Tambah Hari Libur", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                OutlinedSoftField(name, { name = it }, "Nama hari libur / cuti...")
                OutlinedSoftField(dateStr, { dateStr = it }, "Tanggal (YYYY-MM-DD)")
                Button(
                    onClick = {
                        if (name.isNotBlank() && dateStr.isNotBlank()) {
                            controller.addHoliday(dateStr.trim(), name.trim())
                            showHolidaySheet = false
                        }
                    },
                    enabled = name.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Simpan") }
                Spacer(Modifier.height(22.dp))
            }
        }
    }

    if (showCreateSheet) {
        ModalBottomSheet(onDismissRequest = { showCreateSheet = false; createGoalId = null }, containerColor = p.surface) {
            PlannerCreateSheet(
                initialMode = createInitialMode,
                initialHour = createInitialHour,
                initialGoalId = createGoalId ?: "",
                goals = uiState.goals,
                selectedDate = selectedDate,
                onCreateSchedule = { title, desc, hour, min, rrule, gid ->
                    val start = selectedDate.atTime(hour, min).atZone(ZoneId.systemDefault()).toInstant().toString()
                    val end = selectedDate.atTime(hour, min).plusHours(1).atZone(ZoneId.systemDefault()).toInstant().toString()
                    controller.addSchedule(title, start, end, rrule, desc, gid.ifBlank { null })
                    showCreateSheet = false; createGoalId = null
                },
                onCreateTask = { title, desc, prio, tags, hour, min, gid ->
                    val due = selectedDate.atTime(hour, min).atZone(ZoneId.systemDefault()).toInstant().toString()
                    controller.addTask(title, prio, due, desc, tags, gid.ifBlank { null })
                    showCreateSheet = false; createGoalId = null
                },
                onCreateTodo = { title, gid ->
                    controller.addTodo(title, goalId = gid.ifBlank { null })
                    showCreateSheet = false; createGoalId = null
                },
                onCreateAlarm = { title, hour, min, rrule, gid ->
                    val at = selectedDate.atTime(hour, min).atZone(ZoneId.systemDefault()).toInstant().toString()
                    controller.addAlarm(title, at, rrule, gid.ifBlank { null })
                    showCreateSheet = false; createGoalId = null
                }
            )
        }
    }
}

@Composable
private fun GoalLinkSelector(goals: List<GoalItem>, selectedGoalId: String, onSelect: (String) -> Unit) {
    val p = EeaaoColors.current
    if (goals.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Target (Opsional)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.textMuted)
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                FilterChip(selected = selectedGoalId.isBlank(), onClick = { onSelect("") }, label = { Text("Tanpa target", fontSize = 11.sp) })
            }
            items(goals.size) { idx ->
                val g = goals[idx]
                FilterChip(selected = selectedGoalId == g.id, onClick = { onSelect(g.id) }, label = { Text(g.title, fontSize = 11.sp, maxLines = 1) })
            }
        }
    }
}

@Composable
private fun RruleSelector(selected: String?, onSelect: (String?) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        listOf(null to "Sekali", "FREQ=DAILY" to "Harian", "FREQ=WEEKLY" to "Mingguan", "FREQ=MONTHLY" to "Bulanan").forEach { (k, lbl) ->
            FilterChip(selected = selected == k, onClick = { onSelect(k) }, label = { Text(lbl, fontSize = 11.sp) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlannerCreateSheet(
    initialMode: String,
    initialHour: Int,
    initialGoalId: String,
    goals: List<GoalItem>,
    selectedDate: LocalDate,
    onCreateSchedule: (String, String, Int, Int, String?, String) -> Unit,
    onCreateTask: (String, String, String, String, Int, Int, String) -> Unit,
    onCreateTodo: (String, String) -> Unit,
    onCreateAlarm: (String, Int, Int, String?, String) -> Unit,
) {
    val p = EeaaoColors.current
    var mode by remember(initialMode) { mutableStateOf(initialMode) }
    var title by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var prio by remember { mutableStateOf("medium") }
    var rrule by remember { mutableStateOf<String?>(null) }
    var selectedGoalId by remember(initialGoalId) { mutableStateOf(initialGoalId) }
    var showTimePicker by remember { mutableStateOf(false) }
    val timeState = rememberTimePickerState(initialHour = initialHour.coerceIn(0, 23), initialMinute = 0, is24Hour = true)

    Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Text("Tambah ke $selectedDate", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("schedule" to "Jadwal", "alarm" to "Alarm", "task" to "Tugas", "todo" to "Todo").forEach { (k, lbl) ->
                FilterChip(selected = mode == k, onClick = { mode = k }, label = { Text(lbl) })
            }
        }
        OutlinedSoftField(title, { title = it }, "Judul...")
        if (mode == "schedule" || mode == "task") {
            OutlinedSoftField(desc, { desc = it }, "Deskripsi / catatan...", singleLine = false)
        }
        if (mode == "task") {
            OutlinedSoftField(tags, { tags = it }, "Tag (pisah koma)")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("low" to "Rendah", "medium" to "Sedang", "high" to "Tinggi").forEach { (k, lbl) ->
                    FilterChip(selected = prio == k, onClick = { prio = k }, label = { Text(lbl) })
                }
            }
        }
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
        if (mode == "schedule" || mode == "alarm") {
            RruleSelector(rrule) { rrule = it }
        }
        GoalLinkSelector(goals, selectedGoalId) { selectedGoalId = it }
        Button(
            onClick = {
                if (title.isBlank()) return@Button
                when (mode) {
                    "schedule" -> onCreateSchedule(title.trim(), desc.trim(), timeState.hour, timeState.minute, rrule, selectedGoalId)
                    "task" -> onCreateTask(title.trim(), desc.trim(), prio, tags.trim(), timeState.hour, timeState.minute, selectedGoalId)
                    "todo" -> onCreateTodo(title.trim(), selectedGoalId)
                    "alarm" -> onCreateAlarm(title.trim(), timeState.hour, timeState.minute, rrule, selectedGoalId)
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
