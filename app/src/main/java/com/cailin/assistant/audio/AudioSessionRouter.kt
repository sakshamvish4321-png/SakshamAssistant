package com.cailin.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import com.cailin.assistant.call.CallStateManager

/**
 * Manages transient audio focus, MODE_IN_COMMUNICATION, and speakerphone routing
 * so hardware AEC cancels speaker output when no headset is connected.
 * Respects active cellular/VoIP calls so Cailin never interrupts phone conversations.
 */
class AudioSessionRouter(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var previousMode: Int = AudioManager.MODE_NORMAL
    private var previousSpeakerOn: Boolean = false
    private var focusRequest: AudioFocusRequest? = null
    private var active = false

    fun acquire(): Boolean {
        if (CallStateManager.get(appContext).isCallActiveOrRinging()) {
            return false
        }
        if (active) return true
        active = true
        previousMode = audioManager.mode
        @Suppress("DEPRECATION")
        previousSpeakerOn = audioManager.isSpeakerphoneOn

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { }
            .build()
        focusRequest = req
        runCatching { audioManager.requestAudioFocus(req) }

        runCatching { audioManager.mode = AudioManager.MODE_IN_COMMUNICATION }
        routeOutput()
        return true
    }

    private fun routeOutput() {
        if (hasExternalHeadset()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val headset = audioManager.availableCommunicationDevices.firstOrNull { isExternal(it) }
                if (headset != null) {
                    runCatching { audioManager.setCommunicationDevice(headset) }
                }
            }
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val speaker = audioManager.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            }
            if (speaker != null) {
                runCatching { audioManager.setCommunicationDevice(speaker) }
            }
        } else {
            @Suppress("DEPRECATION")
            runCatching { audioManager.isSpeakerphoneOn = true }
        }
    }

    private fun hasExternalHeadset(): Boolean {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.any { isExternal(it) }
    }

    private fun isExternal(info: AudioDeviceInfo): Boolean = when (info.type) {
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE -> true
        else -> false
    }

    fun release() {
        if (!active) return
        active = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        } else {
            @Suppress("DEPRECATION")
            runCatching { audioManager.isSpeakerphoneOn = previousSpeakerOn }
        }
        runCatching { audioManager.mode = previousMode }
        focusRequest?.let { req ->
            runCatching { audioManager.abandonAudioFocusRequest(req) }
        }
        focusRequest = null
    }
}
