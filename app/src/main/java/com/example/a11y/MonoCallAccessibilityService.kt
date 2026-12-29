package com.example.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.example.audio.OverrideOwner
import com.example.audio.SpeakerOverrideEngine
import com.example.data.AudioModeOption
import com.example.data.AutoTriggerMode
import com.example.service.CallSessionStore
import com.example.tile.MonoCallTileService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AutoKeyboardTelemetry(
    val isServiceConnected: Boolean = false,
    val isKeyboardVisible: Boolean = false,
    val isExternalRecordingActive: Boolean = false,
    val isMicHoldActive: Boolean = false,
    val windowCount: Int = 0,
)

/**
 * Watches only for on-screen keyboard (IME) window presence via AccessibilityWindowInfo
 * and passive system recording state via AudioManager.AudioRecordingCallback.
 * Note: Android requires canRetrieveWindowContent="true" in XML for getWindows() to return
 * anything other than an empty list; this service NEVER reads node content, text, or mic audio.
 *
 * Behavior:
 *  - Keyboard opens (while armed) -> starts SpeakerOverrideEngine (AUTO_KEYBOARD).
 *  - Keyboard closes while an external mic recording (e.g. Wispr Flow) is still active ->
 *    HOLDS the existing override open until the recording stops.
 *  - Once both keyboard is closed and recording stops -> waits stop delay (1-3s), then stops.
 *  - External recording alone (without opening the keyboard first) never starts MonoCall.
 */
class MonoCallAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var audioManager: AudioManager? = null
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null

    private var isKeyboardVisible: Boolean = false
    private var isExternalRecordingActive: Boolean = false
    private var lastWindowCount: Int = 0

    private val delayedStopRunnable = Runnable {
        if (!isKeyboardModeActive()) {
            stopAutoOverride()
            return@Runnable
        }
        // Re-read live recording state right before tearing down so a still-running
        // dictation session isn't cut off by a stale callback.
        val liveRecording = readExternalRecordingActive()
        isExternalRecordingActive = liveRecording
        if (isKeyboardVisible || (liveRecording && isAutoOverrideActive())) {
            publishTelemetry()
            ensureHeartbeatRunning()
        } else {
            stopAutoOverride()
        }
    }

    private val delayedRecheckRunnable = Runnable {
        checkKeyboardState()
    }

    private val lateRecheckRunnable = Runnable {
        checkKeyboardState()
    }

    private val reinforceRouteRunnable = object : Runnable {
        override fun run() {
            if (!isKeyboardModeActive() || !isAutoOverrideActive()) {
                return
            }
            val liveRecording = readExternalRecordingActive()
            if (liveRecording != isExternalRecordingActive) {
                isExternalRecordingActive = liveRecording
                handleHoldStateChanged()
            }
            if (!isAutoOverrideActive()) return
            SpeakerOverrideEngine.reinforceRouteIfNeeded(this@MonoCallAccessibilityService)
            publishTelemetry()
            handler.postDelayed(this, REINFORCE_INTERVAL_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        // Reinforce the interactive-windows flag at runtime in case an OEM skipped it on upgrade.
        serviceInfo?.let { info ->
            val desiredFlags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            if (desiredFlags != info.flags) {
                info.flags = desiredFlags
                serviceInfo = info
            }
        }
        registerRecordingMonitor()
        _detectionEnabled.value = isDetectionEnabled(this)
        _triggerMode.value = getTriggerMode(this)
        isExternalRecordingActive = readExternalRecordingActive()
        publishTelemetry()
        MonoCallTileService.requestUpdate(this)
        if (isKeyboardModeActive()) {
            checkKeyboardState()
            scheduleRechecks()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isKeyboardModeActive()) return
        checkKeyboardState()
        // Re-check after IME open/close animations settle so snapshots aren't stale.
        scheduleRechecks()
    }

    override fun onInterrupt() {
        // Required override; no audio/TTS output to interrupt.
    }

    private fun registerRecordingMonitor() {
        val manager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        audioManager = manager
        unregisterRecordingMonitor()

        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                val activeNow = hasUnsilencedRecording(configs)
                if (activeNow == isExternalRecordingActive) return
                isExternalRecordingActive = activeNow
                handleHoldStateChanged()
            }
        }
        try {
            manager.registerAudioRecordingCallback(callback, handler)
            recordingCallback = callback
        } catch (_: RuntimeException) {
            recordingCallback = null
        }
    }

    private fun unregisterRecordingMonitor() {
        val callback = recordingCallback ?: return
        recordingCallback = null
        try {
            audioManager?.unregisterAudioRecordingCallback(callback)
        } catch (_: RuntimeException) {
            // Ignore teardown failure
        }
    }

    private fun readExternalRecordingActive(): Boolean {
        val manager = audioManager ?: return false
        return try {
            hasUnsilencedRecording(manager.activeRecordingConfigurations)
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

    private fun isAutoOverrideActive(): Boolean {
        return SpeakerOverrideEngine.currentOwner == OverrideOwner.AUTO_KEYBOARD
    }

    private fun isKeyboardModeActive(): Boolean {
        return isDetectionEnabled(this) && getTriggerMode(this) == AutoTriggerMode.KEYBOARD
    }

    private fun handleDetectionToggled(enabled: Boolean) {
        handler.removeCallbacks(delayedStopRunnable)
        handler.removeCallbacks(delayedRecheckRunnable)
        handler.removeCallbacks(lateRecheckRunnable)
        handler.removeCallbacks(reinforceRouteRunnable)

        if (enabled && getTriggerMode(this) == AutoTriggerMode.KEYBOARD) {
            // Force a fresh evaluation so an already-open keyboard engages right away.
            isKeyboardVisible = false
            isExternalRecordingActive = readExternalRecordingActive()
            checkKeyboardState()
            scheduleRechecks()
        } else {
            isKeyboardVisible = false
            stopAutoOverride()
            publishTelemetry()
        }
    }

    private fun handleHoldStateChanged() {
        if (!isKeyboardModeActive()) {
            publishTelemetry()
            return
        }
        if (isKeyboardVisible) {
            handler.removeCallbacks(delayedStopRunnable)
            publishTelemetry()
            return
        }
        if (isAutoOverrideActive()) {
            if (isExternalRecordingActive) {
                // Keep override running while Wispr Flow (or another recorder) is still active.
                handler.removeCallbacks(delayedStopRunnable)
                ensureHeartbeatRunning()
            } else {
                scheduleDelayedStop()
            }
        }
        publishTelemetry()
    }

    private fun scheduleRechecks() {
        handler.removeCallbacks(delayedRecheckRunnable)
        handler.removeCallbacks(lateRecheckRunnable)
        handler.postDelayed(delayedRecheckRunnable, RECHECK_SHORT_MS)
        handler.postDelayed(lateRecheckRunnable, RECHECK_LATE_MS)
    }

    private fun scheduleDelayedStop() {
        val delayMillis = getStopDelaySeconds(this).coerceIn(1, 3) * 1000L
        handler.removeCallbacks(delayedStopRunnable)
        handler.postDelayed(delayedStopRunnable, delayMillis)
    }

    private fun ensureHeartbeatRunning() {
        handler.removeCallbacks(reinforceRouteRunnable)
        handler.postDelayed(reinforceRouteRunnable, REINFORCE_INTERVAL_MS)
    }

    private fun stopAutoOverride() {
        handler.removeCallbacks(reinforceRouteRunnable)
        SpeakerOverrideEngine.stop(
            context = this,
            requestingOwner = OverrideOwner.AUTO_KEYBOARD,
        )
        publishTelemetry()
    }

    private fun checkKeyboardState() {
        if (!isKeyboardModeActive()) return

        val snapshotWindows = readWindowsSafely()
        lastWindowCount = snapshotWindows.size
        val visibleNow = hasVisibleImeWindow(snapshotWindows)
        val liveRecording = readExternalRecordingActive()
        isExternalRecordingActive = liveRecording

        if (visibleNow == isKeyboardVisible) {
            publishTelemetry()
            return
        }
        isKeyboardVisible = visibleNow

        if (visibleNow) {
            handler.removeCallbacks(delayedStopRunnable)
            val snapshot = CallSessionStore.state.value
            // Respect user's STANDARD mode choice if selected.
            if (snapshot.audioMode == AudioModeOption.COMMUNICATION) {
                SpeakerOverrideEngine.start(
                    context = this,
                    owner = OverrideOwner.AUTO_KEYBOARD,
                    mode = snapshot.audioMode,
                    route = snapshot.audioRoute,
                )
            }
            ensureHeartbeatRunning()
        } else {
            if (liveRecording && isAutoOverrideActive()) {
                // Hold the override open until the active recording session finishes.
                handler.removeCallbacks(delayedStopRunnable)
                ensureHeartbeatRunning()
            } else {
                scheduleDelayedStop()
            }
        }
        publishTelemetry()
    }

    private fun publishTelemetry() {
        val holding = !isKeyboardVisible && isExternalRecordingActive && isAutoOverrideActive()
        _telemetry.value = AutoKeyboardTelemetry(
            isServiceConnected = true,
            isKeyboardVisible = isKeyboardVisible,
            isExternalRecordingActive = isExternalRecordingActive,
            isMicHoldActive = holding,
            windowCount = lastWindowCount,
        )
    }

    private fun readWindowsSafely(): List<AccessibilityWindowInfo> {
        return try {
            windows ?: emptyList()
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    private fun hasVisibleImeWindow(windowList: List<AccessibilityWindowInfo>): Boolean {
        return try {
            val bounds = Rect()
            windowList.any { window ->
                window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && run {
                    window.getBoundsInScreen(bounds)
                    bounds.width() > 0 && bounds.height() > MIN_IME_HEIGHT_PX
                }
            }
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        unregisterRecordingMonitor()
        handler.removeCallbacks(delayedStopRunnable)
        handler.removeCallbacks(delayedRecheckRunnable)
        handler.removeCallbacks(lateRecheckRunnable)
        handler.removeCallbacks(reinforceRouteRunnable)
        _telemetry.value = AutoKeyboardTelemetry()
        SpeakerOverrideEngine.stop(
            context = this,
            requestingOwner = OverrideOwner.AUTO_KEYBOARD,
        )
        MonoCallTileService.requestUpdate(this)
        super.onDestroy()
    }

    companion object {
        private const val PREFS_NAME = "monocall_prefs"
        private const val KEY_STOP_DELAY_SECONDS = "auto_kb_stop_delay_seconds"
        private const val KEY_DETECTION_ENABLED = "auto_kb_detection_enabled"
        private const val KEY_TRIGGER_MODE = "auto_trigger_mode"
        private const val DEFAULT_DELAY_SECONDS = 2
        private const val MIN_IME_HEIGHT_PX = 40
        private const val RECHECK_SHORT_MS = 160L
        private const val RECHECK_LATE_MS = 420L
        private const val REINFORCE_INTERVAL_MS = 1000L

        @Volatile
        private var activeInstance: MonoCallAccessibilityService? = null

        private val _telemetry = MutableStateFlow(AutoKeyboardTelemetry())
        val telemetry: StateFlow<AutoKeyboardTelemetry> = _telemetry.asStateFlow()

        private val _detectionEnabled = MutableStateFlow(true)
        val detectionEnabledFlow: StateFlow<Boolean> = _detectionEnabled.asStateFlow()

        private val _triggerMode = MutableStateFlow(AutoTriggerMode.KEYBOARD)
        val triggerModeFlow: StateFlow<AutoTriggerMode> = _triggerMode.asStateFlow()

        fun getTriggerMode(context: Context): AutoTriggerMode {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_TRIGGER_MODE, AutoTriggerMode.KEYBOARD.name)
            return AutoTriggerMode.entries.firstOrNull { it.name == raw } ?: AutoTriggerMode.KEYBOARD
        }

        fun setTriggerMode(context: Context, mode: AutoTriggerMode) {
            val appContext = context.applicationContext
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TRIGGER_MODE, mode.name)
                .apply()
            _triggerMode.value = mode

            val instance = activeInstance
            if (instance != null) {
                val shouldRunKeyboard = isDetectionEnabled(appContext) && mode == AutoTriggerMode.KEYBOARD
                instance.handler.post { instance.handleDetectionToggled(shouldRunKeyboard) }
            } else if (mode != AutoTriggerMode.KEYBOARD) {
                SpeakerOverrideEngine.stop(
                    context = appContext,
                    requestingOwner = OverrideOwner.AUTO_KEYBOARD,
                )
            }
            MonoCallTileService.requestUpdate(appContext)
        }

        fun isDetectionEnabled(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getBoolean(KEY_DETECTION_ENABLED, true)
        }

        fun setDetectionEnabled(context: Context, enabled: Boolean) {
            val appContext = context.applicationContext
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_DETECTION_ENABLED, enabled)
                .apply()
            _detectionEnabled.value = enabled

            val instance = activeInstance
            if (instance != null) {
                instance.handler.post { instance.handleDetectionToggled(enabled) }
            } else if (!enabled) {
                SpeakerOverrideEngine.stop(
                    context = appContext,
                    requestingOwner = OverrideOwner.AUTO_KEYBOARD,
                )
            }
            MonoCallTileService.requestUpdate(appContext)
        }

        fun getStopDelaySeconds(context: Context): Int {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getInt(KEY_STOP_DELAY_SECONDS, DEFAULT_DELAY_SECONDS).coerceIn(1, 3)
        }

        fun setStopDelaySeconds(context: Context, seconds: Int) {
            val clamped = seconds.coerceIn(1, 3)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_STOP_DELAY_SECONDS, clamped)
                .apply()
        }

        fun isServiceEnabled(context: Context): Boolean {
            return try {
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ) ?: return false
                val expected = ComponentName(context, MonoCallAccessibilityService::class.java)
                enabled.split(':').any { raw ->
                    val parsed = ComponentName.unflattenFromString(raw)
                    parsed == expected
                }
            } catch (_: RuntimeException) {
                false
            }
        }
    }
}
