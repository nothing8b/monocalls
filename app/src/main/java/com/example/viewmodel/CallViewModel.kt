package com.example.viewmodel

import android.app.Application
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.a11y.MonoCallAccessibilityService
import com.example.audio.AudioRouteController
import com.example.audio.OverrideOwner
import com.example.audio.SpeakerOverrideEngine
import com.example.data.AudioModeOption
import com.example.data.AudioRoute
import com.example.data.AutoTriggerMode
import com.example.data.CallUiState
import com.example.service.CallForegroundService
import com.example.service.CallSessionStore
import com.example.service.MicTriggerService
import com.example.telecom.TelecomCallBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class CallViewModel(application: Application) : AndroidViewModel(application) {

    private val routeController = AudioRouteController(application)

    private val _uiState = MutableStateFlow(
        CallUiState(
            diagnostics = routeController.readDiagnostics(),
            isAutoKeyboardEnabled = MonoCallAccessibilityService.isServiceEnabled(application),
            triggerMode = MonoCallAccessibilityService.getTriggerMode(application),
            isAutoDetectionEnabled = MonoCallAccessibilityService.isDetectionEnabled(application),
            autoStopDelaySeconds = MonoCallAccessibilityService.getStopDelaySeconds(application),
        ),
    )
    val uiState: StateFlow<CallUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            CallSessionStore.state.collect { session ->
                _uiState.update { current ->
                    current.copy(
                        phase = session.phase,
                        audioMode = session.audioMode,
                        audioRoute = session.audioRoute,
                        elapsedSeconds = session.elapsedSeconds,
                        isSilentStreamActive = session.isSilentStreamActive,
                        isAutoKeyboardActive = session.isAutoKeyboardActive,
                        isAutoMicActive = session.isAutoMicActive,
                        lastOutcome = session.lastOutcome,
                    )
                }
            }
        }

        viewModelScope.launch {
            TelecomCallBridge.status.collect { status ->
                _uiState.update { it.copy(telecomStatusLabel = status.name) }
            }
        }

        viewModelScope.launch {
            MonoCallAccessibilityService.telemetry.collect { telemetry ->
                _uiState.update {
                    it.copy(
                        isAutoServiceConnected = telemetry.isServiceConnected,
                        isKeyboardDetected = telemetry.isKeyboardVisible,
                        isExternalMicRecording = telemetry.isExternalRecordingActive,
                        isMicHoldActive = telemetry.isMicHoldActive,
                        observedWindowCount = telemetry.windowCount,
                    )
                }
            }
        }

        viewModelScope.launch {
            MonoCallAccessibilityService.detectionEnabledFlow.collect { enabled ->
                _uiState.update { it.copy(isAutoDetectionEnabled = enabled) }
            }
        }

        viewModelScope.launch {
            MonoCallAccessibilityService.triggerModeFlow.collect { mode ->
                _uiState.update { it.copy(triggerMode = mode) }
            }
        }

        viewModelScope.launch {
            MicTriggerService.telemetry.collect { mic ->
                _uiState.update {
                    it.copy(
                        isMicWatcherRunning = mic.isRunning,
                        isMicCallSkipped = mic.isCallSkipped,
                        isExternalMicRecording = if (it.triggerMode == AutoTriggerMode.MIC_ONLY) {
                            mic.isRecordingActive
                        } else {
                            it.isExternalMicRecording
                        },
                    )
                }
            }
        }

        // Stream live AudioManager telemetry & elapsed time for auto sessions.
        viewModelScope.launch {
            while (isActive) {
                val diag = routeController.readDiagnostics()
                val startRealtime = SpeakerOverrideEngine.sessionStartElapsedRealtime
                val owner = SpeakerOverrideEngine.currentOwner
                val isAuto = owner == OverrideOwner.AUTO_KEYBOARD || owner == OverrideOwner.AUTO_MIC
                val elapsed = if (isAuto && startRealtime > 0L) {
                    ((SystemClock.elapsedRealtime() - startRealtime) / 1000L).coerceAtLeast(0L)
                } else {
                    _uiState.value.elapsedSeconds
                }
                _uiState.update {
                    it.copy(
                        diagnostics = diag,
                        elapsedSeconds = if (isAuto) elapsed else it.elapsedSeconds,
                    )
                }
                delay(1000L)
            }
        }
    }

    fun refreshAutoKeyboardState() {
        val app = getApplication<Application>()
        val mode = MonoCallAccessibilityService.getTriggerMode(app)
        val armed = MonoCallAccessibilityService.isDetectionEnabled(app)
        _uiState.update {
            it.copy(
                triggerMode = mode,
                isAutoKeyboardEnabled = MonoCallAccessibilityService.isServiceEnabled(app),
                isAutoDetectionEnabled = armed,
                autoStopDelaySeconds = MonoCallAccessibilityService.getStopDelaySeconds(app),
            )
        }
        if (mode == AutoTriggerMode.MIC_ONLY && armed && !MicTriggerService.telemetry.value.isRunning) {
            startMicWatcher(app)
        }
    }

    fun setTriggerMode(mode: AutoTriggerMode) {
        val app = getApplication<Application>()
        MonoCallAccessibilityService.setTriggerMode(app, mode)
        _uiState.update { it.copy(triggerMode = mode) }

        val armed = MonoCallAccessibilityService.isDetectionEnabled(app)
        if (mode == AutoTriggerMode.MIC_ONLY && armed) {
            startMicWatcher(app)
        } else {
            stopMicWatcher(app)
        }
    }

    fun toggleAutoDetection() {
        val app = getApplication<Application>()
        val next = !MonoCallAccessibilityService.isDetectionEnabled(app)
        MonoCallAccessibilityService.setDetectionEnabled(app, next)
        _uiState.update { it.copy(isAutoDetectionEnabled = next) }

        if (MonoCallAccessibilityService.getTriggerMode(app) == AutoTriggerMode.MIC_ONLY) {
            if (next) startMicWatcher(app) else stopMicWatcher(app)
        }
    }

    private fun startMicWatcher(app: Application) {
        try {
            ContextCompat.startForegroundService(app, MicTriggerService.createStartIntent(app))
        } catch (_: RuntimeException) {
            // Ignore if restricted in current state
        }
    }

    private fun stopMicWatcher(app: Application) {
        try {
            app.startService(MicTriggerService.createStopIntent(app))
        } catch (_: RuntimeException) {
            SpeakerOverrideEngine.stop(app, requestingOwner = OverrideOwner.AUTO_MIC)
        }
    }

    fun setAutoStopDelay(seconds: Int) {
        val app = getApplication<Application>()
        val clamped = seconds.coerceIn(1, 3)
        MonoCallAccessibilityService.setStopDelaySeconds(app, clamped)
        _uiState.update { it.copy(autoStopDelaySeconds = clamped) }
    }

    fun setAudioMode(mode: AudioModeOption) {
        val app = getApplication<Application>()
        if (SpeakerOverrideEngine.currentOwner == OverrideOwner.MANUAL) {
            try {
                app.startService(CallForegroundService.createUpdateModeIntent(app, mode))
            } catch (_: IllegalStateException) {
                SpeakerOverrideEngine.updateMode(app, mode)
            }
        } else {
            SpeakerOverrideEngine.updateMode(app, mode)
        }
    }

    fun setAudioRoute(route: AudioRoute) {
        val app = getApplication<Application>()
        if (SpeakerOverrideEngine.currentOwner == OverrideOwner.MANUAL) {
            try {
                app.startService(CallForegroundService.createUpdateRouteIntent(app, route))
            } catch (_: IllegalStateException) {
                SpeakerOverrideEngine.updateRoute(app, route)
            }
        } else {
            SpeakerOverrideEngine.updateRoute(app, route)
        }
    }

    fun toggleTheme() {
        _uiState.update { it.copy(isDarkTheme = !it.isDarkTheme) }
    }

    fun startCall() {
        val current = _uiState.value
        val isAutoActive = current.isAutoKeyboardActive || current.isAutoMicActive
        if (current.isCallActive && !isAutoActive) return
        val app = getApplication<Application>()
        val intent = CallForegroundService.createStartIntent(
            context = app,
            mode = current.audioMode,
            route = current.audioRoute,
        )
        ContextCompat.startForegroundService(app, intent)
    }

    fun endCall() {
        val app = getApplication<Application>()
        if (SpeakerOverrideEngine.currentOwner == OverrideOwner.MANUAL) {
            try {
                app.startService(CallForegroundService.createEndIntent(app))
            } catch (_: IllegalStateException) {
                SpeakerOverrideEngine.stop(app, requestingOwner = null)
            }
        } else {
            SpeakerOverrideEngine.stop(app, requestingOwner = null)
        }
    }
}
