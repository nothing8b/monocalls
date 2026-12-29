package com.example.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build

/**
 * Output-only silent AudioTrack configured with USAGE_VOICE_COMMUNICATION.
 *
 * Many Android audio HALs (Qualcomm/MediaTek) only switch the hardware microphone mux
 * from a stuck/phantom wired headset jack to the built-in bottom mic when an active
 * VOICE_COMMUNICATION playback stream exists on the speakerphone path — exactly like
 * WhatsApp or Jitsi. Because this writes ONLY zeros to OUTPUT, it never opens the
 * microphone and never triggers "other app is recording" in dictation tools like Wispr Flow.
 */
class SilentVoiceStream {

    private var track: AudioTrack? = null

    @Volatile
    var isPlaying: Boolean = false
        private set

    fun start(preferredOutput: AudioDeviceInfo?): Boolean {
        stop()
        return try {
            val sampleRate = 8000
            val numFrames = sampleRate // 1 full second of pure silence, looped with near-zero CPU
            val silentPcm16 = ByteArray(numFrames * 2) // 16-bit mono = 2 bytes per frame

            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            val builder = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(silentPcm16.size)
                .setTransferMode(AudioTrack.MODE_STATIC)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            }

            val instance = builder.build()
            if (preferredOutput != null) {
                instance.setPreferredDevice(preferredOutput)
            }

            val written = instance.write(silentPcm16, 0, silentPcm16.size)
            if (written <= 0) {
                instance.release()
                return false
            }

            instance.setLoopPoints(0, numFrames, -1)
            instance.play()
            track = instance
            isPlaying = true
            true
        } catch (_: Throwable) {
            stop()
            false
        }
    }

    fun updatePreferredDevice(device: AudioDeviceInfo?) {
        try {
            track?.setPreferredDevice(device)
        } catch (_: RuntimeException) {
            // Ignore if device changed concurrently
        }
    }

    fun stop() {
        val current = track
        track = null
        isPlaying = false
        if (current != null) {
            try {
                current.pause()
                current.flush()
                current.stop()
            } catch (_: IllegalStateException) {
                // Ignore stop failures during teardown
            }
            try {
                current.release()
            } catch (_: RuntimeException) {
                // Ignore release failures during teardown
            }
        }
    }
}
