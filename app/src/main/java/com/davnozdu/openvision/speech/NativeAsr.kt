package com.davnozdu.openvision.speech

/** tinyasr live session (en, ru, uk). Every call must come from one thread. */
class NativeAsr(modelPath: String, vadPath: String, threads: Int) : AutoCloseable {
    private var handle = nativeOpen(modelPath, vadPath, threads)

    /** Starts afresh; must be called before the first [push]. [languages]: codes with commas, the first is assumed at the start.
     * [hints]: words that are likely to be said, see [com.davnozdu.openvision.text.Hints]. */
    fun reset(languages: String, hints: String = "") = check(nativeReset(handle, languages, hints)) { "Не запустилось распознавание" }

    /** Feeds 16 kHz mono PCM16, returns the JSON array of events or null. */
    fun push(pcm: ShortArray, n: Int): String? = nativePush(handle, pcm, n)?.toString(Charsets.UTF_8)

    /** Ends the phrase at once and returns the events with its last words; then only [reset] makes sense. */
    fun finish(): String? = nativeFinish(handle)?.toString(Charsets.UTF_8)

    override fun close() {
        if (handle != 0L) nativeClose(handle)
        handle = 0L
    }

    companion object {
        const val RATE = 16_000

        init { System.loadLibrary("speech") }

        @JvmStatic private external fun nativeOpen(model: String, vad: String, threads: Int): Long
        @JvmStatic private external fun nativeReset(handle: Long, lang: String, hints: String): Boolean
        @JvmStatic private external fun nativeFinish(handle: Long): ByteArray?
        @JvmStatic private external fun nativePush(handle: Long, pcm: ShortArray, n: Int): ByteArray?
        @JvmStatic private external fun nativeClose(handle: Long)
    }
}
