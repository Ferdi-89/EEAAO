package com.eeaao.app.ui.screens.login

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.ui.components.BrandMark
import com.eeaao.app.ui.components.SoftCard
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(
    initialServerUrl: String,
    initialUsername: String,
    onLogin: suspend (serverUrl: String, username: String, password: String) -> Unit,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    var serverUrl by remember { mutableStateOf(initialServerUrl) }
    var username by remember { mutableStateOf(initialUsername) }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        SoftCard(padding = 24.dp, cornerRadius = 22.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BrandMark(38.dp)
                Column {
                    Text("EEAAO", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.textPrimary)
                    Text("Personal Assistant Control Client", fontSize = 12.sp, color = p.textMuted)
                }
            }

            Spacer(Modifier.height(20.dp))
            Text("Server URL (Cloudflare Tunnel / LAN)", fontSize = 12.sp, color = p.textMuted)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                placeholder = { Text("https://eeaao.domain-anda.com") },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(12.dp))
            Text("Username", fontSize = 12.sp, color = p.textMuted)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(12.dp))
            Text("Password", fontSize = 12.sp, color = p.textMuted)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            )

            errorMsg?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, color = p.err, fontSize = 12.sp)
            }

            Spacer(Modifier.height(18.dp))
            Button(
                onClick = {
                    if (loading) return@Button
                    errorMsg = null
                    loading = true
                    scope.launch {
                        runCatching { onLogin(serverUrl, username, password) }
                            .onFailure { errorMsg = it.message ?: "Gagal login" }
                        loading = false
                    }
                },
                enabled = !loading && serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = p.onAccent),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text(if (loading) "Menghubungkan..." else "Masuk ke EEAAO", fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Emulator lokal: http://10.0.2.2:8080 · dev: change-me-dev",
                fontSize = 11.sp,
                color = p.textSoft
            )
        }
    }
}
