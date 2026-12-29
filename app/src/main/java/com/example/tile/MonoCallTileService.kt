package com.example.tile

import android.app.Activity
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.example.R
import com.example.a11y.MonoCallAccessibilityService
import com.example.data.AudioModeOption
import com.example.data.AudioRoute
import com.example.data.AutoTriggerMode
import com.example.service.CallSessionStore
import com.example.service.MicTriggerService

/**
 * Quick Settings tile toggling the selected Auto-Trigger mode ON/OFF from the shade:
 * - KEYBOARD mode: arms/pauses Accessibility keyboard detection (opens Settings if not granted).
 * - MIC_ONLY mode: starts/stops MicTriggerService (uses invisible trampoline Activity on API 31+
 *   to satisfy foreground-service launch rules cleanly when resuming from the shade).
 */
class MonoCallTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileUi()
    }

    override fun onClick() {
        super.onClick()
        val action: () -> Unit = { toggleAutoTrigger() }
        if (isLocked) {
            unlockAndRun(action)
        } else {
            action()
        }
    }

    private fun toggleAutoTrigger() {
        val mode = MonoCallAccessibilityService.getTriggerMode(this)
        if (mode == AutoTriggerMode.MIC_ONLY) {
            toggleMicOnlyWatcher()
        } else {
            toggleKeyboardDetection()
        }
    }

    private fun toggleMicOnlyWatcher() {
        val currentlyArmed = MonoCallAccessibilityService.isDetectionEnabled(this)
        val nextArmed = !currentlyArmed
        MonoCallAccessibilityService.setDetectionEnabled(this, nextArmed)

        if (nextArmed) {
            launchTrampoline(ACTION_START_MIC_WATCHER)
        } else {
            try {
                startService(MicTriggerService.createStopIntent(this))
            } catch (_: RuntimeException) {
                // Ignore if service already stopped
            }
        }
        updateTile(
            triggerMode = AutoTriggerMode.MIC_ONLY,
            osServiceEnabled = true,
            detectionEnabled = nextArmed,
        )
    }

    private fun toggleKeyboardDetection() {
        val osServiceEnabled = MonoCallAccessibilityService.isServiceEnabled(this)
        if (!osServiceEnabled) {
            launchTrampoline(ACTION_OPEN_ACCESSIBILITY)
            updateTile(
                triggerMode = AutoTriggerMode.KEYBOARD,
                osServiceEnabled = false,
                detectionEnabled = false,
            )
            return
        }

        val currentlyArmed = MonoCallAccessibilityService.isDetectionEnabled(this)
        val nextArmed = !currentlyArmed
        MonoCallAccessibilityService.setDetectionEnabled(this, nextArmed)
        updateTile(
            triggerMode = AutoTriggerMode.KEYBOARD,
            osServiceEnabled = true,
            detectionEnabled = nextArmed,
        )
    }

    private fun launchTrampoline(trampolineAction: String) {
        if (trampolineAction == ACTION_START_MIC_WATCHER && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            ContextCompat.startForegroundService(this, MicTriggerService.createStartIntent(this))
            return
        }
        val launchIntent = Intent(this, TileToggleActivity::class.java).apply {
            action = trampolineAction
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    if (trampolineAction == ACTION_START_MIC_WATCHER) REQUEST_CODE_TILE_MIC else REQUEST_CODE_TILE_A11Y,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pendingIntent)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launchIntent)
            }
        } catch (_: RuntimeException) {
            // Ignore if system refuses trampoline launch from tile
        }
    }

    private fun syncTileUi() {
        updateTile(
            triggerMode = MonoCallAccessibilityService.getTriggerMode(this),
            osServiceEnabled = MonoCallAccessibilityService.isServiceEnabled(this),
            detectionEnabled = MonoCallAccessibilityService.isDetectionEnabled(this),
        )
    }

    private fun updateTile(
        triggerMode: AutoTriggerMode,
        osServiceEnabled: Boolean,
        detectionEnabled: Boolean,
    ) {
        val tile = qsTile ?: return
        val snapshot = CallSessionStore.state.value

        tile.label = getString(R.string.tile_label)

        if (triggerMode == AutoTriggerMode.MIC_ONLY) {
            val isWatching = detectionEnabled
            val isActiveNow = isWatching && snapshot.isAutoMicActive
            tile.state = if (isWatching) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = when {
                    !isWatching -> getString(R.string.tile_subtitle_mic_off)
                    isActiveNow && snapshot.audioMode == AudioModeOption.STANDARD ->
                        getString(R.string.tile_subtitle_mic_standard)
                    isActiveNow && snapshot.audioRoute == AudioRoute.SPEAKER ->
                        getString(R.string.tile_subtitle_mic_speaker)
                    isActiveNow ->
                        getString(R.string.tile_subtitle_mic_earpiece)
                    else -> getString(R.string.tile_subtitle_mic_on)
                }
            }
        } else {
            val isAutoActiveNow = osServiceEnabled && detectionEnabled && snapshot.isAutoKeyboardActive
            tile.state = if (osServiceEnabled && detectionEnabled) {
                Tile.STATE_ACTIVE
            } else {
                Tile.STATE_INACTIVE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = when {
                    !osServiceEnabled -> getString(R.string.tile_subtitle_setup)
                    !detectionEnabled -> getString(R.string.tile_subtitle_auto_off)
                    isAutoActiveNow && snapshot.audioMode == AudioModeOption.STANDARD ->
                        getString(R.string.tile_subtitle_auto_standard)
                    isAutoActiveNow && snapshot.audioRoute == AudioRoute.SPEAKER ->
                        getString(R.string.tile_subtitle_auto_speaker)
                    isAutoActiveNow ->
                        getString(R.string.tile_subtitle_auto_earpiece)
                    else -> getString(R.string.tile_subtitle_auto_on)
                }
            }
        }
        tile.updateTile()
    }

    companion object {
        const val ACTION_OPEN_ACCESSIBILITY = "com.example.tile.OPEN_ACCESSIBILITY"
        const val ACTION_START_MIC_WATCHER = "com.example.tile.START_MIC_WATCHER"
        private const val REQUEST_CODE_TILE_A11Y = 2002
        private const val REQUEST_CODE_TILE_MIC = 2003

        fun requestUpdate(context: Context) {
            try {
                requestListeningState(
                    context,
                    ComponentName(context, MonoCallTileService::class.java),
                )
            } catch (_: RuntimeException) {
                // Ignore if tile isn't added or system rejects request
            }
        }
    }
}

/**
 * Invisible zero-UI trampoline Activity used when the Quick Settings tile needs to either
 * open Accessibility settings or start MicTriggerService on Android 12+.
 */
class TileToggleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        disableTransitions()
        super.onCreate(savedInstanceState)

        when (intent?.action) {
            MonoCallTileService.ACTION_START_MIC_WATCHER -> {
                ContextCompat.startForegroundService(
                    this,
                    MicTriggerService.createStartIntent(this),
                )
                MonoCallTileService.requestUpdate(this)
            }
            else -> {
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } catch (_: RuntimeException) {
                    // Ignore if system settings activity is unavailable
                }
            }
        }
        finish()
        disableTransitions()
    }

    private fun disableTransitions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
