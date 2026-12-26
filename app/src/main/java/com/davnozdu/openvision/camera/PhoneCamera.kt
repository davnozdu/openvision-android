package com.davnozdu.openvision.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The phone's back camera: when it is asked for, or the glasses are not there. */
class PhoneCamera(private val context: Context, private val owner: LifecycleOwner) : CameraSource {
    private var provider: ProcessCameraProvider? = null
    private var capture: ImageCapture? = null

    private var film: Recording? = null
    private var ended: CompletableDeferred<Uri?>? = null
    val filming get() = film != null

    /** The picture is being exposed at this moment; its bytes come later. */
    var onShutter: () -> Unit = {}

    override suspend fun open() { ensureOpen() }

    private var best = false
    private val opening = Mutex()

    private enum class Sight { DARK, BLURRED, SHARP }
    /** The camera keeps the picture sharp by itself while it runs, and says with every frame whether it is: nothing has to be begun anew. */
    private val sight = MutableStateFlow(Sight.DARK)
    private val frames = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            val focus = result.get(CaptureResult.CONTROL_AF_STATE)
            val light = result.get(CaptureResult.CONTROL_AE_STATE)
            val sharp = focus == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED || focus == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
            sight.value = if (sharp && light != CaptureResult.CONTROL_AE_STATE_SEARCHING) Sight.SHARP else Sight.BLURRED
        }
    }

    /** The shutter goes at the first sharp frame. A bare wall is never sharp: then the picture is taken as it is. */
    private suspend fun focused() {
        val began = SystemClock.elapsedRealtime()
        withTimeoutOrNull(START_MS) { sight.first { it != Sight.DARK } }
        val seen = SystemClock.elapsedRealtime()
        withTimeoutOrNull(FOCUS_MS) { sight.first { it == Sight.SHARP } }
        Log.i(TAG, "first frame after ${seen - began} ms, ${sight.value} after ${SystemClock.elapsedRealtime() - seen} ms more")
    }

    /** [fine]: all that the phone can do, however long it takes; otherwise the focus is our own work and the shutter does not wait. */
    @OptIn(ExperimentalCamera2Interop::class)
    private suspend fun ensureOpen(fine: Boolean = false): ImageCapture = withContext(Dispatchers.Main) { opening.withLock {
        capture?.takeIf { best == fine } ?: try {
            val cameras = ProcessCameraProvider.awaitInstance(context)
            val use = ImageCapture.Builder().setCaptureMode(if (fine) ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY else ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setJpegQuality(97)
                .also { Camera2Interop.Extender(it).setSessionCaptureCallback(frames) }.build()
            cameras.unbindAll()
            sight.value = Sight.DARK
            cameras.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, use)
            provider = cameras
            best = fine
            use.also { capture = it }
        } catch (e: IllegalArgumentException) { throw CameraException("Камера телефона недоступна") }
    } }

    // Android may refuse the camera silently to an app that is not on the screen.
    override suspend fun capture(): Photo = shot(false)
    override suspend fun captureBest(quick: Boolean, fine: Boolean): Photo = shot(fine)

    private suspend fun shot(fine: Boolean): Photo = withTimeoutOrNull(if (fine) 8000 else 4500) { take(fine) }
        ?: throw CameraException("Телефон не дал включить свою камеру. Разблокируйте его и попробуйте ещё раз")

    /** A video with the sound of the phone's own microphone, straight into the gallery. [onBreak]: it ended by itself. */
    @SuppressLint("MissingPermission")
    suspend fun film(onBreak: () -> Unit) = withContext(Dispatchers.Main) {
        val cameras = ProcessCameraProvider.awaitInstance(context)
        val recorder = Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD))).build()
        val use = VideoCapture.withOutput(recorder)
        cameras.unbindAll()
        capture = null
        try { cameras.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, use) } catch (e: IllegalArgumentException) { throw CameraException("Камера телефона недоступна") }
        provider = cameras
        val name = "phone_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
        val place = MediaStoreOutputOptions.Builder(context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Очки")
        }).build()
        val begun = CompletableDeferred<Unit>()
        val end = CompletableDeferred<Uri?>()
        ended = end
        film = recorder.prepareRecording(context, place).withAudioEnabled().start(ContextCompat.getMainExecutor(context)) { event ->
            // The first pictures are really there, not only asked for.
            if (event is VideoRecordEvent.Status && event.recordingStats.numBytesRecorded > 0) begun.complete(Unit)
            if (event is VideoRecordEvent.Finalize) {
                val uri = event.outputResults.outputUri.takeIf { it != Uri.EMPTY && event.error != VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA }
                val alone = ended === end && film != null && begun.isCompleted
                end.complete(uri)
                if (alone) onBreak()
            }
        }
        // Android may refuse the camera silently to an app that is not on the screen.
        var going = false
        try { going = withTimeoutOrNull(6000) { begun.await(); true } == true } finally { if (!going) stopFilm() }
        if (!going) throw CameraException("Телефон не дал включить свою камеру. Разблокируйте его и попробуйте ещё раз")
    }

    /** The video in the gallery; null when nothing came of it. */
    suspend fun stopFilm(): Uri? = withContext(NonCancellable + Dispatchers.Main) {
        val old = film ?: return@withContext null
        val end = ended
        // From here on its end is no surprise.
        ended = null
        old.stop()
        val uri = withTimeoutOrNull(5000) { end?.await() }
        film = null
        close()
        uri
    }

    /** Without waiting: the file is finished by Android itself. */
    fun drop() { ended = null; film?.stop(); film = null; close() }

    private suspend fun take(fine: Boolean): Photo {
        if (filming) throw CameraException("Телефон сейчас пишет видео. Сначала остановите запись")
        val use = ensureOpen(fine)
        if (!fine) focused()
        return suspendCancellableCoroutine { continuation ->
            use.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureStarted() = onShutter()

                override fun onCaptureSuccess(image: ImageProxy) {
                    val bytes = image.use { it.planes[0].buffer.let { b -> ByteArray(b.remaining()).also(b::get) } }
                    if (continuation.isActive) continuation.resume(Photo.of(bytes, "image/jpeg"))
                }

                override fun onError(e: ImageCaptureException) {
                    if (continuation.isActive) continuation.resumeWithException(CameraException("Камера телефона не сделала снимок"))
                }
            })
        }
    }

    override fun close() {
        // A photo with the glasses must not end a video with the phone.
        if (filming) return
        provider?.unbindAll(); provider = null; capture = null; sight.value = Sight.DARK
    }

    private companion object {
        const val TAG = "PhoneCamera"
        const val START_MS = 1500L
        const val FOCUS_MS = 400L
    }
}
