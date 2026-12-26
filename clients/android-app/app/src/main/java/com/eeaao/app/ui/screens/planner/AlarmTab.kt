package com.eeaao.app.ui.screens.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.core.data.AlarmItem
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.util.Formatters
import com.eeaao.app.ui.components.*
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class AlarmFilter(val label: String) { All("Semua"), Active("Aktif"), Off("Nonaktif") }

@Composable
fun AlarmTabContent(
    alarms: List<AlarmItem>,
    isLocalMode: Boolean,
    onToggleAlarm: (AlarmItem, Boolean) -> Unit,
    onEditAlarm: (AlarmItem) -> Unit,
    onSnoozeAlarm: (AlarmItem, Int) -> Unit,
    onRingAlarm: (AlarmItem) -> Unit,
    onDuplicateAlarm: (AlarmItem) -> Unit,
    onDeleteAlarm: (String) -> Unit,
    onQuickPreset: (String, String, String?) -> Unit,
    onSetAllEnabled: (Boolean) -> Unit,
    onAddAlarmClick: () -> Unit,
) {
    val p = EeaaoColors.current
    var nowInstant by remember { mutableStateOf(Instant.now()) }
    var filter by remember { mutableStateOf(AlarmFilter.All) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            nowInstant = Instant.now()
        }
    }

    val clockText = remember(nowInstant) {
        DateTimeFormatter.ofPattern("HH:mm:ss").format(nowInstant.atZone(ZoneId.systemDefault()))
    }
    val activeAlarms = alarms.filter { it.enabled }
    val nextAlarm = activeAlarms.minByOrNull { it.triggerAt }
    val filtered = remember(alarms, filter) {
        when (filter) {
            AlarmFilter.All -> alarms
            AlarmFilter.Active -> alarms.filter { it.enabled }
            AlarmFilter.Off -> alarms.filter { !it.enabled }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Live Digital Clock Anchor (#141926, calm Stitch design)
        item {
            DarkAnchorCard(padding = 18.dp, cornerRadius = 10.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "WAKTU LOKAL",
                        color = p.onDarkMuted,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.6.sp
                    )
                    Text(
                        clockText,
                        fontSize = 34.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = p.onDark,
                        letterSpacing = (-0.5).sp
                    )
                    Text(
                        nextAlarm?.let { "Berikutnya: ${it.title} · ${countdownText(it.triggerAt, nowInstant)}" }
                            ?: "Tidak ada alarm aktif",
                        fontSize = 12.sp,
                        color = p.onDarkMuted
                    )
                }
            }
        }

        // Quick Alarm Presets (1-tap timer alarms!)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Preset Cepat", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.textMuted)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val presets = listOf(
                        "+5 mnt" to { Instant.now().plusSeconds(300).toString() },
                        "+15 mnt" to { Instant.now().plusSeconds(900).toString() },
                        "+30 mnt" to { Instant.now().plusSeconds(1800).toString() },
                        "+1 jam" to { Instant.now().plusSeconds(3600).toString() },
                        "Besok 06:00" to { LocalDate.now().plusDays(1).atTime(LocalTime.of(6, 0)).atZone(ZoneId.systemDefault()).toInstant().toString() },
                    )
                    items(presets) { (label, isoFn) ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = p.surface,
                            border = BorderStroke(1.dp, p.border),
                            modifier = Modifier.clickable { onQuickPreset("Alarm $label", isoFn(), null) }
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Icon(Icons.Outlined.AlarmAdd, null, tint = p.warn, modifier = Modifier.size(16.dp))
                                Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        // Filters & Batch Controls
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AlarmFilter.entries.forEach { f ->
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label, fontSize = 11.5.sp) })
                    }
                }
                if (alarms.isNotEmpty()) {
                    val anyOn = alarms.any { it.enabled }
                    TextButton(onClick = { onSetAllEnabled(!anyOn) }) {
                        Text(if (anyOn) "Matikan semua" else "Aktifkan semua", fontSize = 11.5.sp)
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                SoftCard {
                    Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.AlarmOff, null, tint = p.textSoft, modifier = Modifier.size(36.dp))
                        Text("Tidak ada alarm", fontWeight = FontWeight.SemiBold)
                        Button(onClick = onAddAlarmClick, shape = RoundedCornerShape(12.dp)) { Text("Buat Alarm Baru") }
                    }
                }
            }
        } else {
            items(filtered, key = { it.id }) { a ->
                var showMenu by remember(a.id) { mutableStateOf(false) }
                SoftCard(padding = 14.dp, modifier = Modifier.clickable { onEditAlarm(a) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                Formatters.shortTime(a.triggerAt),
                                fontSize = 28.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                color = if (a.enabled) p.textPrimary else p.textSoft
                            )
                            Text(
                                a.title,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (a.enabled) p.textPrimary else p.textMuted
                            )
                            Text(
                                buildString {
                                    append(Formatters.rruleLabelId(a.rrule))
                                    if (a.enabled) append(" · ${countdownText(a.triggerAt, nowInstant)}")
                                },
                                fontSize = 11.5.sp,
                                color = p.textMuted
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = a.enabled, onCheckedChange = { onToggleAlarm(a, it) })
                            Box {
                                IconButton(onClick = { showMenu = true }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Outlined.MoreVert, "Menu", tint = p.textMuted, modifier = Modifier.size(18.dp))
                                }
                                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                    DropdownMenuItem(text = { Text("Tunda +5 mnt") }, onClick = { showMenu = false; onSnoozeAlarm(a, 5) })
                                    DropdownMenuItem(text = { Text("Tunda +10 mnt") }, onClick = { showMenu = false; onSnoozeAlarm(a, 10) })
                                    DropdownMenuItem(text = { Text("Tes dering") }, onClick = { showMenu = false; onRingAlarm(a) })
                                    DropdownMenuItem(text = { Text("Duplikat") }, onClick = { showMenu = false; onDuplicateAlarm(a) })
                                    DropdownMenuItem(text = { Text("Edit") }, onClick = { showMenu = false; onEditAlarm(a) })
                                    DropdownMenuItem(text = { Text("Hapus", color = p.err) }, onClick = { showMenu = false; onDeleteAlarm(a.id) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun countdownText(triggerIso: String, now: Instant): String = runCatching {
    val target = Instant.parse(triggerIso)
    val diff = Duration.between(now, target)
    if (diff.isNegative) return "lewat / siap bunyi"
    val mins = diff.toMinutes()
    when {
        mins < 1 -> "kurang dari 1 menit"
        mins < 60 -> "dalam $mins menit"
        mins < 1440 -> "dalam ${mins / 60}j ${mins % 60}m"
        else -> "dalam ${mins / 1440} hari"
    }
}.getOrDefault("")
