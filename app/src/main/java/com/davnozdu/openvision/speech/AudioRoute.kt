package com.davnozdu.openvision.speech

import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.core.content.ContextCompat
import com.davnozdu.openvision.Headphones
import kotlinx.coroutines.CompletableDeferred

/** The microphone of the glasses is an ordinary Bluetooth headset microphone (HFP); it has to be asked for. */
class AudioRoute(private val context: Context, private val hungUp: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    var headset: AudioDeviceInfo? = null
        private set
    /** The headset takes up to a second to open its microphone: what is said or played before that is lost. */
    var connected = CompletableDeferred<Unit>()
        private set

    /** For the glasses a talk is a call, and a touch of them hangs up. Only the system sends this. */
    private val calls = object : BroadcastReceiver() {
        private var up = false
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, 0)) {
                BluetoothHeadset.STATE_AUDIO_CONNECTED -> { up = true; connected.complete(Unit) }
                BluetoothHeadset.STATE_AUDIO_DISCONNECTED -> if (up) { up = false; hungUp() }
            }
        }
    }

    /** Returns the name of the headset now in use, or null for the phone's microphone. */
    fun open(glassesMic: Boolean, headphones: Set<String> = emptySet()): String? {
        close()
        connected = CompletableDeferred()
        val headsets = audio.availableCommunicationDevices.filter {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        val mine = headsets.firstOrNull { Headphones.mine(it.productName, headphones) }
        // The glasses first, then the chosen headphones, then whatever there is.
        val chosen = if (glassesMic) headsets.firstOrNull { Headphones.glasses(it.productName) } ?: mine ?: headsets.firstOrNull() ?: return null
            else mine?.takeIf { headsets.none { h -> Headphones.glasses(h.productName) } } ?: return null
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (!audio.setCommunicationDevice(chosen)) { audio.mode = AudioManager.MODE_NORMAL; return null }
        headset = chosen
        if (chosen.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            ContextCompat.registerReceiver(context, calls, IntentFilter(BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        return chosen.productName.toString()
    }

    fun close() {
        val old = headset ?: return
        if (old.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) context.unregisterReceiver(calls)
        audio.clearCommunicationDevice()
        audio.mode = AudioManager.MODE_NORMAL
        headset = null
    }
}
