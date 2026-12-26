package com.davnozdu.openvision.camera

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

    private suspend fun ensureOpen(): ImageCapture = withContext(Dispatchers.Main) {
        capture ?: try {
            val cameras = ProcessCameraProvider.awaitInstance(context)
            val use = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
            cameras.unbindAll()
            cameras.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, use)
            provider = cameras
            use.also { capture = it }
        } catch (e: IllegalArgumentException) { throw CameraException("Камера телефона недоступна") }
    }

    // Android may refuse the camera silently to an app that is not on the screen.
    override suspend fun capture(): Photo = withTimeoutOrNull(4500) { take() }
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

    private suspend fun take(): Photo {
        if (filming) throw CameraException("Телефон сейчас пишет видео. Сначала остановите запись")
        val use = ensureOpen()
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
        provider?.unbindAll(); provider = null; capture = null
    }
}
