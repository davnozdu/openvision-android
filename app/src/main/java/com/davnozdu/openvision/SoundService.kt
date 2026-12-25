package com.davnozdu.openvision

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService

/** Shapes the sound of every app while it goes to the glasses: small open speakers lack bass, and the street hides quiet speech.
 * Works only while the glasses are connected; the phone's speaker and other headphones are left alone. */
class SoundService : LifecycleService() {
    enum class Mode(val id: String, val title: String) { OFF("off", "Без обработки"), SPEECH("speech", "Передачи и книги"), MUSIC("music", "Музыка") }

    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var effect: DynamicsProcessing? = null
    private var active = Mode.OFF
    private var waited = false
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = apply()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = apply()
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("sound", "Звук в очках", NotificationManager.IMPORTANCE_MIN))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val settings = Settings(this)
        if (intent?.action == NEXT) settings.sound = (if (mode(settings) == Mode.SPEECH) Mode.MUSIC else Mode.SPEECH).id
        try {
            ServiceCompat.startForeground(this, 3, note(mode(settings)), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) { Log.e(TAG, "cannot start", e); stopSelf(); return START_NOT_STICKY }
        if (!waited) { waited = true; audio.registerAudioDeviceCallback(devices, null) } // calls back at once with what is there
        else apply()
        return START_NOT_STICKY
    }

    private fun apply() {
        val wanted = mode(Settings(this))
        val near = glasses(audio)
        if (wanted == Mode.OFF) { stopSelf(); return }
        if (!near) { release(); return }
        if (effect != null && active == wanted) return
        release()
        try {
            effect = DynamicsProcessing(0, 0, config(wanted)).apply { enabled = true }
            active = wanted
            Log.i(TAG, "sound: $wanted")
        } catch (e: RuntimeException) { Log.w(TAG, "the phone does not let the sound be shaped", e) }
    }

    private fun release() { effect?.release(); effect = null; active = Mode.OFF }

    override fun onDestroy() {
        if (waited) audio.unregisterAudioDeviceCallback(devices)
        release()
        super.onDestroy()
    }

    private fun note(mode: Mode) = NotificationCompat.Builder(this, "sound").setSmallIcon(R.drawable.ic_glasses).setOngoing(true)
        .setContentTitle("Звук в очках: ${mode.title.lowercase()}")
        .addAction(0, if (mode == Mode.SPEECH) "Музыка" else "Передачи", PendingIntent.getService(this, 4, Intent(this, SoundService::class.java).setAction(NEXT), PendingIntent.FLAG_IMMUTABLE))
        .build()

    companion object {
        private const val TAG = "SoundService"
        private const val NEXT = "next"
        private val GLASSES = Regex("ray-?ban|rb meta|meta|oakley", RegexOption.IGNORE_CASE)

        fun mode(settings: Settings) = Mode.entries.firstOrNull { it.id == settings.sound } ?: Mode.OFF

        fun glasses(audio: AudioManager) = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && GLASSES.containsMatchIn(it.productName) }

        /** Whether the glasses are connected at all, be it for music or for a call. */
        fun near(audio: AudioManager) = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && GLASSES.containsMatchIn(it.productName) }

        /** After a change in the settings, or when the glasses appear. */
        fun refresh(context: Context) {
            val intent = Intent(context, SoundService::class.java)
            if (mode(Settings(context)) == Mode.OFF) { context.stopService(intent); return }
            try { ContextCompat.startForegroundService(context, intent) } catch (e: RuntimeException) { Log.w(TAG, "not now", e) }
        }

        /** Upper edge of a band, Hz, and its gain, dB. */
        private val SPEECH_EQ = listOf(120f to -9f, 300f to -2f, 1000f to 0f, 4000f to 4f, 8000f to 2f, 20000f to 0f)
        private val MUSIC_EQ = listOf(70f to 2f, 200f to 5f, 500f to 1f, 2500f to -1f, 7000f to 1f, 20000f to 3f)

        private fun config(mode: Mode): DynamicsProcessing.Config {
            val bands = if (mode == Mode.SPEECH) SPEECH_EQ else MUSIC_EQ
            val config = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, true, bands.size, true, 1, false, 0, true)
                .setPreferredFrameDuration(10f).build()
            val eq = DynamicsProcessing.Eq(true, true, bands.size)
            bands.forEachIndexed { i, (edge, gain) -> eq.setBand(i, DynamicsProcessing.EqBand(true, edge, gain)) }
            config.setPreEqAllChannelsTo(eq)
            // Speech: quiet voices are lifted to the loud ones. Music: only a little, or it loses its life.
            val speech = mode == Mode.SPEECH
            val press = DynamicsProcessing.Mbc(true, true, 1)
            press.setBand(0, DynamicsProcessing.MbcBand(true, 20000f, if (speech) 8f else 20f, if (speech) 180f else 250f,
                if (speech) 3f else 1.5f, if (speech) -32f else -20f, 8f, -80f, 1f, 0f, if (speech) 9f else 2f))
            config.setMbcAllChannelsTo(press)
            config.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1.5f, 0f))
            return config
        }
    }
}

/** The glasses come and go; the shaping of the sound starts by itself. */
class GlassesReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        if (SoundService.mode(Settings(context)) != SoundService.Mode.OFF) SoundService.refresh(context)
        GestureService.refresh(context)
    }
}
