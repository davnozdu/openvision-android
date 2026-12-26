package com.davnozdu.openvision

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.davnozdu.openvision.camera.GlassesCamera
import com.davnozdu.openvision.camera.PhoneCamera
import com.davnozdu.openvision.camera.Photo
import com.davnozdu.openvision.speech.AudioRoute
import com.davnozdu.openvision.speech.Listener
import com.davnozdu.openvision.speech.SoundFocus
import com.davnozdu.openvision.speech.Speaker
import com.davnozdu.openvision.speech.SpeechModels
import com.davnozdu.openvision.text.Hints
import com.davnozdu.openvision.ui.TalkPanel
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Keeps the assistant alive with the screen off. */
class AssistantService : LifecycleService() {
    private var assistant: Assistant? = null
    private var listener: Listener? = null
    private var speaker: Speaker? = null
    private var panel: TalkPanel? = null
    private var route: AudioRoute? = null
    private var starting = false
    private var listenAtOnce = false
    private var wanted = false
    private var allLanguages = false
    private val changing = Mutex()
    private var ready: Pair<SpeechModels, Settings>? = null
    private var buttons: MediaSession? = null
    private val focus by lazy { SoundFocus(this) }
    /** When the microphone last failed. */
    private var failedAt = 0L
    /** It rings: the headset and its microphone belong to the call. */
    private val ringing = AudioManager.OnModeChangedListener { if (it == AudioManager.MODE_RINGTONE || it == AudioManager.MODE_IN_CALL) assistant?.phoneRings() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            STOP -> { Settings(this).stay = false; stopSelf() }
            TAP -> assistant?.tap()
            CALL -> assistant?.call()
            RECORD -> assistant?.record(!Assistant.state.value.recording)
            ON_AIR -> assistant?.onAir(Assistant.state.value.onAir.isEmpty())
            CAMERA -> assistant?.cameraMode(!Assistant.state.value.cameraOn)
            MEETING -> assistant?.meeting(!Assistant.state.value.meeting)
            DICTATE -> assistant?.dictate(Assistant.state.value.dictating == 0L)
            REMIND -> assistant?.remind(intent.getStringExtra(TEXT).orEmpty())
            TRANSLATE -> assistant?.translator(!Assistant.state.value.translating)
            PICTURE -> intent.data?.let { assistant?.show(Photo.of(this, it)) }
            // Called while it is there already: a call is a tap.
            else -> if (starting) { if (intent?.getBooleanExtra(LISTEN, false) == true) assistant?.call() ?: run { listenAtOnce = true } } else { starting = true; listenAtOnce = intent?.getBooleanExtra(LISTEN, false) == true; begin() }
        }
        return START_NOT_STICKY
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun begin() {
        // Android rejects a type whose permission is missing.
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (granted(Manifest.permission.CAMERA)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (granted(Manifest.permission.BLUETOOTH_CONNECT)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        try {
            ServiceCompat.startForeground(this, 1, notification(), type)
        } catch (e: RuntimeException) { // SecurityException, ForegroundServiceStartNotAllowedException
            Log.e("AssistantService", "cannot start", e)
            fail("Android не дал запустить помощника. Откройте приложение и попробуйте снова.")
            return
        }
        Assistant.state.value = AssistantState(stage = Stage.LOADING)
        Settings(this).stay = true
        lifecycleScope.launch {
            val models = SpeechModels(this@AssistantService)
            try {
                withContext(Dispatchers.IO) { models.unpack() }
            } catch (e: Exception) {
                Log.e("AssistantService", "models", e)
                fail("Не удалось распаковать модели речи: ${e.message}")
                return@launch
            }
            val settings = Settings(this@AssistantService)
            val voice = Speaker(lifecycleScope, models).also { speaker = it }
            voice.voice = settings.voice
            voice.speed = settings.speedPercent / 100f
            val phone = PhoneCamera(this@AssistantService, this@AssistantService)
            val camera = if (settings.glassesCamera) GlassesCamera(this@AssistantService, lifecycleScope, large = settings.sharpVideo, closer = settings.photoCloser) else phone
            val brain = Assistant(this@AssistantService, lifecycleScope, settings, camera, phone, voice, { listener?.reset() }, { allLanguages = it; listener?.translate(it) }, ::microphone).also { assistant = it }
            // A tap on the touchpad arrives as the headset's play/pause button.
            buttons = MediaSession(this@AssistantService, "buttons").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() = brain.tap()
                    override fun onPause() = brain.tap()
                })
                setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)
                    .setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
                isActive = true
            }
            ready = models to settings
            panel = TalkPanel(this@AssistantService, lifecycleScope, settings)
            getSystemService(AudioManager::class.java).addOnModeChangedListener(mainExecutor, ringing)
            launch {
                Assistant.state.map { it.stage == Stage.LISTENING || it.stage == Stage.THINKING || it.stage == Stage.SPEAKING || it.looking }.distinctUntilChanged().collectLatest { talking ->
                    // Music comes back once the call channel is closed: before that it would sound like a telephone.
                    if (talking) focus.take() else { delay(800); focus.give() }
                }
            }
            brain.start()
            if (settings.alwaysListen) microphone(true)
            if (listenAtOnce) brain.call()
        }
    }

    /** Opens or closes the microphone; the last wish wins, and changes never overlap. */
    private fun microphone(on: Boolean) {
        if (wanted == on) return
        wanted = on
        lifecycleScope.launch { changing.withLock { if (wanted && listener == null) open() else if (!wanted) close() } }
    }

    private fun open() {
        val (models, settings) = ready ?: return
        val brain = assistant ?: return
        val audio = AudioRoute(this, ::hungUp).also { route = it }
        val headset = audio.open(settings.glassesMic, settings.headphones)
        speaker?.headset = audio.headset
        fun main(action: suspend () -> Unit) { lifecycleScope.launch { action() } }
        listener = Listener(models, audio.headset, Hints.of(settings.wakePhrases),
            onSound = { pcm, n -> brain.onSound(pcm, n) },
            onReady = { main {
                if (audio.headset?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) withTimeoutOrNull(1500) { audio.connected.await() }
                if (wanted) {
                    val name = headset ?: if (settings.glassesMic) "Телефон (очки не найдены)" else "Телефон"
                    Assistant.state.update { it.copy(microphone = name) }
                    brain.onMicrophone()
                }
            } },
            onLive = { main { if (wanted) brain.onLive(it) } },
            onUtterance = { text, language -> main { if (wanted) brain.onUtterance(text, language) } },
            onError = { main { broken(it) } }).also { if (allLanguages) it.translate(true) }
    }

    /** Another app may take the microphone for a moment, or the headset goes away: it is opened anew once; when that does not help,
     * the talk is over, but she stays and can be called again. */
    private suspend fun broken(why: String) {
        val again = SystemClock.elapsedRealtime() - failedAt > 10_000
        failedAt = SystemClock.elapsedRealtime()
        Log.w("AssistantService", "microphone: $why, once more: $again")
        if (!again) {
            assistant?.enough()
            wanted = false
            Assistant.state.update { it.copy(error = why) }
        }
        changing.withLock { close(); if (wanted) { delay(400); if (wanted) open() } }
    }

    private fun hungUp() {
        Log.i("AssistantService", "hung up on the glasses")
        assistant?.enough()
        // A recording or a translation goes on and needs its microphone back.
        if (wanted) lifecycleScope.launch { changing.withLock { if (wanted) { close(); open() } } }
    }

    private suspend fun close() {
        Assistant.state.update { it.copy(microphone = "") }
        val old = listener ?: return
        listener = null
        withContext(Dispatchers.IO) { old.stop() }
        speaker?.headset = null
        route?.close(); route = null
    }

    private fun fail(message: String) {
        Assistant.state.value = AssistantState(error = message)
        stopSelf()
    }

    override fun onDestroy() {
        if (ready != null) getSystemService(AudioManager::class.java).removeOnModeChangedListener(ringing)
        panel?.close()
        buttons?.release()
        focus.give()
        assistant?.close()
        speaker?.close()
        listener?.stop(wait = false)
        route?.close()
        Assistant.state.update { it.copy(stage = Stage.OFF, live = "", cameraOn = false, translating = false, recording = false, meeting = false, microphone = "", onAir = "", dictating = 0) }
        super.onDestroy()
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL).also {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Помощник", NotificationManager.IMPORTANCE_LOW))
    }.setSmallIcon(R.drawable.ic_glasses).setContentTitle("Помощник включён").setOngoing(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .addAction(0, "Спросить", PendingIntent.getService(this, 2, intent(this, TAP), PendingIntent.FLAG_IMMUTABLE))
        .addAction(0, "Выключить", PendingIntent.getService(this, 1, intent(this, STOP), PendingIntent.FLAG_IMMUTABLE)).build()

    companion object {
        private const val CHANNEL = "assistant"
        private const val STOP = "stop"
        private const val TAP = "tap"
        private const val CALL = "call"
        private const val TRANSLATE = "translate"
        private const val RECORD = "record"
        private const val ON_AIR = "on_air"
        private const val CAMERA = "camera"
        private const val MEETING = "meeting"
        private const val DICTATE = "dictate"
        private const val REMIND = "remind"
        private const val TEXT = "text"
        private const val LISTEN = "listen"
        private const val PICTURE = "picture"

        private fun intent(context: Context, action: String?) = Intent(context, AssistantService::class.java).setAction(action)
        fun start(context: Context, listen: Boolean = false) { ContextCompat.startForegroundService(context, intent(context, null).putExtra(LISTEN, listen)) }
        fun stop(context: Context) { context.stopService(intent(context, null)) }
        /** From the background Android gives no microphone to a service that the app itself starts, but it does to one started by
         * the root module, which waits for a word in this file: «listen», or «stay» to be there and be silent. */
        fun wake(context: Context, listen: Boolean) {
            word(context, if (listen) "listen" else "stay")
            // Without the module it is worth a try: a visible app may.
            Handler(Looper.getMainLooper()).postDelayed({
                if (Assistant.state.value.stage == Stage.OFF) try { start(context, listen) } catch (e: RuntimeException) { Log.i("AssistantService", "not from the background", e) }
            }, 2500)
        }
        /** The module can wait only for a file that exists. */
        fun prepare(context: Context) { if (!File(context.filesDir, "call").exists()) word(context, "none") }
        /** A word to the root module, see service.sh. */
        fun word(context: Context, word: String) {
            try { File(context.filesDir, "call").writeText(word) } catch (e: IOException) { Log.w("AssistantService", "no word to the module", e) }
        }
        fun call(context: Context) { context.startService(intent(context, CALL)) }
        fun tap(context: Context) { context.startService(intent(context, TAP)) }
        fun translate(context: Context) { context.startService(intent(context, TRANSLATE)) }
        fun record(context: Context) { context.startService(intent(context, RECORD)) }
        fun onAir(context: Context) { context.startService(intent(context, ON_AIR)) }
        fun camera(context: Context) { context.startService(intent(context, CAMERA)) }
        fun meeting(context: Context) { context.startService(intent(context, MEETING)) }
        fun dictate(context: Context) { context.startService(intent(context, DICTATE)) }
        fun remind(context: Context, text: String) { context.startService(intent(context, REMIND).putExtra(TEXT, text)) }
        fun show(context: Context, picture: Uri) {
            context.startService(intent(context, PICTURE).setData(picture).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }
}
