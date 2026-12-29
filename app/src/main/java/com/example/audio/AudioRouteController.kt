package com.example.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import com.example.data.AudioHardwareDiagnostics
import com.example.data.AudioRoute

class AudioRouteController(context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var previousMode: Int = audioManager.mode

    fun enterCallAudioMode(route: AudioRoute) {
        previousMode = audioManager.mode
        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        } catch (_: SecurityException) {
            // Best-effort on restricted devices
        }
        applyRoute(route)
    }

    fun findTargetOutputDevice(route: AudioRoute): AudioDeviceInfo? {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return when (route) {
            AudioRoute.SPEAKER -> {
                outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            }
            AudioRoute.EARPIECE -> {
                outputs.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                } ?: outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            }
        }
    }

    fun applyRoute(route: AudioRoute) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = audioManager.availableCommunicationDevices
            val targetDevice = when (route) {
                AudioRoute.SPEAKER -> {
                    devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                }
                AudioRoute.EARPIECE -> {
                    devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    } ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                }
            }
            val commApplied = if (targetDevice != null) {
                try {
                    audioManager.setCommunicationDevice(targetDevice)
                } catch (_: IllegalArgumentException) {
                    false
                }
            } else {
                audioManager.clearCommunicationDevice()
                false
            }
            // Legacy hint fallback for stubborn vendor HALs if setCommunicationDevice returned false.
            if (!commApplied) {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = (route == AudioRoute.SPEAKER)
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

    fun readDiagnostics(): AudioHardwareDiagnostics {
        val modeLabel = when (audioManager.mode) {
            AudioManager.MODE_IN_COMMUNICATION -> "IN_COMM"
            AudioManager.MODE_IN_CALL -> "IN_CALL"
            AudioManager.MODE_RINGTONE -> "RINGTONE"
            AudioManager.MODE_NORMAL -> "NORMAL"
            else -> "OTHER"
        }

        val commDeviceLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            deviceTypeLabel(audioManager.communicationDevice?.type)
        } else {
            @Suppress("DEPRECATION")
            if (audioManager.isSpeakerphoneOn) "SPEAKER" else "DEFAULT"
        }

        val inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val inputNames = inputs
            .map { deviceTypeLabel(it.type) }
            .filter { it != "UNKNOWN" && it != "TELEPHONY" }
            .distinct()

        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val headsetTypes = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
        )
        val headsetDetected = inputs.any { it.type in headsetTypes } ||
            outputs.any { it.type in headsetTypes }

        return AudioHardwareDiagnostics(
            modeLabel = modeLabel,
            commDeviceLabel = commDeviceLabel,
            inputDevicesLabel = if (inputNames.isEmpty()) "NONE" else inputNames.joinToString(", "),
            headsetDetected = headsetDetected,
        )
    }

    private fun deviceTypeLabel(type: Int?): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "SPEAKER"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "EARPIECE"
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "BUILTIN_MIC"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED_HEADSET"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "WIRED_HP"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB_HEADSET"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB_AUDIO"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BT_SCO"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BT_A2DP"
        AudioDeviceInfo.TYPE_TELEPHONY -> "TELEPHONY"
        null -> "NONE"
        else -> "UNKNOWN"
    }
}
