package com.example.tile

import android.app.Activity
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.AudioModeOption
import com.example.data.AudioRoute
import com.example.data.CallPhase
import com.example.service.CallForegroundService
import com.example.service.CallSessionStore

/**
 * Quick Settings tile allowing one-tap start/stop of MonoCall's speakerphone override
 * directly from the notification shade.
 *
 * On Android 12+ (and especially 14+), starting a foreground service directly from
 * TileService.onClick() can throw ForegroundServiceStartNotAllowedException. Starting
 * via a zero-UI translucent trampoline Activity grants a valid foreground token cleanly.
 */
class MonoCallTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileUi()
    }

    override fun onClick() {
        super.onClick()
        val action: () -> Unit = { toggleOverride() }
        if (isLocked) {
            unlockAndRun(action)
        } else {
            action()
        }
    }

    private fun toggleOverride() {
        val snapshot = CallSessionStore.state.value
        if (snapshot.phase == CallPhase.ACTIVE) {
            try {
                startService(CallForegroundService.createEndIntent(this))
            } catch (_: RuntimeException) {
                // Ignore if service already stopped
            }
            updateTile(isActive = false, mode = snapshot.audioMode, route = snapshot.audioRoute)
        } else {
            val mode = snapshot.audioMode
            val route = snapshot.audioRoute
            updateTile(isActive = true, mode = mode, route = route)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val launchIntent = Intent(this, TileToggleActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    putExtra(CallForegroundService.EXTRA_AUDIO_MODE, mode.name)
                    putExtra(CallForegroundService.EXTRA_AUDIO_ROUTE, route.name)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val pendingIntent = PendingIntent.getActivity(
                        this,
                        REQUEST_CODE_TILE_START,
                        launchIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    startActivityAndCollapse(pendingIntent)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(launchIntent)
                }
            } else {
                ContextCompat.startForegroundService(
                    this,
                    CallForegroundService.createStartIntent(this, mode, route),
                )
            }
        }
    }

    private fun syncTileUi() {
        val snapshot = CallSessionStore.state.value
        updateTile(
            isActive = snapshot.phase == CallPhase.ACTIVE,
            mode = snapshot.audioMode,
            route = snapshot.audioRoute,
        )
    }

    private fun updateTile(
        isActive: Boolean,
        mode: AudioModeOption,
        route: AudioRoute,
    ) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.tile_label)
        tile.state = if (isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !isActive -> getString(R.string.tile_subtitle_off)
                mode == AudioModeOption.STANDARD -> getString(R.string.tile_subtitle_on_standard)
                route == AudioRoute.SPEAKER -> getString(R.string.tile_subtitle_on_speaker)
                else -> getString(R.string.tile_subtitle_on_earpiece)
            }
        }
        tile.updateTile()
    }

    companion object {
        private const val REQUEST_CODE_TILE_START = 2001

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
 * Invisible zero-UI Activity launched strictly when starting the override from the
 * Quick Settings tile on Android 12+, ensuring foreground service launch is allowed.
 */
class TileToggleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        disableTransitions()
        super.onCreate(savedInstanceState)

        val modeName = intent?.getStringExtra(CallForegroundService.EXTRA_AUDIO_MODE)
        val routeName = intent?.getStringExtra(CallForegroundService.EXTRA_AUDIO_ROUTE)
        val mode = AudioModeOption.entries.firstOrNull { it.name == modeName }
            ?: CallSessionStore.state.value.audioMode
        val route = AudioRoute.entries.firstOrNull { it.name == routeName }
            ?: CallSessionStore.state.value.audioRoute

        ContextCompat.startForegroundService(
            this,
            CallForegroundService.createStartIntent(this, mode, route),
        )
        MonoCallTileService.requestUpdate(this)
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
