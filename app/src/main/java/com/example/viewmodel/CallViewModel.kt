package com.example.viewmodel

import android.app.Application
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioRouteController
import com.example.data.AudioModeOption
import com.example.data.AudioRoute
import com.example.data.CallUiState
import com.example.service.CallForegroundService
import com.example.service.CallSessionStore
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
        CallUiState(diagnostics = routeController.readDiagnostics()),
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

        // Poll real AudioManager state so the user always sees actual hardware routing & headset status.
        viewModelScope.launch {
            while (isActive) {
                val diag = routeController.readDiagnostics()
                _uiState.update { it.copy(diagnostics = diag) }
                delay(1000L)
            }
        }
    }

    fun setAudioMode(mode: AudioModeOption) {
        CallSessionStore.setAudioMode(mode)
        if (_uiState.value.isCallActive) {
            val app = getApplication<Application>()
            try {
                app.startService(CallForegroundService.createUpdateModeIntent(app, mode))
            } catch (_: IllegalStateException) {
                // Ignore if service is stopping
            }
        }
    }

    fun setAudioRoute(route: AudioRoute) {
        CallSessionStore.setAudioRoute(route)
        if (_uiState.value.isCallActive) {
            val app = getApplication<Application>()
            try {
                app.startService(CallForegroundService.createUpdateRouteIntent(app, route))
            } catch (_: IllegalStateException) {
                // Ignore if service is stopping
            }
        }
    }

    fun toggleTheme() {
        _uiState.update { it.copy(isDarkTheme = !it.isDarkTheme) }
    }

    fun startCall() {
        val current = _uiState.value
        if (current.isCallActive) return
        val app = getApplication<Application>()
        val intent = CallForegroundService.createStartIntent(
            context = app,
            mode = current.audioMode,
            route = current.audioRoute,
        )
        ContextCompat.startForegroundService(app, intent)
    }

    fun endCall() {
        if (!_uiState.value.isCallActive) return
        val app = getApplication<Application>()
        try {
            app.startService(CallForegroundService.createEndIntent(app))
        } catch (_: IllegalStateException) {
            // Ignore if service is stopping
        }
    }
}
