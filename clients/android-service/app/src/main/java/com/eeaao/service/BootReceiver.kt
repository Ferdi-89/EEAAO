package com.eeaao.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val config = EeaaoConfig.load(context) ?: return
        EeaaoTelemetryWorker.schedule(context, config.telemetryIntervalMinutes)
        context.startForegroundService(Intent(context, EeaaoFmpService::class.java))
    }
}
