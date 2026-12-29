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

data class CallSessionSnapshot(
    val phase: CallPhase = CallPhase.IDLE,
    val retentionPolicy: RetentionPolicy = RetentionPolicy.AUTO_DELETE,
    val audioRoute: AudioRoute = AudioRoute.EARPIECE,
    val elapsedSeconds: Long = 0L,
    val isMicYielded: Boolean = false,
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

    fun clearOutcome() {
        _state.update { it.copy(lastOutcome = null) }
    }

    fun postError(message: String) {
        _state.update { it.copy(lastOutcome = LastCallOutcome.Error(message)) }
    }
}

/**
 * Foreground service that keeps the simulated call, MODE_IN_COMMUNICATION audio routing,
 * elapsed timer, and low-bitrate local recording alive in the background.
 * Recording uses AudioSource.MIC with privacySensitive(false) and monitors isClientSilenced
 * so other voice tools (such as Wispr Flow) can preempt the mic while MODE_IN_COMMUNICATION
 * remains held and recording auto-resumes when the mic becomes free.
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
    private var lastNotifiedSecond: Long = -1L
    private var lastNotifiedYielded: Boolean = false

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
                    if (isSessionActive) {
                        routeController.applyRoute(route)
                    }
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

        CallSessionStore.setAudioRoute(route)
        CallSessionStore.setRetentionPolicy(retention)

        // Enter foreground immediately after startForegroundService() to satisfy Android 8+/14+ FGS rules.
        val initialNotification = buildNotification(elapsedSeconds = 0L, isMicYielded = false)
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

        // Always hold MODE_IN_COMMUNICATION for the entire simulated call (no aggressive audio focus).
        routeController.enterCallAudioMode(route)

        val result = recorder.startRecording(
            onSilencedChanged = { silenced ->
                if (!isSessionActive) return@startRecording
                CallSessionStore.update { it.copy(isMicYielded = silenced) }
                refreshNotificationIfNeeded(force = true)
            },
        )

        if (result.isFailure) {
            routeController.restoreDefaultAudioMode()
            val err = result.exceptionOrNull()
            val detail = err?.message?.take(80) ?: err?.javaClass?.simpleName ?: "unknown"
            CallSessionStore.update {
                it.copy(
                    phase = CallPhase.IDLE,
                    isMicYielded = false,
                    lastOutcome = LastCallOutcome.Error(
                        "${getString(R.string.error_recorder_start)} ($detail)",
                    ),
                )
            }
            stopForegroundAndSelf()
            return
        }

        val activeFormat = result.getOrDefault(AudioFormatSpec.AMR_NB)
        val initiallyYielded = recorder.isCurrentlySilenced()
        isSessionActive = true
        callStartElapsedRealtime = SystemClock.elapsedRealtime()
        lastNotifiedSecond = 0L
        lastNotifiedYielded = initiallyYielded

        CallSessionStore.update {
            it.copy(
                phase = CallPhase.ACTIVE,
                activeFormat = activeFormat,
                elapsedSeconds = 0L,
                isMicYielded = initiallyYielded,
                waveformSamples = List(CallSessionStore.WAVEFORM_BAR_COUNT) { 0f },
                lastOutcome = null,
            )
        }

        if (initiallyYielded) {
            refreshNotificationIfNeeded(force = true)
        }
        startMeters()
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

        val sessionResult = recorder.stopRecording()
        routeController.restoreDefaultAudioMode()

        val outcome: LastCallOutcome = when {
            !sessionResult.succeeded || sessionResult.file == null -> {
                sessionResult.file?.delete()
                LastCallOutcome.Error(getString(R.string.error_recorder_stop))
            }
            policy == RetentionPolicy.AUTO_DELETE -> {
                sessionResult.file.delete()
                LastCallOutcome.Deleted(durationFormatted = formattedDuration)
            }
            else -> {
                LastCallOutcome.Saved(
                    durationFormatted = formattedDuration,
                    sizeFormatted = formatBytes(sessionResult.file.length()),
                    fileName = sessionResult.file.name,
                )
            }
        }

        CallSessionStore.update {
            it.copy(
                phase = CallPhase.IDLE,
                elapsedSeconds = 0L,
                isMicYielded = false,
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
                val silenced = recorder.isCurrentlySilenced()
                CallSessionStore.update {
                    it.copy(
                        elapsedSeconds = elapsed,
                        isMicYielded = silenced,
                    )
                }
                refreshNotificationIfNeeded(force = false)
                delay(250L)
            }
        }

        waveformJob = serviceScope.launch {
            val buffer = ArrayDeque<Float>(CallSessionStore.WAVEFORM_BAR_COUNT)
            repeat(CallSessionStore.WAVEFORM_BAR_COUNT) { buffer.addLast(0f) }

            while (isActive && isSessionActive) {
                val sample = recorder.sampleAmplitudeNormalized()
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
        val yielded = state.isMicYielded
        if (!force && sec == lastNotifiedSecond && yielded == lastNotifiedYielded) return
        lastNotifiedSecond = sec
        lastNotifiedYielded = yielded
        notificationManager.notify(NOTIFICATION_ID, buildNotification(sec, yielded))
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

    private fun buildNotification(elapsedSeconds: Long, isMicYielded: Boolean): Notification {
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
            if (isMicYielded) R.string.notif_text_yielded else R.string.notif_text_recording,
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
            recorder.stopRecording()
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

        const val EXTRA_AUDIO_ROUTE = "extra_audio_route"
        const val EXTRA_RETENTION_POLICY = "extra_retention_policy"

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

        fun createEndIntent(context: Context): Intent =
            Intent(context, CallForegroundService::class.java).apply {
                action = ACTION_END_CALL
            }
    }
}
