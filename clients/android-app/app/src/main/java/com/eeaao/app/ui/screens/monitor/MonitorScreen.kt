package com.eeaao.app.ui.screens.monitor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.AppContainer
import com.eeaao.app.core.data.*
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.util.Formatters
import com.eeaao.app.ui.components.*
import kotlinx.coroutines.launch

private enum class MonitorSection(val label: String) {
    Devices("Devices"),
    FMP("FMP"),
    Telemetry("Telemetry"),
    Security("Security"),
    Notify("Notify"),
}

@Composable
fun MonitorScreen(container: AppContainer) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    var section by remember { mutableStateOf(MonitorSection.FMP) }
    var connections by remember { mutableStateOf(ConnectionsResponse()) }
    var fmpDevice by remember { mutableStateOf("pixel-utama") }
    var latestLoc by remember { mutableStateOf<LocationItem?>(null) }
    var geofences by remember { mutableStateOf<List<GeofenceItem>>(emptyList()) }
    var fmpCmds by remember { mutableStateOf<List<FmpCommandItem>>(emptyList()) }
    var telemSummary by remember { mutableStateOf(TelemetrySummaryResponse()) }
    var oauthList by remember { mutableStateOf<List<OauthItem>>(emptyList()) }
    var alerts by remember { mutableStateOf<List<LoginAlertItem>>(emptyList()) }
    var notifyLogs by remember { mutableStateOf<List<NotifyLogItem>>(emptyList()) }
    var newTokName by remember { mutableStateOf("") }
    var createdTok by remember { mutableStateOf<String?>(null) }
    var nTitle by remember { mutableStateOf("Test dari Android") }
    var nBody by remember { mutableStateOf("Ping melalui EEAAO Android app") }
    var feedback by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        runCatching { connections = container.api.getConnections() }
        runCatching { latestLoc = container.api.getLatestLocation(fmpDevice) }.onFailure { latestLoc = null }
        runCatching { geofences = container.api.listGeofences() }
        runCatching { fmpCmds = container.api.listFmpCommands(fmpDevice) }
        runCatching { telemSummary = container.api.getTelemetrySummary("7d") }
        runCatching { oauthList = container.api.listOauth() }
        runCatching { alerts = container.api.listAlerts() }
        runCatching { notifyLogs = container.api.listNotifyLogs() }
    }

    LaunchedEffect(Unit) { refresh() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Monitor", fontSize = 23.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                    Text("Perangkat, lokasi, dan telemetri server.", fontSize = 12.5.sp, color = p.textMuted)
                }
                IconButton(onClick = { scope.launch { refresh() } }) {
                    Icon(Icons.Outlined.Refresh, "Refresh", tint = p.textPrimary)
                }
            }
        }

        // Smooth scrollable pill bar (prevents clipping "Notify")
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(MonitorSection.entries) { sec ->
                    val active = section == sec
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (active) p.accentSoft else p.surface,
                        border = BorderStroke(1.dp, if (active) p.accent.copy(alpha = 0.35f) else p.border),
                        modifier = Modifier.clickable { section = sec }
                    ) {
                        Text(
                            sec.label,
                            color = if (active) p.accent else p.textMuted,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            fontSize = 12.5.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        feedback?.let { item { StatusPill(it, PillTone.Info) } }

        when (section) {
            MonitorSection.FMP -> {
                item {
                    OutlinedSoftField(fmpDevice, { fmpDevice = it }, "Device ID (mis. pixel-utama)")
                }
                item {
                    SoftCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Find My Phone · $fmpDevice", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                            StatusPill(if (latestLoc != null) "Online" else "No Ping", if (latestLoc != null) PillTone.Ok else PillTone.Neutral, showDot = latestLoc != null)
                        }
                        Spacer(Modifier.height(10.dp))
                        val lat = latestLoc?.latitude ?: -6.2088
                        val lon = latestLoc?.longitude ?: 106.8456
                        val acc = latestLoc?.accuracyM ?: 25.0
                        val label = latestLoc?.let { "${it.deviceId} · ${it.batteryPct ?: "--"}%" } ?: "$fmpDevice (default)"
                        OsmLiteMapCard(
                            deviceLabel = label,
                            latitude = lat,
                            longitude = lon,
                            accuracyMeters = acc,
                            geofences = geofences,
                        )
                        Spacer(Modifier.height(10.dp))
                        MonoText("${"%.4f".format(lat)}, ${"%.4f".format(lon)} · ±${acc.toInt()}m · ${Formatters.shortTime(latestLoc?.recordedAt)}")
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("locate" to "Locate", "ring" to "Ring", "lost_mode" to "Lost", "clear_lost_mode" to "Clear").forEach { (cmd, lbl) ->
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            runCatching { container.api.sendFmpCommand(fmpDevice, cmd) }
                                                .onSuccess { feedback = "Perintah '$cmd' dikirim"; refresh() }
                                                .onFailure { feedback = it.message }
                                        }
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                    modifier = Modifier.weight(1f)
                                ) { Text(lbl, fontSize = 11.5.sp) }
                            }
                        }
                    }
                }
                item {
                    SoftCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Geofences Aktif", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                            Text("${geofences.size} zona", fontSize = 12.sp, color = p.textMuted)
                        }
                        Spacer(Modifier.height(8.dp))
                        if (geofences.isEmpty()) EmptyState("Belum ada geofence.")
                        geofences.forEachIndexed { i, g ->
                            if (i > 0) HairlineDivider(Modifier.padding(vertical = 8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("${g.name} · ${g.radiusM.toInt()}m", fontSize = 13.5.sp)
                                StatusPill("Active", PillTone.Ok)
                            }
                        }
                    }
                }
                if (fmpCmds.isNotEmpty()) {
                    item {
                        SoftCard {
                            Text("Pending Commands", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.height(8.dp))
                            fmpCmds.forEach { c ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(c.command, fontSize = 13.sp)
                                    TextButton(onClick = { scope.launch { container.api.ackFmpCommand(fmpDevice, c.id); refresh() } }) { Text("Ack") }
                                }
                            }
                        }
                    }
                }
            }

            MonitorSection.Devices -> {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill("${connections.summary.liveWsCount} WS online", PillTone.Ok, showDot = true)
                        StatusPill("${connections.summary.activeSessionsCount} Sesi aktif", PillTone.Info)
                        StatusPill("${connections.summary.activeTokensCount} Token", PillTone.Neutral)
                    }
                }
                item {
                    SoftCard {
                        Text("Sesi Login Aktif", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                        Spacer(Modifier.height(8.dp))
                        if (connections.sessions.isEmpty()) EmptyState("Belum ada sesi login.")
                        connections.sessions.forEachIndexed { i, s ->
                            if (i > 0) HairlineDivider(Modifier.padding(vertical = 8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(s.subject, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                        if (s.isCurrent) StatusPill("Anda", PillTone.Ok)
                                        if (s.onlineWs) StatusPill("WS", PillTone.Info)
                                    }
                                    MonoText("IP ${s.ip} · ${Formatters.shortTime(s.lastSeenAt)}")
                                }
                                if (s.active) {
                                    OutlinedButton(
                                        onClick = { scope.launch { container.api.revokeConnection(s.id); refresh() } },
                                        shape = RoundedCornerShape(999.dp),
                                        border = BorderStroke(1.dp, p.err.copy(alpha = 0.4f)),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                    ) { Text("Putuskan", color = p.err, fontSize = 11.5.sp) }
                                } else {
                                    StatusPill("revoked", PillTone.Error)
                                }
                            }
                        }
                    }
                }
                item {
                    SoftCard {
                        Text("Device API Tokens", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedSoftField(newTokName, { newTokName = it }, "Nama device...", Modifier.weight(1f))
                            Button(onClick = {
                                if (newTokName.isNotBlank()) {
                                    scope.launch {
                                        val r = container.api.createToken(newTokName.trim(), listOf("telemetry:write", "fmp:*", "mcp:access"))
                                        createdTok = r.token
                                        newTokName = ""
                                        refresh()
                                    }
                                }
                            }, shape = RoundedCornerShape(10.dp)) { Text("+") }
                        }
                        createdTok?.let {
                            Spacer(Modifier.height(8.dp))
                            StatusPill("Token baru (tampil sekali): $it", PillTone.Warn)
                        }
                        Spacer(Modifier.height(8.dp))
                        connections.deviceTokens.forEachIndexed { i, t ->
                            if (i > 0) HairlineDivider(Modifier.padding(vertical = 6.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(t.name, fontWeight = FontWeight.Medium)
                                    MonoText("${t.scopes.joinToString(",")} · ${t.lastIp ?: "unused"}")
                                }
                                if (t.revokedAt == null) {
                                    TextButton(onClick = { scope.launch { container.api.revokeToken(t.id); refresh() } }) { Text("Revoke", color = p.err) }
                                } else StatusPill("revoked", PillTone.Error)
                            }
                        }
                    }
                }
            }

            MonitorSection.Telemetry -> {
                item {
                    SoftCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Pemakaian 7 Hari", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                            Text(Formatters.formatDurationSecs(telemSummary.totalDurationSecs), fontSize = 12.5.sp, color = p.accent, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(10.dp))
                        val grouped = telemSummary.items
                            .groupBy { it.appPackage }
                            .mapValues { e -> e.value.sumOf { it.totalDurationSecs } }
                            .entries.sortedByDescending { it.value }.take(8)
                        val maxVal = grouped.firstOrNull()?.value?.coerceAtLeast(1L) ?: 1L
                        if (grouped.isEmpty()) EmptyState("Belum ada data telemetri.")
                        grouped.forEach { (app, secs) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(app.substringAfterLast('.'), fontSize = 13.sp, color = p.textPrimary)
                                MonoText(Formatters.formatDurationSecs(secs))
                            }
                            Spacer(Modifier.height(5.dp))
                            ThinProgressBar(secs.toFloat() / maxVal.toFloat(), p.accent)
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                }
            }

            MonitorSection.Security -> {
                item {
                    SoftCard {
                        Text("Koneksi OAuth (Metadata Only)", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                        Spacer(Modifier.height(8.dp))
                        if (oauthList.isEmpty()) EmptyState("Belum ada koneksi OAuth.")
                        oauthList.forEach { o ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${o.provider} · ${o.accountLabel}", fontSize = 13.sp)
                                StatusPill(o.health, if (o.health == "healthy") PillTone.Ok else PillTone.Warn)
                            }
                        }
                    }
                }
                item {
                    SoftCard {
                        Text("Login Security Alerts", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                        Spacer(Modifier.height(8.dp))
                        if (alerts.isEmpty()) EmptyState("Tidak ada alert keamanan.")
                        alerts.forEach { a ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("[${a.provider}] ${a.title}", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    MonoText(a.severity)
                                }
                                if (!a.acknowledged) TextButton(onClick = { scope.launch { container.api.ackAlert(a.id); refresh() } }) { Text("Ack") }
                            }
                        }
                    }
                }
            }

            MonitorSection.Notify -> {
                item {
                    SoftCard {
                        Text("Kirim Notifikasi Instan", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                        Spacer(Modifier.height(8.dp))
                        OutlinedSoftField(nTitle, { nTitle = it }, "Judul")
                        Spacer(Modifier.height(8.dp))
                        OutlinedSoftField(nBody, { nBody = it }, "Pesan")
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                scope.launch {
                                    runCatching { container.api.sendNotify(nTitle, nBody, listOf("ws")) }
                                        .onSuccess { feedback = "Notifikasi WS terkirim"; refresh() }
                                        .onFailure { feedback = it.message }
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Kirim via WebSocket") }
                    }
                }
                item {
                    SoftCard {
                        Text("Riwayat Notifikasi", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                        Spacer(Modifier.height(8.dp))
                        if (notifyLogs.isEmpty()) EmptyState("Belum ada log.")
                        notifyLogs.take(15).forEach { l ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("[${l.channel}] ${l.title}", fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                                StatusPill(l.status, if (l.status == "sent") PillTone.Ok else PillTone.Error)
                            }
                        }
                    }
                }
            }
        }
    }
}
