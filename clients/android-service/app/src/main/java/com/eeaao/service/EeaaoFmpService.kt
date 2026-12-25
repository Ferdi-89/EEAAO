package com.eeaao.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.BatteryManager
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * Headless ForegroundService (no UI Activity) handling:
 * - Periodic location pings for Find My Phone
 * - Real-time WebSocket command listener + polling fallback
 * - Remote ring / locate / lost_mode execution
 */
class EeaaoFmpService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var api: ApiClient? = null
    private var ws: WebSocket? = null
    private var locationJob: Job? = null
    private var activeRingtone: Ringtone? = null
    private var lostModeActive = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, buildNotification("EEAAO background service active"))
        val config = EeaaoConfig.load(this)
        if (config == null) {
            stopSelf()
            return
        }
        api = ApiClient(config)
        EeaaoTelemetryWorker.schedule(this, config.telemetryIntervalMinutes)
        connectWebSocket(config)
        startLocationAndPollLoop(config)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        ws?.close(1000, "service stopped")
        locationJob?.cancel()
        activeRingtone?.stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun connectWebSocket(config: EeaaoConfig) {
        val client = api ?: return
        val req = Request.Builder().url(config.wsUrl()).build()
        ws = client.http.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val action = CommandHandler.parseFromEventJson(text) ?: return
                scope.launch { executeAction(action) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                scope.launch {
                    delay(TimeUnit.SECONDS.toMillis(30))
                    if (isActive) connectWebSocket(config)
                }
            }
        })
    }

    private fun startLocationAndPollLoop(config: EeaaoConfig) {
        locationJob = scope.launch {
            while (isActive) {
                pushBestLocation()
                api?.fetchPendingCommands()?.forEach { executeAction(it) }
                val intervalMs = TimeUnit.MINUTES.toMillis(
                    if (lostModeActive) 1L else config.locationIntervalMinutes
                )
                delay(intervalMs)
            }
        }
    }

    private fun executeAction(action: FmpAction) {
        val client = api ?: return
        when (action) {
            is FmpAction.Locate -> {
                pushBestLocation()
                client.ackCommand(action.commandId)
            }
            is FmpAction.Ring -> {
                playAlarmRing(action.durationSecs)
                client.ackCommand(action.commandId)
            }
            is FmpAction.LostMode -> {
                lostModeActive = true
                updateNotification("LOST MODE: ${action.message}")
                pushBestLocation()
                client.ackCommand(action.commandId)
            }
            is FmpAction.ClearLostMode -> {
                lostModeActive = false
                activeRingtone?.stop()
                updateNotification("EEAAO background service active")
                client.ackCommand(action.commandId)
            }
            is FmpAction.Unknown -> {
                client.ackCommand(action.commandId)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun pushBestLocation() {
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        var best: Location? = null
        for (p in providers) {
            val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
            if (best == null || loc.time > best!!.time) {
                best = loc
            }
        }
        val loc = best ?: return
        api?.sendLocation(
            latitude = loc.latitude,
            longitude = loc.longitude,
            accuracyM = if (loc.hasAccuracy()) loc.accuracy else null,
            batteryPct = readBatteryPct(),
            provider = loc.provider
        )
    }

    private fun playAlarmRing(durationSecs: Int) {
        val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        audio?.let {
            val max = it.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            runCatching { it.setStreamVolume(AudioManager.STREAM_ALARM, max, 0) }
        }
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val ringtone = RingtoneManager.getRingtone(applicationContext, uri) ?: return
        ringtone.audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .build()
        activeRingtone?.stop()
        activeRingtone = ringtone
        runCatching { ringtone.play() }
        scope.launch {
            delay(TimeUnit.SECONDS.toMillis(durationSecs.toLong()))
            runCatching { ringtone.stop() }
        }
    }

    private fun readBatteryPct(): Int? {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level >= 0 && scale > 0) (level * 100) / scale else null
    }

    private fun buildNotification(text: String): Notification {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "EEAAO Background Service",
            NotificationManager.IMPORTANCE_LOW
        )
        mgr.createNotificationChannel(channel)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("EEAAO")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.notify(NOTIFICATION_ID, buildNotification(text))
    }

    companion object {
        private const val CHANNEL_ID = "eeaao_bg_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
