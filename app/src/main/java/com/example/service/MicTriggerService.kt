package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.a11y.MonoCallAccessibilityService
import com.example.audio.OverrideOwner
import com.example.audio.SpeakerOverrideEngine
import com.example.data.AudioModeOption
import com.example.tile.MonoCallTileService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MicWatcherTelemetry(
    val isRunning: Boolean = false,
    val isRecordingActive: Boolean = false,
    val isCallSkipped: Boolean = false,
)

/**
 * Lightweight zero-mic, zero-Accessibility foreground service for MIC ONLY trigger mode.
 *
 * Uses Android's permissionless AudioManager.AudioRecordingCallback to detect when any app
 * (such as Wispr Flow) starts recording, immediately activates SpeakerOverrideEngine
 * (OWNER = AUTO_MIC), and tears it down after the configured 1-3s stop delay once recording ends.
 * Automatically skips real cellular or external VoIP calls so it never fights active calls.
 */
class MicTriggerService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var notificationManager: NotificationManager
    private lateinit var audioManager: AudioManager
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null

    private var isServiceRunning: Boolean = false
    private var isExternalRecordingActive: Boolean = false
    private var isCallSkipped: Boolean = false
    private var lastNotifiedOverrideState: Boolean = false

    private val delayedStopRunnable = Runnable {
        val liveRecording = readExternalRecordingActive()
        isExternalRecordingActive = liveRecording
        if (liveRecording && !isOtherCallActive()) {
            publishTelemetry()
            ensureHeartbeatRunning()
        } else {
            stopAutoMicOverride()
        }
    }

    private val reinforceRouteRunnable = object : Runnable {
        override fun run() {
            if (!isServiceRunning || !isAutoMicActive()) return
            val liveRecording = readExternalRecordingActive()
            if (liveRecording != isExternalRecordingActive) {
                isExternalRecordingActive = liveRecording
                handleRecordingStateChanged()
            }
            if (!isAutoMicActive()) return
            SpeakerOverrideEngine.reinforceRouteIfNeeded(this@MicTriggerService)
            publishTelemetry()
            handler.postDelayed(this, REINFORCE_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startWatching()
            ACTION_PAUSE_FROM_NOTIF -> {
                MonoCallAccessibilityService.setDetectionEnabled(this, false)
                stopWatching()
            }
            ACTION_STOP -> stopWatching()
            else -> if (!isServiceRunning) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startWatching() {
        val notification = buildNotification(isOverrideActive = isAutoMicActive())
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        } catch (_: RuntimeException) {
            isServiceRunning = false
            publishTelemetry()
            stopSelf()
            return
        }

        isServiceRunning = true
        lastNotifiedOverrideState = isAutoMicActive()
        registerRecordingCallback()

        isExternalRecordingActive = readExternalRecordingActive()
        handleRecordingStateChanged()
        MonoCallTileService.requestUpdate(this)
    }

    private fun stopWatching() {
        isServiceRunning = false
        handler.removeCallbacks(delayedStopRunnable)
        handler.removeCallbacks(reinforceRouteRunnable)
        unregisterRecordingCallback()
        isExternalRecordingActive = false
        isCallSkipped = false
        SpeakerOverrideEngine.stop(
            context = this,
            requestingOwner = OverrideOwner.AUTO_MIC,
        )
        _telemetry.value = MicWatcherTelemetry()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        MonoCallTileService.requestUpdate(this)
    }

    private fun registerRecordingCallback() {
        unregisterRecordingCallback()
        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                val activeNow = hasUnsilencedRecording(configs)
                if (activeNow == isExternalRecordingActive) return
                isExternalRecordingActive = activeNow
                handleRecordingStateChanged()
            }
        }
        try {
            audioManager.registerAudioRecordingCallback(callback, handler)
            recordingCallback = callback
        } catch (_: RuntimeException) {
            recordingCallback = null
        }
    }

    private fun unregisterRecordingCallback() {
        val callback = recordingCallback ?: return
        recordingCallback = null
        try {
            audioManager.unregisterAudioRecordingCallback(callback)
        } catch (_: RuntimeException) {
            // Ignore teardown failure
        }
    }

    private fun readExternalRecordingActive(): Boolean {
        return try {
            hasUnsilencedRecording(audioManager.activeRecordingConfigurations)
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun hasUnsilencedRecording(configs: List<AudioRecordingConfiguration>): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            configs.any { !it.isClientSilenced }
        } else {
            configs.isNotEmpty()
        }
    }

    private fun isOtherCallActive(): Boolean {
        val mode = audioManager.mode
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_RINGTONE) {
            return true
        }
        // If audio mode is already IN_COMMUNICATION while MonoCall doesn't own it,
        // another VoIP call (e.g. WhatsApp/Zoom) is active — never fight it.
        return mode == AudioManager.MODE_IN_COMMUNICATION &&
            SpeakerOverrideEngine.currentOwner == OverrideOwner.NONE
    }

    private fun isAutoMicActive(): Boolean {
        return SpeakerOverrideEngine.currentOwner == OverrideOwner.AUTO_MIC
    }

    private fun handleRecordingStateChanged() {
        if (!isServiceRunning) return

        if (isExternalRecordingActive) {
            handler.removeCallbacks(delayedStopRunnable)
            val snapshot = CallSessionStore.state.value
            if (isOtherCallActive()) {
                isCallSkipped = true
                publishTelemetry()
                return
            }
            isCallSkipped = false
            if (
                snapshot.audioMode == AudioModeOption.COMMUNICATION &&
                SpeakerOverrideEngine.currentOwner != OverrideOwner.MANUAL
            ) {
                SpeakerOverrideEngine.start(
                    context = this,
                    owner = OverrideOwner.AUTO_MIC,
                    mode = snapshot.audioMode,
                    route = snapshot.audioRoute,
                )
                ensureHeartbeatRunning()
                refreshNotificationIfNeeded(isOverrideActive = true)
            }
        } else {
            isCallSkipped = false
            if (isAutoMicActive()) {
                val delayMillis = MonoCallAccessibilityService.getStopDelaySeconds(this)
                    .coerceIn(1, 3) * 1000L
                handler.removeCallbacks(delayedStopRunnable)
                handler.postDelayed(delayedStopRunnable, delayMillis)
            }
        }
        publishTelemetry()
    }

    private fun ensureHeartbeatRunning() {
        handler.removeCallbacks(reinforceRouteRunnable)
        handler.postDelayed(reinforceRouteRunnable, REINFORCE_INTERVAL_MS)
    }

    private fun stopAutoMicOverride() {
        handler.removeCallbacks(reinforceRouteRunnable)
        SpeakerOverrideEngine.stop(
            context = this,
            requestingOwner = OverrideOwner.AUTO_MIC,
        )
        refreshNotificationIfNeeded(isOverrideActive = false)
        publishTelemetry()
    }

    private fun publishTelemetry() {
        _telemetry.value = MicWatcherTelemetry(
            isRunning = isServiceRunning,
            isRecordingActive = isExternalRecordingActive,
            isCallSkipped = isCallSkipped,
        )
    }

    private fun refreshNotificationIfNeeded(isOverrideActive: Boolean) {
        if (!isServiceRunning || isOverrideActive == lastNotifiedOverrideState) return
        lastNotifiedOverrideState = isOverrideActive
        notificationManager.notify(NOTIFICATION_ID, buildNotification(isOverrideActive))
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.mic_notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.mic_notif_channel_desc)
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(isOverrideActive: Boolean): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            10,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val pauseIntent = Intent(this, MicTriggerService::class.java).apply {
            action = ACTION_PAUSE_FROM_NOTIF
        }
        val pausePendingIntent = PendingIntent.getService(
            this,
            11,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val textRes = if (isOverrideActive) {
            R.string.mic_notif_text_active
        } else {
            R.string.mic_notif_text_listening
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_monocall)
            .setContentTitle(getString(R.string.mic_notif_title))
            .setContentText(getString(textRes))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppPendingIntent)
            .addAction(
                R.drawable.ic_stat_monocall,
                getString(R.string.auto_kb_action_pause),
                pausePendingIntent,
            )
            .build()
    }

    override fun onDestroy() {
        handler.removeCallbacks(delayedStopRunnable)
        handler.removeCallbacks(reinforceRouteRunnable)
        unregisterRecordingCallback()
        if (isServiceRunning) {
            isServiceRunning = false
            SpeakerOverrideEngine.stop(
                context = this,
                requestingOwner = OverrideOwner.AUTO_MIC,
            )
        }
        _telemetry.value = MicWatcherTelemetry()
        MonoCallTileService.requestUpdate(this)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "monocall_mic_watcher"
        const val NOTIFICATION_ID = 1002

        const val ACTION_START = "com.example.action.MIC_WATCH_START"
        const val ACTION_STOP = "com.example.action.MIC_WATCH_STOP"
        const val ACTION_PAUSE_FROM_NOTIF = "com.example.action.MIC_WATCH_PAUSE"

        private const val REINFORCE_INTERVAL_MS = 1000L

        private val _telemetry = MutableStateFlow(MicWatcherTelemetry())
        val telemetry: StateFlow<MicWatcherTelemetry> = _telemetry.asStateFlow()

        fun createStartIntent(context: Context): Intent =
            Intent(context, MicTriggerService::class.java).apply {
                action = ACTION_START
            }

        fun createStopIntent(context: Context): Intent =
            Intent(context, MicTriggerService::class.java).apply {
                action = ACTION_STOP
            }
    }
}
