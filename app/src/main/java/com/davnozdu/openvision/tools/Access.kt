package com.davnozdu.openvision.tools

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationManagerCompat
import com.davnozdu.openvision.Settings

/** What of the phone the assistant may use. Everything is off until the owner turns it on. */
enum class Access(val title: String, val about: String, val permissions: List<String>) {
    PHONE("Контакты, звонки и SMS", "«Позвони маме», «прочитай новые SMS», «кто звонил?»",
        listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.READ_SMS, Manifest.permission.READ_CALL_LOG)),
    CALENDAR("Календарь", "«Что у меня завтра?», «запиши к врачу в пятницу в десять»", listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)),
    NOTIFICATIONS("Уведомления", "«Что мне написали?»: Telegram, WhatsApp, почта и другие", emptyList()),
    PLACE("Местоположение", "«Где я?», «что рядом?»", listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION));

    /** The word by which the root module knows it. */
    val word get() = "access-" + name.lowercase()

    fun granted(context: Context) = if (this == NOTIFICATIONS) context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
        else permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun on(context: Context, settings: Settings) = settings.allows(this) && granted(context)

    companion object { fun listener(context: Context) = ComponentName(context, NotificationReader::class.java) }
}
