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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.AppContainer
import com.eeaao.app.core.data.*
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.ui.components.*
import kotlinx.coroutines.launch

private data class ChatBubbleModel(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val executedTools: List<String> = emptyList(),
    val pendingApprovals: List<String> = emptyList(),
    val isError: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiStudioScreen(
    container: AppContainer,
    onPendingCount: (Int) -> Unit,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var cfg by remember { mutableStateOf(AiConfigResponse()) }
    var tools by remember { mutableStateOf<List<AiToolItem>>(emptyList()) }
    var approvals by remember { mutableStateOf<List<AiApprovalItem>>(emptyList()) }
    var audit by remember { mutableStateOf<List<AiAuditItem>>(emptyList()) }
    var messages by remember { mutableStateOf<List<ChatBubbleModel>>(emptyList()) }
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var showInspector by remember { mutableStateOf(false) }

    suspend fun refreshMeta() {
        runCatching { cfg = container.api.getAiConfig() }
        runCatching { tools = container.api.listAiTools().tools }
        runCatching {
            approvals = container.api.listApprovals()
            onPendingCount(approvals.count { it.status == "pending" })
        }
        runCatching { audit = container.api.listAudit() }
    }

    LaunchedEffect(Unit) { refreshMeta() }

    fun send(textToSend: String) {
        val msg = textToSend.trim()
        if (msg.isEmpty() || sending) return
        val history = messages.filter { !it.isError }.takeLast(16).map {
            AiHistoryMessage(role = if (it.isUser) "user" else "assistant", content = it.text)
        }
        messages = messages + ChatBubbleModel("u-${System.nanoTime()}", true, msg)
        input = ""
        sending = true
        scope.launch {
            runCatching { container.api.chatAi(msg, history) }
                .onSuccess { r ->
                    messages = messages + ChatBubbleModel(
                        id = "a-${System.nanoTime()}",
                        isUser = false,
                        text = r.reply.ifBlank { "(Tidak ada balasan teks)" },
                        executedTools = r.executedTools,
                        pendingApprovals = r.pendingApprovals,
                    )
                    if (r.executedTools.isNotEmpty() || r.pendingApprovals.isNotEmpty()) refreshMeta()
                }
                .onFailure { e ->
                    messages = messages + ChatBubbleModel(
                        id = "e-${System.nanoTime()}",
                        isUser = false,
                        text = "Gagal menghubungi AI: ${e.message}",
                        isError = true
                    )
                }
            sending = false
            listState.animateScrollToItem((messages.size - 1).coerceAtLeast(0))
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(bottom = 78.dp)) {
        // Slim OpenClaw-style top agent bar
        Surface(color = p.sidebar, border = BorderStroke(0.dp, p.border)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                    BrandMark(34.dp)
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("EEAAO Agent", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, color = p.textPrimary)
                            StatusPill(cfg.mode, if (cfg.configured) PillTone.Ok else PillTone.Warn)
                        }
                        Text(
                            if (cfg.configured) cfg.model else "Belum dikonfigurasi · buka Inspector",
                            fontSize = 11.5.sp,
                            color = p.textMuted
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = { messages = emptyList() }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.Add, "Chat Baru", tint = p.textPrimary, modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = { showInspector = true; scope.launch { refreshMeta() } }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.Tune, "Inspector", tint = p.accent, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        HairlineDivider()

        // Chat Stream
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        BrandMark(48.dp)
                        Text("Ada yang bisa dibantu?", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                        Text(
                            "Kontrol seluruh layanan EEAAO, cek perangkat login, kelola planner, atau buat laporan dengan aman.",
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
                        modifier = Modifier.widthIn(max = 290.dp)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (m.executedTools.isNotEmpty()) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(m.executedTools) { t -> StatusPill("✓ $t", PillTone.Ok) }
                                }
                            }
                            Text(m.text, fontSize = 13.5.sp, color = if (m.isError) p.err else p.textPrimary)
                            m.pendingApprovals.forEach { aid ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = p.warnSoft,
                                    border = BorderStroke(1.dp, p.warn.copy(alpha = 0.25f))
                                ) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("Approval diperlukan", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = p.warn)
                                            MonoText(aid.take(8), color = p.warn)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(
                                                onClick = { scope.launch { container.api.decideApproval(aid, "approve"); refreshMeta() } },
                                                shape = RoundedCornerShape(999.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = p.onAccent),
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                                            ) { Text("Setuju", fontSize = 12.sp) }
                                            OutlinedButton(
                                                onClick = { scope.launch { container.api.decideApproval(aid, "reject"); refreshMeta() } },
                                                shape = RoundedCornerShape(999.dp),
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                                            ) { Text("Tolak", fontSize = 12.sp, color = p.textPrimary) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (sending) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BrandMark(26.dp)
                        StatusPill("Sedang berpikir...", PillTone.Accent)
                    }
                }
            }
        }

        // Quick prompt chips
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(
                listOf(
                    "Cek perangkat yang login",
                    "Ringkas tugas hari ini",
                    "Cek libur nasional",
                    "Status keamanan akun",
                )
            ) { chip ->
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

        // Floating soft composer dock
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            shape = RoundedCornerShape(18.dp),
            color = p.surface,
            border = BorderStroke(1.dp, p.border)
        ) {
            Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 8.dp)) {
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Ketik perintah ke EEAAO...", color = p.textSoft, fontSize = 13.5.sp) },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = p.surface,
                        unfocusedContainerColor = p.surface,
                        focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    ),
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    MonoText("${tools.size} tools · MCP")
                    IconButton(
                        onClick = { send(input) },
                        enabled = !sending && input.isNotBlank(),
                        modifier = Modifier.size(36.dp).clip(CircleShape).background(p.accent)
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Send, "Kirim", tint = p.onAccent, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }

    if (showInspector) {
        ModalBottomSheet(onDismissRequest = { showInspector = false }, containerColor = p.surface) {
            InspectorSheetContent(
                container = container,
                cfg = cfg,
                tools = tools,
                approvals = approvals,
                audit = audit,
                onRefresh = { scope.launch { refreshMeta() } }
            )
        }
    }
}

