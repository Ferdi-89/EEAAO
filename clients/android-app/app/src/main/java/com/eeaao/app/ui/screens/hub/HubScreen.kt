package com.eeaao.app.ui.screens.hub

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.AppContainer
import com.eeaao.app.core.data.AppDefaults
import com.eeaao.app.core.data.SessionState
import com.eeaao.app.core.data.WorkspaceController
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.util.Formatters
import com.eeaao.app.ui.components.*
import kotlinx.coroutines.launch

private data class ModuleInfo(
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val phase: String,
    val details: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HubScreen(
    container: AppContainer,
    session: SessionState,
    controller: WorkspaceController,
    onThemeChange: (String) -> Unit,
    onOpenLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var serverInput by remember(session.serverUrl) {
        mutableStateOf(session.serverUrl.takeUnless { it.contains("domain-anda.com") } ?: "")
    }
    var pingStatus by remember { mutableStateOf<String?>(null) }
    var pingOk by remember { mutableStateOf<Boolean?>(null) }
    var selectedModule by remember { mutableStateOf<ModuleInfo?>(null) }
    var showLogoutConfirm by remember { mutableStateOf(false) }

    val companionInstalled = remember {
        runCatching {
            context.packageManager.getPackageInfo("com.eeaao.service", 0)
            true
        }.getOrDefault(false)
    }

    val modules = remember {
        listOf(
            ModuleInfo(
                Icons.Outlined.FavoriteBorder,
                "Kesehatan & Olahraga",
                "Log kesehatan, workout & Health Connect",
                "Fase 4",
                "Akan terhubung ke service eeaao-health (:5561) dan worker sinkronisasi latar belakang EeaaoHealthSyncWorker pada companion headless."
            ),
            ModuleInfo(
                Icons.Outlined.MusicNote,
                "Spotify & Playlist Builder",
                "Kontrol playback, histori & buat playlist otomatis",
                "Fase 4",
                "Akan terhubung ke eeaao-spotify (:5562) dengan OAuth2 PKCE terenkripsi vault dan pembuat playlist pintar."
            ),
            ModuleInfo(
                Icons.Outlined.Sensors,
                "IoT Control",
                "MQTT/HTTP sensor, perintah & aturan otomatisasi",
                "Fase 5",
                "Akan terhubung ke eeaao-iot (:5563) mendukung Mosquitto lokal serta rule engine sensor."
            ),
            ModuleInfo(
                Icons.Outlined.Campaign,
                "Social & Upload Scheduler",
                "Analitik multi-akun & jadwal upload konten",
                "Fase 6",
                "Dijadwalkan paling akhir sesuai arsitektur: YouTube, Instagram/Facebook/Threads, X, dan TikTok."
            ),
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BrandMark(28.dp)
                Column {
                    Text("Pengaturan & Hub", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary, letterSpacing = (-0.3).sp)
                    Text("Akun, koneksi VPS, layanan pendamping & modul EEAAO.", fontSize = 12.sp, color = p.textMuted)
                }
            }
        }

        // Account Banner Card
        item {
            SoftCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BrandMark(42.dp)
                    Column(Modifier.weight(1f)) {
                        Text(
                            session.displayName.ifBlank { session.username },
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = p.textPrimary
                        )
                        Text(
                            if (session.isLocalMode) "Mode Lokal (data tersimpan di HP)"
                            else "@${session.username} · ${session.role}",
                            fontSize = 12.sp,
                            color = p.textMuted
                        )
                    }
                    StatusPill(
                        if (session.isLocalMode) "Offline" else "Online",
                        if (session.isLocalMode) PillTone.Warn else PillTone.Ok,
                        showDot = true
                    )
                }
                Spacer(Modifier.height(12.dp))
                if (session.isLocalMode) {
                    Button(
                        onClick = onOpenLogin,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = p.onAccent),
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Login, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Masuk / Daftar ke Server VPS", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    OutlinedButton(
                        onClick = { showLogoutConfirm = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Text("Keluar & Cabut Sesi Server", color = p.err, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Server Connection & Live Ping
        item {
            SoftCard {
                Text("Koneksi Server (Cloudflare Tunnel)", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedSoftField(serverInput, { serverInput = it; pingStatus = null }, AppDefaults.DEFAULT_SERVER_URL)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val norm = Formatters.normalizeServerUrl(serverInput)
                            if (norm.isBlank()) {
                                pingOk = false; pingStatus = "Masukkan URL terlebih dahulu"
                                return@OutlinedButton
                            }
                            scope.launch {
                                runCatching { container.api.pingHealth(norm) }
                                    .onSuccess { ms -> pingOk = true; pingStatus = "Online · ${ms}ms ($norm)" }
                                    .onFailure { pingOk = false; pingStatus = "Gagal: ${it.message}" }
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("Tes Koneksi") }
                    Button(
                        onClick = {
                            val norm = Formatters.normalizeServerUrl(serverInput)
                            scope.launch {
                                container.settings.updateServerUrl(norm)
                                container.api.baseUrl = norm
                                serverInput = norm
                                controller.emitMessage("Alamat server disimpan")
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("Simpan URL") }
                }
                pingStatus?.let {
                    Spacer(Modifier.height(8.dp))
                    StatusPill(it, if (pingOk == true) PillTone.Ok else PillTone.Error, showDot = true)
                }
            }
        }

        // Companion & Upcoming Modules (compact human-readable rows; dev details on tap!)
        item {
            var showCompanionSheet by remember { mutableStateOf(false) }
            var showRoadmapSheet by remember { mutableStateOf(false) }
            SoftCard(padding = 0.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showCompanionSheet = true }.padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Outlined.PhoneAndroid, null, tint = p.textMuted, modifier = Modifier.size(20.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Layanan Latar Belakang", fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = p.textPrimary)
                        Text(if (companionInstalled) "Terpasang" else "Belum terpasang", fontSize = 12.sp, color = p.textMuted)
                    }
                    Icon(Icons.Outlined.ChevronRight, null, tint = p.textSoft, modifier = Modifier.size(18.dp))
                }
                HairlineDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showRoadmapSheet = true }.padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Outlined.Widgets, null, tint = p.textMuted, modifier = Modifier.size(20.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Modul Mendatang", fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = p.textPrimary)
                        Text("Kesehatan, Spotify, IoT, Social", fontSize = 12.sp, color = p.textMuted)
                    }
                    Icon(Icons.Outlined.ChevronRight, null, tint = p.textSoft, modifier = Modifier.size(18.dp))
                }
            }

            if (showCompanionSheet) {
                ModalBottomSheet(onDismissRequest = { showCompanionSheet = false }, containerColor = p.surface) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Layanan Latar Belakang", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            StatusPill(if (companionInstalled) "Terpasang" else "Belum Ada", if (companionInstalled) PillTone.Ok else PillTone.Warn, showDot = true)
                        }
                        Text(
                            "Telemetri pemakaian & Find My Phone berjalan di aplikasi latar terpisah com.eeaao.service (tanpa antarmuka).",
                            fontSize = 13.sp,
                            color = p.textMuted,
                            lineHeight = 19.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val cmd = "adb shell am broadcast -n com.eeaao.service/.ConfigProvisionReceiver -a com.eeaao.service.ACTION_PROVISION --es config_json '{\"server_url\":\"${serverInput.ifBlank { AppDefaults.DEFAULT_SERVER_URL }}\",\"device_id\":\"hp-utama\",\"device_token\":\"GANTI_TOKEN\"}'"
                                    clipboard.setText(AnnotatedString(cmd))
                                    controller.emitMessage("Perintah ADB provision disalin")
                                },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("Salin ADB", fontSize = 12.5.sp) }
                            if (companionInstalled) {
                                OutlinedButton(
                                    onClick = {
                                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:com.eeaao.service"))
                                        context.startActivity(intent)
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) { Text("Info Aplikasi", fontSize = 12.5.sp) }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                }
            }

            if (showRoadmapSheet) {
                ModalBottomSheet(onDismissRequest = { showRoadmapSheet = false }, containerColor = p.surface) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Modul Mendatang", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        modules.forEach { mod ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { showRoadmapSheet = false; selectedModule = mod }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(mod.icon, null, tint = p.accent, modifier = Modifier.size(20.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(mod.title, fontWeight = FontWeight.Medium, fontSize = 13.5.sp)
                                    Text(mod.subtitle, fontSize = 12.sp, color = p.textMuted)
                                }
                                StatusPill(mod.phase, PillTone.Neutral)
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                }
            }
        }

        // Theme Picker
        item {
            SoftCard(padding = 14.dp) {
                Text("Tema Tampilan", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("light" to "Terang", "dark" to "Gelap", "system" to "Sistem").forEach { (k, lbl) ->
                        FilterChip(selected = session.themeMode == k, onClick = { onThemeChange(k) }, label = { Text(lbl) })
                    }
                }
            }
        }
    }

    selectedModule?.let { mod ->
        ModalBottomSheet(onDismissRequest = { selectedModule = null }, containerColor = p.surface) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(mod.icon, null, tint = p.accent, modifier = Modifier.size(26.dp))
                    Text(mod.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                StatusPill("Status: ${mod.phase} (belum aktif di server)", PillTone.Info)
                Text(mod.details, fontSize = 13.5.sp, color = p.textMuted, lineHeight = 20.sp)
                Button(onClick = { selectedModule = null }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Mengerti")
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text("Keluar dari server?") },
            text = { Text("Sesi login Anda di server akan dicabut. Anda tetap bisa masuk kembali atau memakai Mode Lokal.") },
            confirmButton = {
                TextButton(onClick = { showLogoutConfirm = false; onLogout() }) { Text("Keluar", color = p.err) }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) { Text("Batal") }
            }
        )
    }
}
