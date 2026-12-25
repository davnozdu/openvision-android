package com.davnozdu.openvision.speech

/** Silero v5.6 with stress and «ё» placed by the engine itself (cpp/xrealtts). Not thread-safe. */
class NativeTts(modelPath: String, threads: Int) : AutoCloseable {
    private var handle = nativeOpen(modelPath, threads).also { check(it != 0L) { "Не открылась модель озвучки" } }

    /** 48 kHz mono PCM16; empty when the phrase has nothing to say. */
    fun synthesize(text: String, voice: Int, speed: Float): ShortArray {
        check(handle != 0L)
        return nativeSynthesize(handle, text.toByteArray(Charsets.UTF_8), voice, speed) ?: ShortArray(0)
    }

    override fun close() {
        if (handle != 0L) nativeClose(handle)
        handle = 0L
    }

    companion object {
        const val RATE = 48_000
        val VOICES = listOf("aidar" to "Айдар", "baya" to "Байя", "kseniya" to "Ксения", "eugene" to "Евгений", "xenia" to "Ксения 2")

        init { System.loadLibrary("speech") }

        @JvmStatic private external fun nativeOpen(path: String, threads: Int): Long
        @JvmStatic private external fun nativeSynthesize(handle: Long, text: ByteArray, voice: Int, speed: Float): ShortArray?
        @JvmStatic private external fun nativeClose(handle: Long)
    }
}
