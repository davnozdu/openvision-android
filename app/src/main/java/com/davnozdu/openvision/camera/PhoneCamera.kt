package com.davnozdu.openvision.camera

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

    private suspend fun take(): Photo {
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

    override fun close() { provider?.unbindAll(); provider = null; capture = null }
}
