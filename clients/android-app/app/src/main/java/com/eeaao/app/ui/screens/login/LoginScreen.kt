package com.eeaao.app.ui.screens.login

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.core.data.RegistrationStatusResponse
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.ui.components.BrandMark
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(
    initialServerUrl: String,
    initialUsername: String,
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
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    var isRegisterMode by remember { mutableStateOf(false) }
    var regStatus by remember { mutableStateOf(RegistrationStatusResponse(enabled = false)) }

    var serverUrl by remember { mutableStateOf(initialServerUrl.takeUnless { it.contains("domain-anda.com") } ?: "") }
    var displayName by remember { mutableStateOf("") }
    var username by remember { mutableStateOf(initialUsername) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var inviteCode by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(serverUrl) {
        regStatus = RegistrationStatusResponse(enabled = false)
        isRegisterMode = false
        kotlinx.coroutines.delay(450)
        if (serverUrl.startsWith("http://") || serverUrl.startsWith("https://")) {
            runCatching { onCheckRegistration(serverUrl) }.onSuccess { status ->
                regStatus = status
                if (!status.enabled && isRegisterMode) isRegisterMode = false
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.surface)
            .systemBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BrandMark(38.dp)
                Column {
                    Text("EEAAO", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.textPrimary)
                    Text("Ruang kerja Android", fontSize = 12.sp, color = p.textMuted)
                }
            }

            Spacer(Modifier.height(16.dp))

            Text(if (isRegisterMode) "Daftar akun" else "Selamat datang", style = MaterialTheme.typography.headlineMedium, color = p.textPrimary)
            Spacer(Modifier.height(6.dp))
            Text("Masukkan alamat server EEAAO dan data akun Anda.", color = p.textMuted, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            if (regStatus.enabled) Surface(
                shape = RoundedCornerShape(12.dp),
                color = p.subtle,
                border = BorderStroke(1.dp, p.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    AuthModePill(
                        label = "Masuk",
                        selected = !isRegisterMode,
                        enabled = true,
                        modifier = Modifier.weight(1f),
                        onClick = { isRegisterMode = false; errorMsg = null }
                    )
                    AuthModePill(
                        label = "Daftar akun",
                        selected = isRegisterMode,
                        enabled = regStatus.enabled,
                        modifier = Modifier.weight(1f),
                        onClick = { isRegisterMode = true; errorMsg = null }
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text("Alamat server", fontSize = 12.sp, color = p.textMuted)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                placeholder = { Text(com.eeaao.app.core.data.AppDefaults.DEFAULT_SERVER_URL) },
                modifier = Modifier.fillMaxWidth()
            )

            if (isRegisterMode) {
                Spacer(Modifier.height(12.dp))
                Text("Nama Lengkap (opsional)", fontSize = 12.sp, color = p.textMuted)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    placeholder = { Text("Mis. Budi Santoso") },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(12.dp))
            Text("Nama pengguna", fontSize = 12.sp, color = p.textMuted)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                placeholder = { Text(if (isRegisterMode) "3-32 huruf/angka" else "Nama pengguna") },
                modifier = Modifier.fillMaxWidth()
            )

            if (isRegisterMode) {
                Spacer(Modifier.height(12.dp))
                Text("Email (opsional)", fontSize = 12.sp, color = p.textMuted)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    placeholder = { Text("nama@domain.com") },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(12.dp))
            Text("Kata sandi", fontSize = 12.sp, color = p.textMuted)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (showPassword) "Sembunyikan kata sandi" else "Tampilkan kata sandi",
                            tint = p.textMuted
                        )
                    }
                },
                placeholder = { Text(if (isRegisterMode) "Minimal 8 karakter" else "Kata sandi") },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            )

            if (isRegisterMode) {
                Spacer(Modifier.height(12.dp))
                Text("Konfirmasi kata sandi", fontSize = 12.sp, color = p.textMuted)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    placeholder = { Text("Ulangi kata sandi") },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                if (regStatus.inviteRequired) {
                    Spacer(Modifier.height(12.dp))
                    Text("Kode Undangan Server", fontSize = 12.sp, color = p.textMuted)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = inviteCode,
                        onValueChange = { inviteCode = it },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        placeholder = { Text("Masukkan kode undangan") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            errorMsg?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, color = p.err, fontSize = 12.sp)
            }

            Spacer(Modifier.height(18.dp))
            val canSubmit = !loading && serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank() &&
                (!isRegisterMode || (confirmPassword.isNotBlank() && regStatus.enabled))
            Button(
                onClick = {
                    if (loading) return@Button
                    if (isRegisterMode) {
                        if (password.length < 8) {
                            errorMsg = "Password minimal 8 karakter."
                            return@Button
                        }
                        if (password != confirmPassword) {
                            errorMsg = "Konfirmasi kata sandi tidak cocok."
                            return@Button
                        }
                    }
                    errorMsg = null
                    loading = true
                    scope.launch {
                        runCatching {
                            if (isRegisterMode) {
                                onRegister(serverUrl, username, displayName, email, password, confirmPassword, inviteCode)
                            } else {
                                onLogin(serverUrl, username, password)
                            }
                        }.onFailure { errorMsg = it.message ?: "Autentikasi gagal" }
                        loading = false
                    }
                },
                enabled = canSubmit,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = p.onAccent),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text(
                    when {
                        loading && isRegisterMode -> "Mendaftarkan..."
                        loading -> "Menghubungkan..."
                        isRegisterMode -> "Daftar & Masuk"
                        else -> "Masuk ke EEAAO"
                    },
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (isRegisterMode) "Akun baru langsung aktif untuk Web, PC Windows, dan Android."
                else "Gunakan alamat HTTPS tanpa tambahan /pc atau /admin.",
                fontSize = 11.sp,
                color = p.textSoft
            )
        }
    }
}

@Composable
private fun AuthModePill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = EeaaoColors.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) p.surface else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = when {
                !enabled -> p.textSoft
                selected -> p.accent
                else -> p.textMuted
            }
        )
    }
}
