package com.davnozdu.openvision.speech

/** The last seconds of what the microphone heard, in memory only: from here a phrase is taken when it must be kept as it sounded. */
class Tail(seconds: Int) {
    private val ring = ShortArray(NativeAsr.RATE * seconds)
    private var written = 0L

    @Synchronized fun add(pcm: ShortArray, n: Int) { for (i in 0 until n) ring[((written + i) % ring.size).toInt()] = pcm[i]; written += n }
    @Synchronized fun clear() { written = 0 }
    @Synchronized fun take(seconds: Float): ShortArray {
        val n = minOf((seconds * NativeAsr.RATE).toLong(), written, ring.size.toLong()).toInt()
        return ShortArray(n) { i -> ring[((written - n + i) % ring.size).toInt()] }
    }
}
