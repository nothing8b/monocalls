package com.example.audio

import android.media.AudioAttributes
import android.media.MediaPlayer
import java.io.File

class LocalAudioPlayer {

    private var player: MediaPlayer? = null
    private var playingFileId: String? = null

    fun play(
        file: File,
        onComplete: () -> Unit,
        onError: () -> Unit,
    ): Boolean {
        stop()
        return try {
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            val instance = MediaPlayer().apply {
                setAudioAttributes(attributes)
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    stop()
                    onComplete()
                }
                setOnErrorListener { _, _, _ ->
                    stop()
                    onError()
                    true
                }
                prepare()
                start()
            }
            player = instance
            playingFileId = file.absolutePath
            true
        } catch (_: Exception) {
            stop()
            onError()
            false
        }
    }

    fun stop() {
        val current = player
        player = null
        playingFileId = null
        if (current != null) {
            try {
                if (current.isPlaying) current.stop()
            } catch (_: IllegalStateException) {
                // Ignore stop failure
            }
            try {
                current.release()
            } catch (_: RuntimeException) {
                // Ignore release failure
            }
        }
    }

    fun isPlaying(fileId: String): Boolean = playingFileId == fileId

    fun release() {
        stop()
    }
}
