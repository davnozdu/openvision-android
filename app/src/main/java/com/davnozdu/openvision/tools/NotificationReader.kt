package com.davnozdu.openvision.tools

import android.app.Notification
import android.service.notification.NotificationListenerService

/** Gives the notifications that hang on the phone now, when asked. It keeps nothing and does nothing by itself. */
class NotificationReader : NotificationListenerService() {
    override fun onListenerConnected() { now = this }
    override fun onListenerDisconnected() { now = null }
    override fun onDestroy() { now = null; super.onDestroy() }

    private fun read(from: String): List<String> = activeNotifications.orEmpty()
        .filter { it.packageName != packageName && !it.isOngoing && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
        .sortedByDescending { it.postTime }
        .mapNotNull { n ->
            val extras = n.notification.extras
            val app = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(n.packageName, 0)) } catch (_: Exception) { n.packageName }
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
            if (title.isEmpty() && text.isEmpty()) null else "${Device.time(n.postTime)}, $app, $title: ${Phone.withoutCodes(text).take(500)}"
        }
        .filter { line -> from.isBlank() || Phone.words(from).any { w -> Phone.words(line).any { Phone.same(w, it) } } }
        .take(12)

    companion object {
        @Volatile private var now: NotificationReader? = null
        /** false: Android has not connected it. */
        fun calm(on: Boolean): Boolean {
            (now ?: return false).requestInterruptionFilter(if (on) INTERRUPTION_FILTER_PRIORITY else INTERRUPTION_FILTER_ALL)
            return true
        }
        fun read(from: String): List<String>? = now?.read(from)
    }
}
