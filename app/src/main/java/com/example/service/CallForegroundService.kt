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
import com.example.audio.LocalAudioRecorder
import com.example.data.AudioFormatSpec
import com.example.data.AudioRoute
import com.example.data.CallPhase
import com.example.data.LastCallOutcome
import com.example.data.RetentionPolicy
import com.example.data.formatBytes
import com.example.data.formatDuration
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
import java.io.File

data class CallSessionSnapshot(
    val phase: CallPhase = CallPhase.IDLE,
    val retentionPolicy: RetentionPolicy = RetentionPolicy.AUTO_DELETE,
    val audioRoute: AudioRoute = AudioRoute.EARPIECE,
    val elapsedSeconds: Long = 0L,
    val isMicYielded: Boolean = false,
    val isMicManuallyPaused: Boolean = false,
    val activeFormat: AudioFormatSpec = AudioFormatSpec.AMR_NB,
    val waveformSamples: List<Float> = List(CallSessionStore.WAVEFORM_BAR_COUNT) { 0f },
    val lastOutcome: LastCallOutcome? = null,
    val savedFilesVersion: Int = 0,
)

object CallSessionStore {
    const val WAVEFORM_BAR_COUNT = 28

    private val _state = MutableStateFlow(CallSessionSnapshot())
    val state: StateFlow<CallSessionSnapshot> = _state.asStateFlow()

    internal fun update(transform: (CallSessionSnapshot) -> CallSessionSnapshot) {
        _state.update(transform)
    }

    fun setRetentionPolicy(policy: RetentionPolicy) {
        _state.update { it.copy(retentionPolicy = policy) }
    }

    fun setAudioRoute(route: AudioRoute) {
        _state.update { it.copy(audioRoute = route) }
    }

    fun postError(message: String) {
        _state.update { it.copy(lastOutcome = LastCallOutcome.Error(message)) }
    }
}

/**
 * Foreground service owning the simulated call session.
 *
 * To actually coexist with apps like Wispr Flow (which refuse to record if another app holds
 * an open MediaRecorder or MODE_IN_COMMUNICATION), this service genuinely STOPS & RELEASES
 * both MediaRecorder and MODE_IN_COMMUNICATION whenever:
 *  - MonoCall moves to the background (ACTION_RELEASE_MIC), OR
 *  - The user manually taps RELEASE MIC (e.g., before invoking a floating overlay).
 *
 * The call timer and ongoing notification stay alive the whole time, and recording + routing
 * resume automatically when returning to MonoCall (unless manually paused).
 */
class CallForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var recorder: LocalAudioRecorder
    private lateinit var routeController: AudioRouteController
    private lateinit var notificationManager: NotificationManager

    private var timerJob: Job? = null
    private var waveformJob: Job? = null
    private var callStartElapsedRealtime: Long = 0L
    private var isSessionActive: Boolean = false
    private var isMicOpen: Boolean = false
    private var isAppInForeground: Boolean = true
    private var isManuallyPaused: Boolean = false
    private var lastNotifiedSecond: Long = -1L
    private var lastNotifiedReleased: Boolean = false

    // All valid audio segment files created during the current call session.
    private val sessionSegments = mutableListOf<File>()

    override fun onCreate() {
        super.onCreate()
        recorder = LocalAudioRecorder(applicationContext)
        routeController = AudioRouteController(applicationContext)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_CALL -> {
                val routeName = intent.getStringExtra(EXTRA_AUDIO_ROUTE)
                val retentionName = intent.getStringExtra(EXTRA_RETENTION_POLICY)
                val route = AudioRoute.entries.firstOrNull { it.name == routeName }
                    ?: CallSessionStore.state.value.audioRoute
                val retention = RetentionPolicy.entries.firstOrNull { it.name == retentionName }
                    ?: CallSessionStore.state.value.retentionPolicy
                startCallSession(route, retention)
            }
            ACTION_UPDATE_ROUTE -> {
                val routeName = intent.getStringExtra(EXTRA_AUDIO_ROUTE)
                val route = AudioRoute.entries.firstOrNull { it.name == routeName }
                if (route != null) {
                    CallSessionStore.setAudioRoute(route)
                    if (isSessionActive && isMicOpen) {
                        routeController.applyRoute(route)
                    }
                }
            }
            ACTION_SET_FOREGROUND -> {
                isAppInForeground = intent.getBooleanExtra(EXTRA_IN_FOREGROUND, true)
                if (isSessionActive) {
                    if (isAppInForeground && !isManuallyPaused) {
                        acquireMicAndRoute()
                    } else if (!isAppInForeground) {
                        releaseMicAndRoute()
                    }
                }
            }
            ACTION_TOGGLE_MANUAL_PAUSE -> {
                if (isSessionActive) {
                    if (isMicOpen) {
                        isManuallyPaused = true
                        releaseMicAndRoute()
                    } else {
                        isManuallyPaused = false
                        if (isAppInForeground) {
                            acquireMicAndRoute()
                        }
                    }
                    CallSessionStore.update { it.copy(isMicManuallyPaused = isManuallyPaused) }
                }
            }
            ACTION_END_CALL -> {
                endCallSession()
            }
        }
        return START_NOT_STICKY
    }

    private fun startCallSession(route: AudioRoute, retention: RetentionPolicy) {
        if (isSessionActive) return

        sessionSegments.clear()
        isAppInForeground = true
        isManuallyPaused = false
        CallSessionStore.setAudioRoute(route)
        CallSessionStore.setRetentionPolicy(retention)

        val initialNotification = buildNotification(elapsedSeconds = 0L, isMicReleased = false)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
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
                        "${getString(R.string.error_recorder_start)} (FGS: $detail)",
                    ),
                )
            }
            stopSelf()
            return
        }

        val acquired = acquireMicAndRouteInternal(route)
        if (!acquired.first) {
            routeController.restoreDefaultAudioMode()
            CallSessionStore.update {
                it.copy(
                    phase = CallPhase.IDLE,
                    isMicYielded = false,
                    isMicManuallyPaused = false,
                    lastOutcome = LastCallOutcome.Error(
                        "${getString(R.string.error_recorder_start)} (${acquired.second})",
                    ),
                )
            }
            stopForegroundAndSelf()
            return
        }

        isSessionActive = true
        callStartElapsedRealtime = SystemClock.elapsedRealtime()
        lastNotifiedSecond = 0L
        lastNotifiedReleased = false

        CallSessionStore.update {
            it.copy(
                phase = CallPhase.ACTIVE,
                elapsedSeconds = 0L,
                isMicYielded = false,
                isMicManuallyPaused = false,
                waveformSamples = List(CallSessionStore.WAVEFORM_BAR_COUNT) { 0f },
                lastOutcome = null,
            )
        }

        startMeters()
    }

    private fun acquireMicAndRoute() {
        if (!isSessionActive || isMicOpen) return
        val result = acquireMicAndRouteInternal(CallSessionStore.state.value.audioRoute)
        if (result.first) {
            CallSessionStore.update { it.copy(isMicYielded = false) }
            refreshNotificationIfNeeded(force = true)
        } else {
            // Keep call timer alive and show released state if mic couldn't be reclaimed yet.
            routeController.restoreDefaultAudioMode()
            CallSessionStore.update { it.copy(isMicYielded = true) }
            refreshNotificationIfNeeded(force = true)
        }
    }

    private fun acquireMicAndRouteInternal(route: AudioRoute): Pair<Boolean, String> {
        routeController.enterCallAudioMode(route)
        val result = recorder.startRecording(
            onSilencedChanged = { silenced ->
                if (!isSessionActive || !isMicOpen) return@startRecording
                // If another app preempts our stream even while we're visible, genuinely release
                // both MediaRecorder and MODE_IN_COMMUNICATION so it can record cleanly.
                if (silenced) {
                    serviceScope.launch {
                        if (isSessionActive && isMicOpen) {
                            releaseMicAndRoute()
                        }
                    }
                }
            },
        )
        return if (result.isSuccess) {
            isMicOpen = true
            val format = result.getOrDefault(AudioFormatSpec.AMR_NB)
            CallSessionStore.update { it.copy(activeFormat = format, isMicYielded = false) }
            true to ""
        } else {
            isMicOpen = false
            routeController.restoreDefaultAudioMode()
            val err = result.exceptionOrNull()
            val detail = err?.message?.take(80) ?: err?.javaClass?.simpleName ?: "unknown"
            false to detail
        }
    }

    /**
     * Truly stops and releases MediaRecorder AND restores AudioManager.MODE_NORMAL so
     * Wispr Flow / other voice apps see NO active recording or call mode.
     */
    private fun releaseMicAndRoute() {
        if (isMicOpen) {
            isMicOpen = false
            val segmentResult = recorder.stopRecording()
            if (segmentResult.succeeded && segmentResult.file != null) {
                sessionSegments.add(segmentResult.file)
            }
        }
        routeController.restoreDefaultAudioMode()
        CallSessionStore.update {
            it.copy(
                isMicYielded = true,
                waveformSamples = List(CallSessionStore.WAVEFORM_BAR_COUNT) { 0f },
            )
        }
        refreshNotificationIfNeeded(force = true)
    }

    private fun endCallSession() {
        if (!isSessionActive) {
            stopForegroundAndSelf()
            return
        }
        isSessionActive = false
        stopMeters()

        val finalElapsedSeconds = ((SystemClock.elapsedRealtime() - callStartElapsedRealtime) / 1000L)
            .coerceAtLeast(CallSessionStore.state.value.elapsedSeconds)
        val formattedDuration = formatDuration(finalElapsedSeconds)
        val policy = CallSessionStore.state.value.retentionPolicy

        if (isMicOpen) {
            isMicOpen = false
            val finalSegment = recorder.stopRecording()
            if (finalSegment.succeeded && finalSegment.file != null) {
                sessionSegments.add(finalSegment.file)
            }
        }
        routeController.restoreDefaultAudioMode()

        val existingSegments = sessionSegments.filter { it.exists() && it.length() > 0L }
        val outcome: LastCallOutcome = when {
            existingSegments.isEmpty() -> {
                LastCallOutcome.Deleted(durationFormatted = formattedDuration)
            }
            policy == RetentionPolicy.AUTO_DELETE -> {
                existingSegments.forEach { it.delete() }
                LastCallOutcome.Deleted(durationFormatted = formattedDuration)
            }
            else -> {
                val totalBytes = existingSegments.sumOf { it.length() }
                LastCallOutcome.Saved(
                    durationFormatted = formattedDuration,
                    sizeFormatted = formatBytes(totalBytes),
                    fileName = if (existingSegments.size == 1) {
                        existingSegments.first().name
                    } else {
                        "${existingSegments.size} segments"
                    },
                )
            }
        }
        sessionSegments.clear()
        isManuallyPaused = false

        CallSessionStore.update {
            it.copy(
                phase = CallPhase.IDLE,
                elapsedSeconds = 0L,
                isMicYielded = false,
                isMicManuallyPaused = false,
                waveformSamples = List(CallSessionStore.WAVEFORM_BAR_COUNT) { 0f },
                lastOutcome = outcome,
                savedFilesVersion = it.savedFilesVersion + 1,
            )
        }

        stopForegroundAndSelf()
    }

    private fun startMeters() {
        stopMeters()

        timerJob = serviceScope.launch {
            while (isActive && isSessionActive) {
                val elapsed = (SystemClock.elapsedRealtime() - callStartElapsedRealtime) / 1000L
                CallSessionStore.update { it.copy(elapsedSeconds = elapsed) }
                refreshNotificationIfNeeded(force = false)
                delay(250L)
            }
        }

        waveformJob = serviceScope.launch {
            val buffer = ArrayDeque<Float>(CallSessionStore.WAVEFORM_BAR_COUNT)
            repeat(CallSessionStore.WAVEFORM_BAR_COUNT) { buffer.addLast(0f) }

            while (isActive && isSessionActive) {
                val sample = if (isMicOpen) recorder.sampleAmplitudeNormalized() else 0f
                if (buffer.size >= CallSessionStore.WAVEFORM_BAR_COUNT) {
                    buffer.removeFirst()
                }
                buffer.addLast(sample)
                CallSessionStore.update { it.copy(waveformSamples = buffer.toList()) }
                delay(WAVEFORM_INTERVAL_MS)
            }
        }
    }

    private fun stopMeters() {
        timerJob?.cancel()
        timerJob = null
        waveformJob?.cancel()
        waveformJob = null
    }

    private fun refreshNotificationIfNeeded(force: Boolean) {
        val state = CallSessionStore.state.value
        val sec = state.elapsedSeconds
        val released = state.isMicYielded
        if (!force && sec == lastNotifiedSecond && released == lastNotifiedReleased) return
        lastNotifiedSecond = sec
        lastNotifiedReleased = released
        notificationManager.notify(NOTIFICATION_ID, buildNotification(sec, released))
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

    private fun buildNotification(elapsedSeconds: Long, isMicReleased: Boolean): Notification {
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
            if (isMicReleased) R.string.notif_text_yielded else R.string.notif_text_recording,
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
        stopMeters()
        if (isSessionActive) {
            isSessionActive = false
            if (isMicOpen) {
                isMicOpen = false
                recorder.stopRecording()
            }
            routeController.restoreDefaultAudioMode()
        }
        recorder.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "monocall_active_call"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START_CALL = "com.example.action.START_CALL"
        const val ACTION_END_CALL = "com.example.action.END_CALL"
        const val ACTION_UPDATE_ROUTE = "com.example.action.UPDATE_ROUTE"
        const val ACTION_SET_FOREGROUND = "com.example.action.SET_FOREGROUND"
        const val ACTION_TOGGLE_MANUAL_PAUSE = "com.example.action.TOGGLE_MANUAL_PAUSE"

        const val EXTRA_AUDIO_ROUTE = "extra_audio_route"
        const val EXTRA_RETENTION_POLICY = "extra_retention_policy"
        const val EXTRA_IN_FOREGROUND = "extra_in_foreground"

        private const val WAVEFORM_INTERVAL_MS = 65L

        fun createStartIntent(
            context: Context,
            route: AudioRoute,
            retention: RetentionPolicy,
        ): Intent = Intent(context, CallForegroundService::class.java).apply {
            action = ACTION_START_CALL
            putExtra(EXTRA_AUDIO_ROUTE, route.name)
            putExtra(EXTRA_RETENTION_POLICY, retention.name)
        }

        fun createUpdateRouteIntent(
            context: Context,
            route: AudioRoute,
        ): Intent = Intent(context, CallForegroundService::class.java).apply {
            action = ACTION_UPDATE_ROUTE
            putExtra(EXTRA_AUDIO_ROUTE, route.name)
        }

        fun createSetForegroundIntent(
            context: Context,
            inForeground: Boolean,
        ): Intent = Intent(context, CallForegroundService::class.java).apply {
            action = ACTION_SET_FOREGROUND
            putExtra(EXTRA_IN_FOREGROUND, inForeground)
        }

        fun createToggleManualPauseIntent(context: Context): Intent =
            Intent(context, CallForegroundService::class.java).apply {
                action = ACTION_TOGGLE_MANUAL_PAUSE
            }

        fun createEndIntent(context: Context): Intent =
            Intent(context, CallForegroundService::class.java).apply {
                action = ACTION_END_CALL
            }
    }
}
