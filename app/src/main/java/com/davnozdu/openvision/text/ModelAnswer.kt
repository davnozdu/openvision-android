package com.davnozdu.openvision.text

import org.json.JSONException
import org.json.JSONObject
import java.time.LocalTime
import java.time.format.DateTimeParseException

/** What a phrase asks for, when that can be done on the phone. */
data class Understood(val voice: VoiceCommand? = null, val local: LocalCommand? = null) {
    val known get() = voice != null || local != null

    /** For the page where the commands are tried out. */
    fun title(): String = when (voice) {
        VoiceCommand.STOP -> "замолчать"
        VoiceCommand.END -> "закончить разговор"
        VoiceCommand.CAMERA_ON -> "включить камеру"
        VoiceCommand.CAMERA_OFF -> "выключить камеру"
        VoiceCommand.TRANSLATOR_ON -> "включить переводчик"
        VoiceCommand.TRANSLATOR_OFF -> "выключить переводчик"
        VoiceCommand.RECORD -> "начать запись видео"
        VoiceCommand.RECORD_STOP -> "остановить запись видео"
        VoiceCommand.MEETING_ON -> "начать конспект"
        VoiceCommand.MEETING_OFF -> "закончить конспект"
        VoiceCommand.NEW_CHAT -> "начать новый разговор"
        VoiceCommand.LOUDER -> "громче"
        VoiceCommand.QUIETER -> "тише"
        null -> when (local) {
            is LocalCommand.Photo -> "сделать фото" + when (local.phone) { true -> " телефоном"; false -> " очками"; null -> "" }
            LocalCommand.Time -> "сказать время"
            LocalCommand.Date -> "сказать дату"
            LocalCommand.Battery -> "сказать заряд"
            LocalCommand.Place -> "сказать адрес"
            LocalCommand.MissedCalls -> "прочитать пропущенные звонки"
            LocalCommand.NewMessages -> "прочитать новые SMS"
            is LocalCommand.Calendar -> "прочитать календарь на " + listOf("сегодня", "завтра", "послезавтра")[local.day]
            is LocalCommand.Remind -> "напомнить через ${local.minutes} мин: ${local.text}"
            is LocalCommand.RemindAt -> "напомнить " + listOf("сегодня", "завтра", "послезавтра")[local.day] + " в ${local.time}: ${local.text}"
            is LocalCommand.Call -> local.order
            is LocalCommand.Torch -> if (local.on) "включить фонарик" else "выключить фонарик"
            is LocalCommand.Media -> "музыка: " + local.action
            is LocalCommand.Volume -> "громкость ${local.percent} %"
            is LocalCommand.TakeNote -> "записать заметку: ${local.text}"
            is LocalCommand.Alarm -> "будильник на ${local.time}" + if (local.days.isEmpty()) "" else ", дни: " + local.days.joinToString()
            is LocalCommand.OpenApp -> "открыть приложение: ${local.app}"
            null -> "не команда"
        }
    }
}

/** How the small model is asked and what it may answer, see docs/command-model.md. Whatever breaks the rules, and whatever the phone
 * cannot do by itself, goes to the AI. */
object ModelAnswer {
    /** [system] is the same text the model was trained with, to the letter: assets/command_model.txt. */
    fun prompt(system: String, phrase: String) =
        "<start_of_turn>developer\n$system<end_of_turn>\n<start_of_turn>user\n${plain(phrase)}<end_of_turn>\n<start_of_turn>model\n"

    fun plain(phrase: String) = Regex("[а-яa-z0-9:]+").findAll(phrase.lowercase().replace('ё', 'е')).joinToString(" ") { it.value }

