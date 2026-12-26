package com.eeaao.app.ui.screens.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.core.data.*
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.util.Formatters
import com.eeaao.app.ui.components.*
import com.eeaao.app.ui.screens.planner.PlannerSection
import java.time.LocalTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    session: SessionState,
    uiState: WorkspaceUiState,
    wsConnected: Boolean,
    onRefresh: () -> Unit,
    onQuickCapture: (initialKind: String) -> Unit,
    onToggleTask: (TaskItem) -> Unit,
    onToggleTodo: (TodoItem) -> Unit,
    onBumpGoal: (GoalItem, Double) -> Unit,
    onDecideApproval: (String, String) -> Unit,
    onNavigatePlanner: (PlannerSection) -> Unit,
    onNavigateAi: () -> Unit,
    onNavigateMonitor: () -> Unit,
    onNavigateHub: () -> Unit,
) {
    val p = EeaaoColors.current
    val greeting = remember {
        when (LocalTime.now().hour) {
            in 4..10 -> "Selamat pagi"
            in 11..14 -> "Selamat siang"
            in 15..17 -> "Selamat sore"
            else -> "Selamat malam"
        }
    }
    val dateLabel = remember {
        java.text.SimpleDateFormat("EEEE, d MMMM yyyy", java.util.Locale.forLanguageTag("id-ID"))
            .format(java.util.Date())
    }

    val openTasks = uiState.tasks.filter { it.status != "done" }
    val doneTasks = uiState.tasks.size - openTasks.size
    val pendingApprovals = uiState.approvals.filter { it.status == "pending" }
    val nextAlarm = uiState.alarms.filter { it.enabled }.minByOrNull { it.triggerAt }
    val displayName = session.displayName.ifBlank { session.username }.let {
        if (it.equals("Administrator", ignoreCase = true)) "Admin" else it.substringBefore(" ")
    }

    PullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header with greeting + tappable connection pill
            item(key = "header") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "$greeting, $displayName",
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(dateLabel, fontSize = 12.5.sp, color = p.textMuted)
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = when {
                            uiState.isLocalMode -> p.warnSoft
                            wsConnected -> p.okSoft
                            else -> p.subtle
                        },
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.clickable(onClick = onNavigateHub)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                Modifier.size(7.dp).clip(CircleShape).background(
                                    when {
                                        uiState.isLocalMode -> p.warn
                                        wsConnected -> p.ok
                                        else -> p.textSoft
                                    }
                                )
                            )
                            Text(
                                when {
                                    uiState.isLocalMode -> "Mode Lokal"
                                    wsConnected -> "Terhubung"
                                    else -> "Luring"
                                },
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = when {
                                    uiState.isLocalMode -> p.warn
                                    wsConnected -> p.ok
                                    else -> p.textMuted
                                }
                            )
                        }
                    }
                }
            }

            // Skeleton state on initial cold server fetch
            if (uiState.isLoading) {
                item(key = "skel1") { SkeletonCard(156.dp) }
                item(key = "skel2") { SkeletonCard(88.dp) }
                item(key = "skel3") { SkeletonCard(140.dp) }
                return@LazyColumn
            }

            // Error banner if partial sync failed
            uiState.errorMessage?.let { msg ->
                item(key = "err") { ErrorBanner(msg, onRetry = onRefresh) }
            }

            // Offline upgrade callout
            if (uiState.isLocalMode) {
                item(key = "local-banner") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = p.accentSoft,
                        border = BorderStroke(1.dp, p.accent.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth().clickable(onClick = onNavigateHub)
                    ) {
                        Row(
                            Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Outlined.CloudUpload, null, tint = p.accent, modifier = Modifier.size(22.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Mode Lokal Aktif", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = p.accent)
                                Text("Data tersimpan di HP. Ketuk untuk login / hubungkan VPS Cloudflare Tunnel.", fontSize = 12.sp, color = p.textMuted)
                            }
                            Icon(Icons.Outlined.ChevronRight, null, tint = p.accent)
                        }
                    }
                }
            }

            // Calm Stitch Dark Focus Card (#141926, flat hairline border)
            item(key = "hero") {
                DarkAnchorCard(
                    modifier = Modifier.clickable { onNavigatePlanner(PlannerSection.Calendar) },
                    padding = 18.dp,
                    cornerRadius = 10.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "RINGKASAN HARI INI",
                                fontSize = 11.sp,
                                color = p.onDarkMuted,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.6.sp
                            )
                            nextAlarm?.let { alm ->
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFF1B2233),
                                    border = BorderStroke(1.dp, p.darkOutline)
                                ) {
                                    Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Icon(Icons.Outlined.Alarm, null, tint = p.onDark, modifier = Modifier.size(13.dp))
                                        Text(
                                            Formatters.shortTime(alm.triggerAt),
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = p.onDark,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            if (uiState.tasks.isEmpty()) "Mulai Rencanakan Harimu"
                            else "$doneTasks dari ${uiState.tasks.size} Tugas Selesai",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.onDark
                        )
                        LinearProgressIndicator(
                            progress = {
                                if (uiState.tasks.isEmpty()) 0f
                                else (doneTasks.toFloat() / uiState.tasks.size.toFloat()).coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(99.dp)),
                            color = Color(0xFF4ADE80),
                            trackColor = p.darkOutline,
                            gapSize = 0.dp,
                            drawStopIndicator = {}
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "${uiState.schedules.size} jadwal · ${uiState.notes.size} catatan",
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = p.onDarkMuted
                            )
                            uiState.holidays.firstOrNull()?.let {
                                Text(it.name, fontSize = 11.5.sp, color = Color(0xFFFBBF24), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            // Core Modules Grid: Kalender, Alarm, Todo, Catatan (always 1-tap visible)
            item(key = "modules") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModuleShortcutTile(Icons.Outlined.CalendarMonth, "Kalender", "${uiState.schedules.size}", p.info, Modifier.weight(1f)) {
                        onNavigatePlanner(PlannerSection.Calendar)
                    }
                    ModuleShortcutTile(Icons.Outlined.Alarm, "Alarm", "${uiState.alarms.count { it.enabled }}", p.warn, Modifier.weight(1f)) {
                        onNavigatePlanner(PlannerSection.Alarm)
                    }
                    ModuleShortcutTile(Icons.Outlined.CheckBox, "Todo", "${uiState.todos.count { !it.done } + openTasks.size}", p.accent, Modifier.weight(1f)) {
                        onNavigatePlanner(PlannerSection.Todo)
                    }
                    ModuleShortcutTile(Icons.Outlined.Description, "Catatan", "${uiState.notes.size}", p.ok, Modifier.weight(1f)) {
                        onNavigatePlanner(PlannerSection.Notes)
                    }
                }
            }

            // Quick Actions Carousel (1-tap command center)
            item(key = "actions") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    item { QuickActionChip(Icons.Outlined.AddTask, "+ Tugas", p.accent) { onQuickCapture("task") } }
                    item { QuickActionChip(Icons.Outlined.AlarmAdd, "+ Alarm", p.warn) { onQuickCapture("alarm") } }
                    item { QuickActionChip(Icons.Outlined.EditNote, "+ Catatan", p.ok) { onQuickCapture("note") } }
                    item { QuickActionChip(Icons.Outlined.CheckBox, "+ Todo", p.info) { onQuickCapture("todo") } }
                    item { QuickActionChip(Icons.Outlined.AutoAwesome, "Tanya AI", p.accent, onNavigateAi) }
                    item { QuickActionChip(Icons.Outlined.LocationOn, "Cari HP", p.err, onNavigateMonitor) }
                }
            }

            // KPI Strip (clickable)
            item(key = "kpis") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MiniKpiCard("Tugas Terbuka", openTasks.size.toString(), Icons.Outlined.TaskAlt, p.accent, Modifier.weight(1f).clickable { onNavigatePlanner(PlannerSection.Todo) })
                    MiniKpiCard("Alarm Aktif", uiState.alarms.count { it.enabled }.toString(), Icons.Outlined.Alarm, p.warn, Modifier.weight(1f).clickable { onNavigatePlanner(PlannerSection.Alarm) })
                    MiniKpiCard(
                        "Approval AI",
                        pendingApprovals.size.toString(),
                        Icons.Outlined.AutoAwesome,
                        if (pendingApprovals.isNotEmpty()) p.warn else p.ok,
                        Modifier.weight(1f).clickable(onClick = onNavigateAi)
                    )
                }
            }

            // Pending AI Approval Card (only when present)
            if (pendingApprovals.isNotEmpty()) {
                val first = pendingApprovals.first()
                item(key = "approval") {
                    AnimatedVisibility(visible = true, enter = fadeIn()) {
                        SoftCard {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Outlined.Security, null, tint = p.warn, modifier = Modifier.size(18.dp))
                                    Text("Persetujuan AI Menunggu", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                                }
                                StatusPill(first.riskTier, PillTone.Warn)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(first.toolName, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = p.textPrimary)
                            Text(
                                first.args?.toString() ?: "{}",
                                fontSize = 12.sp,
                                color = p.textMuted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(10.dp))
                            if (session.isAdmin) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { onDecideApproval(first.id, "approve") },
                                        shape = RoundedCornerShape(999.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = p.onAccent),
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Setujui") }
                                    OutlinedButton(
                                        onClick = { onDecideApproval(first.id, "reject") },
                                        shape = RoundedCornerShape(999.dp),
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Tolak") }
                                }
                            } else {
                                StatusPill("Menunggu persetujuan administrator", PillTone.Info)
                            }
                        }
                    }
                }
            }

            // Interactive Tasks Card
            item(key = "tasks") {
                SoftCard {
                    SectionHeader("Fokus Tugas", "Lihat semua", onAction = { onNavigatePlanner(PlannerSection.Todo) })
                    Spacer(Modifier.height(8.dp))
                    if (uiState.tasks.isEmpty()) {
                        EmptyState("Belum ada tugas. Ketuk chip + Tugas di atas.")
                    } else {
                        val preview = (openTasks + uiState.tasks.filter { it.status == "done" }).take(4)
                        preview.forEachIndexed { idx, task ->
                            if (idx > 0) HairlineDivider(Modifier.padding(vertical = 8.dp))
                            val done = task.status == "done"
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onToggleTask(task) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                    contentDescription = if (done) "Buka ulang" else "Selesaikan",
                                    tint = if (done) p.ok else p.accent,
                                    modifier = Modifier.size(21.dp)
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        task.title,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (done) FontWeight.Normal else FontWeight.Medium,
                                        color = if (done) p.textMuted else p.textPrimary,
                                        textDecoration = if (done) TextDecoration.LineThrough else null,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (!task.dueAt.isNullOrBlank()) {
                                        Text(Formatters.shortTime(task.dueAt), fontSize = 11.5.sp, color = p.textSoft)
                                    }
                                }
                                StatusPill(
                                    when (task.priority) { "high" -> "Tinggi"; "low" -> "Rendah"; else -> "Sedang" },
                                    when (task.priority) { "high" -> PillTone.Error; "low" -> PillTone.Ok; else -> PillTone.Neutral }
                                )
                            }
                        }
                    }
                }
            }

            // Interactive Todos Glance
            if (uiState.todos.isNotEmpty()) {
                item(key = "todos") {
                    SoftCard {
                        SectionHeader("Checklist Cepat", "Tambah", { onQuickCapture("todo") })
                        Spacer(Modifier.height(6.dp))
                        uiState.todos.take(4).forEachIndexed { i, td ->
                            if (i > 0) HairlineDivider(Modifier.padding(vertical = 6.dp))
                            Row(
                                Modifier.fillMaxWidth().clickable { onToggleTodo(td) }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    if (td.done) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                                    null,
                                    tint = if (td.done) p.ok else p.textMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    td.title,
                                    fontSize = 13.5.sp,
                                    textDecoration = if (td.done) TextDecoration.LineThrough else null,
                                    color = if (td.done) p.textMuted else p.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Active Goal Glance with live +1 bump
            uiState.goals.firstOrNull()?.let { g ->
                item(key = "goal") {
                    SoftCard(modifier = Modifier.clickable { onNavigatePlanner(PlannerSection.Goals) }) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Target Aktif", fontSize = 11.5.sp, color = p.textMuted, fontWeight = FontWeight.Medium)
                                Text(g.title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                                Text("${g.currentValue.toInt()} / ${g.targetValue.toInt()} ${g.unit} · ${g.progressPct.toInt()}%", fontSize = 12.sp, color = p.textMuted)
                            }
                            FilledTonalButton(
                                onClick = { onBumpGoal(g, g.currentValue + 1.0) },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) { Text("+1") }
                        }
                        Spacer(Modifier.height(10.dp))
                        ThinProgressBar((g.progressPct / 100.0).toFloat(), p.accent, height = 7.dp)
                    }
                }
            }

            // Recent Notes Glance
            if (uiState.notes.isNotEmpty()) {
                item(key = "notes") {
                    SoftCard {
                        SectionHeader("Catatan Terbaru", "Lihat semua", onAction = { onNavigatePlanner(PlannerSection.Notes) })
                        Spacer(Modifier.height(6.dp))
                        uiState.notes.take(2).forEachIndexed { idx, n ->
                            if (idx > 0) HairlineDivider(Modifier.padding(vertical = 8.dp))
                            Column(Modifier.fillMaxWidth().clickable { onNavigatePlanner(PlannerSection.Notes) }) {
                                Text(n.title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (n.body.isNotBlank()) {
                                    Text(n.body, fontSize = 12.sp, color = p.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModuleShortcutTile(
    icon: ImageVector,
    label: String,
    count: String,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = EeaaoColors.current
    SoftCard(modifier = modifier.clickable(onClick = onClick), padding = 10.dp, cornerRadius = 15.dp) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary, maxLines = 1)
            Text(count, fontSize = 10.5.sp, color = p.textMuted, maxLines = 1)
        }
    }
}

@Composable
private fun QuickActionChip(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    val p = EeaaoColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = p.surface,
        border = BorderStroke(1.dp, p.border),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
            Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
        }
    }
}

@Composable
private fun MiniKpiCard(
    label: String,
    value: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val p = EeaaoColors.current
    SoftCard(modifier = modifier, padding = 12.dp, cornerRadius = 16.dp) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(6.dp))
        Text(value, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = p.textPrimary)
        Text(label, fontSize = 11.sp, color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
