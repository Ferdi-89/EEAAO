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
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.AppContainer
import com.eeaao.app.core.data.*
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.util.Formatters
import com.eeaao.app.ui.components.*
import kotlinx.coroutines.launch

private enum class MonitorSection(val label: String, val adminOnly: Boolean = false) {
    FMP("Peta & FMP"),
    Devices("Perangkat", adminOnly = true),
    Telemetry("Telemetri"),
    Security("Keamanan"),
    Notify("Notifikasi"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonitorScreen(
    container: AppContainer,
    session: SessionState,
    uiState: WorkspaceUiState,
    controller: WorkspaceController,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val sections = remember(session.isAdmin) {
        MonitorSection.entries.filter { !it.adminOnly || session.isAdmin }
    }
    var section by remember { mutableStateOf(MonitorSection.FMP) }
    var isRefreshing by remember { mutableStateOf(false) }

    var fmpDevice by remember { mutableStateOf("pixel-utama") }
    var latestLoc by remember { mutableStateOf<LocationItem?>(null) }
    var fmpCmds by remember { mutableStateOf<List<FmpCommandItem>>(emptyList()) }
    var connections by remember { mutableStateOf(ConnectionsResponse()) }
    var telemSummary by remember { mutableStateOf(TelemetrySummaryResponse()) }
    var oauthList by remember { mutableStateOf<List<OauthItem>>(emptyList()) }
    var alerts by remember { mutableStateOf<List<LoginAlertItem>>(emptyList()) }
    var notifyLogs by remember { mutableStateOf<List<NotifyLogItem>>(emptyList()) }

    var showAddGeofence by remember { mutableStateOf(false) }
    var newTokName by remember { mutableStateOf("") }
    var createdTok by remember { mutableStateOf<String?>(null) }
    var nTitle by remember { mutableStateOf("Ping dari Android") }
    var nBody by remember { mutableStateOf("Uji notifikasi real-time EEAAO") }

    suspend fun refresh() {
        if (session.isLocalMode) return
        isRefreshing = true
        runCatching { latestLoc = container.api.getLatestLocation(fmpDevice) }.onFailure { latestLoc = null }
        runCatching { fmpCmds = container.api.listFmpCommands(fmpDevice) }
        runCatching { telemSummary = container.api.getTelemetrySummary("7d") }
        runCatching { oauthList = container.api.listOauth() }
        runCatching { alerts = container.api.listAlerts() }
        runCatching { notifyLogs = container.api.listNotifyLogs() }
        if (session.isAdmin) {
            runCatching { connections = container.api.getConnections() }
        }
        isRefreshing = false
    }

    LaunchedEffect(session.isLocalMode, session.isAdmin) { refresh() }

    val lat = latestLoc?.latitude ?: -6.2088
    val lon = latestLoc?.longitude ?: 106.8456
    val acc = latestLoc?.accuracyM ?: 25.0

    PullToRefreshBox(isRefreshing = isRefreshing, onRefresh = { scope.launch { refresh() } }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BrandMark(28.dp)
                        Column {
                            Text("Monitor", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary, letterSpacing = (-0.3).sp)
                            Text(
                                if (session.isLocalMode) "Peta demo & geofence lokal"
                                else "Lokasi, telemetri, keamanan & notifikasi",
                                fontSize = 12.sp,
                                color = p.textMuted
                            )
                        }
                    }
                    IconButton(onClick = { scope.launch { refresh() } }) {
                        Icon(Icons.Outlined.Refresh, "Perbarui", tint = p.textPrimary)
                    }
                }
            }

