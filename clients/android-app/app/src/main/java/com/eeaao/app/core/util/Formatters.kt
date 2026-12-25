package com.eeaao.app.core.util

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object Formatters {
    fun formatUptime(secs: Long): String {
        if (secs < 60) return "${secs}s"
        val m = secs / 60
        val s = secs % 60
        return if (m < 60) "${m}m ${s}s" else "${m / 60}h ${m % 60}m"
    }

    fun formatDurationSecs(secs: Long): String {
        if (secs < 60) return "${secs}s"
        val mins = secs / 60
        val h = mins / 60
        val m = mins % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    fun normalizeServerUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            else -> "https://$trimmed"
        }
    }

    fun deriveWsUrl(serverUrl: String, token: String): String {
        val base = normalizeServerUrl(serverUrl)
        val wsBase = when {
            base.startsWith("https://", ignoreCase = true) -> "wss://" + base.substring(8)
            base.startsWith("http://", ignoreCase = true) -> "ws://" + base.substring(7)
            else -> "wss://$base"
        }
        return "$wsBase/api/v1/ws?token=${java.net.URLEncoder.encode(token, "UTF-8")}"
    }

    fun shortTime(iso: String?): String {
        if (iso.isNullOrBlank()) return "-"
        return runCatching {
            val zdt = Instant.parse(iso).atZone(ZoneId.systemDefault())
            DateTimeFormatter.ofPattern("HH:mm").format(zdt)
        }.getOrElse {
            if (iso.length >= 16) iso.substring(11, 16) else iso
        }
    }

    fun localDateOf(iso: String?): LocalDate? {
        if (iso.isNullOrBlank()) return null
        return runCatching {
            if (iso.length == 10) LocalDate.parse(iso)
            else Instant.parse(iso).atZone(ZoneId.systemDefault()).toLocalDate()
        }.getOrNull()
    }

    fun hourMinuteOf(iso: String?): Pair<Int, Int>? {
        if (iso.isNullOrBlank()) return null
        return runCatching {
            val zdt = Instant.parse(iso).atZone(ZoneId.systemDefault())
            zdt.hour to zdt.minute
        }.getOrNull()
    }

    fun monthLabelId(date: LocalDate): String {
        val months = listOf(
            "Januari", "Februari", "Maret", "April", "Mei", "Juni",
            "Juli", "Agustus", "September", "Oktober", "November", "Desember"
        )
        return "${months[date.monthValue - 1]} ${date.year}"
    }

    fun dayShortId(date: LocalDate): String = when (date.dayOfWeek.value) {
        1 -> "Sen"
        2 -> "Sel"
        3 -> "Rab"
        4 -> "Kam"
        5 -> "Jum"
        6 -> "Sab"
        else -> "Min"
    }

    fun rruleLabelId(rrule: String?): String = when {
        rrule.isNullOrBlank() -> "Sekali"
        rrule.contains("DAILY", ignoreCase = true) -> "Setiap hari"
        rrule.contains("WEEKLY", ignoreCase = true) -> "Mingguan"
        rrule.contains("MONTHLY", ignoreCase = true) -> "Bulanan"
        rrule.contains("YEARLY", ignoreCase = true) -> "Tahunan"
        else -> rrule
    }

    fun matchesRruleOnDate(anchorIso: String?, rrule: String?, targetDate: LocalDate): Boolean {
        val anchor = localDateOf(anchorIso) ?: return false
        if (anchor == targetDate) return true
        if (rrule.isNullOrBlank() || targetDate.isBefore(anchor)) return false
        return when {
            rrule.contains("DAILY", ignoreCase = true) -> true
            rrule.contains("WEEKLY", ignoreCase = true) -> targetDate.dayOfWeek == anchor.dayOfWeek
            rrule.contains("MONTHLY", ignoreCase = true) -> targetDate.dayOfMonth == anchor.dayOfMonth
            rrule.contains("YEARLY", ignoreCase = true) ->
                targetDate.monthValue == anchor.monthValue && targetDate.dayOfMonth == anchor.dayOfMonth
            else -> false
        }
    }
}