    fun read(answer: String, phrase: String): Understood {
        val m = Regex("<start_function_call>call:([a-z_]+)(\\{[^{}]*\\})<end_function_call>").matchEntire(answer.trim()) ?: return Understood()
        val args = try { JSONObject(m.groupValues[2]) } catch (_: JSONException) { return Understood() }
        fun text(name: String) = args.optString(name).trim()
        val day = args.optInt("day_offset", 0)
        fun known(command: LocalCommand?) = Understood(local = command)
        return when (m.groupValues[1]) {
            "device_control" -> when (val action = text("action")) {
                "take_photo" -> known(LocalCommand.Photo(LocalCommand.lens(phrase).second))
                "record_video_start" -> Understood(VoiceCommand.RECORD)
                "record_video_stop" -> Understood(VoiceCommand.RECORD_STOP)
                "translator_on" -> Understood(VoiceCommand.TRANSLATOR_ON)
                "translator_off" -> Understood(VoiceCommand.TRANSLATOR_OFF)
                "meeting_on" -> Understood(VoiceCommand.MEETING_ON)
                "meeting_off" -> Understood(VoiceCommand.MEETING_OFF)
                "volume_up" -> Understood(VoiceCommand.LOUDER)
                "volume_down" -> Understood(VoiceCommand.QUIETER)
                "stop" -> Understood(VoiceCommand.STOP)
                "flashlight_on", "flashlight_off" -> known(LocalCommand.Torch(action.endsWith("on")))
                "media_play", "media_pause", "media_next", "media_prev" -> known(LocalCommand.Media(action.removePrefix("media_")))
                "set_volume" -> known(args.optInt("value", -1).takeIf { it in 0..100 }?.let { LocalCommand.Volume(it) })
                else -> Understood()
            }
            "device_info" -> known(when (text("query")) { "time" -> LocalCommand.Time; "date" -> LocalCommand.Date; "battery" -> LocalCommand.Battery; "location" -> LocalCommand.Place; else -> null })
            "read_calendar" -> known(if (day in 0..2 && args.optInt("days", 1) == 1) LocalCommand.Calendar(day) else null)
            "recent_calls" -> known(if (args.optBoolean("missed_only")) LocalCommand.MissedCalls else null)
            "read_messages" -> known(if (text("source") == "sms" && args.optBoolean("unread_only") && !args.has("from")) LocalCommand.NewMessages else null)
            "set_timer" -> {
                val seconds = args.optInt("minutes", 0) * 60 + args.optInt("seconds", 0)
                known(if (seconds > 0 && seconds % 60 == 0) minutes(seconds / 60)?.let { LocalCommand.Remind(it, "Время вышло" + if (args.has("label")) ": " + text("label") else "") } else null)
            }
            "set_reminder" -> known(said(text("text"), phrase)?.let { what ->
                if (args.has("in_minutes")) minutes(args.optInt("in_minutes"))?.let { LocalCommand.Remind(it, what) }
                else time(text("time"))?.takeIf { day in 0..2 }?.let { LocalCommand.RemindAt(day, it, what) }
            })
            "add_note" -> known(said(text("text"), phrase)?.let { LocalCommand.TakeNote(it) })
            "set_alarm" -> known(time(text("time"))?.let { at ->
                val days = args.optJSONArray("days")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
                LocalCommand.Alarm(at, days).takeIf { days.all { it in LocalCommand.WEEK } }
            })
            "open_app" -> known(text("app").takeIf { it.isNotEmpty() }?.let { LocalCommand.OpenApp(it) })
            // Whom exactly, the contacts decide; an invented name must not ring anybody.
            "call_contact" -> known(if (args.has("number")) null else said(text("name"), phrase)?.let { name ->
                val type = when (text("phone_type")) { "" -> ""; "work" -> " рабочий"; "home" -> " домашний"; "mobile" -> " мобильный"; "cz" -> " чехия"; "ru" -> " россия"; else -> return Understood() }
                LocalCommand.Call("позвони $name$type")
            })
            else -> Understood()
        }
    }

    private fun time(word: String) = try { LocalTime.parse(word) } catch (_: DateTimeParseException) { null }
    private fun minutes(n: Int) = n.takeIf { it in 1..24 * 60 }

    /** Words of the owner, not of the model: each must have been in the phrase, though its ending may differ. */
    private fun said(text: String, phrase: String): String? {
        val words = plain(text).split(' ').filter { it.isNotEmpty() }
        val heard = plain(phrase).split(' ')
        return if (words.isNotEmpty() && words.all { w -> heard.any { Matcher.same(it, w) } }) words.joinToString(" ") else null
    }
}
