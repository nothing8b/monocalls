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
import com.example.R
import com.example.a11y.MonoCallAccessibilityService
import com.example.data.AudioModeOption
import com.example.data.AudioRoute
import com.example.service.CallSessionStore

/**
 * Quick Settings tile repurposed to enable/pause Auto-Keyboard detection from the shade.
 *
 * - If Accessibility permission is already granted: toggles Auto-Keyboard detection ON/OFF
 *   instantly in-place with zero Activity launch or foreground-service overhead.
 * - If Accessibility permission is not yet granted: opens Accessibility settings cleanly
 *   so the user can enable MonoCall's service once.
 */
class MonoCallTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileUi()
    }

    override fun onClick() {
        super.onClick()
        val action: () -> Unit = { toggleAutoKeyboard() }
        if (isLocked) {
            unlockAndRun(action)
        } else {
            action()
        }
    }

    private fun toggleAutoKeyboard() {
        val osServiceEnabled = MonoCallAccessibilityService.isServiceEnabled(this)
        if (!osServiceEnabled) {
            // Guide the user straight to Accessibility settings so they can enable it once.
            openAccessibilitySettingsFromTile()
            updateTile(
                osServiceEnabled = false,
                detectionEnabled = false,
            )
            return
        }

        val currentlyArmed = MonoCallAccessibilityService.isDetectionEnabled(this)
        val nextArmed = !currentlyArmed
        MonoCallAccessibilityService.setDetectionEnabled(this, nextArmed)
        updateTile(
            osServiceEnabled = true,
            detectionEnabled = nextArmed,
        )
    }

    private fun openAccessibilitySettingsFromTile() {
        val launchIntent = Intent(this, TileToggleActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    REQUEST_CODE_TILE_A11Y,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pendingIntent)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launchIntent)
            }
        } catch (_: RuntimeException) {
            // Ignore if system refuses launching settings from tile
        }
    }

    private fun syncTileUi() {
        val osServiceEnabled = MonoCallAccessibilityService.isServiceEnabled(this)
        val detectionEnabled = MonoCallAccessibilityService.isDetectionEnabled(this)
        updateTile(
            osServiceEnabled = osServiceEnabled,
            detectionEnabled = detectionEnabled,
        )
    }

    private fun updateTile(
        osServiceEnabled: Boolean,
        detectionEnabled: Boolean,
    ) {
        val tile = qsTile ?: return
        val snapshot = CallSessionStore.state.value
        val isAutoActiveNow = osServiceEnabled && detectionEnabled && snapshot.isAutoKeyboardActive

        tile.label = getString(R.string.tile_label)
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
        tile.updateTile()
    }

    companion object {
        private const val REQUEST_CODE_TILE_A11Y = 2002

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
 * Invisible trampoline Activity used only when tapping the Quick Settings tile before
 * Accessibility permission has been granted, collapsing the shade and opening Settings.
 */
class TileToggleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        disableTransitions()
        super.onCreate(savedInstanceState)

        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: RuntimeException) {
            // Ignore if system settings activity is unavailable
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
