// From Visor by macedonga (https://github.com/macedonga/visor), Transcoder.kt, reworked for this app.
// SPDX-License-Identifier: AGPL-3.0-only, see docs/licenses/AGPL-3.0.txt
package com.davnozdu.openvision.live

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The phone's decoder draws straight into its encoder, so no picture passes through memory. Both callbacks come on a thread of its own. */
class AvcTranscoder(width: Int, height: Int, config: ByteArray, bitrate: Int, frameRate: Int,
                    private val settings: (ByteArray) -> Unit, private val frame: (Long, Boolean, ByteArray) -> Unit) : Transcoder {
    private val thread = HandlerThread("avc-transcoder").apply { start() }
    private var encoder: MediaCodec? = null
    private var decoder: MediaCodec? = null
    private var surface: Surface? = null
    private val free = LinkedBlockingQueue<Int>()
    @Volatile override var failed = false
        private set

    init {
        val handler = Handler(thread.looper)
        try {
            val into = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also { encoder = it }
            into.setCallback(object : Codec() {
                override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                    try {
                        val buffer = codec.getOutputBuffer(index)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset).limit(info.offset + info.size)
                            val bytes = ByteArray(info.size).also { buffer.get(it) }
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) settings(bytes)
                            else frame(info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0, bytes)
                        }
                        codec.releaseOutputBuffer(index, false)
                    } catch (_: IllegalStateException) { failed = true }
                }
            }, handler)
            into.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                // Frames out of order would need times that are not sent.
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val drawn = into.createInputSurface().also { surface = it }
            into.start()

            val from = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC).also { decoder = it }
            from.setCallback(object : Codec() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) { free.offer(index) }
                // Drawn with its own time, which the encoder keeps.
                override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                    try { codec.releaseOutputBuffer(index, info.presentationTimeUs * 1000) } catch (_: IllegalStateException) { failed = true }
                }
            }, handler)
            from.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(config))
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4 shl 20)
            }, drawn, null, 0)
            from.start()
        } catch (e: Exception) { release(); throw e }
    }

    private abstract inner class Codec : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit
        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) { failed = true }
    }

    override fun feed(data: ByteArray, timeUs: Long): Boolean {
        val decoder = decoder ?: return false
        try {
            val index = free.poll(1, TimeUnit.SECONDS) ?: return false
            val buffer = decoder.getInputBuffer(index) ?: return false
            buffer.clear()
            val fits = buffer.capacity() >= data.size
            if (fits) buffer.put(data)
            decoder.queueInputBuffer(index, 0, if (fits) data.size else 0, timeUs, 0)
            return fits
        } catch (_: IllegalStateException) { failed = true; return false }
    }

    override fun release() {
        for (codec in listOf(decoder, encoder)) { codec?.runCatching { stop() }; codec?.runCatching { release() } }
        decoder = null; encoder = null
        surface?.release(); surface = null
        thread.quitSafely()
    }
}
