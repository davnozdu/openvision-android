package com.davnozdu.openvision.camera

import android.graphics.Bitmap
import android.util.Log
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.Stream
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.photo.types.PhotoCaptureData
import com.meta.wearable.dat.camera.photo.types.PhotoQuality
import com.meta.wearable.dat.camera.photo.types.PhotoResolution
import com.meta.wearable.dat.camera.photo.types.PhotoState
import com.meta.wearable.dat.camera.removeCamera
import com.meta.wearable.dat.camera.types.AudioCodec
import com.meta.wearable.dat.camera.types.AudioSampleRate
import com.meta.wearable.dat.camera.types.PhotoData
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoFrame
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder

/** The frame's bytes; its own buffer is reused by the SDK. */
fun VideoFrame.bytes() = ByteArray(buffer.remaining()).also { buffer.duplicate().get(it) }

/** The camera of the Meta glasses through the Device Access Toolkit: session → camera → stream → photo. */
class GlassesCamera(
    private val scope: CoroutineScope,
    // For photos alone the smallest stream costs the least battery and Bluetooth.
    private var quality: VideoQuality = VideoQuality.LOW,
    private var frameRate: Int = 2,
) : CameraSource {
    private val lock = Mutex()
    private var session: DeviceSession? = null
    private var camera: Camera? = null
    private var watch: Job? = null
    private var recording: Job? = null
    /** Sound of the glasses' own microphones along with the video; only while recording. */
    private var codec: AudioCodec? = null
    @Volatile private var lastError: String? = null

    override suspend fun open() = lock.withLock { ensureStreaming(); Unit }

    /** Live HEVC video; [onStream] is called before the start, so that the decoder gets the very first frames. */
    suspend fun openVideo(onStream: (Stream) -> Unit): Stream = lock.withLock { ensureStreaming(onStream).stream }

    override suspend fun record(recorder: VideoRecorder, onEnd: () -> Unit) = lock.withLock {
        close()
        quality = VideoQuality.HIGH
        frameRate = 30
        var allowed = false
        Wearables.checkPermissionStatus(Permission.MICROPHONE).fold(onSuccess = { allowed = it == PermissionStatus.Granted }, onFailure = { _, _ -> })
        try {
            if (allowed) try { recordWith(recorder, AudioCodec.PCM(AudioSampleRate.RATE_48000, 1), onEnd); return@withLock } catch (e: CameraException) {
                Log.w(TAG, "no direct sound", e)
                recording?.cancel(); recording = null
                close()
            }
            recordWith(recorder, null, onEnd)
        } catch (e: CameraException) { stopRecording(); throw e }
    }

    private suspend fun recordWith(recorder: VideoRecorder, sound: AudioCodec?, onEnd: () -> Unit) {
        codec = sound
        recorder.soundRate = if (sound != null) 48_000 else 16_000
        ensureStreaming { stream ->
            recording = scope.launch {
                launch(Dispatchers.IO) {
                    // Late frames wait in memory while the storage is busy: a lost one would spoil the video until the next key frame.
                    stream.videoStream.buffer(Channel.UNLIMITED).collect { frame ->
                        if (frame.isCompressed) recorder.video(frame.bytes(), frame.presentationTimeUs, frame.width, frame.height)
                    }
                }
                session?.let { recordMotion(it, recorder) }
                if (sound != null) launch(Dispatchers.IO) {
                    stream.audioStream.buffer(Channel.UNLIMITED).collect { frame ->
                        val samples = frame.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        recorder.sound(ShortArray(samples.remaining()).also { samples.get(it) }, 48_000)
                    }
                }
                stream.state.first { it == StreamState.STREAMING }
                // A tap on the glasses only pauses the stream, and the next tap goes on in the same file.
                stream.state.first { it == StreamState.STOPPED || it == StreamState.CLOSED }
                onEnd()
            }
        }
    }

    override fun stopRecording() {
        recording?.cancel(); recording = null
        codec = null
        quality = VideoQuality.LOW
        frameRate = 2
        close()
    }

    /** A separate photo in full resolution. It cannot be taken while video runs, and older firmware may not have it: then a video frame serves. */
    override suspend fun captureBest(): Photo {
        val best = lock.withLock { if (recording != null) null else fullPhoto() }
        return best ?: capture()
    }

    private suspend fun fullPhoto(): Photo? {
        checkAccess()
        val current = connect()
        dropCamera()
        var added: Camera? = null
        current.addCamera(StreamConfiguration(videoQuality = quality, frameRate = frameRate, compressVideo = true))
            .fold(onSuccess = { added = it }, onFailure = { error, _ -> Log.w(TAG, "full photo: ${error.description}") })
        camera = added ?: return null
        val began = System.nanoTime()
        try {
            val photo = added!!.photo
            return coroutineScope {
                val failed = async(start = CoroutineStart.UNDISPATCHED) { photo.errors.first() }
                val taken = async(start = CoroutineStart.UNDISPATCHED) { photo.photoStream.first() }
                val data = withTimeoutOrNull(FULL_PHOTO_MS) {
                    val ready = async { photo.state.first { it == PhotoState.STARTED } }
                    val started = select { ready.onAwait { true }; failed.onAwait { false } }
                    if (!started) { ready.cancel(); null } else {
                        photo.capturePhoto(PhotoResolution.FULL, PhotoQuality.HIGH)
                        select<PhotoCaptureData?> { taken.onAwait { it }; failed.onAwait { null } }
                    }
                }
                if (failed.isCompleted) Log.w(TAG, "full photo: ${failed.await().description}")
                failed.cancel(); taken.cancel()
                data?.let {
                    Log.i(TAG, "full photo: ${it.imageData.size} bytes in ${(System.nanoTime() - began) / 1_000_000} ms")
                    val jpeg = it.imageData.size > 2 && it.imageData[0] == 0xFF.toByte() && it.imageData[1] == 0xD8.toByte()
                    Photo.of(it.imageData, if (jpeg) "image/jpeg" else "image/heic")
                }
            }
        } finally { dropCamera() }
    }

    override suspend fun capture(): Photo = lock.withLock {
        val stream = ensureStreaming().stream
        var data: PhotoData? = null
        var failure: String? = null
        withTimeoutOrNull(CAPTURE_MS) {
            stream.capturePhoto().fold(onSuccess = { data = it }, onFailure = { error, _ -> failure = error.description })
        }
        when (val photo = data) {
            is PhotoData.HEIC -> Photo.of(ByteArray(photo.data.remaining()).also { photo.data.duplicate().get(it) }, "image/heic")
            is PhotoData.Bitmap -> Photo.of(ByteArrayOutputStream().also { photo.bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray(), "image/jpeg")
            null -> { if (recording == null) close(); throw CameraException("Очки не сделали снимок" + reason(failure)) }
        }
    }

    private suspend fun ensureStreaming(onStream: (Stream) -> Unit = {}): Camera {
        camera?.let { if (it.stream.state.value == StreamState.STREAMING) return it }
        if (recording != null) throw CameraException("Запись на паузе, коснитесь очков, чтобы продолжить")
        lastError = null
        checkAccess()

        val current = connect()
        dropCamera()
        var added: Camera? = null
        current.addCamera(StreamConfiguration(audioCodec = codec, videoQuality = quality, frameRate = frameRate, compressVideo = true))
            .fold(onSuccess = { added = it }, onFailure = { error, _ -> lastError = error.description })
        val opened = added ?: run { close(); throw CameraException("Камера очков не включилась" + reason(lastError)) }
        camera = opened
        if (frameRate > 2) raiseBitrate(opened.stream)
        if (frameRate > 2 && wifi) askForWifi(opened.stream)
        onStream(opened.stream)
        opened.stream.start().onFailure { error, _ -> lastError = error.description }
        if (withTimeoutOrNull(if (wifi) 2 * CONNECT_MS else CONNECT_MS) { opened.stream.state.first { it == StreamState.STREAMING } } == null) {
            close()
            throw CameraException("Камера очков не включилась" + reason(lastError))
        }
        return opened
    }

    /** On iOS the video comes over Wi-Fi; on Android the SDK asks the Meta AI app for Bluetooth only, though it can ask for Wi-Fi Direct as well.
     * Here it asks for Wi-Fi first and by itself falls back to Bluetooth when Meta AI refuses or the link does not come up. */
    private fun askForWifi(stream: Stream) {
        try {
            val manager = stream.javaClass.getDeclaredField("connectivityManager").apply { isAccessible = true }.get(stream)!!
            val lifecycle = manager.javaClass.getDeclaredField("lifecycle").apply { isAccessible = true }.get(manager)!!
            for (owner in listOf(manager, lifecycle)) owner.javaClass.getDeclaredField("targetStates").apply { isAccessible = true }.set(owner, listOf(WIFI, BLUETOOTH))
            Log.i(TAG, "asking for Wi-Fi first")
        } catch (e: ReflectiveOperationException) { Log.w(TAG, "the SDK has changed, Bluetooth stays", e) }
    }

    /** The SDK asks the glasses for 750 kbit/s at most, whatever the size of the picture, and has no setting for it.
     * Bluetooth carries more; the glasses themselves go lower when it does not. */
    private fun raiseBitrate(stream: Stream) {
        try {
            val format = stream.javaClass.getDeclaredField("videoFormat").apply { isAccessible = true }.get(stream)!!
            val field = format.javaClass.getDeclaredField("bitRate").apply { isAccessible = true }
            val before = field.getInt(format)
            field.setInt(format, bitrate)
            Log.i(TAG, "bitrate $before -> ${field.getInt(format)}")
        } catch (e: ReflectiveOperationException) { Log.w(TAG, "the SDK has changed, its own bitrate stays", e) }
    }

    /** The running session, or a new one. */
    private suspend fun connect(): DeviceSession {
        session?.let { if (it.state.value == DeviceSessionState.STARTED) return it }
        close()
        var created: DeviceSession? = null
        // The previous session ends a moment after it was told to; until then the glasses take no new one.
        for (attempt in 1..SESSION_ATTEMPTS) {
            Wearables.createSession(AutoDeviceSelector()).fold(onSuccess = { created = it }, onFailure = { error, _ -> lastError = error.description })
            if (created != null || lastError?.contains("already exists") != true) break
            delay(1000)
        }
        val current = created ?: throw CameraException("Очки не подключены" + reason(lastError))
        session = current
        watch = scope.launch { current.errors.collect { lastError = it.description } }
        current.start()
        val state = withTimeoutOrNull(CONNECT_MS) {
            current.state.first { it == DeviceSessionState.STARTED || it == DeviceSessionState.STOPPED }
        }
        if (state != DeviceSessionState.STARTED) { close(); throw CameraException("Очки не ответили, наденьте их и попробуйте снова" + reason(lastError)) }
        return current
    }

    /** A stopped camera cannot be started again; the session takes a new one only after the old one is removed. */
    private fun dropCamera() {
        val old = camera ?: return
        camera = null
        old.stop()
        session?.removeCamera()
    }

    /** The grant is kept in the glasses: until the link to them is up the question fails or times out, which is not a refusal. */
    private suspend fun checkAccess() {
        for (attempt in 1..ACCESS_ATTEMPTS) {
            var status: PermissionStatus? = null
            Wearables.checkPermissionStatus(Permission.CAMERA).fold(onSuccess = { status = it },
                onFailure = { error, _ -> lastError = error.description; Log.w(TAG, "access check $attempt: ${error.description}") })
            when (status) {
                PermissionStatus.Granted -> { lastError = null; return }
                PermissionStatus.Denied -> throw CameraException("Камера очков не разрешена. Откройте Настройки, Очки, Доступ к камере")
                else -> delay(1000)
            }
        }
        throw CameraException("Очки не отвечают. Наденьте их и попробуйте ещё раз" + reason(lastError))
    }

    private fun reason(text: String?) = if (text.isNullOrBlank()) "" else ". $text"

    override fun close() {
        watch?.cancel(); watch = null
        camera?.stop(); camera = null
        session?.stop(); session = null
    }

    companion object {
        /** Limit for the live video, bit/s. Measured: 1100 keeps 30 frames, at 1300 Bluetooth falls behind after some seconds. */
        @Volatile var bitrate = 1_100_000
        /** An experiment, switched on from the computer. */
        @Volatile var wifi = false
        /** The SDK's own numbers of the links. */
        private const val WIFI = 2
        private const val BLUETOOTH = 1
        private const val TAG = "GlassesCamera"
        private const val ACCESS_ATTEMPTS = 3
        private const val SESSION_ATTEMPTS = 10
        private const val CONNECT_MS = 15_000L
        private const val FULL_PHOTO_MS = 25_000L
        private const val CAPTURE_MS = 12_000L
    }
}