@Composable
private fun InspectorSheetContent(
    container: AppContainer,
    cfg: AiConfigResponse,
    tools: List<AiToolItem>,
    approvals: List<AiApprovalItem>,
    audit: List<AiAuditItem>,
    onRefresh: () -> Unit,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf("Config") }
    var baseUrl by remember(cfg) { mutableStateOf(if (cfg.baseUrl.contains("api.example.com")) "" else cfg.baseUrl) }
    var apiKey by remember { mutableStateOf("") }
    var models by remember { mutableStateOf<List<String>>(if (cfg.model.isNotBlank() && cfg.model != "custom-model") listOf(cfg.model) else emptyList()) }
    var selectedModel by remember(cfg) { mutableStateOf(if (cfg.model == "custom-model") "" else cfg.model) }
    var msg by remember { mutableStateOf<String?>(null) }
    var toolOut by remember { mutableStateOf("") }
    var toolName by remember { mutableStateOf(tools.firstOrNull()?.name ?: "") }
    var toolArgs by remember { mutableStateOf("{}") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("AI & MCP Inspector", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf("Config", "Approvals", "Tools", "Reports", "MCP", "Audit")) { tab ->
                FilterChip(selected = activeTab == tab, onClick = { activeTab = tab }, label = { Text(tab) })
            }
        }

        when (activeTab) {
            "Config" -> {
                OutlinedSoftField(baseUrl, { baseUrl = it }, "Base URL (https://api.openai.com/v1)")
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    placeholder = { Text("API Key (kosongkan untuk key tersimpan)", fontSize = 12.5.sp) },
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
                                    msg = "Berhasil memuat ${r.count} model."
                                }
                                .onFailure { msg = "Gagal fetch model: ${it.message}" }
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("↻ Fetch Models") }
                if (models.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(models.take(25)) { m ->
                            FilterChip(selected = selectedModel == m, onClick = { selectedModel = m }, label = { Text(m, maxLines = 1) })
                        }
                    }
                }
                OutlinedSoftField(selectedModel, { selectedModel = it }, "Model ID (terpilih / manual)")
                Button(
                    onClick = {
                        scope.launch {
                            runCatching { container.api.saveAiConfig(baseUrl, selectedModel, apiKey.ifBlank { null }) }
                                .onSuccess {
                                    apiKey = ""
                                    msg = "Tersimpan: ${it.model} (key ${if (it.hasApiKey) "terenkripsi" else "kosong"})"
                                    onRefresh()
                                }
                                .onFailure { msg = it.message }
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = p.onAccent),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Simpan Konfigurasi") }
                msg?.let { Text(it, fontSize = 12.sp, color = p.textMuted) }
            }

            "Approvals" -> {
                if (approvals.isEmpty()) EmptyState("Tidak ada approval.")
                approvals.forEach { a ->
                    SoftCard(padding = 12.dp) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(a.toolName, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            StatusPill(a.status, if (a.status == "pending") PillTone.Warn else PillTone.Neutral)
                        }
                        MonoText(a.args?.toString() ?: "{}")
                        if (a.status == "pending") {
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { scope.launch { container.api.decideApproval(a.id, "approve"); onRefresh() } }) { Text("Setuju") }
                                OutlinedButton(onClick = { scope.launch { container.api.decideApproval(a.id, "reject"); onRefresh() } }) { Text("Tolak") }
                            }
                        }
                    }
                }
            }

            "Tools" -> {
                OutlinedSoftField(toolName, { toolName = it }, "Nama tool")
                OutlinedSoftField(toolArgs, { toolArgs = it }, "JSON arguments", singleLine = false)
                Button(onClick = {
                    scope.launch {
                        toolOut = runCatching { container.api.invokeTool(toolName, toolArgs) }.getOrElse { it.message ?: "error" }
                        onRefresh()
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Jalankan Tool") }
                if (toolOut.isNotBlank()) MonoText(toolOut.take(600))
                tools.forEach { t ->
                    SoftCard(padding = 10.dp, modifier = Modifier.clickable { toolName = t.name; toolArgs = "{}" }) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(t.name, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            StatusPill(t.riskTier, if (t.riskTier == "high_risk") PillTone.Error else PillTone.Info)
                        }
                        Text(t.description, fontSize = 11.5.sp, color = p.textMuted)
                    }
                }
            }

            "Reports" -> {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("daily_digest", "security_audit", "system_health").forEach { rt ->
                        OutlinedButton(onClick = {
                            scope.launch { toolOut = runCatching { container.api.generateReport(rt) }.getOrElse { it.message ?: "error" } }
                        }) { Text(rt.replace("_", " "), fontSize = 11.sp) }
                    }
                }
                if (toolOut.isNotBlank()) MonoText(toolOut.take(900))
            }

            "MCP" -> {
                MonoText("Endpoint: POST /api/v1/mcp (scope mcp:access)")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { scope.launch { toolOut = runCatching { container.api.mcpCall("initialize") }.getOrElse { it.message ?: "error" } } }) { Text("initialize") }
                    OutlinedButton(onClick = { scope.launch { toolOut = runCatching { container.api.mcpCall("tools/list") }.getOrElse { it.message ?: "error" } } }) { Text("tools/list") }
                }
                if (toolOut.isNotBlank()) MonoText(toolOut.take(900))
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
        }
        Spacer(Modifier.height(26.dp))
    }
}
