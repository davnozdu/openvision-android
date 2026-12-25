package com.davnozdu.openvision.speech

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager

/** The microphone of the glasses is an ordinary Bluetooth headset microphone (HFP); it has to be asked for. */
class AudioRoute(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    var headset: AudioDeviceInfo? = null
        private set

    /** Returns the name of the headset now in use, or null for the phone's microphone. */
    fun open(glassesMic: Boolean): String? {
        close()
        if (!glassesMic) return null
        val headsets = audio.availableCommunicationDevices.filter {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        val chosen = headsets.firstOrNull { GLASSES.containsMatchIn(it.productName) } ?: headsets.firstOrNull() ?: return null
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (!audio.setCommunicationDevice(chosen)) { audio.mode = AudioManager.MODE_NORMAL; return null }
        headset = chosen
        return chosen.productName.toString()
    }

    fun close() {
        if (headset == null) return
        audio.clearCommunicationDevice()
        audio.mode = AudioManager.MODE_NORMAL
        headset = null
    }

    private companion object { val GLASSES = Regex("ray-?ban|meta|oakley", RegexOption.IGNORE_CASE) }
}
