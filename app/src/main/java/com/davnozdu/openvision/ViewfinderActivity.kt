package com.davnozdu.openvision

import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the glasses see, on the whole screen: ChatGPT or Gemini Live look at it through their own screen sharing. */
class ViewfinderActivity : ComponentActivity(), SurfaceHolder.Callback {
    private var status by mutableStateOf("Подключаю камеру очков…")
    private var camera: GlassesCamera? = null
    private var view: HevcView? = null
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                AndroidView({ context -> SurfaceView(context).also { it.holder.addCallback(this@ViewfinderActivity) } }, Modifier.aspectRatio(9f / 16f))
                if (status.isNotEmpty()) Text(status, Modifier.padding(32.dp), Color.White, textAlign = TextAlign.Center)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun surfaceCreated(holder: SurfaceHolder) {
        val glasses = GlassesCamera(lifecycleScope, VideoQuality.HIGH, 15).also { camera = it }
        val screen = HevcView(holder.surface).also { view = it }
        job = lifecycleScope.launch {
            try {
                val stream = glasses.openVideo { stream ->
                    launch(Dispatchers.Default.limitedParallelism(1)) {
                        stream.videoStream.collect { frame ->
                            if (!frame.isCompressed) return@collect
                            val bytes = ByteArray(frame.buffer.remaining()).also { frame.buffer.duplicate().get(it) }
                            screen.show(bytes, frame.width, frame.height, frame.presentationTimeUs, frame.isCodecConfig)
                        }
                    }
                }
                status = ""
                stream.state.first { it == StreamState.STOPPED || it == StreamState.CLOSED }
                status = "Очки остановили камеру. Откройте видоискатель заново."
            } catch (e: CameraException) { status = e.message.orEmpty() }
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        job?.cancel(); camera?.close(); view?.close()
        job = null; camera = null; view = null
    }
}
