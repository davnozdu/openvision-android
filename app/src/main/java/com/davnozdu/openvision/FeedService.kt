package com.davnozdu.openvision

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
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
import com.meta.wearable.dat.camera.Stream
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.types.Device
import com.meta.wearable.dat.core.types.DonState
import com.meta.wearable.dat.core.types.LinkState
import com.meta.wearable.dat.inputs.types.CapturePressType
import com.meta.wearable.dat.inputs.types.InputEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    /** The AI is looking at a photo instead of the video. */
    private var still = false
    private var taking: Job? = null
    private var sending: Job? = null
    private var out: DataOutputStream? = null
    private var warming: Job? = null
    /** Lets the glasses go when nobody opens the camera any more. */
    private var cooling: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("feed", "Камера очков для других приложений", NotificationManager.IMPORTANCE_LOW))
        if (intent?.action == ZOOM && job != null) {
            zoom = if (zoom == 1) 2 else 1
            Log.i(TAG, "zoom $zoom")
            show()
            return START_NOT_STICKY
        }
        if (intent?.action == PHOTO && job != null) {
            if (still) { taking?.cancel(); lifecycleScope.launch { backToVideo() } } else if (taking?.isActive != true) takePhoto()
            return START_NOT_STICKY
        }
        zoom = 1; still = false
        try {
            ServiceCompat.startForeground(this, 2, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) { Log.e(TAG, "cannot start", e); stopSelf(); return START_NOT_STICKY }
        if (intent?.action == WARM) {
            if (job?.isActive != true && warming?.isActive != true) {
                warming = lifecycleScope.launch {
                    if (!worn()) { end(); stopSelf(); return@launch }
                    try { glasses().warm() } catch (e: CameraException) { Log.w(TAG, "not warm", e) }
                }
                cool(WARM_MS)
            }
            return START_NOT_STICKY
        }
        val token = intent?.getStringExtra("token")
        if (token?.length != 32) { stopSelf(); return START_NOT_STICKY }
        cooling?.cancel()
        quit()
        job = lifecycleScope.launch {
            try { serve(token) } catch (e: IOException) { Log.i(TAG, "ended: ${e.message}") }
            quit(false)
            show()
            val again = camera
            if (again == null) { end(); stopSelf(); return@launch }
            cool(REST_MS)
            try { again.rest() } catch (e: CameraException) { Log.w(TAG, "no rest", e) }
        }
        return START_NOT_STICKY
    }

    private fun note() = NotificationCompat.Builder(this, "feed").setSmallIcon(R.drawable.ic_glasses).setOngoing(true)
        .setContentTitle(if (job == null) "Камера очков наготове" else if (still) "ИИ смотрит чёткий снимок" else if (zoom == 1) "Камера очков подключена к ИИ" else "ИИ видит крупный план")
        .addAction(0, if (still) "Вернуть видео" else "Чёткий снимок", PendingIntent.getService(this, 4, Intent(this, FeedService::class.java).setAction(PHOTO), PendingIntent.FLAG_IMMUTABLE))
        .addAction(0, if (zoom == 1) "Крупнее, для текста" else "Весь кадр", PendingIntent.getService(this, 3, Intent(this, FeedService::class.java).setAction(ZOOM), PendingIntent.FLAG_IMMUTABLE))
        .build()

    private fun glasses() = camera ?: GlassesCamera(lifecycleScope, VideoQuality.HIGH, 30, large = true, closer = Settings(this).photoCloser, onInput = ::pressed).also { camera = it }

    private fun cool(after: Long) {
        cooling?.cancel()
        cooling = lifecycleScope.launch { delay(after); cooling = null; end(); stopSelf() }
    }

    private fun show() = getSystemService(NotificationManager::class.java).notify(2, note())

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
        val glasses = glasses()
        var better: Job? = null
        out = DataOutputStream(client.getOutputStream().buffered(1 shl 16))
        try {
            val began = SystemClock.elapsedRealtime()
            val quick = glasses.openQuickly(::pass)
            Log.i(TAG, "video ${if (quick) "over Bluetooth" else "at once over Wi-Fi"} after ${SystemClock.elapsedRealtime() - began} ms")
            if (quick) better = lifecycleScope.launch {
                try { glasses.sharpen(::pass); Log.i(TAG, "sharp after ${SystemClock.elapsedRealtime() - began} ms") } catch (e: CameraException) { Log.w(TAG, "not sharper", e) }
            }
            // ChatGPT sends nothing more: this returns when it closes the camera.
            withContext(Dispatchers.IO) { client.getInputStream().read() }
        } catch (e: CameraException) { Log.w(TAG, "glasses", e)
        } finally { better?.cancel(); sending?.cancel() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun pass(stream: Stream) {
        sending?.cancel()
        sending = lifecycleScope.launch(Dispatchers.IO.limitedParallelism(1)) {
            var frames = 0; var bytes = 0L; var since = SystemClock.elapsedRealtime()
            try {
                stream.videoStream.collect { frame ->
                    if (!frame.isCompressed) return@collect
                    val data = frame.bytes()
                    send(if (frame.isCodecConfig) SETTINGS else 0, frame.width, frame.height, frame.presentationTimeUs, data)
                    frames++; bytes += data.size
                    val passed = SystemClock.elapsedRealtime() - since
                    if (passed >= 5000) {
                        Log.i(TAG, "${frame.width}x${frame.height}, ${frames * 1000 / passed} fps, ${bytes * 8 / passed} kbit/s")
                        frames = 0; bytes = 0; since += passed
                    }
                }
            } catch (e: IOException) { Log.i(TAG, "the app closed the camera") }
        }
    }

    /** One record of the feed; the module reads the same in Feed.java. */
    private fun send(flags: Int, width: Int, height: Int, time: Long, data: ByteArray) {
        val to = out ?: return
        synchronized(to) {
            to.writeInt(data.size); to.writeInt(flags or (zoom - 1 shl 8)); to.writeInt(width); to.writeInt(height)
            to.writeLong(time); to.write(data); to.flush()
        }
    }

    /** The camera button of the glasses does the same as the one in the notification. */
    private fun pressed(event: InputEvent) {
        if (event is InputEvent.Capture && event.pressType == CapturePressType.SHORT_PRESS && !still && taking?.isActive != true) takePhoto()
    }

    /** Live video has 2 megapixels, a photo 12: with it the AI reads what the video blurs. Shown for a while, then the video goes on. */
    private fun takePhoto() {
        val glasses = camera ?: return
        val began = SystemClock.elapsedRealtime()
        taking = lifecycleScope.launch {
            try {
                glasses.photoAmidVideo({ photo ->
                    if (photo == null) return@photoAmidVideo
                    withContext(Dispatchers.IO) {
                        // Turned upright by the decoder; the module understands JPEG alone.
                        val picture = photo.upright()
                        val jpeg = java.io.ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
                        Log.i(TAG, "photo ${picture.width}x${picture.height}, ${jpeg.size} bytes, ${SystemClock.elapsedRealtime() - began} ms after the touch")
                        send(STILL, picture.width, picture.height, 0, jpeg)
                        picture.recycle()
                    }
                    still = true
                    show()
                }, ::pass)
                Log.i(TAG, "video goes on ${SystemClock.elapsedRealtime() - began} ms after the touch")
            } catch (e: CameraException) { Log.w(TAG, "photo", e) } catch (e: IOException) { Log.w(TAG, "photo", e) }
            if (still) { delay(STILL_MS); backToVideo() }
        }
    }

    private suspend fun backToVideo() {
        still = false
        try { withContext(Dispatchers.IO) { send(VIDEO, 0, 0, 0, ByteArray(0)) } } catch (e: IOException) { Log.i(TAG, "already closed") }
        show()
    }

    private fun end() {
        warming?.cancel(); warming = null
        quit()
        camera?.close(); camera = null
    }

    /** Ends the talk with the app; the glasses stay at hand. */
    private fun quit(stop: Boolean = true) {
        if (stop) job?.cancel()
        job = null
        taking?.cancel(); taking = null
        sending?.cancel(); sending = null
        out = null; still = false
        server?.runCatching { close() }; server = null
    }

    override fun onDestroy() { cooling?.cancel(); end(); super.onDestroy() }

    companion object {
        /** Before an assistant is opened: its camera then starts in two seconds instead of five. */
        fun warm(context: android.content.Context) {
            try { androidx.core.content.ContextCompat.startForegroundService(context, Intent(context, FeedService::class.java).setAction(WARM)) } catch (e: RuntimeException) { Log.w(TAG, "not now", e) }
        }
        private const val TAG = "FeedService"; const val ZOOM = "zoom"; const val PHOTO = "photo"; const val WARM = "warm"; const val WARM_MS = 30_000L; const val REST_MS = 20_000L
        const val STILL_MS = 30_000L
        const val SETTINGS = 1; const val STILL = 2; const val VIDEO = 4
        const val PORT = 38917
        val BLUETOOTH = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
        val GLASSES = Regex("ray-?ban|rb meta|meta|oakley", RegexOption.IGNORE_CASE)
    }
}
