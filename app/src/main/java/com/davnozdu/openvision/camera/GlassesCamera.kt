package com.davnozdu.openvision.camera

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.Stream
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.photo.types.PhotoCaptureData
import com.meta.wearable.dat.camera.photo.types.PhotoQuality
import com.meta.wearable.dat.camera.photo.types.PhotoResolution
import com.meta.wearable.dat.camera.photo.types.PhotoState
import com.meta.wearable.dat.camera.removeCamera
import com.meta.wearable.dat.camera.types.AudioCodec
import com.meta.wearable.dat.camera.types.AudioSampleRate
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
import com.meta.wearable.dat.inputs.addInputs
import com.meta.wearable.dat.inputs.types.InputEvent
import com.meta.wearable.dat.inputs.types.InputSource
import com.meta.wearable.dat.inputs.types.InputsConfiguration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteOrder

/** The frame's bytes; its own buffer is reused by the SDK. */
fun VideoFrame.bytes() = ByteArray(buffer.remaining()).also { buffer.duplicate().get(it) }

/** The camera of the Meta glasses through the Device Access Toolkit: session → camera → stream → photo. */
class GlassesCamera(
    private val context: android.content.Context,
    private val scope: CoroutineScope,
    // For photos alone the smallest stream costs the least battery and Bluetooth.
    private var quality: VideoQuality = VideoQuality.LOW,
    private var frameRate: Int = 2,
    /** 1080×1920 at 24 frames when there is Wi-Fi: more than the SDK offers, the glasses manage no more frames of this size. */
    private val large: Boolean = false,
    /** The lens sees much wider than the eye attends: a full photo keeps only the lower middle, 1/[closer] of each side. The glasses have no zoom of their own. */
    private val closer: Float = 1f,
    /** Presses of the camera button and touches of the temple, when Meta lets this app have them. */
    private val onInput: ((InputEvent) -> Unit)? = null,
) : CameraSource {
    private val lock = Mutex()
    private var session: DeviceSession? = null
    private var camera: Camera? = null
    private var watch: Job? = null
    private var recording: Job? = null
    private var inputs: Job? = null
    /** Sound of the glasses' own microphones along with the video; only while recording. */
    private var codec: AudioCodec? = null
    @Volatile private var lastError: String? = null
    /** The size asked for past the SDK, which goes on naming its own one. */
    @Volatile private var real: Pair<Int, Int>? = null

    override suspend fun open() = lock.withLock { ensureStreaming(); Unit }

    /** Live HEVC video; [onStream] is called before the start, so that the decoder gets the very first frames. */
    suspend fun openVideo(onStream: (Stream) -> Unit): Stream = lock.withLock { ensureStreaming(onStream).stream }

    override suspend fun record(recorder: VideoRecorder, onEnd: () -> Unit) = lock.withLock {
        // After a break the former stream is still being waited for, and with it no new one would be begun.
        recording?.cancel(); recording = null
        close()
        quality = VideoQuality.HIGH
        frameRate = 30
        var allowed = false
        prepare()
        Wearables.checkPermissionStatus(Permission.MICROPHONE).fold(onSuccess = { allowed = it == PermissionStatus.Granted }, onFailure = { _, _ -> })
        try {
            if (allowed) try { recordWith(recorder, AudioCodec.PCM(AudioSampleRate.RATE_48000, 1), onEnd); return@withLock } catch (e: CameraException) {
                Log.w(TAG, "no direct sound", e)
                recording?.cancel(); recording = null
                close()
            }
            recordWith(recorder, null, onEnd)
        } catch (e: CameraException) { stopRecording(); throw e }
    }

    private suspend fun recordWith(recorder: VideoRecorder, sound: AudioCodec?, onEnd: () -> Unit) {
        codec = sound
        recorder.soundRate = if (sound != null) 48_000 else 16_000
        if (sound == null) recorder.onHeadsetNeeded()
        ensureStreaming { stream ->
            recording = scope.launch {
                launch(Dispatchers.IO) {
                    // Late frames wait in memory while the storage is busy: a lost one would spoil the video until the next key frame.
                    stream.videoStream.buffer(Channel.UNLIMITED).collect { frame ->
                        if (frame.isCompressed) recorder.video(frame.bytes(), frame.presentationTimeUs, real?.first ?: frame.width, real?.second ?: frame.height)
                    }
                }
                session?.let { recordMotion(it, recorder) }
                if (sound != null) launch(Dispatchers.IO) {
                    stream.audioStream.buffer(Channel.UNLIMITED).collect { frame ->
                        val samples = frame.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        recorder.sound(ShortArray(samples.remaining()).also { samples.get(it) }, 48_000)
                    }
                }
                stream.state.first { it == StreamState.STREAMING }
                // A tap on the glasses only pauses the stream, and the next tap goes on in the same file.
                stream.state.first { it == StreamState.STOPPED || it == StreamState.CLOSED }
                onEnd()
            }
        }
    }

    override fun stopRecording() {
        recording?.cancel(); recording = null
        codec = null
        quality = VideoQuality.LOW
        frameRate = 2
        close()
    }

    /** A separate photo. In full size it is 1.4 MB: 48 seconds over Bluetooth, but 7 in all over Wi-Fi.
     * The shutter does not wait for Wi-Fi, which comes up meanwhile and takes over the transfer; a [fine] one waits for it.
     * A [quick] one is small enough for Bluetooth.
     * It cannot be taken while video runs, and older firmware may not have it: then a video frame serves. */
    override suspend fun captureBest(quick: Boolean, fine: Boolean): Photo {
        val best = lock.withLock { if (recording != null) null else run {
            if (quick) fullPhoto(false, PhotoResolution.LARGE) else if (fine || !overWifi) fullPhoto(fine, photoSize)
            // Should the change of the link spoil it, then once more, with Wi-Fi first.
            else fullPhoto(false, photoSize, raise = true) ?: fullPhoto(true)
        } }
        return best ?: capture()
    }

    /** The next video starts over Bluetooth, whatever is allowed. */
    private var quick = false

    /** The first picture as soon as possible, over Bluetooth: raising Wi-Fi takes three of the five seconds. true: [sharpen] is worth calling. */
    suspend fun openQuickly(onStream: (Stream) -> Unit): Boolean = lock.withLock {
        quick = true
        try { ensureStreaming(onStream) } finally { quick = false }
        wifi
    }

    /** Waits for Wi-Fi first, so that the very first frame is a sharp one. false: there is no Wi-Fi, and the video goes over Bluetooth. */
    suspend fun openSharp(onStream: (Stream) -> Unit): Boolean = lock.withLock {
        checkAccess()
        val link = WifiLink.open(connect())
        if (link != null) bluetoothUntil = 0 else quick = true
        try { ensureStreaming(onStream) } finally { quick = false; link?.close() }
        link != null
    }

    /** Raises Wi-Fi while the Bluetooth video runs, then starts the video anew over it; the picture stands still for a moment. false: nothing has changed. */
    suspend fun sharpen(onStream: (Stream) -> Unit): Boolean {
        val current = lock.withLock { session } ?: return false
        val up = WifiLink.open(current) ?: return false
        // It is there, whatever happened minutes ago.
        bluetoothUntil = 0
        try {
            lock.withLock {
                if (camera == null || session !== current) return false
                dropCamera()
                ensureStreaming(onStream)
            }
            return true
        } finally { up.close() }
    }

    /** A full photo in the middle of live video: the video stops for it and then starts anew. The Wi-Fi link is kept up in between. */
    suspend fun photoAmidVideo(onPhoto: suspend (Photo?) -> Unit, onStream: (Stream) -> Unit) = lock.withLock {
        val link = WifiLink.open(connect())
        try {
            if (link != null) bluetoothUntil = 0
            // Somebody looks at the video meanwhile: without Wi-Fi a lighter photo, and Wi-Fi is not waited for once more.
            onPhoto(if (link != null) fullPhoto() else fullPhoto(false, PhotoResolution.LARGE))
            ensureStreaming(onStream)
        } finally { link?.close() }
        Unit
    }

    /** For trying from the computer: a photo that stays in the glasses, see [PhotoTuning.order]. */
    suspend fun orderInside(): Boolean = lock.withLock {
        checkAccess()
        val current = connect()
        dropCamera()
        current.addCamera(StreamConfiguration(videoQuality = quality, frameRate = frameRate, compressVideo = true)).fold(onSuccess = { camera = it }, onFailure = { error, _ -> Log.w(TAG, "order: ${error.description}") })
        val photo = camera?.photo ?: return false
        try {
            if (withTimeoutOrNull(5000) { photo.state.first { it == PhotoState.STARTED } } == null) return false
            PhotoTuning.order(photo).also { delay(8000) }
        } finally { dropCamera() }
    }

    /** [large]: Wi-Fi first, then the photo; [raise]: both at once. */
    private suspend fun fullPhoto(large: Boolean = true, smaller: PhotoResolution = photoSize, raise: Boolean = false): Photo? {
        val began = System.nanoTime()
        fun ms() = (System.nanoTime() - began) / 1_000_000
        checkAccess()
        val current = connect()
        dropCamera()
        val connected = ms()
        val link = if (large) WifiLink.open(current) else null
        val fast = link != null
        if (fast) bluetoothUntil = 0
        var added: Camera? = null
        current.addCamera(StreamConfiguration(videoQuality = quality, frameRate = frameRate, compressVideo = true))
            .fold(onSuccess = { added = it }, onFailure = { error, _ -> Log.w(TAG, "full photo: ${error.description}") })
        camera = added ?: run { link?.close(); return null }
        try {
            val photo = added!!.photo
            return coroutineScope {
                val failed = async(start = CoroutineStart.UNDISPATCHED) { photo.errors.first() }
                val taken = async(start = CoroutineStart.UNDISPATCHED) { photo.photoStream.first() }
                val coming = launch(start = CoroutineStart.UNDISPATCHED) { 
                    var quarter = -1
                    photo.transferProgressStream.collect { p ->
                        if (quarter < 0) Log.i(TAG, "photo: taken after ${ms()} ms")
                        val now = (p.fraction * 4).toInt()
                        if (now > quarter) { quarter = now; Log.i(TAG, "photo: ${p.bytesReceived} of ${p.totalBytes} bytes after ${ms()} ms") }
                    }
                }
                val raising = if (!raise) null else async { WifiLink.open(current).also { Log.i(TAG, "photo: Wi-Fi ${if (it != null) "up" else "not up"} after ${ms()} ms") } }
                val data = try { withTimeoutOrNull(FULL_PHOTO_MS) {
                    val ready = async { photo.state.first { it == PhotoState.STARTED } }
                    val started = select { ready.onAwait { true }; failed.onAwait { false } }
                    if (!started) { ready.cancel(); null } else {
                        Log.i(TAG, "photo: connected in $connected ms, asked for after ${ms()} ms")
                        // Somebody waits for a large one over Bluetooth, so it is lighter; a photo for the gallery comes in the background.
                        val wanted = if (!large) (if (smaller == photoSize) photoQuality else PhotoQuality.MEDIUM) else PhotoQuality.HIGH
                        val size = if (large) PhotoResolution.FULL else smaller
                        val usual = !denoise && straighten
                        if (usual || !PhotoTuning.capture(photo, size, wanted, denoise, straighten)) photo.capturePhoto(size, wanted)
                        select<PhotoCaptureData?> { taken.onAwait { it }; failed.onAwait { null } }
                    }
                } } finally {
                    // Still on its way up: it lets go of the link itself when cancelled.
                    raising?.let { if (it.isCompleted && !it.isCancelled) it.await()?.close() else it.cancel() }
                }
                if (failed.isCompleted) Log.w(TAG, "full photo: ${failed.await().description}")
                failed.cancel(); taken.cancel(); coming.cancel()
                data?.let {
                    Log.i(TAG, "photo: ${it.imageData.size} bytes in ${ms()} ms, ${if (large) "FULL" else "$smaller"}, ${if (fast) "Wi-Fi first" else if (raise) "Wi-Fi meanwhile" else "Bluetooth"}")
                    val jpeg = it.imageData.size > 2 && it.imageData[0] == 0xFF.toByte() && it.imageData[1] == 0xD8.toByte()
                    val whole = Photo.of(it.imageData, if (jpeg) "image/jpeg" else "image/heic")
                    withContext(Dispatchers.Default) { try { whole.closer(closer) } catch (e: IOException) { Log.w(TAG, "photo stays whole", e); whole } }
                }
            }
        } finally { dropCamera(); link?.close() }
    }

    override suspend fun capture(): Photo = lock.withLock {
        val began = SystemClock.elapsedRealtime()
        val stream = ensureStreaming().stream
        val streaming = SystemClock.elapsedRealtime() - began
        var data: PhotoData? = null
        var failure: String? = null
        withTimeoutOrNull(CAPTURE_MS) {
            stream.capturePhoto().fold(onSuccess = { data = it }, onFailure = { error, _ -> failure = error.description })
        }
        Log.i(TAG, "photo out of the video: video after $streaming ms, photo after ${SystemClock.elapsedRealtime() - began} ms")
        when (val photo = data) {
            is PhotoData.HEIC -> Photo.of(ByteArray(photo.data.remaining()).also { photo.data.duplicate().get(it) }, "image/heic")
            is PhotoData.Bitmap -> Photo.of(ByteArrayOutputStream().also { photo.bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray(), "image/jpeg")
            null -> { if (recording == null) close(); throw CameraException("Очки не сделали снимок" + reason(failure)) }
        }
    }

    private suspend fun ensureStreaming(onStream: (Stream) -> Unit = {}): Camera {
        camera?.let { if (it.stream.state.value == StreamState.STREAMING) return it }
        if (recording != null) throw CameraException("Запись на паузе, коснитесь очков, чтобы продолжить")
        lastError = null
        checkAccess()

        val current = connect()
        dropCamera()
        var added: Camera? = null
        current.addCamera(StreamConfiguration(audioCodec = codec, videoQuality = quality, frameRate = frameRate, compressVideo = true))
            .fold(onSuccess = { added = it }, onFailure = { error, _ -> lastError = error.description })
        val opened = added ?: run { close(); throw CameraException("Камера очков не включилась" + reason(lastError)) }
        camera = opened
        real = null
        if (frameRate > 2) tune(opened.stream)
        onStream(opened.stream)
        opened.stream.start().onFailure { error, _ -> lastError = error.description }
        if (withTimeoutOrNull(2 * CONNECT_MS) { opened.stream.state.first { it == StreamState.STREAMING } } == null) {
            close()
            throw CameraException("Камера очков не включилась" + reason(lastError))
        }
        return opened
    }

    /** The SDK asks the glasses for 750 kbit/s at most and, on Android, for a Bluetooth link only; it has no settings for either.
     * Its link code can do Wi-Fi Direct as well, and Meta AI gives that when asked (docs/wifi-direct.md): so ask for it first.
     * When it does not come up, the SDK itself goes on to Bluetooth, which carries much less. */
    private fun tune(stream: Stream) {
        try {
            val format = stream.javaClass.getDeclaredField("videoFormat").apply { isAccessible = true }.get(stream)!!
            fun set(name: String, value: Int) = format.javaClass.getDeclaredField(name).apply { isAccessible = true }.setInt(format, value)
            set("bitRate", bitrate)
            wish?.let { scope.launch(Dispatchers.Default) { withTimeoutOrNull(2 * CONNECT_MS) { VideoTuning.apply(stream, it) } } }
            if (!wifi || quick || SystemClock.elapsedRealtime() < bluetoothUntil) return
            val manager = stream.javaClass.getDeclaredField("connectivityManager").apply { isAccessible = true }.get(stream)!!
            val lifecycle = manager.javaClass.getDeclaredField("lifecycle").apply { isAccessible = true }.get(manager)!!
            val index = lifecycle.javaClass.getDeclaredField("targetIndex").apply { isAccessible = true }
            for (owner in listOf(manager, lifecycle)) owner.javaClass.getDeclaredField("targetStates").apply { isAccessible = true }.set(owner, listOf(WIFI, BLUETOOTH))
            val usual = listOf("width", "height", "frameRate").associateWith { format.javaClass.getDeclaredField(it).apply { isAccessible = true }.getInt(format) }
            (size ?: if (large) 1080 to 1920 else null)?.let { (width, height) -> set("width", width); set("height", height); real = width to height }
            (if (rate > 0) rate else if (large) 24 else 0).let { if (it > 0) set("frameRate", it) }
            set("bitRate", wifiBitrate)
            Log.i(TAG, "asking for Wi-Fi, $wifiBitrate bit/s")
            scope.launch {
                withTimeoutOrNull(2 * CONNECT_MS) {
                    while (true) {
                        val runs = stream.state.value == StreamState.STREAMING
                        if (index.getInt(lifecycle) > 0) {
                            usual.forEach(::set)
                            real = null
                            set("bitRate", bitrate)
                            bluetoothUntil = SystemClock.elapsedRealtime() + WIFI_AGAIN_MS
                            Log.w(TAG, "no Wi-Fi link, Bluetooth with $bitrate bit/s")
                            break
                        }
                        if (runs) break
                        delay(20)
                    }
                }
            }
        } catch (e: ReflectiveOperationException) { Log.w(TAG, "the SDK has changed, its own link and bitrate stay", e) }
    }

    /** The running session, or a new one. */
    private suspend fun connect(): DeviceSession {
        session?.let { if (it.state.value == DeviceSessionState.STARTED) return it }
        close()
        var created: DeviceSession? = null
        // The previous session ends a moment after it was told to; until then the glasses take no new one.
        for (attempt in 1..SESSION_ATTEMPTS) {
            Wearables.createSession(AutoDeviceSelector()).fold(onSuccess = { created = it }, onFailure = { error, _ -> lastError = error.description })
            if (created != null || lastError?.contains("already exists") != true) break
            delay(1000)
        }
        val current = created ?: throw CameraException("Очки не подключены" + reason(lastError))
        session = current
        watch = scope.launch { current.errors.collect { lastError = it.description } }
        current.start()
        val state = withTimeoutOrNull(CONNECT_MS) {
            current.state.first { it == DeviceSessionState.STARTED || it == DeviceSessionState.STOPPED }
        }
        if (state != DeviceSessionState.STARTED) { close(); throw CameraException("Очки не ответили, наденьте их и попробуйте снова" + reason(lastError)) }
        if (onInput != null) listen(current, onInput)
        return current
    }

    /** An experiment of Meta's: everything else goes on without it. */
    private fun listen(session: DeviceSession, onInput: (InputEvent) -> Unit) {
        session.addInputs(InputsConfiguration(setOf(InputSource.CAPTOUCH, InputSource.CAPTURE_BUTTON), false)).fold(
            onSuccess = { added ->
                inputs = scope.launch {
                    launch { added.state.collect { Log.i(TAG, "touches: $it") } }
                    launch { added.errors.collect { Log.w(TAG, "touches: $it") } }
                    added.events.collect { Log.i(TAG, "touch: $it"); onInput(it) }
                }
            },
            onFailure = { error, _ -> Log.w(TAG, "no touches: ${error.description}") })
    }

    /** A stopped camera cannot be started again; the session takes a new one only after the old one is removed. */
    private fun dropCamera() {
        val old = camera ?: return
        camera = null
        old.stop()
        session?.removeCamera()
    }

    /** After a restart of the phone the assistant works before anybody opens the app's own screen. Repeating it does no harm. */
    private fun prepare() {
        if (context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            throw CameraException("Нет доступа к Bluetooth. Откройте приложение «Рая» и разрешите его")
        Wearables.initialize(context.applicationContext)
    }

    /** The grant is kept in the glasses: until the link to them is up the question fails or times out, which is not a refusal. */
    private suspend fun checkAccess() {
        prepare()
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
        inputs?.cancel(); inputs = null
        camera?.stop(); camera = null
        session?.stop(); session = null
    }

    companion object {
        /** Limit for the live video over Bluetooth, bit/s. Measured: 1100 keeps 30 frames, at 1300 Bluetooth falls behind after some seconds. */
        @Volatile var bitrate = 1_100_000
        /** The same over Wi-Fi: the glasses take 5000 and refuse 6000. */
        @Volatile var wifiBitrate = 5_000_000
        @Volatile var wifi = true
        /** Settings of a photo that the SDK hides, see [PhotoTuning]; these are its own values. */
        @Volatile var denoise = false
        @Volatile var straighten = true
        /** What Bluetooth carries in the background. */
        @Volatile var photoSize = PhotoResolution.FULL
        @Volatile var photoQuality = PhotoQuality.HIGH
        /** Without Wi-Fi it still comes over Bluetooth, slowly. */
        @Volatile var overWifi = true
        /** Another size of the picture, for measuring from the computer. */
        @Volatile var size: Pair<Int, Int>? = null
        /** Another number of frames, for measuring too. */
        @Volatile var rate = 0
        /** What is asked of the glasses past the SDK, see [VideoTuning]; null: nothing. */
        @Volatile private var wish: VideoTuning.Wish? = null
        fun wish(steady: Int, filmed: Int, key: Int = 0, photos: Boolean? = null, before: List<Pair<Int, ByteArray>> = emptyList()) {
            wish = if (steady in 1..4) VideoTuning.Wish(steady, filmed, key, photos, before) else null
        }
        /** After a failure Wi-Fi is left alone for a while: waiting for it takes 15 seconds. */
        @Volatile private var bluetoothUntil = 0L
        private const val WIFI_AGAIN_MS = 5 * 60_000L
        /** The SDK's own numbers of the links. */
        private const val WIFI = 2
        private const val BLUETOOTH = 1
        private const val TAG = "GlassesCamera"
        private const val ACCESS_ATTEMPTS = 3
        private const val SESSION_ATTEMPTS = 10
        private const val CONNECT_MS = 15_000L
        private const val FULL_PHOTO_MS = 70_000L
        private const val CAPTURE_MS = 12_000L
    }
}
