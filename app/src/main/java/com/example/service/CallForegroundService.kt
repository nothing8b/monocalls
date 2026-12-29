package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.AudioRouteController
import com.example.audio.SilentVoiceStream
import com.example.data.AudioModeOption
import com.example.data.AudioRoute
import com.example.data.CallPhase
import com.example.data.LastCallOutcome
import com.example.data.formatDuration
import com.example.telecom.TelecomCallBridge
import com.example.tile.MonoCallTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class CallSessionSnapshot(
    val phase: CallPhase = CallPhase.IDLE,
    val audioMode: AudioModeOption = AudioModeOption.COMMUNICATION,
    val audioRoute: AudioRoute = AudioRoute.SPEAKER,
    val elapsedSeconds: Long = 0L,
    val isSilentStreamActive: Boolean = false,
    val lastOutcome: LastCallOutcome? = null,
)

object CallSessionStore {
    private val _state = MutableStateFlow(CallSessionSnapshot())
    val state: StateFlow<CallSessionSnapshot> = _state.asStateFlow()

    internal fun update(transform: (CallSessionSnapshot) -> CallSessionSnapshot) {
        _state.update(transform)
    }

    fun setAudioMode(mode: AudioModeOption) {
        _state.update { it.copy(audioMode = mode) }
    }

    fun setAudioRoute(route: AudioRoute) {
        _state.update { it.copy(audioRoute = route) }
    }
}

/**
 * Zero-microphone specialUse foreground service that replicates the three non-mic triggers
 * WhatsApp and Jitsi use to switch a stuck-headset Android phone onto built-in speakerphone:
 *  1. Self-managed TelecomManager ConnectionService call (ROUTE_SPEAKER / CallEndpoint.TYPE_SPEAKER)
 *  2. AudioManager.MODE_IN_COMMUNICATION + setCommunicationDevice(TYPE_BUILTIN_SPEAKER)
 *  3. Output-only silent AudioTrack (USAGE_VOICE_COMMUNICATION) looping zeros to engage the HAL mixer
 *
 * No microphone stream is ever opened, so dictation apps like Wispr Flow see zero recording lock.
 */
class CallForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var routeController: AudioRouteController
    private lateinit var silentVoiceStream: SilentVoiceStream
    private lateinit var notificationManager: NotificationManager

    private var timerJob: Job? = null
    private var callStartElapsedRealtime: Long = 0L
    private var isSessionActive: Boolean = false
    private var lastNotifiedSecond: Long = -1L
    private var lastNotifiedMode: AudioModeOption = AudioModeOption.COMMUNICATION

    override fun onCreate() {
        super.onCreate()
        routeController = AudioRouteController(applicationContext)
        silentVoiceStream = SilentVoiceStream()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_CALL -> {
                val modeName = intent.getStringExtra(EXTRA_AUDIO_MODE)
                val routeName = intent.getStringExtra(EXTRA_AUDIO_ROUTE)
                val mode = AudioModeOption.entries.firstOrNull { it.name == modeName }
                    ?: CallSessionStore.state.value.audioMode
                val route = AudioRoute.entries.firstOrNull { it.name == routeName }
                    ?: CallSessionStore.state.value.audioRoute
                startCallSession(mode, route)
            }
            ACTION_UPDATE_MODE -> {
                val modeName = intent.getStringExtra(EXTRA_AUDIO_MODE)
                val mode = AudioModeOption.entries.firstOrNull { it.name == modeName }
                if (mode != null) {
                    CallSessionStore.setAudioMode(mode)
                    if (isSessionActive) {
                        applyOverrideState(mode, CallSessionStore.state.value.audioRoute)
                        refreshNotificationIfNeeded(force = true)
                    }
                    MonoCallTileService.requestUpdate(this)
                }
            }
            ACTION_UPDATE_ROUTE -> {
                val routeName = intent.getStringExtra(EXTRA_AUDIO_ROUTE)
                val route = AudioRoute.entries.firstOrNull { it.name == routeName }
                if (route != null) {
                    CallSessionStore.setAudioRoute(route)
                    if (isSessionActive && CallSessionStore.state.value.audioMode == AudioModeOption.COMMUNICATION) {
                        TelecomCallBridge.updateRoute(route)
                        routeController.applyRoute(route)
                        silentVoiceStream.updatePreferredDevice(routeController.findTargetOutputDevice(route))
                    }
                    MonoCallTileService.requestUpdate(this)
                }
            }
            ACTION_END_CALL -> {
                endCallSession()
            }
        }
        return START_NOT_STICKY
    }

    private fun startCallSession(mode: AudioModeOption, route: AudioRoute) {
        if (isSessionActive) return

        CallSessionStore.setAudioMode(mode)
        CallSessionStore.setAudioRoute(route)

        val initialNotification = buildNotification(elapsedSeconds = 0L, mode = mode)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, initialNotification, fgsType)
        } catch (e: RuntimeException) {
            val detail = e.message?.take(80) ?: e.javaClass.simpleName
            CallSessionStore.update {
                it.copy(
                    phase = CallPhase.IDLE,
                    lastOutcome = LastCallOutcome.Error(
                        "${getString(R.string.error_service_start)} ($detail)",
                    ),
                )
            }
            stopSelf()
            return
        }

        isSessionActive = true
        callStartElapsedRealtime = SystemClock.elapsedRealtime()
        lastNotifiedSecond = 0L
        lastNotifiedMode = mode

        applyOverrideState(mode, route)

        CallSessionStore.update {
            it.copy(
                phase = CallPhase.ACTIVE,
                elapsedSeconds = 0L,
                isSilentStreamActive = silentVoiceStream.isPlaying,
                lastOutcome = null,
            )
        }
        MonoCallTileService.requestUpdate(this)

        startTimer()
    }

    private fun applyOverrideState(mode: AudioModeOption, route: AudioRoute) {
        if (mode == AudioModeOption.COMMUNICATION) {
            // 1. Enter self-managed Telecom call (WhatsApp / Jitsi OS path)
            TelecomCallBridge.startSelfManagedCall(applicationContext, route)
            // 2. Enter MODE_IN_COMMUNICATION and lock speakerphone/earpiece device
            routeController.enterCallAudioMode(route)
            // 3. Start looping silent VOICE_COMMUNICATION AudioTrack to kick the audio HAL mux
            val targetDevice = routeController.findTargetOutputDevice(route)
            silentVoiceStream.start(targetDevice)
        } else {
            silentVoiceStream.stop()
            TelecomCallBridge.endSelfManagedCall()
            routeController.restoreDefaultAudioMode()
        }
        CallSessionStore.update { it.copy(isSilentStreamActive = silentVoiceStream.isPlaying) }
    }

    private fun endCallSession() {
        if (!isSessionActive) {
            stopForegroundAndSelf()
            return
        }
        isSessionActive = false
        timerJob?.cancel()
        timerJob = null

        val finalElapsedSeconds = ((SystemClock.elapsedRealtime() - callStartElapsedRealtime) / 1000L)
            .coerceAtLeast(CallSessionStore.state.value.elapsedSeconds)
        val formattedDuration = formatDuration(finalElapsedSeconds)

        silentVoiceStream.stop()
        TelecomCallBridge.endSelfManagedCall()
        routeController.restoreDefaultAudioMode()

        CallSessionStore.update {
            it.copy(
                phase = CallPhase.IDLE,
                elapsedSeconds = 0L,
                isSilentStreamActive = false,
                lastOutcome = LastCallOutcome.Ended(durationFormatted = formattedDuration),
            )
        }
        MonoCallTileService.requestUpdate(this)

        stopForegroundAndSelf()
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (isActive && isSessionActive) {
                val elapsed = (SystemClock.elapsedRealtime() - callStartElapsedRealtime) / 1000L
                val mode = CallSessionStore.state.value.audioMode
                val route = CallSessionStore.state.value.audioRoute
                // Re-assert communication route gently if system dropped it during FORCE SPKR.
                if (mode == AudioModeOption.COMMUNICATION) {
                    routeController.applyRoute(route)
                }
                CallSessionStore.update {
                    it.copy(
                        elapsedSeconds = elapsed,
                        isSilentStreamActive = silentVoiceStream.isPlaying,
                    )
                }
                refreshNotificationIfNeeded(force = false)
                delay(1000L)
            }
        }
    }

    private fun refreshNotificationIfNeeded(force: Boolean) {
        val state = CallSessionStore.state.value
        val sec = state.elapsedSeconds
        val mode = state.audioMode
        if (!force && sec == lastNotifiedSecond && mode == lastNotifiedMode) return
        lastNotifiedSecond = sec
        lastNotifiedMode = mode
        notificationManager.notify(NOTIFICATION_ID, buildNotification(sec, mode))
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(elapsedSeconds: Long, mode: AudioModeOption): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val endCallIntent = Intent(this, CallForegroundService::class.java).apply {
            action = ACTION_END_CALL
        }
        val endCallPendingIntent = PendingIntent.getService(
            this,
            1,
            endCallIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val formattedTime = formatDuration(elapsedSeconds)
        val contentText = getString(
            if (mode == AudioModeOption.COMMUNICATION) {
                R.string.notif_text_comm
            } else {
                R.string.notif_text_standard
            },
            formattedTime,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_monocall)
            .setContentTitle(getString(R.string.notif_title_active))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppPendingIntent)
            .addAction(
                R.drawable.ic_stat_monocall,
                getString(R.string.notif_action_end),
                endCallPendingIntent,
            )
            .build()
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        timerJob?.cancel()
        timerJob = null
        if (isSessionActive) {
            isSessionActive = false
            silentVoiceStream.stop()
            TelecomCallBridge.endSelfManagedCall()
            routeController.restoreDefaultAudioMode()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "monocall_active_call"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START_CALL = "com.example.action.START_CALL"
        const val ACTION_END_CALL = "com.example.action.END_CALL"
        const val ACTION_UPDATE_MODE = "com.example.action.UPDATE_MODE"
        const val ACTION_UPDATE_ROUTE = "com.example.action.UPDATE_ROUTE"

        const val EXTRA_AUDIO_MODE = "extra_audio_mode"
        const val EXTRA_AUDIO_ROUTE = "extra_audio_route"

        fun createStartIntent(
            context: Context,
            mode: AudioModeOption,
            route: AudioRoute,
        ): Intent = Intent(context, CallForegroundService::class.java).apply {
            action = ACTION_START_CALL
            putExtra(EXTRA_AUDIO_MODE, mode.name)
            putExtra(EXTRA_AUDIO_ROUTE, route.name)
        }

        fun createUpdateModeIntent(
            context: Context,
            mode: AudioModeOption,
        ): Intent = Intent(context, CallForegroundService::class.java).apply {
            action = ACTION_UPDATE_MODE
            putExtra(EXTRA_AUDIO_MODE, mode.name)
        }

        fun createUpdateRouteIntent(
            context: Context,
            route: AudioRoute,
        ): Intent = Intent(context, CallForegroundService::class.java).apply {
            action = ACTION_UPDATE_ROUTE
            putExtra(EXTRA_AUDIO_ROUTE, route.name)
        }

        fun createEndIntent(context: Context): Intent =
            Intent(context, CallForegroundService::class.java).apply {
                action = ACTION_END_CALL
            }
    }
}
