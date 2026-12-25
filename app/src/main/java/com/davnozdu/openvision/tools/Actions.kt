package com.davnozdu.openvision.tools

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import com.davnozdu.openvision.text.LocalCommand

/** What the phone does at a word, without the AI. Every function returns what to say, or null when it cannot. */
object Actions {
    fun torch(context: Context, on: Boolean): String? {
        val cameras = context.getSystemService(CameraManager::class.java)
        return try {
            val lamp = cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } ?: return null
            cameras.setTorchMode(lamp, on)
            if (on) "Фонарик включён." else "Фонарик выключен."
        } catch (_: CameraAccessException) { "Фонарик сейчас занят камерой." }
    }

    fun media(context: Context, action: String) {
        val key = when (action) { "play" -> KeyEvent.KEYCODE_MEDIA_PLAY; "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE; "next" -> KeyEvent.KEYCODE_MEDIA_NEXT; else -> KeyEvent.KEYCODE_MEDIA_PREVIOUS }
        val audio = context.getSystemService(AudioManager::class.java)
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }

    fun alarm(context: Context, alarm: LocalCommand.Alarm): String? {
        // The clock takes no date: it rings at the next such time, and that must be the day that was said.
        val today = java.time.LocalTime.now() < alarm.time
        if (alarm.day != null && alarm.day != (if (today) 0 else 1)) return null
        val days = ArrayList(alarm.days.map { LocalCommand.WEEK.indexOf(it) + 1 })
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, alarm.time.hour).putExtra(AlarmClock.EXTRA_MINUTES, alarm.time.minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).also { if (days.isNotEmpty()) it.putExtra(AlarmClock.EXTRA_DAYS, days) }
        return start(context, intent, "Будильник на %d:%02d поставлен.".format(alarm.time.hour, alarm.time.minute))
    }

    fun open(context: Context, app: String): String? {
        fun kind(category: String) = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category)
        fun named(name: String) = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(name)
        val intent = when (app) {
            "maps" -> kind(Intent.CATEGORY_APP_MAPS)
            "gallery" -> kind(Intent.CATEGORY_APP_GALLERY)
            "browser" -> kind(Intent.CATEGORY_APP_BROWSER)
            "mail" -> kind(Intent.CATEGORY_APP_EMAIL)
            "messages" -> kind(Intent.CATEGORY_APP_MESSAGING)
            "calendar" -> kind(Intent.CATEGORY_APP_CALENDAR)
            "contacts" -> kind(Intent.CATEGORY_APP_CONTACTS)
            "music" -> kind(Intent.CATEGORY_APP_MUSIC)
            "calculator" -> kind(Intent.CATEGORY_APP_CALCULATOR)
            "camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "settings" -> Intent(Settings.ACTION_SETTINGS)
            "clock" -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
            "telegram" -> named("org.telegram.messenger")
            "whatsapp" -> named("com.whatsapp")
            "youtube" -> named("com.google.android.youtube")
            "spotify" -> named("com.spotify.music")
            "instagram" -> named("com.instagram.android")
            "translator" -> named("com.google.android.apps.translate")
            else -> return null
        }
        return start(context, intent, "Открываю.")
    }

    private fun start(context: Context, intent: Intent, done: String): String? {
        // Android would only show it after unlocking, and she would have claimed it was done.
        if (context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return "Сначала разблокируйте телефон."
        if (!Settings.canDrawOverlays(context)) return "Откройте «Раю» и разрешите ей показываться поверх других приложений."
        return try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); done
        } catch (_: ActivityNotFoundException) { null } catch (_: SecurityException) { null }
    }
}
