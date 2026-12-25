package com.davnozdu.openvision.camera

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import android.view.Surface

/** Shows the compressed video of the glasses on a surface. Calls come from one thread at a time. */
class HevcView(private val surface: Surface) : AutoCloseable {
    private var codec: MediaCodec? = null
    private val info = MediaCodec.BufferInfo()

    @Synchronized fun show(frame: ByteArray, width: Int, height: Int, timeUs: Long, isConfig: Boolean) {
        try {
            val decoder = codec ?: MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC).also {
                codec = it
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height)
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                it.configure(format, surface, null, 0)
                it.start()
            }
            val input = decoder.dequeueInputBuffer(20_000)
            if (input >= 0) {
                decoder.getInputBuffer(input)!!.apply { clear(); put(frame) }
                decoder.queueInputBuffer(input, 0, frame.size, timeUs, if (isConfig) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0)
            }
            while (true) {
                val output = decoder.dequeueOutputBuffer(info, 0)
                if (output >= 0) decoder.releaseOutputBuffer(output, true)
                else if (output != MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) break
            }
        } catch (e: IllegalStateException) {
            // MediaCodec.CodecException too: start again from the next key frame.
            Log.w("HevcView", "decoder restarted", e)
            close()
        }
    }

    @Synchronized override fun close() { codec?.runCatching { stop() }; codec?.release(); codec = null }
}
