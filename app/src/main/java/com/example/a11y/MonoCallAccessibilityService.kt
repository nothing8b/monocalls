package com.example.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.example.audio.OverrideOwner
import com.example.audio.SpeakerOverrideEngine
import com.example.data.AudioModeOption
import com.example.service.CallSessionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AutoKeyboardTelemetry(
    val isServiceConnected: Boolean = false,
    val isKeyboardVisible: Boolean = false,
    val windowCount: Int = 0,
)

/**
 * Watches only for on-screen keyboard (IME) window presence via AccessibilityWindowInfo.
 * Note: Android requires canRetrieveWindowContent="true" in XML for getWindows() to return
 * anything other than an empty list; this service NEVER reads node content, text, or mic audio.
 *
 * When the keyboard opens, activates SpeakerOverrideEngine directly in-process (zero
 * focus theft, zero foreground-service launch block on Android 14+). When the keyboard
 * closes, waits the user-selected delay (1s, 2s, or 3s) before releasing the override.
 */
class MonoCallAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var isKeyboardVisible: Boolean = false

    private val delayedStopRunnable = Runnable {
        if (!isKeyboardVisible) {
            SpeakerOverrideEngine.stop(
                context = this,
                requestingOwner = OverrideOwner.AUTO_KEYBOARD,
            )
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
            if (!isKeyboardVisible) return
            SpeakerOverrideEngine.reinforceRouteIfNeeded(this@MonoCallAccessibilityService)
            handler.postDelayed(this, REINFORCE_INTERVAL_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Reinforce the interactive-windows flag at runtime in case an OEM skipped it on upgrade.
        serviceInfo?.let { info ->
            val desiredFlags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            if (desiredFlags != info.flags) {
                info.flags = desiredFlags
                serviceInfo = info
            }
        }
        _telemetry.value = _telemetry.value.copy(isServiceConnected = true)
        checkKeyboardState()
        scheduleRechecks()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        checkKeyboardState()
        // Re-check after IME open/close animations settle so snapshots aren't stale.
        scheduleRechecks()
    }

    override fun onInterrupt() {
        // Required override; no audio/TTS output to interrupt.
    }

    private fun scheduleRechecks() {
        handler.removeCallbacks(delayedRecheckRunnable)
        handler.removeCallbacks(lateRecheckRunnable)
        handler.postDelayed(delayedRecheckRunnable, RECHECK_SHORT_MS)
        handler.postDelayed(lateRecheckRunnable, RECHECK_LATE_MS)
    }

    private fun checkKeyboardState() {
        val snapshotWindows = readWindowsSafely()
        val windowCount = snapshotWindows.size
        val visibleNow = hasVisibleImeWindow(snapshotWindows)

        _telemetry.value = AutoKeyboardTelemetry(
            isServiceConnected = true,
            isKeyboardVisible = visibleNow,
            windowCount = windowCount,
        )

        if (visibleNow == isKeyboardVisible) return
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
            handler.removeCallbacks(reinforceRouteRunnable)
            handler.postDelayed(reinforceRouteRunnable, REINFORCE_INTERVAL_MS)
        } else {
            handler.removeCallbacks(reinforceRouteRunnable)
            val delayMillis = getStopDelaySeconds(this).coerceIn(1, 3) * 1000L
            handler.removeCallbacks(delayedStopRunnable)
            handler.postDelayed(delayedStopRunnable, delayMillis)
        }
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
        handler.removeCallbacks(delayedStopRunnable)
        handler.removeCallbacks(delayedRecheckRunnable)
        handler.removeCallbacks(lateRecheckRunnable)
        handler.removeCallbacks(reinforceRouteRunnable)
        _telemetry.value = AutoKeyboardTelemetry(
            isServiceConnected = false,
            isKeyboardVisible = false,
            windowCount = 0,
        )
        SpeakerOverrideEngine.stop(
            context = this,
            requestingOwner = OverrideOwner.AUTO_KEYBOARD,
        )
        super.onDestroy()
    }

    companion object {
        private const val PREFS_NAME = "monocall_prefs"
        private const val KEY_STOP_DELAY_SECONDS = "auto_kb_stop_delay_seconds"
        private const val DEFAULT_DELAY_SECONDS = 2
        private const val MIN_IME_HEIGHT_PX = 40
        private const val RECHECK_SHORT_MS = 160L
        private const val RECHECK_LATE_MS = 420L
        private const val REINFORCE_INTERVAL_MS = 1000L

        private val _telemetry = MutableStateFlow(AutoKeyboardTelemetry())
        val telemetry: StateFlow<AutoKeyboardTelemetry> = _telemetry.asStateFlow()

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
