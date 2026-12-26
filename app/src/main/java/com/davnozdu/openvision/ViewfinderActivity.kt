package com.davnozdu.openvision

import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.davnozdu.openvision.camera.CameraException
import com.davnozdu.openvision.camera.GlassesCamera
import com.davnozdu.openvision.camera.HevcView
import com.davnozdu.openvision.camera.bytes
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the glasses see, on the whole screen: ChatGPT or Gemini Live look at it through their own screen sharing. */
class ViewfinderActivity : ComponentActivity(), SurfaceHolder.Callback {
    private var status by mutableStateOf("Подключаю камеру очков…")
    private var label by mutableStateOf("")
    /** Smooth: 504×896 at up to 30 frames. Sharp: 720×1280 for small print. Bluetooth decides how many really come. */
    private var smooth = true
    private var surface: SurfaceHolder? = null
    private var camera: GlassesCamera? = null
    private var view: HevcView? = null
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Wearables.initialize(applicationContext) // Android may bring this screen back alone, without the main one.
        // For measuring from the computer.
        smooth = !intent.getBooleanExtra("sharp", false)
        if (intent.hasExtra("wifi")) GlassesCamera.wifi = intent.getBooleanExtra("wifi", true)
        intent.getIntExtra("kbit", 0).let { if (it in 250..20_000) { GlassesCamera.bitrate = it * 1000; GlassesCamera.wifiBitrate = it * 1000 } }
        GlassesCamera.denoise = intent.getBooleanExtra("denoise", GlassesCamera.denoise)
        GlassesCamera.straighten = intent.getBooleanExtra("straighten", GlassesCamera.straighten)
        try {
            intent.getStringExtra("size")?.let { GlassesCamera.photoSize = com.meta.wearable.dat.camera.photo.types.PhotoResolution.valueOf(it) }
            intent.getStringExtra("quality")?.let { GlassesCamera.photoQuality = com.meta.wearable.dat.camera.photo.types.PhotoQuality.valueOf(it) }
        } catch (e: IllegalArgumentException) { android.util.Log.w("Viewfinder", "no such size", e) }
        GlassesCamera.overWifi = intent.getBooleanExtra("full", true)
        GlassesCamera.rate = intent.getIntExtra("fps", 0)
        // «before»: messages to the glasses ahead of the request for video, «27-1a05…,28-0801»: the kind and the bytes.
        val before = intent.getStringExtra("before").orEmpty().split(',').mapNotNull { one ->
            val bytes = one.substringAfter('-', "").chunked(2).map { it.toIntOrNull(16)?.toByte() ?: return@mapNotNull null }
            one.substringBefore('-').toIntOrNull()?.to(bytes.toByteArray())
        }
        GlassesCamera.wish(intent.getIntExtra("steady", 0), intent.getIntExtra("filmed", 0), intent.getIntExtra("key", 0),
            if (intent.hasExtra("photos")) intent.getBooleanExtra("photos", true) else null, before)
        intent.getIntExtra("wide", 0).let { if (it in 200..4000) GlassesCamera.size = it to intent.getIntExtra("high", it * 16 / 9) }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            Box(Modifier.fillMaxSize().background(Color.Black).clickable(remember { MutableInteractionSource() }, null, onClick = ::tapped), contentAlignment = Alignment.Center) {
                AndroidView({ context -> SurfaceView(context).also { it.holder.addCallback(this@ViewfinderActivity) } }, Modifier.aspectRatio(9f / 16f))
                if (status.isNotEmpty()) Text(status, Modifier.padding(32.dp), Color.White, textAlign = TextAlign.Center)
                if (label.isNotEmpty()) Text(label, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp), Color.White)
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) { surface = holder; connect() }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun connect() {
        val holder = surface ?: return
        disconnect()
        if (intent.getBooleanExtra("photo", false)) { // for measuring from the computer
            val glasses = GlassesCamera(this@ViewfinderActivity, lifecycleScope, closer = intent.getFloatExtra("closer", 1f)).also { camera = it }
            status = "Снимаю…"
            job = lifecycleScope.launch {
                status = try { if (intent.getBooleanExtra("inside", false)) "Очкам велено снять: ${glasses.orderInside()}" else { (if (intent.getBooleanExtra("live", false)) glasses.capture() else glasses.captureBest()).save(this@ViewfinderActivity); "Снимок в галерее" } } catch (e: CameraException) { e.message.orEmpty() }
                glasses.close()
            }
            return
        }
        status = "Подключаю камеру очков…"
        val glasses = GlassesCamera(this@ViewfinderActivity, lifecycleScope, if (smooth) VideoQuality.MEDIUM else VideoQuality.HIGH, 30, onInput = if (intent.getBooleanExtra("touches", false)) ({ _ -> }) else null).also { camera = it }
        val screen = HevcView(holder.surface).also { view = it }
        job = lifecycleScope.launch {
            try {
                val stream = glasses.openVideo { stream ->
                    launch(Dispatchers.Default.limitedParallelism(1)) {
                        stream.videoStream.collect { frame ->
                            if (frame.isCompressed) screen.show(frame.bytes(), frame.width, frame.height, frame.presentationTimeUs, frame.isCodecConfig)
                        }
                    }
                }
                status = ""
                launch { measure(screen) }
                stream.state.first { it == StreamState.STOPPED || it == StreamState.CLOSED }
                status = "Очки остановили камеру. Коснитесь экрана, чтобы включить её снова."
            } catch (e: CameraException) { status = e.message.orEmpty() + ". Коснитесь экрана, чтобы повторить." }
        }
    }

    /** The label tells the real speed for a while and goes away, not to get in the picture that the AI sees. */
    private suspend fun measure(screen: HevcView) {
        repeat(6) {
            val before = screen.shown
            delay(1000)
            label = (if (smooth) "Плавно" else "Чётко") + " · ${screen.shown - before} к/с · касание переключает"
        }
        label = ""
    }

    /** A tap switches between smooth and sharp, or tries again after a failure. */
    private fun tapped() {
        if (camera == null || job == null) return
        if (status.isEmpty()) smooth = !smooth else if (job?.isActive == true && status.startsWith("Подключаю")) return
        connect()
    }

    private fun disconnect() {
        job?.cancel(); camera?.close(); view?.close()
        job = null; camera = null; view = null
        label = ""
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) { surface = null; disconnect() }
}
