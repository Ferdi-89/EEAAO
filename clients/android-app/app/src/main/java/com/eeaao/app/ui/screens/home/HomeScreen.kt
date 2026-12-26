package com.eeaao.app.ui.screens.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import java.time.LocalDate
import java.time.LocalTime

private data class HomeAgendaRow(
    val key: String,
    val badge: String,
    val typeLabel: String,
    val title: String,
    val tone: PillTone,
    val onClick: () -> Unit,
    val toggleDone: Boolean? = null,
    val onToggle: (() -> Unit)? = null,
)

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
    onReLogin: () -> Unit = onNavigateHub,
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
        java.text.SimpleDateFormat("EEE, d MMM yyyy", java.util.Locale.forLanguageTag("id-ID"))
            .format(java.util.Date())
    }
    val clockText = remember {
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date())
    }
    val displayName = session.displayName.ifBlank { session.username }.let {
        if (it.equals("Administrator", ignoreCase = true)) "Admin" else it.substringBefore(" ")
    }

    val today = remember { LocalDate.now() }
    val todaySchedules = uiState.schedules
        .filter { Formatters.matchesRruleOnDate(it.startAt, it.rrule, today) }
        .sortedBy { it.startAt }
    val nextAlarm = uiState.alarms.filter { it.enabled }.minByOrNull { it.triggerAt }
    val nextSchedule = todaySchedules.firstOrNull()
    val openTasks = uiState.tasks.filter { it.status != "done" }
    val pendingApprovals = uiState.approvals.filter { it.status == "pending" }
    val activeGoals = uiState.goals.filter { it.status != "archived" && it.progressPct < 100.0 }.take(2)
    val recentNotes = uiState.notes.take(2)

    val agendaRows = buildList {
        todaySchedules.take(3).forEach { s ->
            add(
                HomeAgendaRow(
                    key = "sch-${s.id}",
                    badge = Formatters.shortTime(s.startAt),
                    typeLabel = "Jadwal",
                    title = s.title,
                    tone = PillTone.Info,
                    onClick = { onNavigatePlanner(PlannerSection.Calendar) }
                )
            )
        }
        nextAlarm?.let { a ->
            add(
                HomeAgendaRow(
                    key = "alm-${a.id}",
                    badge = Formatters.shortTime(a.triggerAt),
                    typeLabel = "Alarm",
                    title = a.title,
                    tone = PillTone.Warn,
                    onClick = { onNavigatePlanner(PlannerSection.Alarm) }
                )
            )
        }
        openTasks.take(3).forEach { t ->
            add(
                HomeAgendaRow(
                    key = "tsk-${t.id}",
                    badge = "",
                    typeLabel = when (t.priority) { "high" -> "Tinggi"; "low" -> "Rendah"; else -> "Tugas" },
                    title = t.title,
                    tone = if (t.priority == "high") PillTone.Error else PillTone.Ok,
                    onClick = { onNavigatePlanner(PlannerSection.Todo) },
                    toggleDone = false,
                    onToggle = { onToggleTask(t) }
                )
            )
        }
        if (isEmpty()) {
            uiState.todos.filter { !it.done }.take(3).forEach { td ->
                add(
                    HomeAgendaRow(
                        key = "td-${td.id}",
                        badge = "",
                        typeLabel = "Todo",
                        title = td.title,
                        tone = PillTone.Accent,
                        onClick = { onNavigatePlanner(PlannerSection.Todo) },
                        toggleDone = false,
                        onToggle = { onToggleTodo(td) }
                    )
                )
            }
        }
    }.take(5)

    PullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // 1. Calm Greeting Header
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
                        Spacer(Modifier.height(1.dp))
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
                            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                Modifier.size(6.dp).clip(CircleShape).background(
                                    when {
                                        uiState.isLocalMode -> p.warn
                                        wsConnected -> p.ok
                                        else -> p.textSoft
                                    }
                                )
                            )
                            Text(
                                when {
                                    uiState.isLocalMode -> "Lokal"
                                    wsConnected -> "Online"
                                    else -> "Luring"
                                },
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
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

            if (uiState.isLoading) {
                item(key = "skel1") { SkeletonCard(104.dp) }
                item(key = "skel2") { SkeletonCard(140.dp) }
                return@LazyColumn
            }

            // Conditional Error Banner (with 1-tap Masuk ulang on HTTP 401)
            uiState.errorMessage?.let { msg ->
                val isAuthErr = msg.contains("401")
                item(key = "err") {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = p.errSoft,
                        border = BorderStroke(1.dp, p.err.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Outlined.ErrorOutline, null, tint = p.err, modifier = Modifier.size(18.dp))
                            Text(msg, fontSize = 12.sp, color = p.err, modifier = Modifier.weight(1f), lineHeight = 16.sp)
                            Text(
                                if (isAuthErr) "Masuk ulang" else "Coba lagi",
                                color = p.err,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable { if (isAuthErr) onReLogin() else onRefresh() }
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            // 2. Calm Dark Time & Next Focus Card (mirrors Stitch home.html)
            item(key = "hero") {
                val focusLabel = when {
                    nextSchedule != null -> "BERIKUTNYA · ${Formatters.shortTime(nextSchedule.startAt)}"
                    nextAlarm != null -> "ALARM · ${Formatters.shortTime(nextAlarm.triggerAt)}"
                    else -> "HARI INI"
                }
                val focusTitle = when {
                    nextSchedule != null -> nextSchedule.title
                    nextAlarm != null -> nextAlarm.title
                    openTasks.isNotEmpty() -> openTasks.first().title
                    else -> "Tidak ada agenda mendesak"
                }
                DarkAnchorCard(
                    modifier = Modifier.clickable {
                        onNavigatePlanner(
                            when {
                                nextSchedule != null -> PlannerSection.Calendar
                                nextAlarm != null -> PlannerSection.Alarm
                                else -> PlannerSection.Todo
                            }
                        )
                    },
                    padding = 18.dp,
                    cornerRadius = 10.dp
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            clockText,
                            fontSize = 32.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = p.onDark,
                            letterSpacing = (-0.8).sp
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text(
                                focusLabel,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = p.onDarkMuted,
                                letterSpacing = 0.5.sp,
                                maxLines = 1
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                focusTitle,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = p.onDark,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 3. Clean 4-Action Quick Capture Row (no duplicate counts!)
            item(key = "quick") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "AKSI CEPAT",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.textMuted,
                        letterSpacing = 0.6.sp
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuickCaptureTile(Icons.Outlined.CheckCircleOutline, "Tugas", Modifier.weight(1f)) { onQuickCapture("task") }
                        QuickCaptureTile(Icons.Outlined.AlarmAdd, "Alarm", Modifier.weight(1f)) { onQuickCapture("alarm") }
                        QuickCaptureTile(Icons.Outlined.CheckBox, "Todo", Modifier.weight(1f)) { onQuickCapture("todo") }
                        QuickCaptureTile(Icons.Outlined.EditNote, "Catatan", Modifier.weight(1f)) { onQuickCapture("note") }
                    }
                }
            }

            // Conditional AI Approvals (ONLY shown when something actually waits for action!)
            if (pendingApprovals.isNotEmpty()) {
                item(key = "approvals") {
                    SoftCard(padding = 14.dp) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Butuh Persetujuan AI", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                            StatusPill("${pendingApprovals.size}", PillTone.Warn)
                        }
                        Spacer(Modifier.height(8.dp))
                        val a = pendingApprovals.first()
                        Text(a.toolName, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = p.textMuted)
                        if (session.isAdmin) {
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onDecideApproval(a.id, "approve") },
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.height(34.dp)
                                ) { Text("Setujui", fontSize = 12.5.sp) }
                                OutlinedButton(
                                    onClick = { onDecideApproval(a.id, "reject") },
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.height(34.dp)
                                ) { Text("Tolak", fontSize = 12.5.sp) }
                            }
                        } else {
                            Spacer(Modifier.height(4.dp))
                            Text("Menunggu konfirmasi administrator.", fontSize = 11.5.sp, color = p.textSoft)
                        }
                    }
                }
            }

            // 4. Unified Agenda Hari Ini List
            item(key = "agenda") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("Agenda Hari Ini", "Lihat semua", onAction = { onNavigatePlanner(PlannerSection.Calendar) })
                    SoftCard(padding = 0.dp) {
                        if (agendaRows.isEmpty()) {
                            Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                                Text("Tidak ada agenda terbuka hari ini.", fontSize = 12.5.sp, color = p.textMuted)
                            }
                        } else {
                            agendaRows.forEachIndexed { idx, row ->
                                if (idx > 0) HairlineDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(onClick = row.onClick)
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (row.onToggle != null) {
                                        Icon(
                                            if (row.toggleDone == true) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                                            contentDescription = "Selesai",
                                            tint = p.textMuted,
                                            modifier = Modifier.size(20.dp).clickable { row.onToggle.invoke() }
                                        )
                                    } else {
                                        Text(
                                            row.badge,
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Medium,
                                            color = p.textMuted,
                                            modifier = Modifier.width(44.dp)
                                        )
                                    }
                                    Text(
                                        row.title,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = p.textPrimary,
                                        textDecoration = if (row.toggleDone == true) TextDecoration.LineThrough else null,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    StatusPill(row.typeLabel, row.tone)
                                }
                            }
                        }
                    }
                }
            }

            // 5. Compact Active Targets (only if any exist, max 2)
            if (activeGoals.isNotEmpty()) {
                item(key = "goals") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader("Target Aktif", "Semua", onAction = { onNavigatePlanner(PlannerSection.Goals) })
                        SoftCard(padding = 14.dp) {
                            activeGoals.forEachIndexed { idx, g ->
                                if (idx > 0) {
                                    Spacer(Modifier.height(10.dp))
                                    HairlineDivider()
                                    Spacer(Modifier.height(10.dp))
                                }
                                Column(
                                    modifier = Modifier.fillMaxWidth().clickable { onNavigatePlanner(PlannerSection.Goals) },
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(g.title, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        Spacer(Modifier.width(8.dp))
                                        Text("${g.progressPct.toInt()}%", fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, color = p.accent)
                                    }
                                    ThinProgressBar((g.progressPct / 100.0).toFloat(), p.accent, height = 5.dp)
                                }
                            }
                        }
                    }
                }
            }

            // 6. Compact Recent Notes (only if any exist, max 2)
            if (recentNotes.isNotEmpty()) {
                item(key = "notes") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader("Catatan Terbaru", "Lihat semua", onAction = { onNavigatePlanner(PlannerSection.Notes) })
                        SoftCard(padding = 0.dp) {
                            recentNotes.forEachIndexed { idx, n ->
                                if (idx > 0) HairlineDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onNavigatePlanner(PlannerSection.Notes) }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Outlined.Description, null, tint = p.textMuted, modifier = Modifier.size(17.dp))
                                    Text(
                                        n.title,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = p.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (n.pinned) {
                                        Icon(Icons.Outlined.PushPin, null, tint = p.accent, modifier = Modifier.size(14.dp))
                                    }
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
private fun QuickCaptureTile(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = EeaaoColors.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = p.surface,
        border = BorderStroke(1.dp, p.border),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, null, tint = p.accent, modifier = Modifier.size(20.dp))
            Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = p.textPrimary, maxLines = 1)
        }
    }
}
