package com.eeaao.app.ui.screens.login

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.core.data.AppDefaults
import com.eeaao.app.core.data.RegistrationStatusResponse
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.util.Formatters
import com.eeaao.app.ui.components.BrandMark
import com.eeaao.app.ui.components.PillTone
import com.eeaao.app.ui.components.SoftCard
import com.eeaao.app.ui.components.StatusPill
import kotlinx.coroutines.launch

private sealed interface ConnCheckState {
    data object Idle : ConnCheckState
    data object Checking : ConnCheckState
    data class Online(val latencyMs: Long, val reg: RegistrationStatusResponse) : ConnCheckState
    data class Offline(val reason: String) : ConnCheckState
}

@Composable
fun LoginScreen(
    initialServerUrl: String,
    initialUsername: String,
    onPingHealth: suspend (serverUrl: String) -> Long,
    onCheckRegistration: suspend (serverUrl: String) -> RegistrationStatusResponse,
    onLogin: suspend (serverUrl: String, username: String, password: String) -> Unit,
    onRegister: suspend (
        serverUrl: String,
        username: String,
        displayName: String,
        email: String,
        password: String,
        confirmPassword: String,
        inviteCode: String,
    ) -> Unit,
    onEnterLocalMode: () -> Unit,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()

    var isRegisterMode by remember { mutableStateOf(false) }
    var serverUrl by remember { mutableStateOf(initialServerUrl.takeUnless { it.contains("domain-anda.com") } ?: "") }
    var displayName by remember { mutableStateOf("") }
    var username by remember { mutableStateOf(initialUsername.takeUnless { it == "lokal" } ?: "") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var inviteCode by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    var connState by remember { mutableStateOf<ConnCheckState>(ConnCheckState.Idle) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    suspend fun testConnection(targetRaw: String) {
        val normalized = Formatters.normalizeServerUrl(targetRaw)
        if (normalized.isBlank()) {
            connState = ConnCheckState.Offline("Masukkan alamat server terlebih dahulu")
            return
        }
        connState = ConnCheckState.Checking
        runCatching {
            val ms = onPingHealth(normalized)
            val reg = runCatching { onCheckRegistration(normalized) }.getOrDefault(RegistrationStatusResponse(enabled = false))
            ms to reg
        }.onSuccess { (ms, reg) ->
            connState = ConnCheckState.Online(ms, reg)
        }.onFailure { err ->
            connState = ConnCheckState.Offline(err.message ?: "Tidak dapat terhubung")
        }
    }

    val onlineReg = (connState as? ConnCheckState.Online)?.reg
    val registerAllowed = onlineReg?.enabled ?: true
    val inviteNeeded = onlineReg?.inviteRequired ?: false

    fun submit() {
        if (loading) return
        val normalized = Formatters.normalizeServerUrl(serverUrl)
        if (normalized.isBlank()) {
            errorMsg = "Masukkan URL HTTPS server Cloudflare Tunnel Anda, atau pilih Mode Lokal."
            return
        }
        if (username.trim().isEmpty()) {
            errorMsg = "Nama pengguna wajib diisi."
            return
        }
        if (password.isEmpty()) {
            errorMsg = "Kata sandi wajib diisi."
            return
        }
        if (isRegisterMode) {
            if (onlineReg != null && !onlineReg.enabled) {
                errorMsg = "Pendaftaran sedang ditutup oleh administrator server ini."
                return
            }
            if (password.length < 8) {
                errorMsg = "Kata sandi minimal 8 karakter."
                return
            }
            if (password != confirmPassword) {
                errorMsg = "Konfirmasi kata sandi tidak cocok."
                return
            }
        }
        errorMsg = null
        loading = true
        scope.launch {
            runCatching {
                if (isRegisterMode) {
                    onRegister(normalized, username.trim(), displayName.trim(), email.trim(), password, confirmPassword, inviteCode.trim())
                } else {
                    onLogin(normalized, username.trim(), password)
                }
            }.onFailure {
                errorMsg = it.message ?: "Gagal menghubungi server"
            }
            loading = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
            .systemBarsPadding()
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Stitch Dark Anchor Header (#101420, flat, monochrome orbital line-art)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = p.darkPanel,
                border = BorderStroke(1.dp, p.darkOutline),
                modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp)
            ) {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))) {
                    Canvas(Modifier.matchParentSize()) {
                        val cx = size.width * 0.94f
                        val cy = size.height * 0.92f
                        val c = p.onDarkMuted.copy(alpha = 0.14f)
                        drawCircle(c, radius = size.height * 0.95f, center = Offset(cx, cy), style = Stroke(1.2f))
                        drawCircle(c, radius = size.height * 0.62f, center = Offset(cx, cy), style = Stroke(1.0f))
                        drawCircle(c, radius = size.height * 0.34f, center = Offset(cx, cy), style = Stroke(1.0f))
                    }
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                BrandMark(36.dp, onDark = true)
                                Column {
                                    Text("EEAAO", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = p.onDark, letterSpacing = (-0.2).sp)
                                    Text("Pusat Asisten Pribadi Anda", fontSize = 12.sp, color = p.onDarkMuted)
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = p.darkClock,
                                border = BorderStroke(1.dp, p.darkOutline)
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val dotColor = when (connState) {
                                        is ConnCheckState.Online -> Color(0xFF4ADE80)
                                        is ConnCheckState.Offline -> Color(0xFFF87171)
                                        ConnCheckState.Checking -> Color(0xFF60A5FA)
                                        ConnCheckState.Idle -> p.onDarkMuted
                                    }
                                    Box(Modifier.size(6.dp).clip(RoundedCornerShape(999.dp)).background(dotColor))
                                    Text(
                                        when (val st = connState) {
                                            is ConnCheckState.Online -> "${st.latencyMs}ms"
                                            is ConnCheckState.Offline -> "Gagal"
                                            ConnCheckState.Checking -> "Uji..."
                                            ConnCheckState.Idle -> "Belum diuji"
                                        },
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = p.onDarkMuted
                                    )
                                }
                            }
                        }
                        Text(
                            "Agenda, alarm, todo, catatan FTS5, target relasional, AI, dan perangkat tersinkron real-time.",
                            fontSize = 12.5.sp,
                            color = p.onDarkMuted,
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            // Main Auth Card — ALWAYS displays Masuk AND Daftar Akun
            SoftCard(
                modifier = Modifier.widthIn(max = 460.dp),
                padding = 18.dp,
                cornerRadius = 10.dp
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = p.subtle,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        AuthModePill(
                            label = "Masuk",
                            selected = !isRegisterMode,
                            modifier = Modifier.weight(1f),
                            onClick = { isRegisterMode = false; errorMsg = null }
                        )
                        AuthModePill(
                            label = "Daftar Akun",
                            selected = isRegisterMode,
                            modifier = Modifier.weight(1f),
                            onClick = { isRegisterMode = true; errorMsg = null }
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Server URL + Test button
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Alamat Server", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                    when (val st = connState) {
                        ConnCheckState.Idle -> Text("Belum diuji", fontSize = 11.5.sp, color = p.textSoft)
                        ConnCheckState.Checking -> StatusPill("Menguji...", PillTone.Info)
                        is ConnCheckState.Online -> StatusPill("Online · ${st.latencyMs}ms", PillTone.Ok, showDot = true)
                        is ConnCheckState.Offline -> StatusPill("Tidak terjangkau", PillTone.Error, showDot = true)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it; connState = ConnCheckState.Idle },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        placeholder = { Text(AppDefaults.DEFAULT_SERVER_URL, fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Outlined.Cloud, null, tint = p.textMuted, modifier = Modifier.size(18.dp)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = { scope.launch { testConnection(serverUrl) } },
                        enabled = connState !is ConnCheckState.Checking && serverUrl.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.height(54.dp)
                    ) {
                        if (connState is ConnCheckState.Checking) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        } else {
                            Text("Tes", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // Quick presets
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(
                        listOf(
                            "HTTPS Tunnel" to "https://",
                            "LAN :5555" to "http://192.168.1.",
                            "Emulator" to "http://10.0.2.2:5555"
                        )
                    ) { (lbl, presetUrl) ->
                        AssistChip(
                            onClick = { serverUrl = presetUrl; connState = ConnCheckState.Idle },
                            label = { Text(lbl, fontSize = 11.5.sp) },
                            shape = RoundedCornerShape(999.dp),
                        )
                    }
                }

                (connState as? ConnCheckState.Offline)?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it.reason, fontSize = 11.5.sp, color = p.err)
                }
                if (isRegisterMode && onlineReg != null && !onlineReg.enabled) {
                    Spacer(Modifier.height(8.dp))
                    StatusPill("Pendaftaran akun baru sedang ditutup admin server", PillTone.Warn)
                }

                AnimatedVisibility(visible = isRegisterMode, enter = fadeIn(), exit = fadeOut()) {
                    Column {
                        Spacer(Modifier.height(12.dp))
                        Text("Nama Lengkap (opsional)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            placeholder = { Text("Mis. Ferdi") },
                            leadingIcon = { Icon(Icons.Outlined.Badge, null, tint = p.textMuted, modifier = Modifier.size(18.dp)) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("Nama Pengguna", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    placeholder = { Text(if (isRegisterMode) "3–32 huruf kecil/angka" else "admin") },
                    leadingIcon = { Icon(Icons.Outlined.Person, null, tint = p.textMuted, modifier = Modifier.size(18.dp)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                )

                AnimatedVisibility(visible = isRegisterMode, enter = fadeIn(), exit = fadeOut()) {
                    Column {
                        Spacer(Modifier.height(12.dp))
                        Text("Email (opsional)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            placeholder = { Text("nama@domain.com") },
                            leadingIcon = { Icon(Icons.Outlined.Email, null, tint = p.textMuted, modifier = Modifier.size(18.dp)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("Kata Sandi", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    leadingIcon = { Icon(Icons.Outlined.Lock, null, tint = p.textMuted, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (showPassword) "Sembunyikan kata sandi" else "Tampilkan kata sandi",
                                tint = p.textMuted
                            )
                        }
                    },
                    placeholder = { Text(if (isRegisterMode) "Minimal 8 karakter" else "Masukkan kata sandi") },
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = if (isRegisterMode) ImeAction.Next else ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (!isRegisterMode) submit() }),
                    modifier = Modifier.fillMaxWidth()
                )

                AnimatedVisibility(visible = isRegisterMode, enter = fadeIn(), exit = fadeOut()) {
                    Column {
                        Spacer(Modifier.height(12.dp))
                        Text("Konfirmasi Kata Sandi", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = { confirmPassword = it },
                            singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            leadingIcon = { Icon(Icons.Outlined.VerifiedUser, null, tint = p.textMuted, modifier = Modifier.size(18.dp)) },
                            placeholder = { Text("Ulangi kata sandi") },
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = if (inviteNeeded) ImeAction.Next else ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(onDone = { submit() }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (inviteNeeded) {
                            Spacer(Modifier.height(12.dp))
                            Text("Kode Undangan Server", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = inviteCode,
                                onValueChange = { inviteCode = it },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                placeholder = { Text("Masukkan kode undangan") },
                                leadingIcon = { Icon(Icons.Outlined.Key, null, tint = p.textMuted, modifier = Modifier.size(18.dp)) },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { submit() }),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                errorMsg?.let {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = p.errSoft,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(it, color = p.err, fontSize = 12.5.sp, modifier = Modifier.padding(10.dp))
                    }
                }

                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = { submit() },
                    enabled = !loading && (!isRegisterMode || registerAllowed),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = p.onAccent),
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    if (loading) {
                        CircularProgressIndicator(color = p.onAccent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(
                        when {
                            loading && isRegisterMode -> "Mendaftarkan akun..."
                            loading -> "Menghubungkan..."
                            isRegisterMode -> "Daftar & Masuk"
                            else -> "Masuk ke EEAAO"
                        },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider(Modifier.weight(1f), color = p.border)
                    Text("atau", fontSize = 11.5.sp, color = p.textSoft)
                    HorizontalDivider(Modifier.weight(1f), color = p.border)
                }
                Spacer(Modifier.height(12.dp))

                OutlinedButton(
                    onClick = onEnterLocalMode,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Outlined.OfflineBolt, null, tint = p.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Masuk Mode Lokal (Offline)", color = p.textPrimary, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Gunakan semua fitur agenda, catatan, target & alarm secara lokal di HP sekarang — sambungkan ke VPS kapan saja dari Pengaturan.",
                    fontSize = 11.5.sp,
                    color = p.textSoft,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

@Composable
private fun AuthModePill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = EeaaoColors.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) p.surface else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) p.accent else p.textMuted
        )
    }
}
