package com.davnozdu.openvision

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent

/** Calls the phone's assistant the way a headset's button does. Gemini listens to nobody but the system, and the system opens it
 * over the lock screen too; but the microphone would then be the phone's. So the glasses' one is held open until the talk is over. */
class HeadsetCall(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var silence: AudioTrack? = null
    private var quietSince = 0L

    fun start() {
        if (audio.mode != AudioManager.MODE_NORMAL) { Log.i(TAG, "a call is on"); return }
        val glasses = audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        if (glasses != null && audio.setCommunicationDevice(glasses)) {
            if (silence == null) silence = silence()
            // Time for the assistant to open and to begin to listen.
            quietSince = SystemClock.elapsedRealtime() + OPENING_MS
            main.removeCallbacks(watch); main.postDelayed(watch, 1000)
        } else Log.w(TAG, "no microphone of the glasses")
        val awake = context.getSystemService(PowerManager::class.java).isInteractive && !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        Log.i(TAG, if (awake) "assistant opened" else "assistant called")
        if (awake) open() else hold()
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
        val began = SystemClock.uptimeMillis()
        press(began, KeyEvent.ACTION_DOWN, 0, 0)
        main.postDelayed({ press(began, KeyEvent.ACTION_DOWN, 1, KeyEvent.FLAG_LONG_PRESS) }, 200)
        main.postDelayed({ press(began, KeyEvent.ACTION_UP, 0, 0) }, 400)
    }

    private fun press(began: Long, action: Int, repeat: Int, flags: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(began, SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_HEADSETHOOK, repeat, 0, 0, 0, flags))
    }

    private val watch = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val talking = audio.activeRecordingConfigurations.isNotEmpty() ||
                audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ASSISTANT }
            if (talking) quietSince = maxOf(quietSince, now)
            if (now - quietSince > QUIET_MS) stop() else main.postDelayed(this, 1000)
        }
    }

    fun stop() {
        main.removeCallbacks(watch)
        val held = silence ?: return
        silence = null
        held.release()
        audio.clearCommunicationDevice()
        Log.i(TAG, "microphone let go")
    }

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

    private companion object { const val GEMINI = "com.google.android.googlequicksearchbox"; const val TAG = "HeadsetCall"; const val OPENING_MS = 5_000L; const val QUIET_MS = 4_000L }
}
