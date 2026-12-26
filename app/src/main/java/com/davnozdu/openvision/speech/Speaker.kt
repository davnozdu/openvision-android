package com.davnozdu.openvision.speech

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.random.Random
import kotlin.math.sin

/** Speaks phrases one after another; the next one is synthesized while the current one sounds. */
@OptIn(ExperimentalCoroutinesApi::class)
class Speaker(scope: CoroutineScope, models: SpeechModels) {
    var voice = 4
    var speed = 1f
    val loudness = Loudness()

    private class Phrase(val generation: Int, val text: String?, val pcm: ShortArray? = null)

    private val generation = AtomicInteger()
    private val waiting = MutableStateFlow(0)
    private val texts = Channel<Phrase>(Channel.UNLIMITED)
    private val sounds = Channel<Phrase>(2)
    /** The headset whose microphone is open; without one the voice goes the way of music, which sounds better. */
    @Volatile var headset: AudioDeviceInfo? = null
    private var trackFor: AudioDeviceInfo? = null
    private var opened: AudioTrack? = null
    /** Samples given to [opened] since it was built or emptied: its own position counts from there too. */
    private var written = 0

    private fun track(): AudioTrack {
        val wanted = headset
        opened?.let { if (trackFor?.id == wanted?.id) return it; it.release() }
        trackFor = wanted
        written = 0
        return build(wanted).also { opened = it }
    }

    private fun build(headset: AudioDeviceInfo?) = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            // On a Bluetooth call channel only «communication» sound reaches the glasses.
            .setUsage(if (headset != null) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(NativeTts.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(NativeTts.RATE / 2).setTransferMode(AudioTrack.MODE_STREAM).build().apply {
            if (headset != null) preferredDevice = headset
            // Otherwise it begins only when the buffer is full, and a short tone never fills it.
            setStartThresholdInFrames(STEP)
        }

    init {
        scope.launch(Dispatchers.Default.limitedParallelism(1)) {
            var engine: NativeTts? = null
            try {
                for (phrase in texts) {
                    val pcm = if (phrase.generation != generation.get()) ShortArray(0) else phrase.pcm ?: try {
                        val tts = engine ?: NativeTts(models.tts, 2).also { engine = it }
                        loudness.apply(tts.synthesize(phrase.text!!, voice, speed))
                    } catch (e: IllegalStateException) { Log.e(TAG, "synthesis failed", e); ShortArray(0) }
                    sounds.send(Phrase(phrase.generation, null, pcm))
                }
            } finally { engine?.close(); sounds.close() }
        }
        scope.launch(Dispatchers.IO) {
            try {
                for (sound in sounds) {
                    // Without a sound path there is no voice this time, but the next phrase gets a new one.
                    try { play(sound) } catch (e: RuntimeException) { if (e is CancellationException) throw e; Log.e(TAG, "no sound", e); lose() }
                    waiting.update { it - 1 }
                }
            } finally { opened?.release() }
        }
    }

    private fun lose() { opened?.release(); opened = null; written = 0 }

    private suspend fun play(sound: Phrase) {
        val pcm = sound.pcm!!
        if (pcm.isEmpty() || sound.generation != generation.get()) return
        var track = track()
        track.play()
        var at = 0
        var again = true
        while (at < pcm.size) {
            if (sound.generation != generation.get()) { empty(track); return }
            val n = track.write(pcm, at, min(STEP, pcm.size - at))
            if (n <= 0) {
                // The headset has gone, and its path with it: the rest is said on a new one.
                Log.e(TAG, "playback failed: $n")
                lose()
                if (!again) return
                again = false
                track = track()
                track.play()
                continue
            }
            at += n
            written += n
        }
        if (waiting.value > 1) return
        // The last phrase: wait until it has really sounded, or the microphone hears its tail as a question.
        var left = 100
        while (left-- > 0 && written - track.playbackHeadPosition > 0 && sound.generation == generation.get()) delay(20)
        empty(track)
    }

    private fun empty(track: AudioTrack) { track.pause(); track.flush(); written = 0 }

    fun say(text: String) = enqueue(Phrase(generation.get(), text))

    /** Short rising tones: «слушаю». */
    fun chime() = enqueue(Phrase(generation.get(), null, CHIME))

    /** One short low tone: «сделано». */
    fun done() = enqueue(Phrase(generation.get(), null, DONE))

    /** The click of a shutter: a phone in the hand takes its picture without a sound of its own. */
    fun shutter() = enqueue(Phrase(generation.get(), null, SHUTTER))

    /** What the microphone heard, at its own rate. */
    fun heard(pcm: ShortArray) {
        val times = NativeTts.RATE / NativeAsr.RATE
        enqueue(Phrase(generation.get(), null, ShortArray(maxOf(0, pcm.size - 1) * times) { i -> val a = pcm[i / times]; (a + (pcm[i / times + 1] - a) * (i % times) / times).toShort() }))
    }

    private fun enqueue(phrase: Phrase) { waiting.update { it + 1 }; texts.trySend(phrase) }

    fun stop() { generation.incrementAndGet() }

    suspend fun awaitSilence() { waiting.first { it == 0 } }

    fun close() { stop(); texts.close() }

    private companion object {
        const val TAG = "Speaker"
        const val STEP = NativeTts.RATE / 20
        val CHIME = ShortArray(NativeTts.RATE * 22 / 100) { i ->
            val half = NativeTts.RATE * 11 / 100
            val t = i % half
            val fade = min(1.0, min(t, half - t) / 480.0)
            (sin(2 * PI * (if (i < half) 660 else 880) * t / NativeTts.RATE) * fade * 5000).toInt().toShort()
        }
        /** Two dry clicks, the curtain opens and closes. */
        val SHUTTER = Random(7).let { noise -> ShortArray(NativeTts.RATE * 16 / 100) { i ->
            val t = i % (NativeTts.RATE * 8 / 100) / NativeTts.RATE.toDouble()
            ((noise.nextDouble() * 2 - 1) * exp(-t * 90) * 11000).toInt().toShort()
        } }
        val DONE = ShortArray(NativeTts.RATE * 12 / 100) { i ->
            val fade = min(1.0, min(i, NativeTts.RATE * 12 / 100 - i) / 480.0)
            (sin(2 * PI * 523 * i / NativeTts.RATE) * fade * 5000).toInt().toShort()
        }
    }
}
