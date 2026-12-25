package com.eeaao.app.ui.screens.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.AppContainer
import com.eeaao.app.core.data.*
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.ui.components.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiStudioScreen(
    container: AppContainer,
    session: SessionState,
    uiState: WorkspaceUiState,
    controller: WorkspaceController,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current

    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var showInspector by remember { mutableStateOf(false) }

    val messages = uiState.chatMessages

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    fun send(textToSend: String) {
        val msg = textToSend.trim()
        if (msg.isEmpty() || sending) return
        val history = messages.filter { !it.isError }.takeLast(16).map {
            AiHistoryMessage(role = if (it.isUser) "user" else "assistant", content = it.text)
        }
        controller.appendChat(SavedChatMessage("u-${System.nanoTime()}", true, msg))
        input = ""
        sending = true
        scope.launch {
            if (session.isLocalMode) {
                delay(320)
                val localReply = controller.answerLocally(msg)
                controller.appendChat(SavedChatMessage("a-${System.nanoTime()}", false, localReply))
                sending = false
                return@launch
            }
            runCatching { container.api.chatAi(msg, history) }
                .onSuccess { r ->
                    controller.appendChat(
                        SavedChatMessage(
                            id = "a-${System.nanoTime()}",
                            isUser = false,
                            text = r.reply.ifBlank { "(Tidak ada balasan teks)" },
                            executedTools = r.executedTools,
                            pendingApprovals = r.pendingApprovals,
                        )
                    )
                    if (r.executedTools.isNotEmpty() || r.pendingApprovals.isNotEmpty()) {
                        controller.refreshAll(userInitiated = false)
                    }
                }
                .onFailure { e ->
                    controller.appendChat(
                        SavedChatMessage(
                            id = "e-${System.nanoTime()}",
                            isUser = false,
                            text = "Gagal menghubungi AI: ${e.message ?: "server tidak terjangkau"}",
                            isError = true
                        )
                    )
                }
            sending = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Slim agent header bar
        Surface(color = p.sidebar) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                    BrandMark(34.dp)
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("EEAAO Agent", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = p.textPrimary)
                            StatusPill(
                                if (session.isLocalMode) "Lokal" else if (session.isAdmin) "Admin" else "Live",
                                if (session.isLocalMode) PillTone.Warn else PillTone.Ok,
                                showDot = true
                            )
                        }
                        Text(
                            if (session.isLocalMode) "Ringkasan lokal · hubungkan VPS untuk LLM penuh"
                            else "${uiState.tools.size} alat tersedia · riwayat tersimpan",
                            fontSize = 11.5.sp,
                            color = p.textMuted
                        )
                    }
                }
                Row {
                    IconButton(onClick = { controller.clearChat(); controller.emitMessage("Percakapan dibersihkan") }) {
                        Icon(Icons.Outlined.DeleteSweep, "Chat Baru", tint = p.textMuted, modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = { showInspector = true }) {
                        Icon(Icons.Outlined.Tune, "Inspector", tint = p.accent, modifier = Modifier.size(21.dp))
                    }
                }
            }
        }
        HairlineDivider()

        // Chat stream
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp),
            contentPadding = PaddingValues(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 34.dp, bottom = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        BrandMark(50.dp)
                        Text("Ada yang bisa dibantu?", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = p.textPrimary)
                        Text(
                            if (session.isLocalMode) "Coba tanya ringkasan tugas, alarm, atau hari libur lokal."
                            else "Kendalikan jadwal, catatan, notifikasi, perangkat, dan laporan dari satu percakapan.",
                            fontSize = 13.sp,
                            color = p.textMuted
                        )
                    }
                }
            }

            items(messages, key = { it.id }) { m ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (m.isUser) Arrangement.End else Arrangement.Start,
                    verticalAlignment = Alignment.Top
                ) {
                    if (!m.isUser) {
                        BrandMark(26.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Surface(
                        shape = RoundedCornerShape(
                            topStart = 16.dp,
                            topEnd = 16.dp,
                            bottomStart = if (m.isUser) 16.dp else 4.dp,
                            bottomEnd = if (m.isUser) 4.dp else 16.dp,
                        ),
                        color = when {
                            m.isError -> p.errSoft
                            m.isUser -> p.accentSoft
                            else -> p.surface
                        },
                        border = if (m.isUser || m.isError) null else BorderStroke(1.dp, p.border),
                        modifier = Modifier.widthIn(max = 296.dp)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (m.executedTools.isNotEmpty()) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(m.executedTools) { t -> StatusPill("✓ $t", PillTone.Ok) }
                                }
                            }
                            Text(
                                text = renderLightMarkdown(m.text, p.textPrimary),
                                fontSize = 13.5.sp,
                                lineHeight = 19.sp,
                                color = if (m.isError) p.err else p.textPrimary
                            )
                            m.pendingApprovals.forEach { aid ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = p.warnSoft,
                                    border = BorderStroke(1.dp, p.warn.copy(alpha = 0.25f))
                                ) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("Menunggu persetujuan · ${aid.take(8)}", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = p.warn)
                                        if (session.isAdmin) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Button(
                                                    onClick = { controller.decideApproval(aid, "approve") },
                                                    shape = RoundedCornerShape(999.dp),
                                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                                                ) { Text("Setuju", fontSize = 12.sp) }
                                                OutlinedButton(
                                                    onClick = { controller.decideApproval(aid, "reject") },
                                                    shape = RoundedCornerShape(999.dp),
                                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                                                ) { Text("Tolak", fontSize = 12.sp) }
                                            }
                                        }
                                    }
                                }
                            }
                            if (!m.isUser && !m.isError) {
                                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                    Icon(
                                        Icons.Outlined.ContentCopy,
                                        contentDescription = "Salin",
                                        tint = p.textSoft,
                                        modifier = Modifier.size(15.dp).clickable {
                                            clipboard.setText(AnnotatedString(m.text))
                                            controller.emitMessage("Pesan disalin")
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (sending) {
                item(key = "typing") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BrandMark(26.dp)
                        Surface(shape = RoundedCornerShape(14.dp), color = p.surface, border = BorderStroke(1.dp, p.border)) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp), color = p.accent)
                                Text("Sedang memproses...", fontSize = 12.sp, color = p.textMuted)
                            }
                        }
                    }
                }
            }
        }

        // Quick prompt chips
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val chips = if (session.isLocalMode) {
                listOf("Ringkas tugas hari ini", "Cek alarm aktif", "Daftar libur nasional")
            } else {
                listOf("Ringkas tugas hari ini", "Cek libur nasional", "Status agenda & target", "Buat laporan harian")
            }
            items(chips) { chip ->
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = p.surface,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.clickable { send(chip) }
                ) {
                    Text(chip, fontSize = 12.sp, color = p.textPrimary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
        }

        // Composer
        Surface(
            modifier = Modifier.fillMaxWidth().imePadding().padding(horizontal = 12.dp, vertical = 8.dp),
            shape = RoundedCornerShape(18.dp),
            color = p.surface,
            border = BorderStroke(1.dp, p.border)
        ) {
            Row(
                Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Tulis perintah atau pertanyaan...", color = p.textSoft, fontSize = 13.5.sp) },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    maxLines = 4,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { send(input) },
                    enabled = !sending && input.isNotBlank(),
                    modifier = Modifier.size(40.dp).clip(CircleShape).background(if (!sending && input.isNotBlank()) p.accent else p.subtle)
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.Send,
                        "Kirim",
                        tint = if (!sending && input.isNotBlank()) p.onAccent else p.textSoft,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }

    if (showInspector) {
        ModalBottomSheet(onDismissRequest = { showInspector = false }, containerColor = p.surface) {
            InspectorSheetContent(
                container = container,
                session = session,
                uiState = uiState,
                controller = controller,
            )
        }
    }
}

private fun renderLightMarkdown(raw: String, textColor: Color): AnnotatedString = buildAnnotatedString {
    val lines = raw.split('\n')
    lines.forEachIndexed { idx, line ->
        var i = 0
        while (i < line.length) {
            val boldStart = line.indexOf("**", i)
            if (boldStart >= 0) {
                val boldEnd = line.indexOf("**", boldStart + 2)
                if (boldEnd > boldStart) {
                    append(line.substring(i, boldStart))
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = textColor)) {
                        append(line.substring(boldStart + 2, boldEnd))
                    }
                    i = boldEnd + 2
                    continue
                }
            }
            append(line.substring(i))
            break
        }
        if (idx < lines.lastIndex) append('\n')
    }
}

