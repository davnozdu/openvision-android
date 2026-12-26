package com.davnozdu.openvision

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.davnozdu.openvision.tools.NotificationReader
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/** Taps on the temple reach the phone as a player's buttons: one is play or pause, two the next track, three the previous one.
 * Android lets one app see them before the player does; two and three taps can so call an assistant. Costs no battery: it only waits.
 * The permission for it is given once by the root module or from a computer:
 * adb shell pm grant com.davnozdu.openvision android.permission.SET_MEDIA_KEY_LISTENER */
class GestureService : LifecycleService() {
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val headset by lazy { HeadsetCall(this) }
    private var started = false
    private var listening = false
    /** The release of a button goes where its press went. */
    private var taken = 0
    private var onceAt = 0L
    private var oncePlayed = false
    private var passUntil = 0L
    private val phrase = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val callee = Callee.of(Settings(context).heyMeta)
            Log.i(TAG, "Hey Meta: ${callee.id}")
            if (callee != Callee.PLAYER && !headset.active) call(callee, 0)
        }
    }
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = look()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = look()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("gestures", "Жесты на очках", NotificationManager.IMPORTANCE_MIN))
        val note = NotificationCompat.Builder(this, "gestures").setSmallIcon(R.drawable.ic_glasses).setOngoing(true).setContentTitle("Вызов касанием включён").build()
        try {
            ServiceCompat.startForeground(this, 5, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) { Log.e(TAG, "cannot start", e); stopSelf(); return START_NOT_STICKY }
        if (!started) {
            started = true
            // Only the system and root may say it.
            ContextCompat.registerReceiver(this, phrase, IntentFilter(HEY_META), Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED)
            audio.registerAudioDeviceCallback(devices, null)
            AssistantService.prepare(this)
            // After a restart of the phone or of the app the assistant is back without being asked.
            if (Settings(this).stay && Assistant.state.value.stage == Stage.OFF) AssistantService.wake(this, listen = false)
        } else look()
        intent?.getStringExtra(CALLEE)?.let { call(Callee.of(it), 0) }
        return START_STICKY
    }

    /** The buttons of a car and of headphones that were not chosen stay as they are. */
    private fun look() {
        val near = SoundService.glasses(audio) || Headphones.near(audio, Settings(this))
        if (near != listening) listening = listen(near) && near
        if (near) headset.ready()
    }

    private fun listen(on: Boolean): Boolean = try {
        val type = Class.forName("android.media.session.MediaSessionManager\$OnMediaKeyListener")
        val listener = if (!on) null else Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "onMediaKey" -> pressed(args[0] as KeyEvent)
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args[0]
                else -> "gestures"
            }
        }
        MediaSessionManager::class.java.getMethod("setOnMediaKeyListener", type, Handler::class.java)
            .invoke(getSystemService(MediaSessionManager::class.java), listener, Handler(Looper.getMainLooper()))
        Log.i(TAG, "listening: $on")
        true
    } catch (e: InvocationTargetException) { Log.w(TAG, "not allowed", e.targetException); false
    } catch (e: ReflectiveOperationException) { Log.w(TAG, "Android has no such thing", e); false }

    /** true: the player does not get it. */
    private fun pressed(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return (event.keyCode == taken).also { if (it) taken = 0 }
        val now = SystemClock.elapsedRealtime()
        // Our own word to the player.
        if (now < passUntil) return false
        val once = event.keyCode in ONCE
        if (once && headset.active) { taken = event.keyCode; headset.stop(); return true }
        // It rings, or people are talking: a touch takes the call or ends it.
        if (Callee.onThePhone(this)) return false
        // One touch in the middle of a talk with Raya ends it; otherwise it is the player's.
        if (once && Assistant.state.value.stage.let { it == Stage.LISTENING || it == Stage.THINKING || it == Stage.SPEAKING }) {
            taken = event.keyCode
            if (event.repeatCount == 0) AssistantService.tap(this)
            return true
        }
        val settings = Settings(this)
        // Android does not say whose button it was: while the glasses are there, it is theirs.
        val glasses = SoundService.glasses(audio)
        if (!glasses && !Headphones.near(audio, settings)) return false
        val two = Callee.of(if (glasses) settings.twoTaps else settings.twoPresses)
        val three = Callee.of(if (glasses) settings.threeTaps else settings.threePresses)
        // Three unhurried taps come as one and two.
        if (event.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT && now - onceAt < SLOW_MS && three != Callee.PLAYER) {
            Log.i(TAG, "one and two taps: ${three.id}")
            taken = event.keyCode
            if (oncePlayed) { passUntil = now + 300; audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE)); audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE)) }
            onceAt = 0
            call(three, if (oncePlayed) 350 else 0)
            return true
        }
        // No player is there and the button is hers: taken here, for on the way through Android a press may get lost while the screen is locked.
        if (once && hers()) {
            Log.i(TAG, "no player: she is called")
            onceAt = now; oncePlayed = false
            taken = event.keyCode
            if (event.repeatCount == 0) AssistantService.tap(this)
            return true
        }
        if (once) { onceAt = now; oncePlayed = event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY }
        val callee = when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_NEXT -> two
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> three
            else -> Callee.PLAYER
        }
        Log.i(TAG, "${KeyEvent.keyCodeToString(event.keyCode)}: ${callee.id}")
        if (callee == Callee.PLAYER) return false
        taken = event.keyCode
        if (event.repeatCount == 0) call(callee, 0)
        return true
    }

    private fun hers() = try {
        !audio.isMusicActive && getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(this, NotificationReader::class.java)).firstOrNull()?.packageName == packageName
    } catch (_: SecurityException) { false }

    private fun call(callee: Callee, after: Long) {
        Handler(Looper.getMainLooper()).postDelayed({ if (callee == Callee.GEMINI) headset.start() else callee.call(this) }, after)
    }

    override fun onDestroy() {
        if (started) { audio.unregisterAudioDeviceCallback(devices); unregisterReceiver(phrase) }
        if (listening) listen(false)
        headset.close()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "GestureService"
        private const val CALLEE = "callee"
        /** From the assistant to another one, by name. */
        fun hand(context: Context, callee: Callee) = ContextCompat.startForegroundService(context, Intent(context, GestureService::class.java).putExtra(CALLEE, callee.id))
        private const val HEY_META = "com.davnozdu.openvision.HEY_META"
        private const val SLOW_MS = 1500L
        private val ONCE = setOf(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)

        fun allowed(context: Context) = context.checkSelfPermission("android.permission.SET_MEDIA_KEY_LISTENER") == PackageManager.PERMISSION_GRANTED

        /** After a change in the settings, or when the glasses appear. */
        fun refresh(context: Context) {
            val settings = Settings(context)
            val intent = Intent(context, GestureService::class.java)
            val wanted = Callee.of(settings.twoTaps) != Callee.PLAYER || Callee.of(settings.threeTaps) != Callee.PLAYER || Callee.of(settings.heyMeta) != Callee.PLAYER ||
                settings.headphones.isNotEmpty() && (Callee.of(settings.twoPresses) != Callee.PLAYER || Callee.of(settings.threePresses) != Callee.PLAYER)
            if (!wanted || !allowed(context) || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) { context.stopService(intent); return }
            try { ContextCompat.startForegroundService(context, intent) } catch (e: RuntimeException) { Log.w(TAG, "not now", e) }
        }
    }
}
