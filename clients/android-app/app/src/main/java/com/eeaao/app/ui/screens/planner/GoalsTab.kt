package com.eeaao.app.ui.screens.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.core.data.*
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.util.Formatters
import com.eeaao.app.ui.components.*

private enum class GoalFilter(val label: String) {
    All("Semua"),
    Active("Berjalan"),
    Overdue("Terlambat"),
    Done("Tercapai"),
    Archived("Arsip"),
}

private enum class GoalSort(val label: String) {
    Deadline("Deadline"),
    Progress("Progres"),
    Priority("Prioritas"),
    Title("Judul"),
}

/**
 * Notion-grade Target / Goal workspace:
 * - Overview dashboard shows grouped rollup stats (Todo/Tugas completion %, Alarms, Schedules, Notes, Deadline countdown, Health)
 * - Selecting a Target opens a full Notion-style Goal Page displaying Properties + Live Rollup + all 5 grouped collections
 *   (Checklist Todo, Tugas, Jadwal, Alarm, Catatan) with inline quick-add, link existing item, unlink, and cascade delete.
 */
@Composable
fun GoalsTabContent(
    uiState: WorkspaceUiState,
    controller: WorkspaceController,
    onEditGoal: (GoalItem) -> Unit,
    onEditTask: (TaskItem) -> Unit,
    onEditSchedule: (ScheduleItem) -> Unit,
    onEditAlarm: (AlarmItem) -> Unit,
    onEditNote: (NoteItem) -> Unit,
    onCreateInGoal: (goalId: String, kind: String) -> Unit,
    onAddGoalClick: () -> Unit,
) {
    var openGoalId by remember { mutableStateOf<String?>(null) }
    val openGoal = openGoalId?.let { gid -> uiState.goals.firstOrNull { it.id == gid } }

    if (openGoal != null) {
        GoalDetailPage(
            goal = openGoal,
            uiState = uiState,
            controller = controller,
            onBack = { openGoalId = null },
            onEditGoal = { onEditGoal(openGoal) },
            onEditTask = onEditTask,
            onEditSchedule = onEditSchedule,
            onEditAlarm = onEditAlarm,
            onEditNote = onEditNote,
            onCreateInGoal = { kind -> onCreateInGoal(openGoal.id, kind) },
            onAfterDelete = { openGoalId = null },
        )
        return
    }

    val p = EeaaoColors.current
    var filter by remember { mutableStateOf(GoalFilter.All) }
    var sort by remember { mutableStateOf(GoalSort.Deadline) }
    var selectedCategory by remember { mutableStateOf<String?>(null) }

    val goals = uiState.goals
    val categories = remember(goals) { goals.map { it.category }.filter { it.isNotBlank() }.distinct() }
    val avgPct = if (goals.isEmpty()) 0 else goals.map { it.progressPct }.average().toInt()
    val doneCount = goals.count { it.progressPct >= 100.0 || it.status == "completed" }
    val overdueCount = goals.count { it.isOverdue }

    val filtered = remember(goals, filter, sort, selectedCategory) {
        val base = goals.filter { g ->
            val fOk = when (filter) {
                GoalFilter.All -> g.status != "archived"
                GoalFilter.Active -> g.status != "archived" && g.progressPct < 100.0
                GoalFilter.Overdue -> g.isOverdue
                GoalFilter.Done -> g.progressPct >= 100.0 || g.status == "completed"
                GoalFilter.Archived -> g.status == "archived"
            }
            val cOk = selectedCategory == null || g.category == selectedCategory
            fOk && cOk
        }
        when (sort) {
            GoalSort.Deadline -> base.sortedBy { it.deadline ?: "9999-12-31" }
            GoalSort.Progress -> base.sortedByDescending { it.progressPct }
            GoalSort.Priority -> base.sortedBy { when (it.priority) { "high" -> 0; "medium" -> 1; else -> 2 } }
            GoalSort.Title -> base.sortedBy { it.title.lowercase() }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SoftCard(padding = 16.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ProgressRing(avgPct / 100f, 70.dp, 7.dp, p.accent, p.subtle) {
                        Text("$avgPct%", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = p.accent)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Target & Workspace", fontSize = 17.5.sp, fontWeight = FontWeight.Bold)
                        Text("${goals.size} target · $doneCount tercapai · $overdueCount terlambat", fontSize = 12.sp, color = p.textMuted)
                        Text("Progres dihitung otomatis dari todo & tugas yang dicentang.", fontSize = 11.sp, color = p.textSoft)
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(GoalFilter.entries) { f ->
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label, fontSize = 11.5.sp) })
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (categories.isNotEmpty()) {
                            item {
                                AssistChip(
                                    onClick = { selectedCategory = null },
                                    label = { Text("Semua kategori", fontSize = 11.sp) },
                                    colors = AssistChipDefaults.assistChipColors(containerColor = if (selectedCategory == null) p.accentSoft else p.surface),
                                )
                            }
                            items(categories) { cat ->
                                AssistChip(
                                    onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                                    label = { Text(cat, fontSize = 11.sp) },
                                    colors = AssistChipDefaults.assistChipColors(containerColor = if (selectedCategory == cat) p.accentSoft else p.surface),
                                )
                            }
                        }
                    }
                    TextButton(onClick = {
                        val idx = GoalSort.entries.indexOf(sort)
                        sort = GoalSort.entries[(idx + 1) % GoalSort.entries.size]
                    }) {
                        Icon(Icons.AutoMirrored.Outlined.Sort, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(sort.label, fontSize = 11.sp)
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                SoftCard {
                    Column(Modifier.fillMaxWidth().padding(vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Flag, null, tint = p.textSoft, modifier = Modifier.size(34.dp))
                        Text("Belum ada target", fontWeight = FontWeight.SemiBold)
                        Text("Target mengelompokkan alarm, jadwal, tugas, todo, dan catatan dalam satu ruang.", fontSize = 12.sp, color = p.textMuted)
                        Button(onClick = onAddGoalClick, shape = RoundedCornerShape(10.dp)) { Text("Buat Target Baru") }
                    }
                }
            }
        } else {
            items(filtered, key = { it.id }) { g ->
                GoalSummaryCard(
                    goal = g,
                    onOpen = { openGoalId = g.id },
                    onEdit = { onEditGoal(g) },
                )
            }
        }
    }
}

