package com.davnozdu.openvision.camera

import android.graphics.Bitmap
import android.util.Log
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.Stream
import com.meta.wearable.dat.camera.addCamera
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream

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
    @Volatile private var lastError: String? = null

    override suspend fun open() = lock.withLock { ensureStreaming(); Unit }

    /** Live HEVC video; [onStream] is called before the start, so that the decoder gets the very first frames. */
    suspend fun openVideo(onStream: (Stream) -> Unit): Stream = lock.withLock { ensureStreaming(onStream).stream }

    override suspend fun record(recorder: VideoRecorder, onEnd: () -> Unit) = lock.withLock {
        close()
        quality = VideoQuality.HIGH
        frameRate = 24
        try {
            ensureStreaming { stream ->
                recording = scope.launch {
                    launch(Dispatchers.IO) {
                        // Late frames wait in memory while the storage is busy: a lost one would spoil the video until the next key frame.
                        stream.videoStream.buffer(Channel.UNLIMITED).collect { frame ->
                            if (frame.isCompressed) recorder.video(frame.bytes(), frame.presentationTimeUs, frame.width, frame.height)
                        }
                    }
                    stream.state.first { it == StreamState.STREAMING }
                    // A tap on the glasses only pauses the stream, and the next tap goes on in the same file.
                    stream.state.first { it == StreamState.STOPPED || it == StreamState.CLOSED }
                    onEnd()
                }
            }
            Unit
        } catch (e: CameraException) { stopRecording(); throw e }
    }

    override fun stopRecording() {
        recording?.cancel(); recording = null
        quality = VideoQuality.LOW
        frameRate = 2
        close()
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
        close()
        lastError = null
        checkAccess()

        var created: DeviceSession? = null
        Wearables.createSession(AutoDeviceSelector()).fold(onSuccess = { created = it }, onFailure = { error, _ -> lastError = error.description })
        val current = created ?: throw CameraException("Очки не подключены" + reason(lastError))
        session = current
        watch = scope.launch { current.errors.collect { lastError = it.description } }
        current.start()
        val state = withTimeoutOrNull(CONNECT_MS) {
            current.state.first { it == DeviceSessionState.STARTED || it == DeviceSessionState.STOPPED }
        }
        if (state != DeviceSessionState.STARTED) { close(); throw CameraException("Очки не ответили, наденьте их и попробуйте снова" + reason(lastError)) }

        var added: Camera? = null
        current.addCamera(StreamConfiguration(videoQuality = quality, frameRate = frameRate, compressVideo = true))
            .fold(onSuccess = { added = it }, onFailure = { error, _ -> lastError = error.description })
        val opened = added ?: run { close(); throw CameraException("Камера очков не включилась" + reason(lastError)) }
        camera = opened
        onStream(opened.stream)
        opened.stream.start().onFailure { error, _ -> lastError = error.description }
        if (withTimeoutOrNull(CONNECT_MS) { opened.stream.state.first { it == StreamState.STREAMING } } == null) {
            close()
            throw CameraException("Камера очков не включилась" + reason(lastError))
        }
        return opened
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

    private companion object {
        const val TAG = "GlassesCamera"
        const val ACCESS_ATTEMPTS = 3
        const val CONNECT_MS = 15_000L
        const val CAPTURE_MS = 12_000L
    }
}
