package com.eeaao.service

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ApiClient(private val config: EeaaoConfig) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    fun sendTelemetryBatch(samples: JSONArray): Boolean {
        val body = JSONObject()
            .put("device_id", config.deviceId)
            .put("samples", samples)
            .toString()
            .toRequestBody(jsonMedia)
        val req = authorized("${config.normalizedBaseUrl()}/api/v1/telemetry/batch")
            .post(body)
            .build()
        return executeOk(req)
    }

    fun sendLocation(
        latitude: Double,
        longitude: Double,
        accuracyM: Float?,
        batteryPct: Int?,
        provider: String?
    ): Boolean {
        val obj = JSONObject()
            .put("latitude", latitude)
            .put("longitude", longitude)
        accuracyM?.let { obj.put("accuracy_m", it.toDouble()) }
        batteryPct?.let { obj.put("battery_pct", it) }
        provider?.let { obj.put("provider", it) }

        val req = authorized("${config.normalizedBaseUrl()}/api/v1/fmp/${config.deviceId}/location")
            .post(obj.toString().toRequestBody(jsonMedia))
            .build()
        return executeOk(req)
    }

    fun fetchPendingCommands(): List<FmpAction> {
        val req = authorized("${config.normalizedBaseUrl()}/api/v1/fmp/${config.deviceId}/commands?status=pending")
            .get()
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val arr = JSONArray(resp.body?.string() ?: "[]")
                (0 until arr.length()).map { i ->
                    CommandHandler.parseFromCommandRow(arr.getJSONObject(i))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun ackCommand(commandId: String): Boolean {
        if (commandId.isBlank()) return false
        val req = authorized("${config.normalizedBaseUrl()}/api/v1/fmp/${config.deviceId}/commands/$commandId/ack")
            .post("{}".toRequestBody(jsonMedia))
            .build()
        return executeOk(req)
    }

    private fun authorized(url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.deviceToken}")

    private fun executeOk(req: Request): Boolean =
        runCatching {
            http.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
}
