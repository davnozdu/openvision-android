package com.davnozdu.openvision

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.davnozdu.openvision.camera.CameraException
import com.davnozdu.openvision.camera.GlassesCamera
import com.davnozdu.openvision.camera.bytes
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest

/** Gives the video of the glasses to ChatGPT. The root module starts it when ChatGPT opens the back camera, and only whoever
 * knows the one-time password from the module gets the video. Ends together with the connection. */
class FeedService : LifecycleService() {
    private var job: Job? = null
    private var server: ServerSocket? = null
    private var camera: GlassesCamera? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("feed", "Камера для ChatGPT", NotificationManager.IMPORTANCE_LOW))
        val note = NotificationCompat.Builder(this, "feed").setSmallIcon(R.drawable.ic_glasses).setContentTitle("ChatGPT видит через очки").setOngoing(true).build()
        try {
            ServiceCompat.startForeground(this, 2, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) { Log.e(TAG, "cannot start", e); stopSelf(); return START_NOT_STICKY }
        val token = intent?.getStringExtra("token")
        if (token?.length != 32) { stopSelf(); return START_NOT_STICKY }
        end()
        job = lifecycleScope.launch {
            try { serve(token) } catch (e: IOException) { Log.i(TAG, "ended: ${e.message}") }
            end()
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private suspend fun serve(token: String) {
        val listening = ServerSocket().also { server = it }
        val client = withContext(Dispatchers.IO) {
            listening.reuseAddress = true
            listening.soTimeout = 10_000
            listening.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT))
            accept(listening, token)
        }
        client.use {
            val wanted = Settings(this).chatGptCamera
            withContext(Dispatchers.IO) { client.getOutputStream().write(if (wanted) 1 else 0) }
            if (wanted) stream(client)
        }
    }

    private fun accept(listening: ServerSocket, token: String): Socket {
        while (true) {
            val client = listening.accept()
            try {
                client.soTimeout = 1000
                val said = ByteArray(32)
                java.io.DataInputStream(client.getInputStream()).readFully(said)
                if (MessageDigest.isEqual(said, token.toByteArray())) { client.soTimeout = 0; client.tcpNoDelay = true; return client }
            } catch (e: IOException) { Log.w(TAG, "stranger", e) }
            client.close()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun stream(client: Socket) {
        Wearables.initialize(applicationContext)
        val glasses = GlassesCamera(lifecycleScope, VideoQuality.HIGH, 30).also { camera = it }
        val out = DataOutputStream(client.getOutputStream().buffered(1 shl 16))
        var sending: Job? = null
        try {
            glasses.openVideo { stream ->
                sending = lifecycleScope.launch(Dispatchers.IO.limitedParallelism(1)) {
                    try {
                        stream.videoStream.collect { frame ->
                            if (!frame.isCompressed) return@collect
                            val data = frame.bytes()
                            out.writeInt(data.size); out.writeInt(if (frame.isCodecConfig) 1 else 0); out.writeInt(frame.width); out.writeInt(frame.height)
                            out.writeLong(frame.presentationTimeUs); out.write(data); out.flush()
                        }
                    } catch (e: IOException) { Log.i(TAG, "ChatGPT closed the camera") }
                }
            }
            // ChatGPT sends nothing more: this returns when it closes the camera.
            withContext(Dispatchers.IO) { client.getInputStream().read() }
        } catch (e: CameraException) { Log.w(TAG, "glasses", e)
        } finally { sending?.cancel() }
    }

    private fun end() {
        job?.cancel(); job = null
        camera?.close(); camera = null
        server?.runCatching { close() }; server = null
    }

    override fun onDestroy() { end(); super.onDestroy() }

    private companion object { const val TAG = "FeedService"; const val PORT = 38917 }
}
