package com.davnozdu.openvision.camera

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import android.view.Surface

/** Shows the compressed video of the glasses on a surface. Calls come from one thread at a time. */
class HevcView(private val surface: Surface) : AutoCloseable {
    private var codec: MediaCodec? = null
    /** Frames shown so far. */
    @Volatile var shown = 0
        private set
    private val pacer = Pacer()
    private var secondStart = 0L
    private var arrived = 0
    private var bytes = 0
    private var lastArrival = 0L
    private var longestGap = 0L
    private var lastShot = 0L
    private val steps = mutableListOf<Int>()
    private val info = MediaCodec.BufferInfo()

    @Synchronized fun show(frame: ByteArray, width: Int, height: Int, timeUs: Long, isConfig: Boolean) {
        val now = System.nanoTime() / 1000
        if (!isConfig) count(frame.size, now, timeUs)
        try {
            val decoder = codec ?: MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC).also {
                codec = it
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height)
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                format.setInteger(MediaFormat.KEY_PRIORITY, 0)
                it.configure(format, surface, null, 0)
                it.start()
            }
            val input = decoder.dequeueInputBuffer(20_000)
            if (input >= 0) {
                decoder.getInputBuffer(input)!!.apply { clear(); put(frame) }
                decoder.queueInputBuffer(input, 0, frame.size, timeUs, if (isConfig) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0)
            }
            // Wait for this very frame: left in the decoder, it would be shown only when the next one comes.
            var wait = if (isConfig) 0L else 25_000L
            while (true) {
                val output = decoder.dequeueOutputBuffer(info, wait)
                if (output >= 0) { decoder.releaseOutputBuffer(output, pacer.showAt(info.presentationTimeUs, now) * 1000); shown++; wait = 0 }
                else if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) Log.i("HevcView", "picture ${decoder.outputFormat.getInteger(MediaFormat.KEY_WIDTH)}x${decoder.outputFormat.getInteger(MediaFormat.KEY_HEIGHT)}")
                else break
            }
        } catch (e: IllegalStateException) {
            // MediaCodec.CodecException too: start again from the next key frame.
            Log.w("HevcView", "decoder restarted", e)
            close()
        }
    }

    /** Once a second, how the link is doing. */
    private fun count(size: Int, now: Long, shotUs: Long) {
        if (lastShot != 0L) steps += ((shotUs - lastShot + 500) / 1000).toInt()
        lastShot = shotUs
        if (lastArrival != 0L) longestGap = maxOf(longestGap, now - lastArrival)
        lastArrival = now
        if (secondStart == 0L) secondStart = now
        arrived++; bytes += size
        val passed = now - secondStart
        if (passed < 1_000_000) return
        Log.i("HevcView", "${arrived * 1_000_000L / passed} fps, ${bytes * 8_000L / passed} kbit/s, longest gap ${longestGap / 1000} ms, held ${pacer.holdUs / 1000} ms; between shots, ms: ${steps.groupingBy { it }.eachCount().toSortedMap()}")
        steps.clear()
        secondStart = now; arrived = 0; bytes = 0; longestGap = 0
    }

    @Synchronized override fun close() { codec?.runCatching { stop() }; codec?.release(); codec = null }
}
