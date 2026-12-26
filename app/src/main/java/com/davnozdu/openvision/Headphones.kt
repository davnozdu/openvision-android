package com.davnozdu.openvision

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager

/** Ordinary Bluetooth headphones from which «Рая» can be called as from the glasses. Only those that their owner has chosen:
 * a car and a loudspeaker have the same buttons. Sound calls a device by its name, so the name is what is kept. */
object Headphones {
    /** [names]: what it calls itself, and what its owner calls it, if that is something else. */
    data class Known(val title: String, val names: Set<String>)

    private val GLASSES = Regex("ray-?ban|rb meta|meta|oakley", RegexOption.IGNORE_CASE)
    private val KINDS = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)

    fun glasses(name: CharSequence?) = name != null && GLASSES.containsMatchIn(name)

    /** Whether it is one of the [chosen]; the glasses never are, they have settings of their own. */
    fun mine(name: CharSequence?, chosen: Set<String>) = name != null && !glasses(name) && name.toString().trim() in chosen

    fun near(audio: AudioManager, settings: Settings): Boolean {
        val chosen = settings.headphones
        return chosen.isNotEmpty() && audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in KINDS && mine(it.productName, chosen) }
    }

    /** All the paired ones that make sound, connected or not. */
    fun paired(context: Context): List<Known> {
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val all = context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
        return all.filter { it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO }
            .mapNotNull { d -> setOfNotNull(d.alias?.trim(), d.name?.trim()).filter { it.isNotEmpty() }.let { if (it.isEmpty()) null else Known(it.first(), it.toSet()) } }
            .filter { k -> k.names.none(::glasses) }.distinctBy { it.title }.sortedBy { it.title.lowercase() }
    }
}
