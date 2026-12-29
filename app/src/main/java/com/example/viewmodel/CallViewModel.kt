package com.example.viewmodel

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.audio.AudioRouteController
import com.example.audio.LocalAudioPlayer
import com.example.audio.LocalAudioRecorder
import com.example.data.AudioFormatSpec
import com.example.data.AudioRoute
import com.example.data.CallPhase
import com.example.data.CallUiState
import com.example.data.LastCallOutcome
import com.example.data.RecordedCall
import com.example.data.RetentionPolicy
import com.example.data.formatBytes
import com.example.data.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CallViewModel(application: Application) : AndroidViewModel(application) {

    private val recorder = LocalAudioRecorder(application)
    private val routeController = AudioRouteController(application)
    private val audioPlayer = LocalAudioPlayer()

    private val _uiState = MutableStateFlow(CallUiState())
    val uiState: StateFlow<CallUiState> = _uiState.asStateFlow()

    private var timerJob: Job? = null
    private var waveformJob: Job? = null
    private var callStartElapsedRealtime: Long = 0L

    init {
        refreshSavedRecordings()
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
        _uiState.update { it.copy(retentionPolicy = policy) }
    }

    fun setAudioRoute(route: AudioRoute) {
        _uiState.update { it.copy(audioRoute = route) }
        if (_uiState.value.isCallActive || _uiState.value.playingRecordingId != null) {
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

        // Stop any active archive playback before grabbing the microphone
        stopPlayback()
        routeController.enterCallAudioMode(current.audioRoute)

        val result = recorder.startRecording()
        if (result.isFailure) {
            routeController.restoreDefaultAudioMode()
            _uiState.update {
                it.copy(
                    phase = CallPhase.IDLE,
                    lastOutcome = LastCallOutcome.Error(
                        getApplication<Application>().getString(R.string.error_recorder_start),
                    ),
                )
            }
            return
        }

        val activeFormat = result.getOrDefault(AudioFormatSpec.AMR_NB)
        callStartElapsedRealtime = SystemClock.elapsedRealtime()

        _uiState.update {
            it.copy(
                phase = CallPhase.ACTIVE,
                activeFormat = activeFormat,
                elapsedSeconds = 0L,
                waveformSamples = List(WAVEFORM_BAR_COUNT) { 0f },
                lastOutcome = null,
            )
        }

        startMeters()
    }

    fun endCall() {
        val current = _uiState.value
        if (!current.isCallActive) return

        stopMeters()
        val finalElapsedSeconds = ((SystemClock.elapsedRealtime() - callStartElapsedRealtime) / 1000L)
            .coerceAtLeast(current.elapsedSeconds)
        val formattedDuration = formatDuration(finalElapsedSeconds)
        val policy = current.retentionPolicy

        val sessionResult = recorder.stopRecording()
        routeController.restoreDefaultAudioMode()

        val outcome: LastCallOutcome = when {
            !sessionResult.succeeded || sessionResult.file == null -> {
                sessionResult.file?.delete()
                LastCallOutcome.Error(
                    getApplication<Application>().getString(R.string.error_recorder_stop),
                )
            }
            policy == RetentionPolicy.AUTO_DELETE -> {
                sessionResult.file.delete()
                LastCallOutcome.Deleted(durationFormatted = formattedDuration)
            }
            else -> {
                LastCallOutcome.Saved(
                    durationFormatted = formattedDuration,
                    sizeFormatted = formatBytes(sessionResult.file.length()),
                    fileName = sessionResult.file.name,
                )
            }
        }

        _uiState.update {
            it.copy(
                phase = CallPhase.IDLE,
                elapsedSeconds = 0L,
                waveformSamples = List(WAVEFORM_BAR_COUNT) { 0f },
                lastOutcome = outcome,
            )
        }

        refreshSavedRecordings()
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
                _uiState.update {
                    it.copy(
                        playingRecordingId = null,
                        lastOutcome = LastCallOutcome.Error(
                            getApplication<Application>().getString(R.string.error_playback),
                        ),
                    )
                }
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
            recorder.getRecordingsDirectory().listFiles()?.forEach { file ->
                if (file.isFile) file.delete()
            }
            refreshSavedRecordings()
        }
    }

    private fun refreshSavedRecordings() {
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                val dir = recorder.getRecordingsDirectory()
                val files = dir.listFiles().orEmpty()
                files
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

    private fun startMeters() {
        stopMeters()

        timerJob = viewModelScope.launch {
            while (isActive) {
                val elapsed = (SystemClock.elapsedRealtime() - callStartElapsedRealtime) / 1000L
                _uiState.update { it.copy(elapsedSeconds = elapsed) }
                delay(250L)
            }
        }

        waveformJob = viewModelScope.launch {
            val buffer = ArrayDeque<Float>(WAVEFORM_BAR_COUNT)
            repeat(WAVEFORM_BAR_COUNT) { buffer.addLast(0f) }

            while (isActive) {
                val sample = recorder.sampleAmplitudeNormalized()
                if (buffer.size >= WAVEFORM_BAR_COUNT) {
                    buffer.removeFirst()
                }
                buffer.addLast(sample)
                _uiState.update { it.copy(waveformSamples = buffer.toList()) }
                delay(WAVEFORM_INTERVAL_MS)
            }
        }
    }

    private fun stopMeters() {
        timerJob?.cancel()
        timerJob = null
        waveformJob?.cancel()
        waveformJob = null
    }

    override fun onCleared() {
        stopMeters()
        audioPlayer.release()
        recorder.release()
        routeController.restoreDefaultAudioMode()
        super.onCleared()
    }

    private companion object {
        const val WAVEFORM_BAR_COUNT = 28
        const val WAVEFORM_INTERVAL_MS = 65L
    }
}