@Composable
private fun InspectorSheetContent(
    container: AppContainer,
    session: SessionState,
    uiState: WorkspaceUiState,
    controller: WorkspaceController,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    val tabs = remember(session.isAdmin) {
        if (session.isAdmin) listOf("Approvals", "Tools", "Config", "Audit", "Reports")
        else listOf("Approvals", "Tools", "Reports")
    }
    var activeTab by remember { mutableStateOf(tabs.first()) }
    var toolName by remember { mutableStateOf(uiState.tools.firstOrNull()?.name ?: "") }
    var toolArgs by remember { mutableStateOf("{}") }
    var toolOut by remember { mutableStateOf("") }

    var cfg by remember { mutableStateOf(AiConfigResponse()) }
    var baseUrl by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedModel by remember { mutableStateOf("") }
    var audit by remember { mutableStateOf<List<AiAuditItem>>(emptyList()) }

    LaunchedEffect(activeTab, session.isAdmin, session.isLocalMode) {
        if (!session.isLocalMode && session.isAdmin && activeTab == "Config") {
            runCatching { container.api.getAiConfig() }.onSuccess {
                cfg = it
                if (baseUrl.isBlank()) baseUrl = it.baseUrl.takeUnless { u -> u.contains("api.example.com") } ?: ""
                if (selectedModel.isBlank()) selectedModel = it.model.takeUnless { m -> m == "custom-model" } ?: ""
            }
        }
        if (!session.isLocalMode && session.isAdmin && activeTab == "Audit") {
            runCatching { audit = container.api.listAudit() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Inspector AI", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        if (session.isLocalMode) {
            StatusPill("Mode Lokal — hubungkan VPS untuk alat & konfigurasi AI", PillTone.Warn)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(tabs) { tab ->
                FilterChip(selected = activeTab == tab, onClick = { activeTab = tab }, label = { Text(tab) })
            }
        }

        when (activeTab) {
            "Approvals" -> {
                if (uiState.approvals.isEmpty()) EmptyState("Tidak ada antrean persetujuan.")
                uiState.approvals.forEach { a ->
                    SoftCard(padding = 12.dp) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(a.toolName, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            StatusPill(a.status, if (a.status == "pending") PillTone.Warn else PillTone.Neutral)
                        }
                        MonoText(a.args?.toString() ?: "{}")
                        if (a.status == "pending" && session.isAdmin) {
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { controller.decideApproval(a.id, "approve") }) { Text("Setuju") }
                                OutlinedButton(onClick = { controller.decideApproval(a.id, "reject") }) { Text("Tolak") }
                            }
                        }
                    }
                }
            }

            "Tools" -> {
                if (session.isLocalMode) {
                    EmptyState("Alat server tersedia setelah login ke VPS.")
                } else {
                    OutlinedSoftField(toolName, { toolName = it }, "Nama tool")
                    OutlinedSoftField(toolArgs, { toolArgs = it }, "JSON arguments", singleLine = false)
                    Button(onClick = {
                        scope.launch {
                            toolOut = runCatching { container.api.invokeTool(toolName, toolArgs) }.getOrElse { it.message ?: "error" }
                            controller.refreshAll(userInitiated = false)
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Jalankan Tool") }
                    if (toolOut.isNotBlank()) MonoText(toolOut.take(700))
                    uiState.tools.forEach { t ->
                        SoftCard(padding = 10.dp, modifier = Modifier.clickable { toolName = t.name; toolArgs = "{}" }) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(t.name, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                StatusPill(t.riskTier, if (t.riskTier == "high_risk") PillTone.Error else PillTone.Info)
                            }
                            Text(t.description, fontSize = 11.5.sp, color = p.textMuted)
                        }
                    }
                }
            }

            "Config" -> {
                StatusPill(if (cfg.configured) "Terkonfigurasi · ${cfg.model}" else "Belum dikonfigurasi", if (cfg.configured) PillTone.Ok else PillTone.Warn)
                OutlinedSoftField(baseUrl, { baseUrl = it }, "Base URL (https://api.openai.com/v1)")
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    placeholder = { Text("API Key (kosongkan jika tetap pakai key tersimpan)", fontSize = 12.5.sp) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        scope.launch {
                            runCatching { container.api.fetchModels(baseUrl, apiKey.ifBlank { null }) }
                                .onSuccess { r ->
                                    models = r.models
                                    if (selectedModel.isBlank()) selectedModel = r.models.firstOrNull().orEmpty()
                                    toolOut = "Memuat ${r.count} model."
                                }.onFailure { toolOut = "Gagal fetch model: ${it.message}" }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Fetch Model Tersedia") }
                if (models.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(models.take(25)) { m ->
                            FilterChip(selected = selectedModel == m, onClick = { selectedModel = m }, label = { Text(m, maxLines = 1) })
                        }
                    }
                }
                OutlinedSoftField(selectedModel, { selectedModel = it }, "Model ID")
                Button(
                    onClick = {
                        scope.launch {
                            runCatching { container.api.saveAiConfig(baseUrl, selectedModel, apiKey.ifBlank { null }) }
                                .onSuccess { cfg = it; apiKey = ""; toolOut = "Tersimpan: ${it.model}" }
                                .onFailure { toolOut = it.message ?: "error" }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = p.onAccent),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Simpan Konfigurasi AI") }
                if (toolOut.isNotBlank()) Text(toolOut, fontSize = 12.sp, color = p.textMuted)
            }

            "Audit" -> {
                if (audit.isEmpty()) EmptyState("Belum ada audit log.")
                audit.forEach { l ->
                    SoftCard(padding = 10.dp) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(l.toolName, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            StatusPill("${l.status} · ${l.latencyMs}ms", if (l.status.contains("executed")) PillTone.Ok else PillTone.Warn)
                        }
                        MonoText(l.args?.toString() ?: "{}")
                    }
                }
            }

            "Reports" -> {
                if (session.isLocalMode) {
                    Text(controller.answerLocally("ringkas tugas"), fontSize = 13.sp, color = p.textPrimary)
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val types = if (session.isAdmin) listOf("daily_digest", "security_audit", "system_health") else listOf("daily_digest")
                        items(types) { rt ->
                            OutlinedButton(onClick = {
                                scope.launch { toolOut = runCatching { container.api.generateReport(rt) }.getOrElse { it.message ?: "error" } }
                            }) { Text(rt.replace("_", " "), fontSize = 11.5.sp) }
                        }
                    }
                    if (toolOut.isNotBlank()) MonoText(toolOut.take(900))
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
