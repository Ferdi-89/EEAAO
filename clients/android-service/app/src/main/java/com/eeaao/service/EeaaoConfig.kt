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
    fun normalizedBaseUrl(): String = serverUrl.trimEnd('/')

    fun wsUrl(): String {
        val base = normalizedBaseUrl()
        val wsBase = when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
            else -> "wss://$base"
        }
        return "$wsBase/api/v1/ws?token=$deviceToken"
    }

    companion object {
        private const val FILE_NAME = "eeaao_config.json"

        fun parse(rawJson: String): EeaaoConfig {
            val obj = JSONObject(rawJson)
            val serverUrl = obj.getString("server_url").trim()
            val deviceId = obj.getString("device_id").trim()
            val deviceToken = obj.getString("device_token").trim()
            require(serverUrl.isNotEmpty()) { "server_url must not be empty" }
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
