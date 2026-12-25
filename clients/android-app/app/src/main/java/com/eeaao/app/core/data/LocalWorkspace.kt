package com.eeaao.app.core.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * Lightweight local JSON persistence (zero Room/kapt overhead, keeps APK tiny)
 * powering both offline demo/local mode and instant cached reads when offline.
 */
@Serializable
data class LocalWorkspaceSnapshot(
    val tasks: List<TaskItem> = emptyList(),
    val todos: List<TodoItem> = emptyList(),
    val alarms: List<AlarmItem> = emptyList(),
    val schedules: List<ScheduleItem> = emptyList(),
    val goals: List<GoalItem> = emptyList(),
    val notes: List<NoteItem> = emptyList(),
    val holidays: List<HolidayItem> = emptyList(),
    val geofences: List<GeofenceItem> = emptyList(),
    val chatHistory: List<SavedChatMessage> = emptyList(),
)

@Serializable
data class SavedChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val executedTools: List<String> = emptyList(),
    val pendingApprovals: List<String> = emptyList(),
    val isError: Boolean = false,
)

class LocalWorkspaceStore(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false; encodeDefaults = true }
    private val file: File get() = File(context.filesDir, "eeaao_workspace_cache.json")

    fun load(): LocalWorkspaceSnapshot {
        if (!file.exists()) return seedSampleData()
        return runCatching {
            json.decodeFromString<LocalWorkspaceSnapshot>(file.readText())
        }.getOrElse { seedSampleData() }
    }

    fun save(snapshot: LocalWorkspaceSnapshot) {
        runCatching {
            val tmp = File(context.filesDir, "eeaao_workspace_cache.tmp")
            tmp.writeText(json.encodeToString(snapshot))
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        }
    }

    fun clear() {
        runCatching { if (file.exists()) file.delete() }
    }

    companion object {
        fun newId(prefix: String = "loc"): String = "$prefix-${UUID.randomUUID().toString().take(8)}"

        fun seedSampleData(): LocalWorkspaceSnapshot {
            val today = LocalDate.now()
            val zone = ZoneId.systemDefault()
            fun at(dayOffset: Long, hour: Int, min: Int = 0): String =
                today.plusDays(dayOffset).atTime(hour, min).atZone(zone).toInstant().toString()

            val gVps = "goal-vps-launch"
            val gHabit = "goal-daily-focus"
            return LocalWorkspaceSnapshot(
                tasks = listOf(
                    TaskItem(newId("task"), "Hubungkan VPS Cloudflare Tunnel", "Isi URL HTTPS server di Pengaturan atau Login", "high", "pending", at(0, 10), "vps,setup", gVps, "local"),
                    TaskItem(newId("task"), "Tinjau jadwal mingguan", "Atur prioritas dan target minggu ini", "medium", "in_progress", at(0, 14), "rencana", gHabit, "local"),
                    TaskItem(newId("task"), "Uji aplikasi EEAAO di HP", "Coba buat tugas, alarm, catatan, dan peta", "low", "done", at(0, 9), "android", gVps, "local"),
                ),
                todos = listOf(
                    TodoItem(newId("todo"), "Cek backup konfigurasi /etc/eeaao", false, null, gVps),
                    TodoItem(newId("todo"), "Pasang eeaao-android-service (headless)", false, null, gVps),
                    TodoItem(newId("todo"), "Pilih tema Soft Light atau Soft Dark", true, null, gHabit),
                ),
                alarms = listOf(
                    AlarmItem(newId("alm"), "Mulai fokus pagi", at(0, 8, 30), "FREQ=DAILY", true, gHabit),
                    AlarmItem(newId("alm"), "Evaluasi progres VPS", at(0, 20, 0), "FREQ=DAILY", true, gVps),
                ),
                schedules = listOf(
                    ScheduleItem(newId("sch"), "Perencanaan Hari Ini", "Tinjau agenda & prioritas", at(0, 9, 0), at(0, 10, 0), null, gHabit, "local"),
                    ScheduleItem(newId("sch"), "Deploy & Tunnel Check", "Pastikan 6 service aktif", at(0, 13, 30), at(0, 15, 30), null, gVps, "local"),
                    ScheduleItem(newId("sch"), "Olahraga ringan", "Target 30 menit", at(1, 7, 0), at(1, 7, 45), "FREQ=DAILY", gHabit, "local"),
                ),
                goals = listOf(
                    GoalItem(id = gVps, title = "Selesaikan setup VPS EEAAO", description = "Satukan checklist deploy, jadwal tunnel, alarm cek server, dan catatan port.", status = "active", priority = "high", category = "server", progressMode = "auto", targetValue = 4.0, currentValue = 0.0, progressPct = 25.0, unit = "item", deadline = today.plusDays(7).toString()),
                    GoalItem(id = gHabit, title = "Ritme fokus harian", description = "Gabungan alarm pagi, jadwal perencanaan, dan checklist kebiasaan.", status = "on_track", priority = "medium", category = "pribadi", progressMode = "auto", targetValue = 2.0, currentValue = 0.0, progressPct = 50.0, unit = "item", deadline = today.plusDays(14).toString()),
                ),
                notes = listOf(
                    NoteItem(newId("note"), "Selamat datang di EEAAO Mode Lokal", "Setiap Target kini mengelompokkan alarm, jadwal, tugas, todo, dan catatan. Progres otomatis naik setiap kali todo/tugas dicentang.", "panduan,lokal", true, gHabit, at(0, 8)),
                    NoteItem(newId("note"), "Alamat Port Server EEAAO", "Gateway: 127.0.0.1:5555 (di-tunnel via cloudflared). Internal: planner 5556, notify 5557, telemetry 5558, accounts 5559, ai 5560.", "server,vps", false, gVps, at(0, 8)),
                ),
                holidays = listOf(
                    HolidayItem(newId("hol"), "${today.year}-12-25", "Hari Raya Natal", "ID", true, "builtin"),
                    HolidayItem(newId("hol"), "${today.year + 1}-01-01", "Tahun Baru Masehi", "ID", true, "builtin"),
                ),
                geofences = listOf(
                    GeofenceItem(newId("gf"), "Titik Demo Jakarta", null, -6.2088, 106.8456, 250.0),
                ),
            )
        }
    }
}
