package com.davnozdu.openvision.camera

import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.CameraControl
import android.util.Log
import android.os.SystemClock
import android.annotation.SuppressLint
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The phone's back camera: when it is asked for, or the glasses are not there. */
class PhoneCamera(private val context: Context, private val owner: LifecycleOwner) : CameraSource {
    private var provider: ProcessCameraProvider? = null
    private var capture: ImageCapture? = null

    private var film: Recording? = null
    private var ended: CompletableDeferred<Uri?>? = null
    val filming get() = film != null

    override suspend fun open() { ensureOpen() }

    private var control: CameraControl? = null
    private var best = false
    private var focus: CompletableDeferred<Boolean>? = null
    private var focusAt = 0L

    /** The middle of the picture, sharp and well lit. Begun as soon as the camera is there, not only at the shutter. */
    private fun aim() {
        val done = CompletableDeferred<Boolean>().also { focus = it }
        focusAt = SystemClock.elapsedRealtime()
        val middle = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(.5f, .5f, .25f)
        val action = FocusMeteringAction.Builder(middle, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE).disableAutoCancel().build()
        val result = control?.startFocusAndMetering(action) ?: run { done.complete(false); return }
        result.addListener({ done.complete(try { result.get().isFocusSuccessful } catch (_: Exception) { false }) }, ContextCompat.getMainExecutor(context))
    }

    /** What was sharp a while ago may not be so any more: the phone has been moved since. */
    private suspend fun focused() {
        val began = SystemClock.elapsedRealtime()
        if (focus == null || began - focusAt > FRESH_MS) aim()
        // A bare wall is never sharp: then the picture is taken as it is.
        val sharp = withTimeoutOrNull(FOCUS_MS) { focus?.await() }
        Log.i(TAG, "focus: ${when (sharp) { true -> "sharp"; false -> "not found"; null -> "no time" }}, waited ${SystemClock.elapsedRealtime() - began} ms")
    }

    /** [fine]: all that the phone can do, however long it takes; otherwise the focus is our own work and the shutter does not wait. */
    private suspend fun ensureOpen(fine: Boolean = false): ImageCapture = withContext(Dispatchers.Main) {
        capture?.takeIf { best || !fine } ?: try {
            val cameras = ProcessCameraProvider.awaitInstance(context)
            val use = ImageCapture.Builder().setCaptureMode(if (fine) ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY else ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setJpegQuality(97).build()
            cameras.unbindAll()
            control = cameras.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, use).cameraControl
            provider = cameras
            best = fine
            aim()
            use.also { capture = it }
        } catch (e: IllegalArgumentException) { throw CameraException("Камера телефона недоступна") }
    }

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
        focus = null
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
        withContext(Dispatchers.Main) { focused() }
        return suspendCancellableCoroutine { continuation ->
            use.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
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
        provider?.unbindAll(); provider = null; capture = null; control = null; focus = null
    }

    private companion object {
        const val TAG = "PhoneCamera"
        const val FOCUS_MS = 1200L
        const val FRESH_MS = 1000L
    }
}
