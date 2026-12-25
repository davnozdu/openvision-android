package com.davnozdu.openvision.tools

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.davnozdu.openvision.Assistant
import com.davnozdu.openvision.AssistantService
import com.davnozdu.openvision.JsonStore
import com.davnozdu.openvision.MainActivity
import com.davnozdu.openvision.R
import com.davnozdu.openvision.Stage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.DateTimeException
import java.time.LocalDateTime

data class Reminder(val id: Int, val at: Long, val text: String) {
    val timer get() = text == TIMER
    companion object { const val TIMER = "Время вышло" }
}

/** Timers and reminders. The model gives a number of minutes or a time; everything exact is done here. */
object Reminders : JsonStore<Reminder>("reminders.json",
    { JSONObject().put("id", it.id).put("at", it.at).put("text", it.text) }, { Reminder(it.getInt("id"), it.getLong("at"), it.getString("text")) }) {

    /** The moment asked for, or null when it makes no sense or has passed. */
    fun moment(args: JSONObject, now: LocalDateTime): LocalDateTime? {
        val minutes = args.optDouble("in_minutes")
        if (minutes > 0 && minutes < 60 * 24 * 366) return now.plusSeconds((minutes * 60).toLong())
        val at = try { LocalDateTime.parse(args.optString("at").take(19)) } catch (_: DateTimeException) { return null }
        return at.takeIf { it.isAfter(now) }
    }

    suspend fun add(context: Context, at: Long, text: String): Reminder {
        var added: Reminder? = null
        edit(context) { all -> all + Reminder((all.maxOfOrNull { it.id } ?: 0) + 1, at, text).also { added = it } }
        return added!!.also { schedule(context, it) }
    }

    suspend fun remove(context: Context, id: Int): Boolean {
        val known = load(context).any { it.id == id }
        edit(context) { all -> all.filter { it.id != id } }
        context.getSystemService(AlarmManager::class.java).cancel(alarm(context, id))
        return known
    }

    fun schedule(context: Context, reminder: Reminder) =
        context.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.at, alarm(context, reminder.id))

    private fun alarm(context: Context, id: Int) = PendingIntent.getBroadcast(context, id,
        Intent(context, ReminderReceiver::class.java).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val now = System.currentTimeMillis()
                val all = Reminders.load(context)
                // After a restart of the phone Android has forgotten the alarms; missed ones are due at once.
                val due = if (intent.action == Intent.ACTION_BOOT_COMPLETED) all.filter { it.at <= now } else all.filter { it.id == intent.getIntExtra("id", 0) }
                if (intent.action == Intent.ACTION_BOOT_COMPLETED) (all - due.toSet()).forEach { Reminders.schedule(context, it) }
                for (r in due) { Reminders.remove(context, r.id); show(context, r) }
            } finally { pending.finish() }
        }
    }

    private fun show(context: Context, r: Reminder) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("reminders", "Напоминания", NotificationManager.IMPORTANCE_HIGH))
        manager.notify(1000 + r.id, NotificationCompat.Builder(context, "reminders").setSmallIcon(R.drawable.ic_glasses).setContentTitle("Напоминание").setContentText(r.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(r.text)).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build())
        if (Assistant.state.value.stage != Stage.OFF) AssistantService.remind(context, r.text)
    }
}
