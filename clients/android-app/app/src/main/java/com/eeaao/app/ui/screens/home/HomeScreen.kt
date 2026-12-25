package com.eeaao.app.ui.screens.home

import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
    onQuickAdd: () -> Unit,
    onPendingCount: (Int) -> Unit,
    onNavigateAi: () -> Unit,
    onNavigatePlanner: () -> Unit,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    var approvals by remember { mutableStateOf<List<AiApprovalItem>>(emptyList()) }
    var tasks by remember { mutableStateOf<List<TaskItem>>(emptyList()) }
    var goals by remember { mutableStateOf<List<GoalItem>>(emptyList()) }
    var holidays by remember { mutableStateOf<List<HolidayItem>>(emptyList()) }
    var errText by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        runCatching {
            coroutineScope {
                val a = async { runCatching { container.api.listApprovals() } }
                val t = async { runCatching { container.api.listTasks() } }
                val g = async { runCatching { container.api.listGoals() } }
                val h = async { runCatching { container.api.listHolidays() } }
                val unavailable = mutableListOf<String>()
                a.await().onSuccess { approvals = it }.onFailure { unavailable.add("persetujuan") }
                t.await().onSuccess { tasks = it }.onFailure { unavailable.add("tugas") }
                g.await().onSuccess { goals = it }.onFailure { unavailable.add("target") }
                h.await().onSuccess { holidays = it }.onFailure { unavailable.add("hari libur") }
                onPendingCount(approvals.count { it.status == "pending" })
                errText = if (unavailable.isEmpty()) null else "Gagal memuat " + unavailable.joinToString()
            }
        }.onFailure { errText = it.message }
    }

    LaunchedEffect(Unit) { refresh() }

    val pendingList = approvals.filter { it.status == "pending" }
    val openTasks = tasks.filter { it.status != "done" }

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
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = CircleShape, color = p.surface, border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.size(46.dp).clickable { scope.launch { refresh() } }
                    ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Refresh, "Perbarui", tint = p.textPrimary, modifier = Modifier.size(18.dp)) } }
                    Surface(
                        shape = CircleShape, color = p.surface, border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.size(46.dp).clickable(onClick = onQuickAdd)
                    ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Add, "Tambah", tint = p.textPrimary, modifier = Modifier.size(20.dp)) } }
                }
            }
        }

        item {
            val finished = tasks.size - openTasks.size
            val date = java.text.SimpleDateFormat("EEEE, d MMMM yyyy", java.util.Locale.forLanguageTag("id-ID"))
            Column(
                Modifier.fillMaxWidth()
                    .background(Brush.linearGradient(listOf(Color(0xFF172244), Color(0xFF403B9D))), RoundedCornerShape(20.dp))
                    .clickable(onClick = onNavigatePlanner)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(date.format(java.util.Date()), modifier = Modifier.weight(1f), color = Color(0xFFD6D9F9), fontSize = 13.sp)
                    Text(if (wsConnected) "● Terhubung" else "● Luring",
                        color = if (wsConnected) Color(0xFF99F3D5) else Color(0xFFFFD58A), fontSize = 12.sp)
                }
                Text("Progres tugas", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                LinearProgressIndicator(
                    progress = { if (tasks.isEmpty()) 0f else finished.toFloat() / tasks.size },
                    modifier = Modifier.fillMaxWidth(), color = Color(0xFF9FEED7), trackColor = Color(0x44FFFFFF)
                )
                Text(if (tasks.isEmpty()) "Buka agenda untuk melihat tugas" else "$finished dari ${tasks.size} selesai",
                    color = Color.White, fontSize = 14.sp)
            }
        }

        errText?.let { err ->
            item { StatusPill(err, PillTone.Error) }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KpiCard("Tugas terbuka", openTasks.size.toString(),
                    Modifier.weight(1f).clickable(onClick = onNavigatePlanner))
                KpiCard("Persetujuan AI", pendingList.size.toString(),
                    Modifier.weight(1f).clickable(onClick = onNavigateAi),
                    highlightDot = pendingList.isNotEmpty())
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
                            Text("Persetujuan AI", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = p.textPrimary)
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

        // Agenda saya
        item {
            SoftCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Agenda saya", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = p.textPrimary)
                    holidays.firstOrNull()?.let { StatusPill(it.name, PillTone.Info, modifier = Modifier.widthIn(max = 135.dp)) }
                }
                Spacer(Modifier.height(10.dp))
                if (openTasks.isEmpty()) {
                    Text(if (errText == null) "Tidak ada tugas terbuka" else "Perbarui untuk memeriksa agenda", color = p.textMuted, fontSize = 13.sp)
                } else {
                    openTasks.take(2).forEachIndexed { idx, t ->
                        if (idx > 0) HairlineDivider(Modifier.padding(vertical = 8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(t.title, color = p.textPrimary, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            Text(when (t.priority) { "high" -> "Tinggi"; "low" -> "Rendah"; else -> "Sedang" }, fontSize = 12.sp, color = p.textMuted)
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
