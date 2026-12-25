package com.davnozdu.openvision

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import java.util.concurrent.Executors

/** Calls the phone's assistant the way a headset's button does. Gemini listens to nobody but the system, and the system opens it
 * over the lock screen too; but the microphone would then be the phone's, so the glasses' one is held open while it listens.
 * Not longer: the glasses take an open microphone for a phone call, send no taps then and play the answer in a call's quality. */
class HeadsetCall(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    /** Opening the microphone takes a quarter of a second: not in the way of the call. */
    private val route = Executors.newSingleThreadExecutor()
    @Volatile private var silence: AudioTrack? = null
    @Volatile private var headset: BluetoothHeadset? = null
    private var asked: BluetoothDevice? = null
    private var holding = false
    private var began = 0L
    private var lastSound = 0L
    private var listened = false
    private var answered = false
    private var cued = false
    private var tickAt = 0L
    /** The phone lay asleep: its display stays off. */
    private var dark = false

    /** From the call until the end of the answer. */
    var active = false
        private set

    init {
        context.getSystemService(BluetoothManager::class.java)?.adapter?.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) { headset = proxy as BluetoothHeadset }
            override fun onServiceDisconnected(profile: Int) { headset = null }
        }, BluetoothProfile.HEADSET)
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Its owner took the phone: the display is theirs again.
            if (dark) { dark = false; tell("light") }
        }
    }

    /** Made early, it finds the glasses before the first call. */
    fun ready() = headset != null

    fun start() {
        if (audio.mode != AudioManager.MODE_NORMAL) { Log.i(TAG, "a call is on"); return }
        val awake = power.isInteractive
        if (!active) context.registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_USER_PRESENT) })
        active = true; listened = false; answered = false; cued = false
        dark = dark || !awake
        began = SystemClock.elapsedRealtime(); lastSound = began
        if (awake && !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) open() else hold()
        microphone(true)
        // Gemini turns the display on as it opens; when exactly is not known.
        if (dark) for (after in DARK_MS) main.postDelayed({ if (active && dark) tell("dark") }, after)
        main.removeCallbacks(watch); main.postDelayed(watch, STEP_MS)
        Log.i(TAG, "assistant called, ${if (dark) "dark" else "lit"}")
    }

    /** A tap in the middle of an answer. */
    fun stop() {
        if (!active) return
        Log.i(TAG, "stopped")
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).build()).build()
        audio.requestAudioFocus(focus)
        main.postDelayed({ audio.abandonAudioFocusRequest(focus) }, 700)
        finish()
    }

    /** On an unlocked phone a held button opens a search instead of the assistant. */
    private fun open() {
        try {
            context.startActivity(Intent(Intent.ACTION_ASSIST).setPackage(GEMINI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: RuntimeException) { Log.w(TAG, "not opened", e) }
    }

    /** One press with one beginning. Android asks our own [GestureService] about each part and goes on by the answers, which come
     * in any order if the parts are sent at once: the release then overtakes the hold, and the player starts instead. */
    private fun hold() {
        val down = SystemClock.uptimeMillis()
        press(down, KeyEvent.ACTION_DOWN, 0, 0)
        main.postDelayed({ press(down, KeyEvent.ACTION_DOWN, 1, KeyEvent.FLAG_LONG_PRESS) }, 100)
        main.postDelayed({ press(down, KeyEvent.ACTION_UP, 0, 0) }, 250)
    }

    private fun press(down: Long, action: Int, repeat: Int, flags: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(down, SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_HEADSETHOOK, repeat, 0, 0, 0, flags))
    }

    private val watch = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val listening = audio.activeRecordingConfigurations.isNotEmpty()
            val answering = audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ASSISTANT }
            if (listening || answering) lastSound = now
            if (listening) {
                listened = true; answered = false
                if (!holding) microphone(true)
                @Suppress("DEPRECATION")
                if (!cued && audio.isBluetoothScoOn) {
                    cued = true
                    tone(AudioManager.STREAM_VOICE_CALL, ToneGenerator.TONE_PROP_BEEP, 100) // Now it hears you.
                    Log.i(TAG, "hears after ${now - began} ms")
                }
            } else if (listened && holding) { microphone(false); tickAt = now + 800 }
            // It heard the question and thinks: silence would leave you guessing.
            if (listened && !listening && !answering && !answered && now >= tickAt) {
                tickAt = now + 2500
                tone(AudioManager.STREAM_MUSIC, ToneGenerator.TONE_PROP_PROMPT, 80)
            }
            if (answering && !listening) answered = true
            val patience = if (answered) AFTER_ANSWER_MS else THINKING_MS
            if (now - lastSound > patience || now - began > LONGEST_MS) finish() else main.postDelayed(this, if (cued) STEP_MS else 60)
        }
    }

    private fun finish() {
        if (!active) return
        active = false
        main.removeCallbacks(watch)
        microphone(false)
        context.unregisterReceiver(screen)
        if (dark) { dark = false; tell("sleep") }
        Log.i(TAG, "over after ${SystemClock.elapsedRealtime() - began} ms")
    }

    fun close() {
        finish()
        route.execute { headset?.let { context.getSystemService(BluetoothManager::class.java).adapter?.closeProfileProxy(BluetoothProfile.HEADSET, it) }; headset = null }
        route.shutdown()
    }

    private fun microphone(on: Boolean) {
        holding = on
        route.execute {
            try {
                if (on && silence == null) {
                    asked = ask()
                    val glasses = audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                    if (glasses == null || !audio.setCommunicationDevice(glasses)) { Log.w(TAG, "no microphone of the glasses"); answer() }
                    else silence = silence()
                } else if (!on && silence != null) {
                    silence?.release(); silence = null
                    audio.clearCommunicationDevice()
                    answer()
                    Log.i(TAG, "microphone let go")
                }
            } catch (e: RuntimeException) { Log.w(TAG, "microphone", e) }
        }
    }

    /** Android opens a headset's microphone for an app as a feigned phone call, and the glasses sound its beginning and its end.
     * Opened beforehand as a voice request it is silent, and Android then takes it as it is. */
    @SuppressLint("MissingPermission")
    private fun ask(): BluetoothDevice? {
        val phone = headset ?: return null
        val glasses = phone.connectedDevices.firstOrNull { it.name?.contains("Meta", ignoreCase = true) == true } ?: return null
        if (!phone.startVoiceRecognition(glasses)) { Log.i(TAG, "no voice request, as a call"); return null }
        val began = SystemClock.elapsedRealtime()
        while (!phone.isAudioConnected(glasses) && SystemClock.elapsedRealtime() - began < 1500) SystemClock.sleep(20)
        Log.i(TAG, "voice request after ${SystemClock.elapsedRealtime() - began} ms")
        return glasses
    }

    @SuppressLint("MissingPermission")
    private fun answer() { asked?.let { headset?.stopVoiceRecognition(it) }; asked = null }

    private fun tone(stream: Int, kind: Int, ms: Int) {
        try {
            val tone = ToneGenerator(stream, 50)
            tone.startTone(kind, ms)
            main.postDelayed({ tone.release() }, ms + 300L)
        } catch (e: RuntimeException) { Log.w(TAG, "no tone", e) }
    }

    /** Only the root module may turn off the display of a phone that is awake: its service.sh reads these lines. */
    private fun tell(word: String) { Log.i("OchkiScreen", word) }

    /** Android takes the microphone back after a few seconds from an app that neither plays nor records. */
    private fun silence(): AudioTrack {
        val rate = 16000
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(rate * 2).build()
        track.write(ShortArray(rate), 0, rate)
        track.setLoopPoints(0, rate, -1)
        track.play()
        return track
    }

    private companion object {
        const val TAG = "HeadsetCall"; const val GEMINI = "com.google.android.googlequicksearchbox"
        const val STEP_MS = 250L; const val THINKING_MS = 12_000L; const val AFTER_ANSWER_MS = 3_000L; const val LONGEST_MS = 180_000L
        val DARK_MS = longArrayOf(250, 500, 800, 1200, 2000)
    }
}
