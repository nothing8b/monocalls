package com.example.a11y

import android.accessibilityservice.AccessibilityService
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

/**
 * Watches only for on-screen keyboard (IME) window presence via AccessibilityWindowInfo.
 * Does NOT read screen text content and does NOT access the microphone.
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

    override fun onServiceConnected() {
        super.onServiceConnected()
        checkKeyboardState()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        checkKeyboardState()
    }

    override fun onInterrupt() {
        // Required override; no audio/TTS output to interrupt.
    }

    private fun checkKeyboardState() {
        val visibleNow = isImeWindowVisible()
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
        } else {
            val delayMillis = getStopDelaySeconds(this).coerceIn(1, 3) * 1000L
            handler.removeCallbacks(delayedStopRunnable)
            handler.postDelayed(delayedStopRunnable, delayMillis)
        }
    }

    private fun isImeWindowVisible(): Boolean {
        return try {
            val bounds = Rect()
            windows.any { window ->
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
        private const val MIN_IME_HEIGHT_PX = 100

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
