package com.davnozdu.openvision.tools

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock

/** The player that sounds now or did last: music, a book, a podcast. Android shows it to those who may read notifications. */
object Player {
    private const val NO_ACCESS = "Для этого включите доступ «Уведомления» в настройках «Раи»."

    /** null: no access. An empty list: nothing was playing. */
    private fun all(context: Context): List<MediaController>? = try {
        context.getSystemService(MediaSessionManager::class.java).getActiveSessions(Access.listener(context)).filter { it.packageName != context.packageName && it.playbackState != null }
    } catch (_: SecurityException) { null }

    // Paused for her: the first in Android's own order is the one that was heard last.
    private fun List<MediaController>.current() = firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED }

    /** What to say, or null when it is done and needs no words. */
    fun seek(context: Context, seconds: Int): String? {
        val player = (all(context) ?: return NO_ACCESS).current() ?: return "Сейчас ничего не играет."
        val state = player.playbackState!!
        if (state.actions and PlaybackState.ACTION_SEEK_TO == 0L) return "Этот плеер не даёт перематывать."
        val gone = if (state.state == PlaybackState.STATE_PLAYING) ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong() else 0
        val length = player.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 } ?: Long.MAX_VALUE
        player.transportControls.seekTo((state.position + gone + seconds * 1000L).coerceIn(0, length))
        return null
    }

    fun playing(context: Context): String {
        val about = (all(context) ?: return NO_ACCESS).current()?.metadata ?: return "Сейчас ничего не играет."
        fun of(vararg keys: String) = keys.firstNotNullOfOrNull { k -> about.getString(k)?.takeIf { it.isNotBlank() } }
        val title = of(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE) ?: return "Плеер не говорит, что играет."
        val more = listOfNotNull(of(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_AUTHOR), of(MediaMetadata.METADATA_KEY_ALBUM)).filter { it != title }.distinct()
        return (listOf(title) + more).joinToString(", ") + "."
    }

    /** One alarm, once: nothing is awake until then. */
    fun sleep(context: Context, minutes: Int) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(context, 0, Intent(context, SleepReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (minutes == 0) alarms.cancel(intent) else alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + minutes * 60_000L, intent)
    }

    fun pause(context: Context) {
        val sounding = all(context)?.filter { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        if (sounding == null) Actions.media(context, "pause") else sounding.forEach { it.transportControls.pause() }
    }
}

class SleepReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Player.pause(context)
}
