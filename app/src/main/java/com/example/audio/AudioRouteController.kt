package com.example.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import com.example.data.AudioRoute

class AudioRouteController(context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var previousMode: Int = audioManager.mode

    fun enterCallAudioMode(route: AudioRoute) {
        previousMode = audioManager.mode
        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        } catch (_: SecurityException) {
            // Best-effort on restricted devices/emulators
        }
        applyRoute(route)
    }

    fun applyRoute(route: AudioRoute) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = audioManager.availableCommunicationDevices
            val targetDevice = when (route) {
                AudioRoute.SPEAKER -> {
                    devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                }
                AudioRoute.EARPIECE -> {
                    // Prefer wired/USB/Bluetooth headset if connected; otherwise use earpiece.
                    devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    } ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                }
            }
            if (targetDevice != null) {
                try {
                    audioManager.setCommunicationDevice(targetDevice)
                } catch (_: IllegalArgumentException) {
                    // Ignore if device disappeared concurrently
                }
            } else {
                audioManager.clearCommunicationDevice()
            }
        } else {
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = (route == AudioRoute.SPEAKER)
        }
    }

    fun restoreDefaultAudioMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                audioManager.clearCommunicationDevice()
            } catch (_: RuntimeException) {
                // Ignore teardown error
            }
        } else {
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = false
        }
        try {
            audioManager.mode = AudioManager.MODE_NORMAL
        } catch (_: SecurityException) {
            audioManager.mode = previousMode
        }
    }
}
