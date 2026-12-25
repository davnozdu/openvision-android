package com.davnozdu.openvision.text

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
            null -> "не команда"
        }
    }
}

/** How the small model is asked and what it may answer, see docs/command-model.md. Whatever breaks the rules counts as «not a command». */
object ModelAnswer {
    const val NONE = "нет"

    fun prompt(phrase: String) = "<start_of_turn>user\n${plain(phrase)}<end_of_turn>\n<start_of_turn>model\n"

    /** As the model saw phrases when it was trained. */
    fun plain(phrase: String) = Regex("[а-яa-z0-9:]+").findAll(phrase.lowercase().replace('ё', 'е')).joinToString(" ") { it.value }

    fun read(answer: String, phrase: String): Understood {
        val m = Regex("([a-z_]+)\\((.*)\\)").matchEntire(answer.trim()) ?: return Understood()
        val name = m.groupValues[1]
        val inside = m.groupValues[2].trim()
        fun simple(voice: VoiceCommand) = if (inside.isEmpty()) Understood(voice) else Understood()
        fun simple(local: LocalCommand) = if (inside.isEmpty()) Understood(local = local) else Understood()
        return when (name) {
            "photo" -> simple(LocalCommand.Photo(LocalCommand.lens(phrase).second))
            "video_start" -> simple(VoiceCommand.RECORD)
            "video_stop" -> simple(VoiceCommand.RECORD_STOP)
            "camera_on" -> simple(VoiceCommand.CAMERA_ON)
            "camera_off" -> simple(VoiceCommand.CAMERA_OFF)
            "translator_on" -> simple(VoiceCommand.TRANSLATOR_ON)
            "translator_off" -> simple(VoiceCommand.TRANSLATOR_OFF)
            "meeting_on" -> simple(VoiceCommand.MEETING_ON)
            "meeting_off" -> simple(VoiceCommand.MEETING_OFF)
            "louder" -> simple(VoiceCommand.LOUDER)
            "quieter" -> simple(VoiceCommand.QUIETER)
            "new_chat" -> simple(VoiceCommand.NEW_CHAT)
            "stop" -> simple(VoiceCommand.STOP)
            "time" -> simple(LocalCommand.Time)
            "date" -> simple(LocalCommand.Date)
            "battery" -> simple(LocalCommand.Battery)
            "place" -> simple(LocalCommand.Place)
            "missed_calls" -> simple(LocalCommand.MissedCalls)
            "read_sms" -> simple(LocalCommand.NewMessages)
            "calendar" -> Understood(local = day(inside)?.let { LocalCommand.Calendar(it) })
            "timer" -> Understood(local = minutes(inside)?.let { LocalCommand.Remind(it, "Время вышло") })
            "remind_in" -> inside.split(',', limit = 2).let { a -> Understood(local = minutes(a[0])?.let { n -> said(a.getOrNull(1), phrase)?.let { LocalCommand.Remind(n, it) } }) }
            "remind_at" -> inside.split(',', limit = 3).let { a ->
                val time = try { LocalTime.parse(a.getOrNull(1).orEmpty().trim()) } catch (_: DateTimeParseException) { null }
                Understood(local = day(a[0])?.let { d -> time?.let { t -> said(a.getOrNull(2), phrase)?.let { LocalCommand.RemindAt(d, t, it) } } })
            }
            // Whom exactly, the contacts decide; an invented name must not ring anybody.
            "call" -> Understood(local = said(inside, phrase)?.let { LocalCommand.Call("позвони $it") })
            else -> Understood()
        }
    }

    private fun day(word: String) = listOf("сегодня", "завтра", "послезавтра").indexOf(word.trim()).takeIf { it >= 0 }
    private fun minutes(word: String) = word.trim().toIntOrNull()?.takeIf { it in 1..24 * 60 }

    /** Words of the owner, not of the model: each must have been in the phrase, though its ending may differ. */
    private fun said(text: String?, phrase: String): String? {
        val words = plain(text.orEmpty()).split(' ').filter { it.isNotEmpty() }
        val heard = plain(phrase).split(' ')
        return if (words.isNotEmpty() && words.all { w -> heard.any { Matcher.same(it, w) } }) words.joinToString(" ") else null
    }
}
