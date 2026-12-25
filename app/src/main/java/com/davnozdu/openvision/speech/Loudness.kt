package com.davnozdu.openvision.speech

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

/** Makes the voice of the assistant evenly loud, and louder when it is noisy around: open speakers have nothing to keep the street out. */
class Loudness {
    /** How noisy it is, dB of full scale: follows quiet moments quickly and loud ones slowly, so that speech hardly counts. */
    @Volatile var noise = QUIET
        private set

    /** Sound of the microphone while nothing is being said by the assistant. */
    fun hear(pcm: ShortArray, n: Int) {
        if (n == 0) return
        val level = level(pcm, n).coerceIn(QUIET - 20, 0f)
        noise += (level - noise) * if (level < noise) 0.2f else 0.01f
    }

    /** dB to add for the noise. */
    val extra get() = ((noise - QUIET) * 0.5f).coerceIn(0f, MOST)

    fun apply(pcm: ShortArray): ShortArray {
        if (pcm.isEmpty()) return pcm
        val now = level(pcm, pcm.size)
        if (now < -60) return pcm
        val gain = 10f.pow((TARGET + extra - now).coerceIn(-18f, 18f) / 20)
        return ShortArray(pcm.size) { i -> (limit(pcm[i] / 32768f * gain) * 32767).toInt().toShort() }
    }

    companion object {
        private const val QUIET = -55f
        private const val MOST = 8f
        private const val TARGET = -20f
        private const val KNEE = 0.7f

        fun level(pcm: ShortArray, n: Int): Float {
            var sum = 0.0
            for (i in 0 until n) { val v = pcm[i] / 32768.0; sum += v * v }
            return (10 * log10(sum / n + 1e-10)).toFloat()
        }

        /** Untouched up to the knee, bent smoothly above it, never over full scale. */
        fun limit(v: Float): Float {
            val a = abs(v)
            if (a <= KNEE) return v
            return (KNEE + (1 - KNEE) * tanh((a - KNEE) / (1 - KNEE))) * if (v < 0) -1 else 1
        }
    }
}
