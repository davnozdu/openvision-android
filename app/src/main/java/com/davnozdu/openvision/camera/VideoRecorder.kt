package com.davnozdu.openvision.camera

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import java.io.IOException
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Writes the video of the glasses and the microphone's sound into the phone's gallery for as long as there is room.
 * The video is stored as it comes, without re-encoding. A new file starts every [SEGMENT_US]: an MP4 is readable only
 * once it is finished, so a crash costs the last piece and not the whole walk. */
class VideoRecorder(private val context: Context) {
    private class Piece(val uri: Uri, val file: ParcelFileDescriptor, val muxer: MediaMuxer, val startUs: Long) {
        var video = -1
        var sound = -1
        var lastVideoUs = -1L
        var lastSoundUs = -1L
    }

    private val info = MediaCodec.BufferInfo()
    private val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
        configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SOUND_RATE, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        start()
    }
    private val openedUs = now()
    private var soundFormat: MediaFormat? = null
    private var soundUs = 0L
    private var config: ByteArray? = null
    /** Video time to our clock, fixed at the first frame. */
    private var shiftUs: Long? = null
    private var piece: Piece? = null
    private var closed = false
    var saved = 0
        private set
    /** Why the recording broke off, if it did. */
    @Volatile var failure: String? = null
        private set

    @Synchronized fun video(data: ByteArray, ptsUs: Long, width: Int, height: Int) {
        if (closed || failure != null) return
        Hevc.config(data)?.let { config = it }
        val shift = shiftUs ?: (now() - ptsUs).also { shiftUs = it }
        val time = ptsUs + shift
        val key = Hevc.isKey(data)
        try {
            if (key && (piece == null || time - piece!!.startUs > SEGMENT_US)) {
                // The sound track can only be added before the start: give the microphone a moment.
                if (soundFormat == null && now() - openedUs < SOUND_WAIT_US) return
                finishPiece()
                config?.let { piece = begin(it, width, height, time) }
            }
            val p = piece ?: return
            p.lastVideoUs = maxOf(time - p.startUs, p.lastVideoUs + 1)
            info.set(0, data.size, p.lastVideoUs, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            p.muxer.writeSampleData(p.video, ByteBuffer.wrap(data), info)
        } catch (e: IOException) { fail(e) } catch (e: IllegalStateException) { fail(e) }
    }

    @Synchronized fun sound(pcm: ShortArray, n: Int) {
        if (closed || failure != null) return
        try {
            val input = encoder.dequeueInputBuffer(0)
            if (input >= 0) {
                encoder.getInputBuffer(input)!!.apply { clear(); order(java.nio.ByteOrder.nativeOrder()).asShortBuffer().put(pcm, 0, n) }
                // Counted by samples; after a gap in the microphone it catches up with the clock.
                val began = now() - n * 1_000_000L / SOUND_RATE
                if (began - soundUs > 300_000) soundUs = began
                encoder.queueInputBuffer(input, 0, n * 2, soundUs, 0)
                soundUs += n * 1_000_000L / SOUND_RATE
            }
            while (true) {
                val output = encoder.dequeueOutputBuffer(info, 0)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { soundFormat = encoder.outputFormat; continue }
                if (output < 0) break
                val p = piece
                val time = info.presentationTimeUs - (p?.startUs ?: 0)
                if (p != null && p.sound >= 0 && time > p.lastSoundUs && time >= 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    p.lastSoundUs = time
                    info.presentationTimeUs = time
                    p.muxer.writeSampleData(p.sound, encoder.getOutputBuffer(output)!!, info)
                }
                encoder.releaseOutputBuffer(output, false)
            }
        } catch (e: IllegalStateException) { fail(e) }
    }

    /** Closes the last file; returns how many were saved. */
    @Synchronized fun finish(): Int {
        if (closed) return saved
        closed = true
        finishPiece()
        encoder.runCatching { stop() }
        encoder.release()
        return saved
    }

    private fun fail(e: Exception) {
        Log.e(TAG, "recording failed", e)
        failure = "Запись прервалась, проверьте свободное место"
        finishPiece()
    }

    private fun begin(config: ByteArray, width: Int, height: Int, startUs: Long): Piece {
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "ochki_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date()) + ".mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Очки")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }) ?: throw IOException("Галерея недоступна")
        val file = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("Галерея недоступна")
        val p = Piece(uri, file, MediaMuxer(file.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4), startUs)
        p.video = p.muxer.addTrack(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(config))
        })
        soundFormat?.let { p.sound = p.muxer.addTrack(it) }
        p.muxer.start()
        return p
    }

    private fun finishPiece() {
        val p = piece ?: return
        piece = null
        val good = runCatching { p.muxer.stop() }.onFailure { Log.e(TAG, "file not finished", it) }.isSuccess
        p.muxer.release()
        p.file.close()
        if (good) {
            context.contentResolver.update(p.uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            saved++
        } else context.contentResolver.delete(p.uri, null, null)
    }

    private fun now() = System.nanoTime() / 1000

    private companion object {
        const val TAG = "VideoRecorder"
        const val SOUND_RATE = 16_000
        const val SOUND_WAIT_US = 2_000_000L
        const val SEGMENT_US = 10 * 60 * 1_000_000L
    }
}
