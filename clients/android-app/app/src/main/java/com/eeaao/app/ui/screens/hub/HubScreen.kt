package com.eeaao.app.ui.screens.hub

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.AppContainer
import com.eeaao.app.core.data.ServicesResponse
import com.eeaao.app.core.data.SessionState
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.ui.components.*
import kotlinx.coroutines.launch

@Composable
fun HubScreen(
    container: AppContainer,
    session: SessionState,
    onThemeChange: (String) -> Unit,
    onLogout: () -> Unit,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    var services by remember { mutableStateOf(ServicesResponse()) }
    var serverInput by remember(session.serverUrl) { mutableStateOf(session.serverUrl) }
    var savedMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { services = container.api.getServices() }
    }

    fun isUp(key: String): Boolean = services.services[key]?.status == "up"

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column {
                Text("Hub", fontSize = 23.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                Text("Modul lanjutan (Fase 4–6) & pengaturan aplikasi.", fontSize = 12.5.sp, color = p.textMuted)
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ModuleTile(Icons.Outlined.FavoriteBorder, "Health & Workouts", "Log kesehatan, olahraga & sinkronisasi Health Connect", isUp("health"), "Fase 4")
                ModuleTile(Icons.Outlined.MusicNote, "Spotify & Playlist Builder", "Kontrol playback, histori & buat playlist otomatis", isUp("spotify"), "Fase 4")
                ModuleTile(Icons.Outlined.Sensors, "IoT Control", "MQTT/HTTP sensor, perintah & aturan otomatisasi", isUp("iot"), "Fase 5")
                ModuleTile(Icons.Outlined.Campaign, "Social & Upload Scheduler", "Analitik multi-akun & jadwal upload konten", isUp("social"), "Fase 6")
            }
        }

        // Settings
        item {
            SoftCard {
                Text("Tema Tampilan", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("light" to "Soft Light", "dark" to "Soft Dark", "system" to "System").forEach { (k, lbl) ->
                        FilterChip(
                            selected = session.themeMode == k,
                            onClick = { onThemeChange(k) },
                            label = { Text(lbl) }
                        )
                    }
                }
            }
        }

        item {
            SoftCard {
                Text("Koneksi Server", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedSoftField(serverInput, { serverInput = it }, com.eeaao.app.core.data.AppDefaults.DEFAULT_SERVER_URL)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        scope.launch {
                            val normalized = com.eeaao.app.core.util.Formatters.normalizeServerUrl(serverInput)
                            container.settings.updateServerUrl(normalized)
                            container.api.baseUrl = normalized
                            serverInput = normalized
                            savedMsg = "Server URL diperbarui: $normalized"
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Simpan Server URL") }
                savedMsg?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, fontSize = 12.sp, color = p.ok)
                }
            }
        }

        item {
            SoftCard {
                Text("Headless Background Service", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Aplikasi UI ini murni client ringan. Telemetri pemakaian perangkat & listener Find My Phone dijalankan terpisah oleh APK headless clients/android-service di latar belakang.",
                    fontSize = 12.5.sp,
                    color = p.textMuted
                )
            }
        }

        item {
            OutlinedButton(
                onClick = onLogout,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(46.dp)
            ) {
                Text(
                    "Keluar (${session.displayName.ifBlank { session.username }} · ${session.role})",
                    color = p.err,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun ModuleTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    online: Boolean,
    phaseLabel: String,
) {
    val p = EeaaoColors.current
    SoftCard(padding = 14.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, tint = if (online) p.accent else p.textSoft, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = p.textPrimary)
                Text(subtitle, fontSize = 12.sp, color = p.textMuted)
            }
            StatusPill(if (online) "Online" else phaseLabel, if (online) PillTone.Ok else PillTone.Neutral)
        }
    }
}
