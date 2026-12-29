package com.example.audio

import android.content.Context
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import androidx.annotation.RequiresApi
import com.example.data.AudioFormatSpec
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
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

    private val callbackExecutor = Executors.newSingleThreadExecutor()
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null
    @Volatile
    private var lastSilencedState: Boolean = false

    private val recordingsDir: File by lazy {
        File(context.filesDir, "recordings").apply {
            if (!exists()) mkdirs()
        }
    }

    fun getRecordingsDirectory(): File = recordingsDir

    fun startRecording(
        onSilencedChanged: (Boolean) -> Unit = {},
    ): Result<AudioFormatSpec> {
        stopAndDiscardInternal()

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

        // Use AudioSource.MIC (never VOICE_COMMUNICATION) and explicitly set privacySensitive(false)
        // on API 30+ so concurrent/accessibility voice tools like Wispr Flow are not hard-blocked.
        val attempts = listOf(AudioFormatSpec.AMR_NB, AudioFormatSpec.AAC_LOW)
        var lastError: Throwable? = null

        for (spec in attempts) {
            val targetFile = File(recordingsDir, "monocall_$timestamp.${spec.extension}")
            var candidate: MediaRecorder? = null
            try {
                val mediaRecorder = createMediaRecorder()
                candidate = mediaRecorder

                // 1. Set audio source first.
                mediaRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)

                // 2. setPrivacySensitive(false) MUST be called after setAudioSource()
                //    and strictly BEFORE setOutputFormat() per Android's MediaRecorder state machine.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        mediaRecorder.setPrivacySensitive(false)
                    } catch (_: RuntimeException) {
                        // Fall back cleanly if device ROM rejects privacySensitive toggle
                    }
                }

                // 3. Configure output format, encoder, and low-bitrate speech parameters.
                when (spec) {
                    AudioFormatSpec.AMR_NB -> {
                        mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.THREE_GPP)
                        mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB)
                        mediaRecorder.setAudioChannels(1)
                        mediaRecorder.setAudioSamplingRate(8000)
                        mediaRecorder.setAudioEncodingBitRate(12200)
                    }
                    AudioFormatSpec.AAC_LOW -> {
                        mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                        mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        mediaRecorder.setAudioChannels(1)
                        mediaRecorder.setAudioSamplingRate(8000)
                        mediaRecorder.setAudioEncodingBitRate(16000)
                    }
                }

                // 4. Output file, prepare, start.
                mediaRecorder.setOutputFile(targetFile.absolutePath)
                mediaRecorder.prepare()
                mediaRecorder.start()

                recorder = mediaRecorder
                currentFile = targetFile
                currentFormat = spec
                lastSilencedState = false

                // 5. Monitor silenced state only after recording has started safely.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    registerSilencedCallback(mediaRecorder, onSilencedChanged)
                    val initialSilenced = isRecorderSilenced(mediaRecorder)
                    if (initialSilenced != lastSilencedState) {
                        lastSilencedState = initialSilenced
                        onSilencedChanged(initialSilenced)
                    }
                }
                return Result.success(spec)
            } catch (t: Throwable) {
                lastError = t
                if (candidate != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    unregisterSilencedCallback(candidate)
                }
                safelyRelease(candidate)
                targetFile.delete()
                recorder = null
                currentFile = null
            }
        }

        return Result.failure(lastError ?: IllegalStateException("Unable to start MediaRecorder"))
    }

    fun isCurrentlySilenced(): Boolean {
        val active = recorder ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            lastSilencedState = isRecorderSilenced(active)
        }
        return lastSilencedState
    }

    fun sampleAmplitudeNormalized(): Float {
        val active = recorder ?: return 0f
        if (lastSilencedState) return 0f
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
        lastSilencedState = false

        if (activeRecorder == null || file == null) {
            return RecordingSessionResult(file = null, format = format, succeeded = false)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            unregisterSilencedCallback(activeRecorder)
        }

        val stoppedCleanly = try {
            activeRecorder.stop()
            true
        } catch (_: RuntimeException) {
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
        callbackExecutor.shutdownNow()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun registerSilencedCallback(
        mediaRecorder: MediaRecorder,
        onSilencedChanged: (Boolean) -> Unit,
    ) {
        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                val active = recorder ?: return
                if (active !== mediaRecorder) return
                val silenced = isRecorderSilenced(mediaRecorder) ||
                    (configs.size == 1 && configs[0].isClientSilenced)
                if (silenced != lastSilencedState) {
                    lastSilencedState = silenced
                    onSilencedChanged(silenced)
                }
            }
        }
        recordingCallback = callback
        try {
            mediaRecorder.registerAudioRecordingCallback(callbackExecutor, callback)
        } catch (_: RuntimeException) {
            recordingCallback = null
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun unregisterSilencedCallback(mediaRecorder: MediaRecorder) {
        val callback = recordingCallback
        recordingCallback = null
        if (callback != null) {
            try {
                mediaRecorder.unregisterAudioRecordingCallback(callback)
            } catch (_: RuntimeException) {
                // Ignore unregister failures during teardown
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun isRecorderSilenced(mediaRecorder: MediaRecorder): Boolean {
        return try {
            mediaRecorder.activeRecordingConfiguration?.isClientSilenced == true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun stopAndDiscardInternal() {
        val active = recorder
        val file = currentFile
        recorder = null
        currentFile = null
        lastSilencedState = false
        if (active != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                unregisterSilencedCallback(active)
            }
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