@Composable
private fun GoalSummaryCard(goal: GoalItem, onOpen: () -> Unit, onEdit: () -> Unit) {
    val p = EeaaoColors.current
    val ringColor = when (goal.health) {
        "completed" -> p.ok
        "overdue" -> p.err
        "at_risk" -> p.warn
        else -> p.accent
    }
    SoftCard(padding = 15.dp, modifier = Modifier.clickable(onClick = onOpen)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ProgressRing((goal.progressPct / 100.0).toFloat(), 52.dp, 5.5.dp, ringColor, p.subtle) {
                Text("${goal.progressPct.toInt()}%", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = ringColor)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(goal.title, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (goal.description.isNotBlank()) {
                    Text(goal.description, fontSize = 12.sp, color = p.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(healthLabel(goal.health), healthTone(goal.health))
                    StatusPill(goal.category, PillTone.Neutral)
                    deadlineBadge(goal)?.let { (lbl, tone) -> StatusPill(lbl, tone) }
                }
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Outlined.Edit, "Edit properti", tint = p.textMuted, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        ThinProgressBar((goal.progressPct / 100.0).toFloat(), ringColor, height = 6.dp)
        Spacer(Modifier.height(10.dp))
        // Notion-style grouped relation counters
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            RelationCount(Icons.Outlined.CheckBox, "${goal.checklistDone}/${goal.checklistTotal}", "Ceklis")
            RelationCount(Icons.Outlined.TaskAlt, "${goal.tasksTotal}", "Tugas")
            RelationCount(Icons.Outlined.CalendarMonth, "${goal.schedulesCount}", "Jadwal")
            RelationCount(Icons.Outlined.Alarm, "${goal.alarmsActiveCount}/${goal.alarmsCount}", "Alarm")
            RelationCount(Icons.Outlined.Description, "${goal.notesCount}", "Catatan")
        }
    }
}

@Composable
private fun GoalDetailPage(
    goal: GoalItem,
    uiState: WorkspaceUiState,
    controller: WorkspaceController,
    onBack: () -> Unit,
    onEditGoal: () -> Unit,
    onEditTask: (TaskItem) -> Unit,
    onEditSchedule: (ScheduleItem) -> Unit,
    onEditAlarm: (AlarmItem) -> Unit,
    onEditNote: (NoteItem) -> Unit,
    onCreateInGoal: (String) -> Unit,
    onAfterDelete: () -> Unit,
) {
    val p = EeaaoColors.current
    var quickTodo by remember { mutableStateOf("") }
    var linkPickerKind by remember { mutableStateOf<String?>(null) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    val gTodos = uiState.todos.filter { it.goalId == goal.id }
    val gTasks = uiState.tasks.filter { it.goalId == goal.id }
    val gSchedules = uiState.schedules.filter { it.goalId == goal.id }
    val gAlarms = uiState.alarms.filter { it.goalId == goal.id }
    val gNotes = uiState.notes.filter { it.goalId == goal.id }

    val ringColor = when (goal.health) {
        "completed" -> p.ok
        "overdue" -> p.err
        "at_risk" -> p.warn
        else -> p.accent
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Top Navigation Bar
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Semua Target")
                }
                Row {
                    IconButton(onClick = onEditGoal, modifier = Modifier.size(34.dp)) { Icon(Icons.Outlined.Edit, "Edit properti", tint = p.textPrimary, modifier = Modifier.size(18.dp)) }
                    IconButton(onClick = { showDeleteDialog = true }, modifier = Modifier.size(34.dp)) { Icon(Icons.Outlined.DeleteOutline, "Hapus target", tint = p.err, modifier = Modifier.size(18.dp)) }
                }
            }
        }

        // Notion Page Header & Properties Table
        item {
            SoftCard(padding = 16.dp) {
                Text(goal.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.textPrimary)
                if (goal.description.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(goal.description, fontSize = 13.sp, color = p.textMuted)
                }
                Spacer(Modifier.height(14.dp))
                HairlineDivider()
                Spacer(Modifier.height(10.dp))
                PropertyRow("Status", statusLabel(goal.status))
                PropertyRow("Kesehatan", healthLabel(goal.health))
                PropertyRow("Prioritas", when (goal.priority) { "high" -> "Tinggi"; "low" -> "Rendah"; else -> "Sedang" })
                PropertyRow("Kategori", goal.category)
                PropertyRow("Deadline", goal.deadline?.takeIf { it.isNotBlank() }?.let { d -> "$d (${deadlineBadge(goal)?.first ?: ""})" } ?: "Belum ditentukan")
                PropertyRow("Mode Progres", if (goal.progressMode == "auto") "Otomatis (Todo + Tugas)" else "Manual (${formatNum(goal.currentValue)}/${formatNum(goal.targetValue)} ${goal.unit})")
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (goal.progressMode == "auto" && goal.checklistTotal > 0)
                            "${goal.checklistDone} dari ${goal.checklistTotal} todo & tugas selesai"
                        else
                            "${formatNum(goal.currentValue)} / ${formatNum(goal.targetValue)} ${goal.unit}",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text("${goal.progressPct.toInt()}%", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ringColor)
                }
                Spacer(Modifier.height(6.dp))
                ThinProgressBar((goal.progressPct / 100.0).toFloat(), ringColor, height = 8.dp)
                if (goal.progressMode == "manual" || goal.checklistTotal == 0) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(onClick = { controller.updateGoalValue(goal, goal.currentValue - 1.0) }, modifier = Modifier.height(30.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("-1", fontSize = 12.sp) }
                        FilledTonalButton(onClick = { controller.updateGoalValue(goal, goal.currentValue + 1.0) }, modifier = Modifier.height(30.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("+1", fontSize = 12.sp) }
                        FilledTonalButton(onClick = { controller.updateGoalValue(goal, goal.currentValue + 5.0) }, modifier = Modifier.height(30.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("+5", fontSize = 12.sp) }
                    }
                }
            }
        }

        // 1. Grouped Checklist Todo (auto-drives progress!)
        item {
            SoftCard(padding = 14.dp) {
                GoalSectionHeader(Icons.Outlined.CheckBox, "Checklist Todo (${gTodos.count { it.done }}/${gTodos.size})", onLink = { linkPickerKind = "todos" }, onAdd = null)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedSoftField(quickTodo, { quickTodo = it }, "Tambah todo ke target ini...", Modifier.weight(1f))
                    FilledIconButton(onClick = {
                        if (quickTodo.isNotBlank()) {
                            controller.addTodo(quickTodo.trim(), goalId = goal.id)
                            quickTodo = ""
                        }
                    }, enabled = quickTodo.isNotBlank(), modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Add, "Tambah") }
                }
                Spacer(Modifier.height(8.dp))
                if (gTodos.isEmpty()) EmptyState("Belum ada todo di target ini.")
                gTodos.forEachIndexed { idx, td ->
                    if (idx > 0) HairlineDivider(Modifier.padding(vertical = 4.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(if (td.done) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, null, tint = if (td.done) p.ok else p.textMuted, modifier = Modifier.size(21.dp).clickable { controller.toggleTodo(td) })
                        Text(td.title, modifier = Modifier.weight(1f).clickable { controller.toggleTodo(td) }, textDecoration = if (td.done) TextDecoration.LineThrough else null, fontSize = 13.5.sp)
                        IconButton(onClick = { controller.linkItemToGoal("todos", td.id, "") }, modifier = Modifier.size(26.dp)) { Icon(Icons.Outlined.LinkOff, "Lepas", tint = p.textSoft, modifier = Modifier.size(15.dp)) }
                    }
                }
            }
        }

        // 2. Grouped Tasks
        item {
            SoftCard(padding = 14.dp) {
                GoalSectionHeader(Icons.Outlined.TaskAlt, "Tugas (${gTasks.count { it.status == "done" }}/${gTasks.size})", onLink = { linkPickerKind = "tasks" }, onAdd = { onCreateInGoal("task") })
                Spacer(Modifier.height(6.dp))
                if (gTasks.isEmpty()) EmptyState("Belum ada tugas di target ini.")
                gTasks.forEachIndexed { idx, t ->
                    if (idx > 0) HairlineDivider(Modifier.padding(vertical = 6.dp))
                    val next = when (t.status) { "pending" -> "in_progress"; "in_progress" -> "done"; else -> "pending" }
                    Row(Modifier.fillMaxWidth().clickable { onEditTask(t) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(when (t.status) { "done" -> Icons.Outlined.CheckCircle; "in_progress" -> Icons.Outlined.Timelapse; else -> Icons.Outlined.RadioButtonUnchecked }, null, tint = when (t.status) { "done" -> p.ok; "in_progress" -> p.warn; else -> p.accent }, modifier = Modifier.size(21.dp).clickable { controller.toggleTask(t) })
                        Column(Modifier.weight(1f)) {
                            Text(t.title, fontWeight = FontWeight.Medium, textDecoration = if (t.status == "done") TextDecoration.LineThrough else null, fontSize = 13.5.sp)
                            Text("${t.priority} · ${t.status}", fontSize = 11.sp, color = p.textSoft)
                        }
                        StatusPill(if (t.status == "done") "Selesai" else if (t.status == "in_progress") "Proses" else "Menunggu", if (t.status == "done") PillTone.Ok else if (t.status == "in_progress") PillTone.Warn else PillTone.Info, modifier = Modifier.clickable { controller.setTaskStatus(t, next) })
                        IconButton(onClick = { controller.linkItemToGoal("tasks", t.id, "") }, modifier = Modifier.size(26.dp)) { Icon(Icons.Outlined.LinkOff, "Lepas", tint = p.textSoft, modifier = Modifier.size(15.dp)) }
                    }
                }
            }
        }

        // 3. Grouped Schedules
        item {
            SoftCard(padding = 14.dp) {
                GoalSectionHeader(Icons.Outlined.CalendarMonth, "Jadwal (${gSchedules.size})", onLink = { linkPickerKind = "schedules" }, onAdd = { onCreateInGoal("schedule") })
                Spacer(Modifier.height(6.dp))
                if (gSchedules.isEmpty()) EmptyState("Belum ada jadwal di target ini.")
                gSchedules.forEachIndexed { idx, s ->
                    if (idx > 0) HairlineDivider(Modifier.padding(vertical = 6.dp))
                    Row(Modifier.fillMaxWidth().clickable { onEditSchedule(s) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.width(3.dp).height(30.dp).clip(RoundedCornerShape(4.dp)).background(p.info))
                        Column(Modifier.weight(1f)) {
                            Text(s.title, fontWeight = FontWeight.Medium, fontSize = 13.5.sp)
                            Text("${Formatters.shortTime(s.startAt)} · ${Formatters.rruleLabelId(s.rrule)}", fontSize = 11.sp, color = p.textMuted)
                        }
                        IconButton(onClick = { controller.linkItemToGoal("schedules", s.id, "") }, modifier = Modifier.size(26.dp)) { Icon(Icons.Outlined.LinkOff, "Lepas", tint = p.textSoft, modifier = Modifier.size(15.dp)) }
                    }
                }
            }
        }

        // 4. Grouped Alarms
        item {
            SoftCard(padding = 14.dp) {
                GoalSectionHeader(Icons.Outlined.Alarm, "Alarm (${gAlarms.count { it.enabled }}/${gAlarms.size})", onLink = { linkPickerKind = "alarms" }, onAdd = { onCreateInGoal("alarm") })
                Spacer(Modifier.height(6.dp))
                if (gAlarms.isEmpty()) EmptyState("Belum ada alarm di target ini.")
                gAlarms.forEachIndexed { idx, a ->
                    if (idx > 0) HairlineDivider(Modifier.padding(vertical = 4.dp))
                    Row(Modifier.fillMaxWidth().clickable { onEditAlarm(a) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(Formatters.shortTime(a.triggerAt), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (a.enabled) p.textPrimary else p.textSoft)
                        Column(Modifier.weight(1f)) {
                            Text(a.title, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                            Text(Formatters.rruleLabelId(a.rrule), fontSize = 11.sp, color = p.textMuted)
                        }
                        Switch(checked = a.enabled, onCheckedChange = { controller.toggleAlarm(a, it) })
                        IconButton(onClick = { controller.linkItemToGoal("alarms", a.id, "") }, modifier = Modifier.size(26.dp)) { Icon(Icons.Outlined.LinkOff, "Lepas", tint = p.textSoft, modifier = Modifier.size(15.dp)) }
                    }
                }
            }
        }

        // 5. Grouped Notes
        item {
            SoftCard(padding = 14.dp) {
                GoalSectionHeader(Icons.Outlined.Description, "Catatan (${gNotes.size})", onLink = { linkPickerKind = "notes" }, onAdd = { onCreateInGoal("note") })
                Spacer(Modifier.height(6.dp))
                if (gNotes.isEmpty()) EmptyState("Belum ada catatan di target ini.")
                gNotes.forEachIndexed { idx, n ->
                    if (idx > 0) HairlineDivider(Modifier.padding(vertical = 6.dp))
                    Row(Modifier.fillMaxWidth().clickable { onEditNote(n) }, verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(n.title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                            if (n.body.isNotBlank()) Text(n.body, fontSize = 12.sp, color = p.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { controller.linkItemToGoal("notes", n.id, "") }, modifier = Modifier.size(26.dp)) { Icon(Icons.Outlined.LinkOff, "Lepas", tint = p.textSoft, modifier = Modifier.size(15.dp)) }
                    }
                }
            }
        }
    }

    // Link existing item dialog
    linkPickerKind?.let { res ->
        val candidates: List<Pair<String, String>> = when (res) {
            "todos" -> uiState.todos.filter { it.goalId != goal.id }.map { it.id to it.title }
            "tasks" -> uiState.tasks.filter { it.goalId != goal.id }.map { it.id to it.title }
            "schedules" -> uiState.schedules.filter { it.goalId != goal.id }.map { it.id to it.title }
            "alarms" -> uiState.alarms.filter { it.goalId != goal.id }.map { it.id to "${Formatters.shortTime(it.triggerAt)} · ${it.title}" }
            "notes" -> uiState.notes.filter { it.goalId != goal.id }.map { it.id to it.title }
            else -> emptyList()
        }
        AlertDialog(
            onDismissRequest = { linkPickerKind = null },
            title = { Text("Tautkan ke Target") },
            text = {
                if (candidates.isEmpty()) Text("Semua item sudah tertaut atau belum ada item.")
                else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    candidates.take(12).forEach { (id, label) ->
                        Surface(shape = RoundedCornerShape(10.dp), color = p.subtle, border = BorderStroke(1.dp, p.border), modifier = Modifier.fillMaxWidth().clickable {
                            controller.linkItemToGoal(res, id, goal.id)
                            linkPickerKind = null
                        }) { Text(label, modifier = Modifier.padding(11.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { linkPickerKind = null }) { Text("Tutup") } }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Hapus Target?") },
            text = { Text("Pilih apakah alarm, jadwal, tugas, todo, dan catatan di dalamnya dilepas saja atau ikut dihapus permanen.") },
            confirmButton = {
                TextButton(onClick = {
                    controller.deleteGoal(goal.id, cascade = true)
                    showDeleteDialog = false
                    onAfterDelete()
                }) { Text("Hapus semua", color = p.err) }
            },
            dismissButton = {
                TextButton(onClick = {
                    controller.deleteGoal(goal.id, cascade = false)
                    showDeleteDialog = false
                    onAfterDelete()
                }) { Text("Lepas item saja") }
            }
        )
    }
}

@Composable
private fun GoalSectionHeader(icon: ImageVector, title: String, onLink: () -> Unit, onAdd: (() -> Unit)?) {
    val p = EeaaoColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, tint = p.accent, modifier = Modifier.size(17.dp))
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        Row {
            TextButton(onClick = onLink, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Tautkan", fontSize = 11.5.sp) }
            if (onAdd != null) {
                TextButton(onClick = onAdd, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("+ Baru", fontSize = 11.5.sp) }
            }
        }
    }
}

@Composable
private fun PropertyRow(label: String, value: String) {
    val p = EeaaoColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 12.sp, color = p.textMuted, modifier = Modifier.width(108.dp))
        Text(value, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = p.textPrimary, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun RelationCount(icon: ImageVector, value: String, label: String) {
    val p = EeaaoColors.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(icon, null, tint = p.textMuted, modifier = Modifier.size(13.dp))
            Text(value, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
        }
        Text(label, fontSize = 10.sp, color = p.textSoft)
    }
}

@Composable
private fun ProgressRing(fraction: Float, size: Dp, stroke: Dp, color: Color, track: Color, content: @Composable BoxScope.() -> Unit) {
    val clamped = fraction.coerceIn(0f, 1f)
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = Stroke(width = stroke.toPx(), cap = StrokeCap.Round)
            drawArc(color = track, startAngle = -90f, sweepAngle = 360f, useCenter = false, style = s)
            if (clamped > 0f) drawArc(color = color, startAngle = -90f, sweepAngle = 360f * clamped, useCenter = false, style = s)
        }
        content()
    }
}

private fun healthLabel(health: String): String = when (health) {
    "completed" -> "Tercapai"
    "overdue" -> "Terlambat"
    "at_risk" -> "Berisiko"
    "on_track" -> "Sesuai jalur"
    else -> "Belum mulai"
}

private fun healthTone(health: String): PillTone = when (health) {
    "completed" -> PillTone.Ok
    "overdue" -> PillTone.Error
    "at_risk" -> PillTone.Warn
    "on_track" -> PillTone.Info
    else -> PillTone.Neutral
}

private fun statusLabel(status: String): String = when (status) {
    "not_started" -> "Belum mulai"
    "on_track" -> "Sesuai jalur"
    "at_risk" -> "Berisiko"
    "completed" -> "Selesai"
    "archived" -> "Diarsipkan"
    else -> "Aktif"
}

private fun deadlineBadge(g: GoalItem): Pair<String, PillTone>? {
    val d = g.daysRemaining ?: return null
    return when {
        g.progressPct >= 100.0 -> "Selesai" to PillTone.Ok
        d < 0 -> "Lewat ${-d}h" to PillTone.Error
        d == 0L -> "Hari ini" to PillTone.Warn
        d <= 3 -> "H-$d" to PillTone.Warn
        else -> "H-$d" to PillTone.Neutral
    }
}

private fun formatNum(v: Double): String = if (v % 1.0 == 0.0) v.toInt().toString() else "%.1f".format(v)
