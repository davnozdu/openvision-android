package com.davnozdu.openvision

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.SystemClock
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
import com.meta.wearable.dat.core.types.Device
import com.meta.wearable.dat.core.types.DonState
import com.meta.wearable.dat.core.types.LinkState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
    /** 2: the middle of the picture, twice as large. ChatGPT sends only 540×720 of what it gets, so small print needs this. */
    @Volatile private var zoom = 1

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("feed", "Камера очков для других приложений", NotificationManager.IMPORTANCE_LOW))
        if (intent?.action == ZOOM && job != null) {
            zoom = if (zoom == 1) 2 else 1
            Log.i(TAG, "zoom $zoom")
            getSystemService(NotificationManager::class.java).notify(2, note())
            return START_NOT_STICKY
        }
        zoom = 1
        try {
            ServiceCompat.startForeground(this, 2, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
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

    private fun note() = NotificationCompat.Builder(this, "feed").setSmallIcon(R.drawable.ic_glasses).setOngoing(true)
        .setContentTitle(if (zoom == 1) "Камера очков подключена к ИИ" else "ИИ видит крупный план")
        .addAction(0, if (zoom == 1) "Крупнее, для текста" else "Весь кадр", PendingIntent.getService(this, 3, Intent(this, FeedService::class.java).setAction(ZOOM), PendingIntent.FLAG_IMMUTABLE))
        .build()

    private suspend fun serve(token: String) {
        val listening = ServerSocket().also { server = it }
        val client = withContext(Dispatchers.IO) {
            listening.reuseAddress = true
            listening.soTimeout = 10_000
            listening.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT))
            accept(listening, token)
        }
        client.use {
            val wanted = worn()
            withContext(Dispatchers.IO) { client.getOutputStream().write(if (wanted) 1 else 0) }
            if (wanted) stream(client)
        }
    }

    /** Connected and on the head. The quick look at the sound devices spares the wait when the glasses lie in their case. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun worn(): Boolean {
        val near = getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .any { it.type in BLUETOOTH && GLASSES.containsMatchIn(it.productName) }
        if (!near) { Log.i(TAG, "glasses not connected"); return false }
        Wearables.initialize(applicationContext)
        var last: Device? = null
        // The state arrives a moment after the connection, first as «unknown».
        val known = withTimeoutOrNull(3000) {
            Wearables.devices.flatMapLatest { ids -> ids.mapNotNull { Wearables.devicesMetadata[it] }.merge() }
                .onEach { last = it }.first { it.linkState == LinkState.CONNECTED && it.donState != DonState.UNKNOWN }
        }
        Log.i(TAG, "glasses: link ${last?.linkState}, worn ${last?.donState}, hinge ${last?.hingeState}")
        return known?.donState == DonState.DONNED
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
        val glasses = GlassesCamera(lifecycleScope, VideoQuality.HIGH, 30, large = true).also { camera = it }
        val out = DataOutputStream(client.getOutputStream().buffered(1 shl 16))
        var sending: Job? = null
        try {
            glasses.openVideo { stream ->
                sending = lifecycleScope.launch(Dispatchers.IO.limitedParallelism(1)) {
                    var frames = 0; var bytes = 0L; var since = SystemClock.elapsedRealtime()
                    try {
                        stream.videoStream.collect { frame ->
                            if (!frame.isCompressed) return@collect
                            val data = frame.bytes()
                            out.writeInt(data.size); out.writeInt((if (frame.isCodecConfig) 1 else 0) or (zoom - 1 shl 8)); out.writeInt(frame.width); out.writeInt(frame.height)
                            out.writeLong(frame.presentationTimeUs); out.write(data); out.flush()
                            frames++; bytes += data.size
                            val passed = SystemClock.elapsedRealtime() - since
                            if (passed >= 5000) {
                                Log.i(TAG, "${frame.width}x${frame.height}, ${frames * 1000 / passed} fps, ${bytes * 8 / passed} kbit/s")
                                frames = 0; bytes = 0; since += passed
                            }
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

    private companion object { const val TAG = "FeedService"; const val ZOOM = "zoom"; const val PORT = 38917
        val BLUETOOTH = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
        val GLASSES = Regex("ray-?ban|rb meta|meta|oakley", RegexOption.IGNORE_CASE)
    }
}
