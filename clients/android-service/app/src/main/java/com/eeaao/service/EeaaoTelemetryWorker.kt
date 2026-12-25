package com.eeaao.service

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.concurrent.TimeUnit

class EeaaoTelemetryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val config = EeaaoConfig.load(applicationContext) ?: return Result.success()
        val samples = collectUsageAndBattery(applicationContext, config.telemetryIntervalMinutes)
        if (samples.length() == 0) return Result.success()

        val ok = ApiClient(config).sendTelemetryBatch(samples)
        return if (ok) Result.success() else Result.retry()
    }

    private fun collectUsageAndBattery(context: Context, windowMinutes: Long): JSONArray {
        val out = JSONArray()
        val nowMs = System.currentTimeMillis()
        val startMs = nowMs - TimeUnit.MINUTES.toMillis(windowMinutes)
        val batteryPct = readBatteryPct(context)
        val nowIso = Instant.ofEpochMilli(nowMs).toString()

        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
        val stats = runCatching {
            usm?.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, startMs, nowMs).orEmpty()
        }.getOrDefault(emptyList())

        val activeApps = stats
            .filter { it.totalTimeInForeground >= 10_000L }
            .sortedByDescending { it.totalTimeInForeground }
            .take(50)

        for (s in activeApps) {
            out.put(
                JSONObject()
                    .put("metric_type", "app_usage")
                    .put("app_package", s.packageName)
                    .put("duration_secs", s.totalTimeInForeground / 1000L)
                    .put("battery_pct", batteryPct)
                    .put("recorded_at", nowIso)
            )
        }

        if (out.length() == 0) {
            out.put(
                JSONObject()
                    .put("metric_type", "heartbeat")
                    .put("duration_secs", 0)
                    .put("battery_pct", batteryPct)
                    .put("recorded_at", nowIso)
            )
        }
        return out
    }

    private fun readBatteryPct(context: Context): Int? {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level >= 0 && scale > 0) (level * 100) / scale else null
    }

    companion object {
        private const val WORK_NAME = "eeaao_telemetry_periodic"

        fun schedule(context: Context, intervalMinutes: Long) {
            val req = PeriodicWorkRequestBuilder<EeaaoTelemetryWorker>(
                intervalMinutes.coerceAtLeast(15L),
                TimeUnit.MINUTES
            ).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }
    }
}
