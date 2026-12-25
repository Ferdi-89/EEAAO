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

            return LocalWorkspaceSnapshot(
                tasks = listOf(
                    TaskItem(newId("task"), "Hubungkan VPS Cloudflare Tunnel", "Isi URL HTTPS server di Pengaturan atau Login", "high", "pending", at(0, 10), "vps,setup", "local"),
                    TaskItem(newId("task"), "Tinjau jadwal mingguan", "Atur prioritas dan target minggu ini", "medium", "in_progress", at(0, 14), "rencana", "local"),
                    TaskItem(newId("task"), "Uji aplikasi EEAAO di HP", "Coba buat tugas, alarm, catatan, dan peta", "low", "done", at(0, 9), "android", "local"),
                ),
                todos = listOf(
                    TodoItem(newId("todo"), "Cek backup konfigurasi /etc/eeaao", false),
                    TodoItem(newId("todo"), "Pasang eeaao-android-service (headless)", false),
                    TodoItem(newId("todo"), "Pilih tema Soft Light atau Soft Dark", true),
                ),
                alarms = listOf(
                    AlarmItem(newId("alm"), "Mulai fokus pagi", at(0, 8, 30), "FREQ=DAILY", true),
                    AlarmItem(newId("alm"), "Evaluasi progres harian", at(0, 20, 0), "FREQ=DAILY", true),
                ),
                schedules = listOf(
                    ScheduleItem(newId("sch"), "Perencanaan Hari Ini", "Tinjau agenda & prioritas", at(0, 9, 0), at(0, 10, 0), null, "local"),
                    ScheduleItem(newId("sch"), "Deep Work — Proyek Utama", "Sesi fokus tanpa gangguan", at(0, 13, 30), at(0, 15, 30), null, "local"),
                    ScheduleItem(newId("sch"), "Olahraga ringan", "Target 30 menit", at(1, 7, 0), at(1, 7, 45), "FREQ=DAILY", "local"),
                ),
                goals = listOf(
                    GoalItem(newId("goal"), "Selesaikan setup VPS EEAAO", "Deploy binary Rust & cloudflared", 5.0, 3.0, 60.0, "langkah", today.plusDays(7).toString()),
                    GoalItem(newId("goal"), "Catatan harian konsisten", "Tulis refleksi singkat tiap malam", 7.0, 2.0, 28.6, "hari", today.plusDays(14).toString()),
                ),
                notes = listOf(
                    NoteItem(newId("note"), "Selamat datang di EEAAO Mode Lokal", "Anda dapat langsung mencoba membuat tugas, alarm, jadwal, target, dan catatan. Saat VPS Cloudflare Tunnel aktif, hubungkan dari tab Pengaturan → Masuk ke Server.", "panduan,lokal", true, at(0, 8)),
                    NoteItem(newId("note"), "Alamat Port Server EEAAO", "Gateway: 127.0.0.1:5555 (di-tunnel via cloudflared). Internal: planner 5556, notify 5557, telemetry 5558, accounts 5559, ai 5560.", "server,vps", false, at(0, 8)),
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
