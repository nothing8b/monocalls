package com.example.data

import java.io.File
import java.util.Locale

enum class RetentionPolicy {
    KEEP,
    AUTO_DELETE,
}

enum class AudioRoute {
    EARPIECE,
    SPEAKER,
}

enum class CallPhase {
    IDLE,
    ACTIVE,
}

enum class AudioFormatSpec(
    val extension: String,
    val label: String,
) {
    AMR_NB(extension = "3gp", label = "8 kHz · AMR-NB · 12.2 kbps"),
    AAC_LOW(extension = "m4a", label = "8 kHz · AAC · 16 kbps"),
}

data class RecordedCall(
    val file: File,
    val name: String,
    val timestampMillis: Long,
    val sizeBytes: Long,
    val formatLabel: String,
) {
    val id: String get() = file.absolutePath
}

sealed interface LastCallOutcome {
    data class Saved(
        val durationFormatted: String,
        val sizeFormatted: String,
        val fileName: String,
    ) : LastCallOutcome

    data class Deleted(
        val durationFormatted: String,
    ) : LastCallOutcome

    data class Error(
        val message: String,
    ) : LastCallOutcome
}

data class CallUiState(
    val phase: CallPhase = CallPhase.IDLE,
    val retentionPolicy: RetentionPolicy = RetentionPolicy.AUTO_DELETE,
    val audioRoute: AudioRoute = AudioRoute.EARPIECE,
    val elapsedSeconds: Long = 0L,
    val isMicYielded: Boolean = false,
    val isMicManuallyPaused: Boolean = false,
    val waveformSamples: List<Float> = List(28) { 0f },
    val activeFormat: AudioFormatSpec = AudioFormatSpec.AMR_NB,
    val hasMicPermission: Boolean = false,
    val permissionPermanentlyDenied: Boolean = false,
    val lastOutcome: LastCallOutcome? = null,
    val savedRecordings: List<RecordedCall> = emptyList(),
    val playingRecordingId: String? = null,
    val isArchiveVisible: Boolean = false,
    val isDarkTheme: Boolean = true,
) {
    val isCallActive: Boolean get() = phase == CallPhase.ACTIVE
    val totalSavedBytes: Long get() = savedRecordings.sumOf { it.sizeBytes }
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

fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.2f MB", mb)
}
