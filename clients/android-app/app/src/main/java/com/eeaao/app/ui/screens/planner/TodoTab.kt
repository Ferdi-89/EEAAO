package com.eeaao.app.ui.screens.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.core.data.TaskItem
import com.eeaao.app.core.data.TodoItem
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.util.Formatters
import com.eeaao.app.ui.components.*
import java.time.LocalDate

private enum class TodoFilter(val label: String) {
    All("Semua"),
    Today("Hari Ini"),
    Open("Terbuka"),
    InProgress("Proses"),
    Done("Selesai"),
    High("Tinggi"),
}

private enum class TodoSort(val label: String) {
    Default("Default"),
    Priority("Prioritas"),
    Due("Tenggat"),
    Title("Judul A-Z"),
}

@Composable
fun TodoTabContent(
    tasks: List<TaskItem>,
    todos: List<TodoItem>,
    onAddTodoInline: (String) -> Unit,
    onEditTodoTitle: (String, String) -> Unit,
    onToggleTodo: (TodoItem) -> Unit,
    onDeleteTodo: (String) -> Unit,
    onCompleteAllTodos: () -> Unit,
    onClearDoneTodos: () -> Unit,
    onToggleTask: (TaskItem) -> Unit,
    onCycleTaskStatus: (TaskItem, String) -> Unit,
    onEditTask: (TaskItem) -> Unit,
    onDeleteTask: (String) -> Unit,
    onClearDoneTasks: () -> Unit,
) {
    val p = EeaaoColors.current
    var quickTodo by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(TodoFilter.All) }
    var sort by remember { mutableStateOf(TodoSort.Default) }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var showSortMenu by remember { mutableStateOf(false) }
    var renamingTodo by remember { mutableStateOf<TodoItem?>(null) }

    val totalItems = tasks.size + todos.size
    val doneItems = tasks.count { it.status == "done" } + todos.count { it.done }
    val pct = if (totalItems == 0) 0f else doneItems.toFloat() / totalItems.toFloat()
    val inProgCount = tasks.count { it.status == "in_progress" }
    val highCount = tasks.count { it.priority == "high" && it.status != "done" }

    val allTags = remember(tasks) {
        tasks.flatMap { it.tags.split(",") }.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(12)
    }
    val today = LocalDate.now()

    val filteredTasks = remember(tasks, filter, sort, search, selectedTag) {
        val base = tasks.filter { t ->
            val fOk = when (filter) {
                TodoFilter.All -> true
                TodoFilter.Today -> Formatters.localDateOf(t.dueAt) == today
                TodoFilter.Open -> t.status != "done"
                TodoFilter.InProgress -> t.status == "in_progress"
                TodoFilter.Done -> t.status == "done"
                TodoFilter.High -> t.priority == "high"
            }
            val tOk = selectedTag == null || t.tags.split(",").map { it.trim() }.contains(selectedTag)
            val qOk = search.isBlank() || "${t.title} ${t.description} ${t.tags}".contains(search, ignoreCase = true)
            fOk && tOk && qOk
        }
        when (sort) {
            TodoSort.Default -> base
            TodoSort.Priority -> base.sortedBy { when (it.priority) { "high" -> 0; "medium" -> 1; else -> 2 } }
            TodoSort.Due -> base.sortedBy { it.dueAt ?: "9999" }
            TodoSort.Title -> base.sortedBy { it.title.lowercase() }
        }
    }

    val filteredTodos = remember(todos, filter, search, sort) {
        val base = todos.filter { td ->
            val fOk = when (filter) {
                TodoFilter.All, TodoFilter.Today -> true
                TodoFilter.Open -> !td.done
                TodoFilter.InProgress -> !td.done
                TodoFilter.Done -> td.done
                TodoFilter.High -> !td.done
            }
            val qOk = search.isBlank() || td.title.contains(search, ignoreCase = true)
            fOk && qOk
        }
        if (sort == TodoSort.Title) base.sortedBy { it.title.lowercase() } else base
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Productivity Stats Card
        item {
            SoftCard(padding = 14.dp) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Todo & Tugas", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    StatusPill("${(pct * 100).toInt()}% selesai", if (pct >= 0.8f) PillTone.Ok else PillTone.Accent)
                }
                Spacer(Modifier.height(8.dp))
                ThinProgressBar(pct, p.accent, height = 7.dp)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatChip("Total", "$totalItems", PillTone.Neutral, Modifier.weight(1f))
                    StatChip("Aktif", "${totalItems - doneItems}", PillTone.Info, Modifier.weight(1f))
                    StatChip("Proses", "$inProgCount", PillTone.Warn, Modifier.weight(1f))
                    StatChip("Tinggi", "$highCount", PillTone.Error, Modifier.weight(1f))
                }
            }
        }

        // Inline Quick-Add + Search + Sort
        item {
            SoftCard(padding = 12.dp) {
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
                    ) { Icon(Icons.Outlined.Add, "Tambah") }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedSoftField(search, { search = it }, "Cari tugas / todo / tag...", Modifier.weight(1f))
                    Box {
                        OutlinedButton(onClick = { showSortMenu = true }, shape = RoundedCornerShape(10.dp), modifier = Modifier.height(52.dp)) {
                            Icon(Icons.AutoMirrored.Outlined.Sort, null, modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                            TodoSort.entries.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text("${if (sort == s) "✓ " else ""}${s.label}") },
                                    onClick = { sort = s; showSortMenu = false }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Filter & Tag Strip
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(TodoFilter.entries) { f ->
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label, fontSize = 11.5.sp) })
                }
                if (allTags.isNotEmpty()) {
                    item { Box(Modifier.width(4.dp)) }
                    items(allTags) { tag ->
                        AssistChip(
                            onClick = { selectedTag = if (selectedTag == tag) null else tag },
                            label = { Text("#$tag", fontSize = 11.sp, color = if (selectedTag == tag) p.accent else p.textMuted) },
                            colors = AssistChipDefaults.assistChipColors(containerColor = if (selectedTag == tag) p.accentSoft else p.surface),
                            border = BorderStroke(1.dp, p.border)
                        )
                    }
                }
            }
        }

        // Checklist Todo Section
        item {
            SoftCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Checklist Todo (${filteredTodos.size})", fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                    Row {
                        if (todos.any { !it.done }) {
                            TextButton(onClick = onCompleteAllTodos, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Cek semua", fontSize = 11.sp) }
                        }
                        if (todos.any { it.done }) {
                            TextButton(onClick = onClearDoneTodos, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Bersihkan", fontSize = 11.sp, color = p.err) }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (filteredTodos.isEmpty()) EmptyState("Tidak ada todo yang cocok.")
                filteredTodos.forEachIndexed { i, td ->
                    if (i > 0) HairlineDivider(Modifier.padding(vertical = 5.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            if (td.done) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                            null, tint = if (td.done) p.ok else p.textMuted,
                            modifier = Modifier.size(22.dp).clickable { onToggleTodo(td) }
                        )
                        Text(
                            td.title,
                            modifier = Modifier.weight(1f).clickable { renamingTodo = td },
                            textDecoration = if (td.done) TextDecoration.LineThrough else null,
                            color = if (td.done) p.textMuted else p.textPrimary,
                            fontSize = 13.5.sp
                        )
                        IconButton(onClick = { onDeleteTodo(td.id) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.textSoft, modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }
        }

        // Tasks Section (with Kanban status chips: Pending -> Proses -> Selesai)
        item {
            SoftCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Tugas Terstruktur (${filteredTasks.size})", fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                    if (tasks.any { it.status == "done" }) {
                        TextButton(onClick = onClearDoneTasks, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("Hapus selesai", fontSize = 11.sp, color = p.err)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (filteredTasks.isEmpty()) EmptyState("Tidak ada tugas · ketuk + untuk membuat tugas baru.")
                filteredTasks.forEachIndexed { i, t ->
                    if (i > 0) HairlineDivider(Modifier.padding(vertical = 8.dp))
                    val done = t.status == "done"
                    val nextStatus = when (t.status) { "pending" -> "in_progress"; "in_progress" -> "done"; else -> "pending" }
                    Column(Modifier.fillMaxWidth().clickable { onEditTask(t) }) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                when (t.status) { "done" -> Icons.Outlined.CheckCircle; "in_progress" -> Icons.Outlined.Timelapse; else -> Icons.Outlined.RadioButtonUnchecked },
                                null,
                                tint = when (t.status) { "done" -> p.ok; "in_progress" -> p.warn; else -> p.accent },
                                modifier = Modifier.size(22.dp).clickable { onToggleTask(t) }
                            )
                            Column(Modifier.weight(1f)) {
                                Text(t.title, fontWeight = FontWeight.SemiBold, textDecoration = if (done) TextDecoration.LineThrough else null, color = if (done) p.textMuted else p.textPrimary)
                                if (t.description.isNotBlank()) Text(t.description, fontSize = 12.sp, color = p.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { onDeleteTask(t.id) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.textSoft, modifier = Modifier.size(17.dp))
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.padding(start = 30.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusPill(
                                when (t.status) { "done" -> "Selesai"; "in_progress" -> "Proses"; else -> "Menunggu" },
                                when (t.status) { "done" -> PillTone.Ok; "in_progress" -> PillTone.Warn; else -> PillTone.Info },
                                modifier = Modifier.clickable { onCycleTaskStatus(t, nextStatus) }
                            )
                            StatusPill(
                                when (t.priority) { "high" -> "Tinggi"; "low" -> "Rendah"; else -> "Sedang" },
                                when (t.priority) { "high" -> PillTone.Error; "low" -> PillTone.Ok; else -> PillTone.Neutral }
                            )
                            if (!t.dueAt.isNullOrBlank()) {
                                Text(Formatters.shortTime(t.dueAt), fontSize = 11.sp, color = p.textSoft)
                            }
                            if (t.tags.isNotBlank()) {
                                Text("#${t.tags.substringBefore(",")}", fontSize = 11.sp, color = p.accent)
                            }
                        }
                    }
                }
            }
        }
    }

    renamingTodo?.let { td ->
        var text by remember(td) { mutableStateOf(td.title) }
        AlertDialog(
            onDismissRequest = { renamingTodo = null },
            title = { Text("Edit Todo") },
            text = { OutlinedSoftField(text, { text = it }, "Nama todo...") },
            confirmButton = {
                TextButton(onClick = {
                    if (text.isNotBlank()) onEditTodoTitle(td.id, text.trim())
                    renamingTodo = null
                }) { Text("Simpan") }
            },
            dismissButton = { TextButton(onClick = { renamingTodo = null }) { Text("Batal") } }
        )
    }
}

@Composable
private fun StatChip(label: String, value: String, tone: PillTone, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = EeaaoColors.current.textPrimary)
        StatusPill(label, tone)
    }
}
