package com.example.audio

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import com.example.data.AudioFormatSpec
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

data class RecordingSessionResult(
    val file: File?,
    val format: AudioFormatSpec,
    val succeeded: Boolean,
)

class LocalAudioRecorder(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var currentFormat: AudioFormatSpec = AudioFormatSpec.AMR_NB

    private val recordingsDir: File by lazy {
        File(context.filesDir, "recordings").apply {
            if (!exists()) mkdirs()
        }
    }

    fun getRecordingsDirectory(): File = recordingsDir

    fun startRecording(): Result<AudioFormatSpec> {
        stopAndDiscardInternal()

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

        // Attempt ultra-low-bitrate AMR-NB (8 kHz mono, 12.2 kbps) first,
        // falling back to low-bitrate AAC (8 kHz mono, 16 kbps) if unsupported.
        val attempts = listOf(AudioFormatSpec.AMR_NB, AudioFormatSpec.AAC_LOW)
        var lastError: Throwable? = null

        for (spec in attempts) {
            val targetFile = File(recordingsDir, "monocall_$timestamp.${spec.extension}")
            try {
                val mediaRecorder = createMediaRecorder().apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    when (spec) {
                        AudioFormatSpec.AMR_NB -> {
                            setOutputFormat(MediaRecorder.OutputFormat.THREE_GPP)
                            setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB)
                            setAudioChannels(1)
                            setAudioSamplingRate(8000)
                            setAudioEncodingBitRate(12200)
                        }
                        AudioFormatSpec.AAC_LOW -> {
                            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                            setAudioChannels(1)
                            setAudioSamplingRate(8000)
                            setAudioEncodingBitRate(16000)
                        }
                    }
                    setOutputFile(targetFile.absolutePath)
                    prepare()
                    start()
                }
                recorder = mediaRecorder
                currentFile = targetFile
                currentFormat = spec
                return Result.success(spec)
            } catch (t: Throwable) {
                lastError = t
                safelyRelease(recorder)
                recorder = null
                targetFile.delete()
                currentFile = null
            }
        }

        return Result.failure(lastError ?: IllegalStateException("Unable to start MediaRecorder"))
    }

    fun sampleAmplitudeNormalized(): Float {
        val active = recorder ?: return 0f
        return try {
            val raw = active.maxAmplitude.coerceIn(0, 32767)
            if (raw == 0) 0f else sqrt(raw / 32767f).coerceIn(0f, 1f)
        } catch (_: RuntimeException) {
            0f
        }
    }

    fun stopRecording(): RecordingSessionResult {
        val activeRecorder = recorder
        val file = currentFile
        val format = currentFormat
        recorder = null
        currentFile = null

        if (activeRecorder == null || file == null) {
            return RecordingSessionResult(file = null, format = format, succeeded = false)
        }

        val stoppedCleanly = try {
            activeRecorder.stop()
            true
        } catch (_: RuntimeException) {
            // Occurs if the call is ended immediately before audio frames flush.
            false
        } finally {
            safelyRelease(activeRecorder)
        }

        val validFile = stoppedCleanly && file.exists() && file.length() > 0L
        if (!validFile) {
            file.delete()
            return RecordingSessionResult(file = null, format = format, succeeded = false)
        }

        return RecordingSessionResult(file = file, format = format, succeeded = true)
    }

    fun release() {
        stopAndDiscardInternal()
    }

    private fun stopAndDiscardInternal() {
        val active = recorder
        val file = currentFile
        recorder = null
        currentFile = null
        if (active != null) {
            try {
                active.stop()
            } catch (_: RuntimeException) {
                // Ignore stop failures during teardown
            } finally {
                safelyRelease(active)
            }
        }
        file?.delete()
    }

    private fun createMediaRecorder(): MediaRecorder {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
    }

    private fun safelyRelease(instance: MediaRecorder?) {
        if (instance == null) return
        try {
            instance.reset()
        } catch (_: RuntimeException) {
            // Ignore reset failure
        }
        try {
            instance.release()
        } catch (_: RuntimeException) {
            // Ignore release failure
        }
    }
}
