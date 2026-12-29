package com.example.viewmodel

import android.app.Application
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.audio.AudioRouteController
import com.example.audio.LocalAudioPlayer
import com.example.data.AudioRoute
import com.example.data.CallUiState
import com.example.data.LastCallOutcome
import com.example.data.RecordedCall
import com.example.data.RetentionPolicy
import com.example.service.CallForegroundService
import com.example.service.CallSessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class CallViewModel(application: Application) : AndroidViewModel(application) {

    private val routeController = AudioRouteController(application)
    private val audioPlayer = LocalAudioPlayer()
    private val recordingsDir: File by lazy {
        File(application.filesDir, "recordings").apply {
            if (!exists()) mkdirs()
        }
    }

    private val _uiState = MutableStateFlow(CallUiState())
    val uiState: StateFlow<CallUiState> = _uiState.asStateFlow()

    init {
        refreshSavedRecordings()

        viewModelScope.launch {
            CallSessionStore.state.collect { session ->
                _uiState.update { current ->
                    current.copy(
                        phase = session.phase,
                        retentionPolicy = session.retentionPolicy,
                        audioRoute = session.audioRoute,
                        elapsedSeconds = session.elapsedSeconds,
                        isMicYielded = session.isMicYielded,
                        isMicManuallyPaused = session.isMicManuallyPaused,
                        waveformSamples = session.waveformSamples,
                        activeFormat = session.activeFormat,
                        lastOutcome = session.lastOutcome,
                    )
                }
            }
        }

        viewModelScope.launch {
            CallSessionStore.state
                .map { it.savedFilesVersion }
                .distinctUntilChanged()
                .collect { refreshSavedRecordings() }
        }
    }

    fun updateMicPermission(granted: Boolean, permanentlyDenied: Boolean = false) {
        _uiState.update {
            it.copy(
                hasMicPermission = granted,
                permissionPermanentlyDenied = if (granted) false else permanentlyDenied,
            )
        }
    }

    fun setRetentionPolicy(policy: RetentionPolicy) {
        CallSessionStore.setRetentionPolicy(policy)
    }

    fun setAudioRoute(route: AudioRoute) {
        CallSessionStore.setAudioRoute(route)
        val app = getApplication<Application>()
        if (_uiState.value.isCallActive) {
            app.startService(CallForegroundService.createUpdateRouteIntent(app, route))
        } else if (_uiState.value.playingRecordingId != null) {
            routeController.applyRoute(route)
        }
    }

    fun toggleTheme() {
        _uiState.update { it.copy(isDarkTheme = !it.isDarkTheme) }
    }

    fun setArchiveVisible(visible: Boolean) {
        if (visible) {
            refreshSavedRecordings()
        } else {
            stopPlayback()
        }
        _uiState.update { it.copy(isArchiveVisible = visible) }
    }

    fun startCall() {
        val current = _uiState.value
        if (current.isCallActive || !current.hasMicPermission) return

        stopPlayback()
        val app = getApplication<Application>()
        val intent = CallForegroundService.createStartIntent(
            context = app,
            route = current.audioRoute,
            retention = current.retentionPolicy,
        )
        ContextCompat.startForegroundService(app, intent)
    }

    fun setAppInForeground(inForeground: Boolean) {
        if (!_uiState.value.isCallActive) return
        val app = getApplication<Application>()
        try {
            app.startService(CallForegroundService.createSetForegroundIntent(app, inForeground))
        } catch (_: IllegalStateException) {
            // Service may already be stopping
        }
    }

    fun toggleManualMicPause() {
        if (!_uiState.value.isCallActive) return
        val app = getApplication<Application>()
        try {
            app.startService(CallForegroundService.createToggleManualPauseIntent(app))
        } catch (_: IllegalStateException) {
            // Service may already be stopping
        }
    }

    fun endCall() {
        if (!_uiState.value.isCallActive) return
        val app = getApplication<Application>()
        app.startService(CallForegroundService.createEndIntent(app))
    }

    fun togglePlayback(recording: RecordedCall) {
        if (_uiState.value.isCallActive) return
        if (_uiState.value.playingRecordingId == recording.id) {
            stopPlayback()
            return
        }

        routeController.enterCallAudioMode(_uiState.value.audioRoute)
        val started = audioPlayer.play(
            file = recording.file,
            onComplete = {
                routeController.restoreDefaultAudioMode()
                _uiState.update { it.copy(playingRecordingId = null) }
            },
            onError = {
                routeController.restoreDefaultAudioMode()
                _uiState.update { it.copy(playingRecordingId = null) }
                CallSessionStore.postError(
                    getApplication<Application>().getString(R.string.error_playback),
                )
            },
        )
        if (started) {
            _uiState.update { it.copy(playingRecordingId = recording.id) }
        }
    }

    fun stopPlayback() {
        val wasPlaying = _uiState.value.playingRecordingId != null
        audioPlayer.stop()
        if (wasPlaying) {
            if (!_uiState.value.isCallActive) {
                routeController.restoreDefaultAudioMode()
            }
            _uiState.update { it.copy(playingRecordingId = null) }
        }
    }

    fun deleteRecording(recording: RecordedCall) {
        if (_uiState.value.playingRecordingId == recording.id) {
            stopPlayback()
        }
        viewModelScope.launch(Dispatchers.IO) {
            recording.file.delete()
            refreshSavedRecordings()
        }
    }

    fun deleteAllRecordings() {
        stopPlayback()
        viewModelScope.launch(Dispatchers.IO) {
            recordingsDir.listFiles()?.forEach { file ->
                if (file.isFile) file.delete()
            }
            refreshSavedRecordings()
        }
    }

    private fun refreshSavedRecordings() {
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                recordingsDir.listFiles().orEmpty()
                    .filter { it.isFile && (it.extension == "3gp" || it.extension == "m4a") }
                    .sortedByDescending { it.lastModified() }
                    .map { file ->
                        val formatLabel = if (file.extension == "3gp") "AMR-NB" else "AAC"
                        RecordedCall(
                            file = file,
                            name = file.name,
                            timestampMillis = file.lastModified(),
                            sizeBytes = file.length(),
                            formatLabel = formatLabel,
                        )
                    }
            }
            _uiState.update { it.copy(savedRecordings = items) }
        }
    }

    override fun onCleared() {
        // Do NOT stop CallForegroundService here so the simulated call stays alive
        // across configuration changes or while using Wispr Flow in another app.
        audioPlayer.release()
        if (!_uiState.value.isCallActive) {
            routeController.restoreDefaultAudioMode()
        }
        super.onCleared()
    }
}
