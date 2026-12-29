package com.example.audio

import android.content.Context
import android.os.SystemClock
import com.example.data.AudioModeOption
import com.example.data.AudioRoute
import com.example.data.CallPhase
import com.example.data.LastCallOutcome
import com.example.data.formatDuration
import com.example.service.CallSessionStore
import com.example.telecom.TelecomCallBridge
import com.example.tile.MonoCallTileService

enum class OverrideOwner {
    NONE,
    MANUAL,
    AUTO_KEYBOARD,
    AUTO_MIC,
}

/**
 * Shared process-wide engine coordinating:
 *  1. Self-managed Telecom call (ROUTE_SPEAKER / CallEndpoint.TYPE_SPEAKER)
 *  2. AudioManager.MODE_IN_COMMUNICATION + setCommunicationDevice(SPEAKER)
 *  3. Looping output-only silent VOICE_COMMUNICATION AudioTrack
 *
 * Owner-aware so closing the keyboard never cancels a manually started session
 * (from the app button or Quick Settings tile), and Accessibility-triggered overrides
 * run directly without launching a foreground service or stealing input focus.
 */
object SpeakerOverrideEngine {

    private var routeController: AudioRouteController? = null
    private val silentVoiceStream = SilentVoiceStream()

    @Volatile
    var currentOwner: OverrideOwner = OverrideOwner.NONE
        private set

    @Volatile
    var sessionStartElapsedRealtime: Long = 0L
        private set

    private fun ensureRouteController(context: Context): AudioRouteController {
        return routeController ?: AudioRouteController(context.applicationContext).also {
            routeController = it
        }
    }

    @Synchronized
    fun start(
        context: Context,
        owner: OverrideOwner,
        mode: AudioModeOption,
        route: AudioRoute,
    ) {
        val appContext = context.applicationContext
        val controller = ensureRouteController(appContext)

        if (currentOwner == OverrideOwner.MANUAL && owner != OverrideOwner.MANUAL) {
            return
        }

        val wasInactive = currentOwner == OverrideOwner.NONE
        currentOwner = owner
        if (wasInactive) {
            sessionStartElapsedRealtime = SystemClock.elapsedRealtime()
        }

        CallSessionStore.setAudioMode(mode)
        CallSessionStore.setAudioRoute(route)
        applyOverrideLocked(appContext, controller, mode, route)

        CallSessionStore.update {
            it.copy(
                phase = CallPhase.ACTIVE,
                elapsedSeconds = if (wasInactive) 0L else it.elapsedSeconds,
                isSilentStreamActive = silentVoiceStream.isPlaying,
                isAutoKeyboardActive = (currentOwner == OverrideOwner.AUTO_KEYBOARD),
                isAutoMicActive = (currentOwner == OverrideOwner.AUTO_MIC),
                lastOutcome = null,
            )
        }
        MonoCallTileService.requestUpdate(appContext)
    }

    @Synchronized
    fun updateMode(context: Context, mode: AudioModeOption) {
        CallSessionStore.setAudioMode(mode)
        if (currentOwner == OverrideOwner.NONE) return
        val appContext = context.applicationContext
        val controller = ensureRouteController(appContext)
        applyOverrideLocked(appContext, controller, mode, CallSessionStore.state.value.audioRoute)
        CallSessionStore.update { it.copy(isSilentStreamActive = silentVoiceStream.isPlaying) }
        MonoCallTileService.requestUpdate(appContext)
    }

    @Synchronized
    fun updateRoute(context: Context, route: AudioRoute) {
        CallSessionStore.setAudioRoute(route)
        if (currentOwner == OverrideOwner.NONE) return
        if (CallSessionStore.state.value.audioMode == AudioModeOption.COMMUNICATION) {
            val controller = ensureRouteController(context.applicationContext)
            TelecomCallBridge.updateRoute(route)
            controller.applyRoute(route)
            silentVoiceStream.updatePreferredDevice(controller.findTargetOutputDevice(route))
        }
        MonoCallTileService.requestUpdate(context.applicationContext)
    }

    @Synchronized
    fun reinforceRouteIfNeeded(context: Context) {
        if (currentOwner == OverrideOwner.NONE) return
        if (CallSessionStore.state.value.audioMode != AudioModeOption.COMMUNICATION) return
        val controller = ensureRouteController(context.applicationContext)
        controller.applyRoute(CallSessionStore.state.value.audioRoute)
    }

    @Synchronized
    fun stop(context: Context, requestingOwner: OverrideOwner? = null) {
        if (currentOwner == OverrideOwner.NONE) return
        // Do not let an auto trigger stop a manual session or a different trigger owner.
        if (requestingOwner != null && requestingOwner != currentOwner) {
            return
        }

        val appContext = context.applicationContext
        val controller = ensureRouteController(appContext)
        val finalElapsedSeconds = ((SystemClock.elapsedRealtime() - sessionStartElapsedRealtime) / 1000L)
            .coerceAtLeast(CallSessionStore.state.value.elapsedSeconds)

        currentOwner = OverrideOwner.NONE
        sessionStartElapsedRealtime = 0L

        silentVoiceStream.stop()
        TelecomCallBridge.endSelfManagedCall()
        controller.restoreDefaultAudioMode()

        CallSessionStore.update {
            it.copy(
                phase = CallPhase.IDLE,
                elapsedSeconds = 0L,
                isSilentStreamActive = false,
                isAutoKeyboardActive = false,
                isAutoMicActive = false,
                lastOutcome = LastCallOutcome.Ended(formatDuration(finalElapsedSeconds)),
            )
        }
        MonoCallTileService.requestUpdate(appContext)
    }

    private fun applyOverrideLocked(
        appContext: Context,
        controller: AudioRouteController,
        mode: AudioModeOption,
        route: AudioRoute,
    ) {
        if (mode == AudioModeOption.COMMUNICATION) {
            TelecomCallBridge.startSelfManagedCall(appContext, route)
            controller.enterCallAudioMode(route)
            silentVoiceStream.start(controller.findTargetOutputDevice(route))
        } else {
            silentVoiceStream.stop()
            TelecomCallBridge.endSelfManagedCall()
            controller.restoreDefaultAudioMode()
        }
    }
}
