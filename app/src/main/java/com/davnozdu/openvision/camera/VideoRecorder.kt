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
import java.io.File
import java.io.IOException
import java.io.Writer
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Writes the video of the glasses and the microphone's sound into the phone's gallery for as long as there is room.
 * The video is stored as it comes, without re-encoding. A new file starts every [SEGMENT_US]: an MP4 is readable only
 * once it is finished, so a crash costs the last piece and not the whole walk. [tap] gets everything too, and then the file may be left out: not [keep]. */
class VideoRecorder(private val context: Context, @Volatile private var keep: Boolean = true, private val tap: LiveTap? = null) {
    /** [motion] lies in the app's own folder under the name of the video: «f» lines are frames (time in the file, on the camera's clock,
     * of arrival), «g» lines are turns of the head (on the sensor's clock, of arrival, rad/s). The two clocks of the glasses differ. */
    private class Piece(val uri: Uri, val file: ParcelFileDescriptor, val muxer: MediaMuxer, val startUs: Long, val motion: Writer?) {
        var video = -1
        var sound = -1
        var lastVideoUs = -1L
        var lastSoundUs = -1L
        var frames = 0
        var gaps = 0
        var longestUs = 0L
    }

    private val info = MediaCodec.BufferInfo()
    /** 48 kHz straight from the glasses, or 16 kHz of the headset microphone. Another rate needs another encoder. */
    @Volatile var soundRate = HEADSET_RATE
        set(rate) { synchronized(this) { if (field != rate) { endSound(); field = rate } } }
    val needsHeadset get() = soundRate == HEADSET_RATE
    /** The glasses sent no sound of their own; called from the video's thread. */
    var onHeadsetNeeded: () -> Unit = {}
    private var encoder: MediaCodec? = null

