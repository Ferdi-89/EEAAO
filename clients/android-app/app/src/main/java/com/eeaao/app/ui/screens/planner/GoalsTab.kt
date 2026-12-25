package com.eeaao.app.ui.screens.planner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.core.data.GoalItem
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.ui.components.*

private enum class GoalFilter(val label: String) { All("Semua"), Active("Berjalan"), Done("Tercapai") }
private enum class GoalSort(val label: String) { Progress("Progres"), Title("Judul"), Deadline("Deadline") }

@Composable
fun GoalsTabContent(
    goals: List<GoalItem>,
    onUpdateValue: (GoalItem, Double) -> Unit,
    onEditGoal: (GoalItem) -> Unit,
    onDuplicateGoal: (GoalItem) -> Unit,
    onDelete: (String) -> Unit,
    onAddGoalClick: () -> Unit,
) {
    val p = EeaaoColors.current
    var filter by remember { mutableStateOf(GoalFilter.All) }
    var sort by remember { mutableStateOf(GoalSort.Progress) }
    var customAddGoal by remember { mutableStateOf<GoalItem?>(null) }

    val avgPct = if (goals.isEmpty()) 0 else goals.map { it.progressPct }.average().toInt()
    val doneCount = goals.count { it.progressPct >= 100.0 }
    val activeCount = goals.size - doneCount

    val filtered = remember(goals, filter, sort) {
        val base = when (filter) {
            GoalFilter.All -> goals
            GoalFilter.Active -> goals.filter { it.progressPct < 100.0 }
            GoalFilter.Done -> goals.filter { it.progressPct >= 100.0 }
        }
        when (sort) {
            GoalSort.Progress -> base.sortedByDescending { it.progressPct }
            GoalSort.Title -> base.sortedBy { it.title.lowercase() }
            GoalSort.Deadline -> base.sortedBy { it.deadline ?: "9999" }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // OKR Hero Card with Circular Progress Ring
        item {
            SoftCard(padding = 18.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ProgressRing(fraction = avgPct / 100f, size = 76.dp, stroke = 8.dp, color = p.accent, track = p.subtle) {
                        Text("$avgPct%", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = p.accent)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Target & OKR", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("${goals.size} total · $activeCount berjalan · $doneCount tercapai", fontSize = 12.5.sp, color = p.textMuted)
                        ThinProgressBar(avgPct / 100f, p.ok, height = 6.dp)
                    }
                }
            }
        }

        // Filter & Sort Strip
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GoalFilter.entries.forEach { f ->
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label, fontSize = 11.5.sp) })
                    }
                }
                TextButton(onClick = {
                    val idx = GoalSort.entries.indexOf(sort)
                    sort = GoalSort.entries[(idx + 1) % GoalSort.entries.size]
                }) {
                    Icon(Icons.AutoMirrored.Outlined.Sort, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(sort.label, fontSize = 11.5.sp)
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                SoftCard {
                    Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Flag, null, tint = p.textSoft, modifier = Modifier.size(36.dp))
                        Text("Belum ada target", fontWeight = FontWeight.SemiBold)
                        Button(onClick = onAddGoalClick, shape = RoundedCornerShape(12.dp)) { Text("Tambah Target") }
                    }
                }
            }
        } else {
            items(filtered, key = { it.id }) { g ->
                val ringColor = if (g.progressPct >= 100.0) p.ok else p.accent
                SoftCard(padding = 15.dp, modifier = Modifier.clickable { onEditGoal(g) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ProgressRing(fraction = (g.progressPct / 100.0).toFloat(), size = 54.dp, stroke = 6.dp, color = ringColor, track = p.subtle) {
                            Text("${g.progressPct.toInt()}%", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ringColor)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(g.title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("${formatNum(g.currentValue)} / ${formatNum(g.targetValue)} ${g.unit}", fontSize = 12.5.sp, color = p.textMuted)
                            if (g.description.isNotBlank()) Text(g.description, fontSize = 11.5.sp, color = p.textSoft, maxLines = 1)
                            g.deadline?.takeIf { it.isNotBlank() }?.let { dl ->
                                StatusPill("Tenggat: $dl", if (g.progressPct >= 100.0) PillTone.Ok else PillTone.Warn)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    ThinProgressBar((g.progressPct / 100.0).toFloat(), ringColor, height = 6.dp)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilledTonalButton(onClick = { onUpdateValue(g, g.currentValue - 1.0) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) { Text("-1", fontSize = 12.sp) }
                            FilledTonalButton(onClick = { onUpdateValue(g, g.currentValue + 1.0) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) { Text("+1", fontSize = 12.sp) }
                            FilledTonalButton(onClick = { onUpdateValue(g, g.currentValue + 5.0) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) { Text("+5", fontSize = 12.sp) }
                            OutlinedButton(onClick = { customAddGoal = g }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) { Text("Set", fontSize = 11.5.sp) }
                        }
                        Row {
                            IconButton(onClick = { onDuplicateGoal(g) }, modifier = Modifier.size(30.dp)) { Icon(Icons.Outlined.ContentCopy, "Duplikat", tint = p.textMuted, modifier = Modifier.size(16.dp)) }
                            IconButton(onClick = { onDelete(g.id) }, modifier = Modifier.size(30.dp)) { Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.err, modifier = Modifier.size(17.dp)) }
                        }
                    }
                }
            }
        }
    }

    customAddGoal?.let { g ->
        var valueText by remember(g) { mutableStateOf(formatNum(g.currentValue)) }
        AlertDialog(
            onDismissRequest = { customAddGoal = null },
            title = { Text("Ubah Nilai Progres") },
            text = { OutlinedSoftField(valueText, { valueText = it }, "Nilai (${g.unit})") },
            confirmButton = {
                TextButton(onClick = {
                    valueText.toDoubleOrNull()?.let { onUpdateValue(g, it) }
                    customAddGoal = null
                }) { Text("Simpan") }
            },
            dismissButton = { TextButton(onClick = { customAddGoal = null }) { Text("Batal") } }
        )
    }
}

@Composable
private fun ProgressRing(
    fraction: Float,
    size: Dp,
    stroke: Dp,
    color: Color,
    track: Color,
    content: @Composable BoxScope.() -> Unit,
) {
    val clamped = fraction.coerceIn(0f, 1f)
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = Stroke(width = stroke.toPx(), cap = StrokeCap.Round)
            drawArc(color = track, startAngle = -90f, sweepAngle = 360f, useCenter = false, style = s)
            if (clamped > 0f) {
                drawArc(color = color, startAngle = -90f, sweepAngle = 360f * clamped, useCenter = false, style = s)
            }
        }
        content()
    }
}

private fun formatNum(v: Double): String = if (v % 1.0 == 0.0) v.toInt().toString() else "%.1f".format(v)
