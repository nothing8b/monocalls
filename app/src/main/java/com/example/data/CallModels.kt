package com.example.data

import java.util.Locale

enum class AudioModeOption {
    STANDARD,
    COMMUNICATION,
}

enum class AudioRoute {
    EARPIECE,
    SPEAKER,
}

enum class CallPhase {
    IDLE,
    ACTIVE,
}

enum class AutoTriggerMode {
    KEYBOARD,
    MIC_ONLY,
}

data class AudioHardwareDiagnostics(
    val modeLabel: String = "NORMAL",
    val commDeviceLabel: String = "NONE",
    val inputDevicesLabel: String = "—",
    val headsetDetected: Boolean = false,
)

sealed interface LastCallOutcome {
    data class Ended(
        val durationFormatted: String,
    ) : LastCallOutcome

    data class Error(
        val message: String,
    ) : LastCallOutcome
}

data class CallUiState(
    val phase: CallPhase = CallPhase.IDLE,
    val audioMode: AudioModeOption = AudioModeOption.COMMUNICATION,
    val audioRoute: AudioRoute = AudioRoute.SPEAKER,
    val elapsedSeconds: Long = 0L,
    val isSilentStreamActive: Boolean = false,
    val isAutoKeyboardActive: Boolean = false,
    val isAutoMicActive: Boolean = false,
    val triggerMode: AutoTriggerMode = AutoTriggerMode.KEYBOARD,
    val isAutoKeyboardEnabled: Boolean = false,
    val isAutoDetectionEnabled: Boolean = true,
    val isAutoServiceConnected: Boolean = false,
    val isMicWatcherRunning: Boolean = false,
    val isKeyboardDetected: Boolean = false,
    val isExternalMicRecording: Boolean = false,
    val isMicHoldActive: Boolean = false,
    val isMicCallSkipped: Boolean = false,
    val observedWindowCount: Int = 0,
    val autoStopDelaySeconds: Int = 2,
    val telecomStatusLabel: String = "OFF",
    val diagnostics: AudioHardwareDiagnostics = AudioHardwareDiagnostics(),
    val lastOutcome: LastCallOutcome? = null,
    val isDarkTheme: Boolean = true,
) {
    val isCallActive: Boolean get() = phase == CallPhase.ACTIVE
    val formattedTimer: String get() = formatDuration(elapsedSeconds)
}

fun formatDuration(totalSeconds: Long): String {
    val safeSeconds = totalSeconds.coerceAtLeast(0L)
    val hours = safeSeconds / 3600L
    val minutes = (safeSeconds % 3600L) / 60L
    val seconds = safeSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