    private fun openEncoder() = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
        configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, soundRate, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, if (soundRate > HEADSET_RATE) 160_000 else 64_000)
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        start()
    }
    private var openedUs = 0L
    private var soundFormat: MediaFormat? = null
    private var soundConfig: ByteArray? = null
    private var soundUs = 0L
    private var config: ByteArray? = null
    /** Video time to our clock, fixed at the first frame. */
    private var shiftUs: Long? = null
    private var piece: Piece? = null
    private var closed = false
    /** The videos in the gallery, for the history of the talk. */
    val files = java.util.concurrent.CopyOnWriteArrayList<Uri>()
    var saved = 0
        private set
    /** A file could not be finished, though others may have been. */
    @Volatile var lost = false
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
        if (tap != null) config?.let { tap.video(data, time, key, it) }
        try {
            if (key && (piece == null || time - piece!!.startUs > SEGMENT_US)) {
                // The sound track can only be added before the start: give the microphone a moment.
                if (openedUs == 0L) openedUs = now()
                if (soundFormat == null && now() - openedUs < SOUND_WAIT_US) return
                if (soundFormat == null && soundRate != HEADSET_RATE) {
                    Log.w(TAG, "no direct sound, taking the headset")
                    soundRate = HEADSET_RATE; openedUs = now()
                    onHeadsetNeeded()
                    return
                }
                finishPiece()
                if (keep) config?.let { piece = begin(it, width, height, time) }
            }
            val p = piece ?: return
            val before = p.lastVideoUs
            p.lastVideoUs = maxOf(time - p.startUs, before + 1)
            // Frames carry the time they were taken at, so only a frame lost in the glasses makes the video jerk.
            if (before >= 0) (p.lastVideoUs - before).let { if (it > GAP_US) p.gaps++; if (it > p.longestUs) p.longestUs = it }
            p.frames++
            info.set(0, data.size, p.lastVideoUs, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            p.muxer.writeSampleData(p.video, ByteBuffer.wrap(data), info)
            p.note("f,${p.lastVideoUs},$ptsUs,${now()}\n")
        } catch (e: IOException) { fail(e) } catch (e: IllegalStateException) { fail(e) }
    }

    @Synchronized fun motion(sensorUs: Long, x: Float, y: Float, z: Float) { piece?.note("g,$sensorUs,${now()},$x,$y,$z\n") }

    /** Steadying is an extra: a failure here must not break the video. */
    private fun Piece.note(line: String) { try { motion?.write(line) } catch (e: IOException) { Log.w(TAG, "motion not written", e) } }

    /** Sound at another rate than the chosen one is another microphone's and is left out. */
    @Synchronized fun sound(pcm: ShortArray, rate: Int, heardUs: Long = now()) {
        if (closed || failure != null || rate != soundRate) return
        try {
            val encoder = this.encoder ?: openEncoder().also { this.encoder = it }
            // Counted by samples; after a gap in the microphone it catches up with the clock.
            val began = heardUs - pcm.size * 1_000_000L / rate
            if (began - soundUs > 300_000) soundUs = began
            var at = 0
            while (at < pcm.size) {
                val input = encoder.dequeueInputBuffer(5_000)
                if (input < 0) { soundUs += (pcm.size - at) * 1_000_000L / rate; break }
                val buffer = encoder.getInputBuffer(input)!!.apply { clear() }.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                val n = minOf(pcm.size - at, buffer.remaining())
                buffer.put(pcm, at, n)
                encoder.queueInputBuffer(input, 0, n * 2, soundUs, 0)
                soundUs += n * 1_000_000L / rate
                at += n
                drain(encoder)
            }
        } catch (e: IOException) { fail(e) } catch (e: IllegalStateException) { fail(e) }
    }

    /** true: that was the last of it. */
    private fun drain(encoder: MediaCodec, waitUs: Long = 0): Boolean {
        while (true) {
            val output = encoder.dequeueOutputBuffer(info, waitUs)
            if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { soundFormat = encoder.outputFormat; soundConfig = encoder.outputFormat.getByteBuffer("csd-0")?.let { b -> ByteArray(b.remaining()).also { b.get(it) } }; continue }
            if (output < 0) return false
            val last = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) tap?.let { t ->
                val packet = ByteArray(info.size).also { encoder.getOutputBuffer(output)!!.duplicate().apply { position(info.offset) }.get(it) }
                soundConfig?.let { t.sound(packet, info.presentationTimeUs, it) }
            }
            val p = piece
            val time = info.presentationTimeUs - (p?.startUs ?: 0)
            if (p != null && info.size > 0 && p.sound >= 0 && time > p.lastSoundUs && time >= 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                p.lastSoundUs = time
                info.presentationTimeUs = time
                p.muxer.writeSampleData(p.sound, encoder.getOutputBuffer(output)!!, info)
            }
            encoder.releaseOutputBuffer(output, false)
            if (last) return true
        }
    }

    /** The encoder still holds the last tenth of a second: it is asked for before the file is closed. The next sound begins anew. */
    private fun endSound() {
        val old = encoder
        encoder = null
        if (old != null) {
            if ((piece?.sound ?: -1) >= 0) try {
                val input = old.dequeueInputBuffer(50_000)
                if (input >= 0) {
                    old.queueInputBuffer(input, 0, 0, soundUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    val until = now() + SOUND_END_US
                    while (!drain(old, 10_000) && now() < until) Unit
                }
            } catch (e: IllegalStateException) { Log.w(TAG, "the end of the sound is lost", e) }
            old.runCatching { stop() }
            old.release()
        }
        soundFormat = null
        soundUs = 0
        openedUs = 0
    }

    /** Another stream is about to begin, with a clock of its own. */
    @Synchronized fun cut() { endSound(); finishPiece(); shiftUs = null; config = null }

    /** Closes the last file; returns how many were saved. */
    @Synchronized fun finish(): Int {
        if (closed) return saved
        closed = true
        endSound()
        finishPiece()
        return saved
    }

    private fun fail(e: Exception) {
        Log.e(TAG, "recording failed", e)
        // Whoever watches it live goes on watching.
        if (tap != null) { keep = false; lost = true } else failure = "Запись прервалась, проверьте свободное место"
        finishPiece()
    }

    private fun begin(config: ByteArray, width: Int, height: Int, startUs: Long): Piece {
        val resolver = context.contentResolver
        val name = "ochki_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Очки")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }) ?: throw IOException("Галерея недоступна")
        var file: ParcelFileDescriptor? = null
        var muxer: MediaMuxer? = null
        var motion: Writer? = null
        try {
            file = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("Галерея недоступна")
            motion = try { context.getExternalFilesDir("motion")?.let { File(it, "$name.csv").bufferedWriter() } } catch (e: IOException) { Log.w(TAG, "no motion file", e); null }
            muxer = MediaMuxer(file.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val p = Piece(uri, file, muxer, startUs, motion)
            p.video = muxer.addTrack(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(config))
            })
            soundFormat?.let { p.sound = p.muxer.addTrack(it) }
            muxer.start()
            return p
        } catch (e: Exception) {
            // Nothing half begun is left in the gallery.
            muxer?.release()
            runCatching { motion?.close() }
            runCatching { file?.close() }
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun finishPiece() {
        val p = piece ?: return
        piece = null
        val good = runCatching { p.muxer.stop() }.onFailure { Log.e(TAG, "file not finished", it) }.isSuccess
        p.muxer.release()
        p.file.close()
        Log.i(TAG, "${p.frames} frames in ${p.lastVideoUs / 1000} ms, ${p.gaps} gaps, longest ${p.longestUs / 1000} ms")
        runCatching { p.motion?.close() }
        if (good) {
            context.contentResolver.update(p.uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            saved++
            files += p.uri
        } else { lost = true; context.contentResolver.delete(p.uri, null, null) }
    }

    private fun now() = System.nanoTime() / 1000

    private companion object {
        const val TAG = "VideoRecorder"
        const val HEADSET_RATE = 16_000
        const val SOUND_END_US = 300_000L
        const val SOUND_WAIT_US = 2_000_000L
        /** One and a half frames at 30 a second. */
        const val GAP_US = 50_000L
        const val SEGMENT_US = 10 * 60 * 1_000_000L
    }
}