            item {
                DarkAnchorCard(padding = 14.dp, cornerRadius = 10.dp) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("RINGKASAN KONEKSI", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = p.onDarkMuted, letterSpacing = 0.6.sp)
                            Text(
                                if (session.isLocalMode) "Mode Lokal"
                                else if (session.isAdmin && connections.summary.liveWsCount > 0) "Tersinkron · ${connections.summary.liveWsCount} WS"
                                else "Terhubung ke VPS",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.onDark
                            )
                        }
                        StatusPill(
                            text = if (session.isLocalMode) "Offline"
                            else if (session.isAdmin) "${connections.summary.activeSessionsCount} sesi"
                            else "Online",
                            tone = if (session.isLocalMode) PillTone.Warn else PillTone.Ok,
                            showDot = true
                        )
                    }
                }
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sections) { sec ->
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

            when (section) {
                MonitorSection.FMP -> {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedSoftField(fmpDevice, { fmpDevice = it }, "Device ID (mis. pixel-utama)", Modifier.weight(1f))
                            FilledTonalButton(onClick = { scope.launch { refresh() } }, shape = RoundedCornerShape(10.dp), modifier = Modifier.height(54.dp)) {
                                Text("Cek")
                            }
                        }
                    }
                    item {
                        SoftCard {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Find My Phone · $fmpDevice", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                                StatusPill(
                                    if (session.isLocalMode) "Demo" else if (latestLoc != null) "Online" else "No Ping",
                                    if (latestLoc != null) PillTone.Ok else PillTone.Neutral,
                                    showDot = latestLoc != null
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            val label = latestLoc?.let { "${it.deviceId} · ${it.batteryPct ?: "--"}%" } ?: "$fmpDevice (default)"
                            OsmLiteMapCard(
                                deviceLabel = label,
                                latitude = lat,
                                longitude = lon,
                                accuracyMeters = acc,
                                geofences = uiState.geofences,
                            )
                            Spacer(Modifier.height(10.dp))
                            MonoText("${"%.4f".format(lat)}, ${"%.4f".format(lon)} · ±${acc.toInt()}m · ${Formatters.shortTime(latestLoc?.recordedAt)}")
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("locate" to "Locate", "ring" to "Ring", "lost_mode" to "Lost", "clear_lost_mode" to "Clear").forEach { (cmd, lbl) ->
                                    OutlinedButton(
                                        onClick = {
                                            if (session.isLocalMode) {
                                                controller.emitMessage("Perintah FMP '$cmd' membutuhkan server VPS")
                                            } else {
                                                scope.launch {
                                                    runCatching { container.api.sendFmpCommand(fmpDevice, cmd) }
                                                        .onSuccess { controller.emitMessage("Perintah '$cmd' dikirim"); refresh() }
                                                        .onFailure { controller.emitMessage("Gagal: ${it.message}") }
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(999.dp),
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) { Text(lbl, fontSize = 11.5.sp) }
                                }
                            }
                        }
                    }
                    item {
                        SoftCard {
                            SectionHeader("Geofences (${uiState.geofences.size})", "+ Tambah", { showAddGeofence = true })
                            Spacer(Modifier.height(8.dp))
                            if (uiState.geofences.isEmpty()) EmptyState("Belum ada geofence. Ketuk + Tambah.")
                            uiState.geofences.forEachIndexed { i, g ->
                                if (i > 0) HairlineDivider(Modifier.padding(vertical = 8.dp))
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(g.name, fontWeight = FontWeight.Medium, fontSize = 13.5.sp)
                                        MonoText("${"%.4f".format(g.latitude)}, ${"%.4f".format(g.longitude)} · radius ${g.radiusM.toInt()}m")
                                    }
                                    IconButton(onClick = { controller.deleteGeofence(g.id) }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.err, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                    if (fmpCmds.isNotEmpty()) {
                        item {
                            SoftCard {
                                Text("Perintah Menunggu", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Spacer(Modifier.height(6.dp))
                                fmpCmds.forEach { c ->
                                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(c.command, fontSize = 13.sp)
                                        TextButton(onClick = {
                                            scope.launch {
                                                runCatching { container.api.ackFmpCommand(fmpDevice, c.id) }
                                                    .onSuccess { controller.emitMessage("Ack dikirim"); refresh() }
                                                    .onFailure { controller.emitMessage("Gagal: ${it.message}") }
                                            }
                                        }) { Text("Ack") }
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
                            StatusPill("${connections.summary.activeSessionsCount} sesi aktif", PillTone.Info)
                            StatusPill("${connections.summary.activeTokensCount} token", PillTone.Neutral)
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
                                            onClick = {
                                                scope.launch {
                                                    runCatching { container.api.revokeConnection(s.id) }
                                                        .onSuccess { controller.emitMessage("Sesi diputuskan"); refresh() }
                                                        .onFailure { controller.emitMessage("Gagal: ${it.message}") }
                                                }
                                            },
                                            shape = RoundedCornerShape(999.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                        ) { Text("Putus", color = p.err, fontSize = 11.5.sp) }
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
                                OutlinedSoftField(newTokName, { newTokName = it }, "Nama device (mis. hp-utama)", Modifier.weight(1f))
                                Button(onClick = {
                                    if (newTokName.isNotBlank()) {
                                        scope.launch {
                                            runCatching { container.api.createToken(newTokName.trim(), listOf("telemetry:write", "fmp:*", "mcp:access")) }
                                                .onSuccess { r -> createdTok = r.token; newTokName = ""; refresh() }
                                                .onFailure { controller.emitMessage("Gagal: ${it.message}") }
                                        }
                                    }
                                }, shape = RoundedCornerShape(10.dp), modifier = Modifier.height(54.dp)) { Text("+") }
                            }
                            createdTok?.let { tok ->
                                Spacer(Modifier.height(8.dp))
                                Surface(shape = RoundedCornerShape(10.dp), color = p.warnSoft, modifier = Modifier.fillMaxWidth().clickable {
                                    clipboard.setText(AnnotatedString(tok))
                                    controller.emitMessage("Token disalin")
                                }) {
                                    Column(Modifier.padding(10.dp)) {
                                        Text("Token baru (tampil sekali · ketuk untuk salin):", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = p.warn)
                                        MonoText(tok, color = p.warn)
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            connections.deviceTokens.forEachIndexed { i, t ->
                                if (i > 0) HairlineDivider(Modifier.padding(vertical = 6.dp))
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(t.name, fontWeight = FontWeight.Medium)
                                        MonoText("${t.scopes.joinToString(",")} · ${t.lastIp ?: "belum dipakai"}")
                                    }
                                    if (t.revokedAt == null) {
                                        TextButton(onClick = { scope.launch { runCatching { container.api.revokeToken(t.id) }; refresh() } }) {
                                            Text("Revoke", color = p.err)
                                        }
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
                                .entries.sortedByDescending { it.value }.take(10)
                            val maxVal = grouped.firstOrNull()?.value?.coerceAtLeast(1L) ?: 1L
                            if (grouped.isEmpty()) EmptyState(
                                if (session.isLocalMode) "Hubungkan VPS & pasang eeaao-android-service untuk telemetri."
                                else "Belum ada data telemetri."
                            )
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
                            Text("Peringatan Keamanan Login", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                            Spacer(Modifier.height(8.dp))
                            if (alerts.isEmpty()) EmptyState("Tidak ada peringatan keamanan.")
                            alerts.forEach { a ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("[${a.provider}] ${a.title}", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        MonoText(a.severity)
                                    }
                                    if (!a.acknowledged) {
                                        TextButton(onClick = { scope.launch { runCatching { container.api.ackAlert(a.id) }; refresh() } }) { Text("Ack") }
                                    }
                                }
                            }
                        }
                    }
                }

                MonitorSection.Notify -> {
                    item {
                        SoftCard {
                            Text("Kirim Notifikasi Uji", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedSoftField(nTitle, { nTitle = it }, "Judul")
                            Spacer(Modifier.height(8.dp))
                            OutlinedSoftField(nBody, { nBody = it }, "Pesan")
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (session.isLocalMode) {
                                            controller.emitMessage("Notifikasi server membutuhkan VPS")
                                        } else {
                                            scope.launch {
                                                runCatching { container.api.sendNotify(nTitle, nBody, listOf("ws")) }
                                                    .onSuccess { controller.emitMessage("Notifikasi WS terkirim"); refresh() }
                                                    .onFailure { controller.emitMessage("Gagal: ${it.message}") }
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) { Text("Kirim WS") }
                                OutlinedButton(
                                    onClick = {
                                        if (session.isLocalMode) {
                                            controller.emitMessage("Notifikasi server membutuhkan VPS")
                                        } else {
                                            scope.launch {
                                                runCatching { container.api.sendNotify(nTitle, nBody, listOf("ntfy")) }
                                                    .onSuccess { controller.emitMessage("Dikirim ke ntfy"); refresh() }
                                                    .onFailure { controller.emitMessage("Gagal: ${it.message}") }
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) { Text("Kirim ntfy") }
                            }
                        }
                    }
                    item {
                        SoftCard {
                            Text("Riwayat Notifikasi", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                            Spacer(Modifier.height(8.dp))
                            if (notifyLogs.isEmpty()) EmptyState("Belum ada log notifikasi.")
                            notifyLogs.take(15).forEach { l ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("[${l.channel}] ${l.title}", fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                                    StatusPill(l.status, if (l.status == "sent") PillTone.Ok else PillTone.Warn)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddGeofence) {
        var name by remember { mutableStateOf("") }
        var radius by remember { mutableFloatStateOf(250f) }
        ModalBottomSheet(onDismissRequest = { showAddGeofence = false }, containerColor = p.surface) {
            Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Tambah Geofence Baru", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("Menggunakan titik peta saat ini: ${"%.4f".format(lat)}, ${"%.4f".format(lon)}", fontSize = 12.sp, color = p.textMuted)
                OutlinedSoftField(name, { name = it }, "Nama zona (mis. Rumah / Kantor)")
                Text("Radius: ${radius.toInt()} meter", fontWeight = FontWeight.Medium)
                Slider(value = radius, onValueChange = { radius = it }, valueRange = 50f..2000f)
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            controller.addGeofence(name.trim(), lat, lon, radius.toDouble())
                            showAddGeofence = false
                        }
                    },
                    enabled = name.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Simpan Geofence") }
                Spacer(Modifier.height(22.dp))
            }
        }
    }
}
