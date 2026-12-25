package com.eeaao.service

import android.content.Context
import org.json.JSONObject
import java.io.File

data class EeaaoConfig(
    val serverUrl: String,
    val deviceId: String,
    val deviceToken: String,
    val telemetryIntervalMinutes: Long = 15L,
    val locationIntervalMinutes: Long = 10L
) {
    fun normalizedBaseUrl(): String = normalizeServerUrl(serverUrl)

    fun wsUrl(): String {
        val base = normalizedBaseUrl()
        val wsBase = when {
            base.startsWith("https://", ignoreCase = true) -> "wss://" + base.substring(8)
            base.startsWith("http://", ignoreCase = true) -> "ws://" + base.substring(7)
            else -> "wss://$base"
        }
        return "$wsBase/api/v1/ws?token=$deviceToken"
    }

    companion object {
        private const val FILE_NAME = "eeaao_config.json"

        // EEAAO_TUNNEL_URL_PLACEHOLDER
        const val DEFAULT_SERVER_URL = "https://eeaao.domain-anda.com"

        fun normalizeServerUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""
            return when {
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                trimmed.startsWith("http://", ignoreCase = true) -> trimmed
                else -> "https://$trimmed"
            }
        }

        private fun isLoopbackHttp(url: String): Boolean {
            val lower = url.lowercase()
            return lower.startsWith("http://127.0.0.1") ||
                lower.startsWith("http://localhost") ||
                lower.startsWith("http://10.0.2.2")
        }

        fun parse(rawJson: String): EeaaoConfig {
            val obj = JSONObject(rawJson)
            val rawUrl = obj.optString("server_url", DEFAULT_SERVER_URL).trim()
            val serverUrl = normalizeServerUrl(rawUrl)
            val allowInsecureLocal = obj.optBoolean("allow_insecure_local", false)
            val deviceId = obj.getString("device_id").trim()
            val deviceToken = obj.getString("device_token").trim()
            require(serverUrl.isNotEmpty()) { "server_url must not be empty" }
            require(
                serverUrl.startsWith("https://", ignoreCase = true) ||
                    (allowInsecureLocal && isLoopbackHttp(serverUrl))
            ) {
                "server_url must use https:// (Cloudflare Tunnel)"
            }
            require(deviceId.isNotEmpty()) { "device_id must not be empty" }
            require(deviceToken.isNotEmpty()) { "device_token must not be empty" }

            return EeaaoConfig(
                serverUrl = serverUrl,
                deviceId = deviceId,
                deviceToken = deviceToken,
                telemetryIntervalMinutes = obj.optLong("telemetry_interval_minutes", 15L).coerceAtLeast(15L),
                locationIntervalMinutes = obj.optLong("location_interval_minutes", 10L).coerceAtLeast(2L)
            )
        }

        fun load(context: Context): EeaaoConfig? {
            val file = File(context.filesDir, FILE_NAME)
            if (!file.exists()) return null
            return runCatching { parse(file.readText()) }.getOrNull()
        }

        fun save(context: Context, rawJson: String): EeaaoConfig {
            val cfg = parse(rawJson)
            File(context.filesDir, FILE_NAME).writeText(rawJson)
            return cfg
        }
    }
}
