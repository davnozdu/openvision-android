package com.davnozdu.openvision.speech

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Writes the sound of the microphone for as long as there is room. While it goes on it lies in the app's own folder as [Adts], which survives
 * a crash; in the end it becomes one ordinary M4A among the phone's recordings. */
class Dictaphone(private val context: Context) {
    private val draft = File(folder(context).apply { mkdirs() }, "zvuk_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date()) + ".aac")
    private var out: OutputStream? = null
    private var encoder: MediaCodec? = null
    private val info = MediaCodec.BufferInfo()
    private var samples = 0L
    private var closed = false
    @Volatile var failed = false
        private set

    @Synchronized fun sound(pcm: ShortArray, n: Int) {
        if (closed || failed) return
        try {
            val codec = encoder ?: open()
            var at = 0
            while (at < n) {
                val input = codec.dequeueInputBuffer(100_000)
                if (input < 0) { drain(codec); continue }
                val buffer = codec.getInputBuffer(input)!!.apply { clear() }.order(ByteOrder.nativeOrder()).asShortBuffer()
                val part = minOf(n - at, buffer.remaining())
                buffer.put(pcm, at, part)
                codec.queueInputBuffer(input, 0, part * 2, samples * 1_000_000 / RATE, 0)
                samples += part
                at += part
                drain(codec)
            }
        } catch (e: IOException) { fail(e) } catch (e: IllegalStateException) { fail(e) }
    }

    private fun fail(e: Exception) { Log.e(TAG, "sound not written", e); failed = true }

    private fun open(): MediaCodec {
        out = draft.outputStream().buffered(1 shl 14)
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also { encoder = it }
        codec.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        return codec
    }

    /** true: that was the last of it. */
    private fun drain(codec: MediaCodec, waitUs: Long = 0): Boolean {
        while (true) {
            val output = codec.dequeueOutputBuffer(info, waitUs)
            if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (output < 0) return false
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val packet = ByteArray(info.size).also { codec.getOutputBuffer(output)!!.apply { position(info.offset) }.get(it) }
                out!!.apply { write(Adts.header(RATE, packet.size)); write(packet) }
            }
            codec.releaseOutputBuffer(output, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
        }
    }

    /** The finished recording and its length in seconds; null when nothing was heard. */
    @Synchronized fun finish(): Pair<Uri, Int>? {
        if (closed) return null
        closed = true
        val codec = encoder
        encoder = null
        if (codec != null) {
            try {
                val input = codec.dequeueInputBuffer(100_000)
                if (input >= 0) {
                    codec.queueInputBuffer(input, 0, 0, samples * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    val until = System.nanoTime() + 500_000_000
                    while (!drain(codec, 10_000) && System.nanoTime() < until) Unit
                }
            } catch (e: IOException) { fail(e) } catch (e: IllegalStateException) { fail(e) }
            codec.runCatching { stop() }
            codec.release()
        }
        try { out?.close() } catch (e: IOException) { fail(e) }
        if (!draft.exists()) return null
        return publish(context, draft)
    }

    companion object {
        private const val TAG = "Dictaphone"
        private const val RATE = NativeAsr.RATE
        private fun folder(context: Context) = File(context.filesDir, "dictaphone")

        /** Recordings that broke off with the app: they are finished now. */
        fun rescue(context: Context) {
            for (f in folder(context).listFiles().orEmpty()) try { publish(context, f)?.let { Log.i(TAG, "${f.name} saved, ${it.second} s") } } catch (e: Exception) { Log.w(TAG, "${f.name} not saved", e) }
        }

        /** The draft goes away only once the recording is whole. */
        private fun publish(context: Context, draft: File): Pair<Uri, Int>? {
            val resolver = context.contentResolver
            var packets = 0L
            draft.inputStream().buffered(1 shl 16).use { from ->
                var packet = Adts.next(from)
                if (packet == null) { draft.delete(); return null }
                val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, draft.nameWithoutExtension + ".m4a")
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_RECORDINGS + "/Очки")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }) ?: throw IOException("no place for the recording")
                try {
                    (resolver.openFileDescriptor(uri, "rw") ?: throw IOException("no file for the recording")).use { file ->
                        val muxer = MediaMuxer(file.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                        try {
                            val track = muxer.addTrack(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply { setByteBuffer("csd-0", ByteBuffer.wrap(Adts.config(RATE))) })
                            muxer.start()
                            val info = MediaCodec.BufferInfo()
                            while (packet != null) {
                                info.set(0, packet.size, packets * Adts.PACKET * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                                muxer.writeSampleData(track, ByteBuffer.wrap(packet), info)
                                packets++
                                packet = Adts.next(from)
                            }
                            muxer.stop()
                        } finally { muxer.release() }
                    }
                    resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
                } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
                draft.delete()
                return uri to (packets * Adts.PACKET / RATE).toInt()
            }
        }
    }
}
