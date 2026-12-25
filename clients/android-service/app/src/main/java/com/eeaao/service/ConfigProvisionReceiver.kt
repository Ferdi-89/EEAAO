package com.eeaao.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class ConfigProvisionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_PROVISION) return
        val rawJson = intent.getStringExtra("config_json") ?: return
        val cfg = runCatching { EeaaoConfig.save(context, rawJson) }.getOrNull() ?: return
        EeaaoTelemetryWorker.schedule(context, cfg.telemetryIntervalMinutes)
        context.startForegroundService(Intent(context, EeaaoFmpService::class.java))
    }

    companion object {
        const val ACTION_PROVISION = "com.eeaao.service.ACTION_PROVISION"
    }
}
