package com.eeaao.app.ui.screens.home

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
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

@Composable
fun HomeScreen(
    container: AppContainer,
    wsConnected: Boolean,
    recentEvents: List<String>,
    onQuickAdd: () -> Unit,
    onPendingCount: (Int) -> Unit,
    onNavigateAi: () -> Unit,
    onNavigateMonitor: () -> Unit,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    var metrics by remember { mutableStateOf(GatewayMetrics()) }
    var services by remember { mutableStateOf(ServicesResponse()) }
    var connections by remember { mutableStateOf(ConnectionsResponse()) }
    var approvals by remember { mutableStateOf<List<AiApprovalItem>>(emptyList()) }
    var tasks by remember { mutableStateOf<List<TaskItem>>(emptyList()) }
    var goals by remember { mutableStateOf<List<GoalItem>>(emptyList()) }
    var holidays by remember { mutableStateOf<List<HolidayItem>>(emptyList()) }
    var errText by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        runCatching {
            coroutineScope {
                val m = async { container.api.getMetrics() }
                val s = async { container.api.getServices() }
                val c = async { runCatching { container.api.getConnections() }.getOrDefault(ConnectionsResponse()) }
                val a = async { runCatching { container.api.listApprovals() }.getOrDefault(emptyList()) }
                val t = async { runCatching { container.api.listTasks() }.getOrDefault(emptyList()) }
                val g = async { runCatching { container.api.listGoals() }.getOrDefault(emptyList()) }
                val h = async { runCatching { container.api.listHolidays() }.getOrDefault(emptyList()) }
                metrics = m.await()
                services = s.await()
                connections = c.await()
                approvals = a.await()
                tasks = t.await()
                goals = g.await()
                holidays = h.await()
                onPendingCount(approvals.count { it.status == "pending" })
                errText = null
            }
        }.onFailure { errText = it.message }
    }

    LaunchedEffect(Unit) { refresh() }

    val pendingList = approvals.filter { it.status == "pending" }
    val openTasks = tasks.filter { it.status != "done" }
    val svcRows = listOf("gateway" to "up") + services.services.entries.map { it.key to it.value.status }
    val upCount = svcRows.count { it.second == "up" }
    val plannedCount = svcRows.size - upCount

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BrandMark(34.dp)
                    Text("EEAAO", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.textPrimary)
                    StatusPill(
                        text = if (wsConnected) "WS Live" else "Offline",
                        tone = if (wsConnected) PillTone.Ok else PillTone.Neutral,
                        showDot = true
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = CircleShape, color = p.surface, border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.size(36.dp).clickable { scope.launch { refresh() } }
                    ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Refresh, null, tint = p.textPrimary, modifier = Modifier.size(18.dp)) } }
                    Surface(
                        shape = CircleShape, color = p.surface, border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.size(36.dp).clickable(onClick = onQuickAdd)
                    ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Add, null, tint = p.textPrimary, modifier = Modifier.size(20.dp)) } }
                }
            }
        }

        errText?.let { err ->
            item { StatusPill(err, PillTone.Error) }
        }

        // 2x2 Airy KPI Grid
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KpiCard("Uptime", Formatters.formatUptime(metrics.uptimeSecs), Modifier.weight(1f))
                    KpiCard(
                        "Online Devices",
                        "${connections.summary.liveWsCount.coerceAtLeast(metrics.wsClients)}",
                        Modifier.weight(1f).clickable(onClick = onNavigateMonitor)
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KpiCard(
                        "Pending AI",
                        "${pendingList.size}",
                        Modifier.weight(1f).clickable(onClick = onNavigateAi),
                        highlightDot = pendingList.isNotEmpty()
                    )
                    KpiCard("Open Tasks", "${openTasks.size}", Modifier.weight(1f))
                }
            }
        }

        // Featured Pending AI Approval Card
        if (pendingList.isNotEmpty()) {
            val first = pendingList.first()
            item {
                SoftCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.AutoAwesome, null, tint = p.accent, modifier = Modifier.size(18.dp))
                            Text("Pending AI Approval", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = p.textPrimary)
                        }
                        StatusPill(
                            if (first.riskTier == "highrisk") "HighRisk" else first.riskTier,
                            PillTone.Warn
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = p.subtle,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(first.toolName, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = p.textPrimary)
                            MonoText(first.args?.toString() ?: "{}")
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    runCatching { container.api.decideApproval(first.id, "approve") }
                                    refresh()
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = p.onAccent),
                            modifier = Modifier.weight(1f)
                        ) { Text("Setuju") }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    runCatching { container.api.decideApproval(first.id, "reject") }
                                    refresh()
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, p.border),
                            modifier = Modifier.weight(1f)
                        ) { Text("Tolak", color = p.textPrimary) }
                    }
                }
            }
        }

        // Microservices horizontal chip row
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Microservices", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = p.textPrimary)
                    Text("$upCount up · $plannedCount planned", fontSize = 12.sp, color = p.textMuted)
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(svcRows) { (name, st) ->
                        val isPlanned = st == "down" && name in listOf("health", "spotify", "iot", "social")
                        StatusPill(
                            text = "$name · ${if (isPlanned) "planned" else st}",
                            tone = when {
                                st == "up" -> PillTone.Ok
                                isPlanned -> PillTone.Neutral
                                else -> PillTone.Error
                            },
                            showDot = true
                        )
                    }
                }
            }
        }

        // Today's Planner Snapshot
        item {
            SoftCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Today's Planner Snapshot", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = p.textPrimary)
                    val hol = holidays.firstOrNull()?.name ?: "No holiday"
                    StatusPill(hol, PillTone.Info, modifier = Modifier.widthIn(max = 150.dp))
                }
                Spacer(Modifier.height(10.dp))
                if (openTasks.isEmpty()) {
                    Text("Semua tugas selesai 🎉", color = p.textMuted, fontSize = 13.sp)
                } else {
                    openTasks.take(2).forEachIndexed { idx, t ->
                        if (idx > 0) HairlineDivider(Modifier.padding(vertical = 8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(t.title, color = p.textPrimary, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            MonoText(t.priority)
                        }
                    }
                }
                goals.firstOrNull()?.let { g ->
                    Spacer(Modifier.height(12.dp))
                    val pct = (g.progressPct / 100.0).toFloat()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(g.title, fontSize = 12.5.sp, color = p.textMuted)
                        Text("${g.progressPct.toInt()}%", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.accent)
                    }
                    Spacer(Modifier.height(6.dp))
                    ThinProgressBar(fraction = pct, color = p.accent)
                }
            }
        }

        // RAM Budget Arch Linux (clean 2-row layout per Stitch review note)
        item {
            SoftCard(padding = 14.dp) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("RAM Budget (Arch Linux)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = p.textPrimary)
                    Text("4.8% baseline", fontSize = 12.sp, color = p.ok, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(6.dp))
                MonoText("98.7 MB / 2,048 MB (debug measured)")
                Spacer(Modifier.height(8.dp))
                ThinProgressBar(fraction = 0.048f, color = p.ok)
            }
        }

        // Mini Live Event Ticker
        if (recentEvents.isNotEmpty()) {
            item {
                SoftCard(padding = 14.dp) {
                    Text("Live Event Stream", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = p.textPrimary)
                    Spacer(Modifier.height(8.dp))
                    recentEvents.take(3).forEach { ev ->
                        MonoText(ev.take(110), modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiCard(label: String, value: String, modifier: Modifier = Modifier, highlightDot: Boolean = false) {
    val p = EeaaoColors.current
    SoftCard(modifier = modifier, padding = 14.dp, cornerRadius = 16.dp) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 12.sp, color = p.textMuted, fontWeight = FontWeight.Medium)
            if (highlightDot) {
                Surface(Modifier.size(8.dp), shape = CircleShape, color = p.warn) {}
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(value, fontSize = 23.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
    }
}
