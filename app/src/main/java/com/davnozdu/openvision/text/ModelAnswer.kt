package com.davnozdu.openvision.text

import org.json.JSONException
import org.json.JSONObject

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
        VoiceCommand.DICTATE -> "записать звук"
        VoiceCommand.DICTATE_STOP -> "закончить запись звука"
        VoiceCommand.ON_AIR -> "начать прямой эфир"
        VoiceCommand.OFF_AIR -> "закончить прямой эфир"
        null -> when (local) {
            is LocalCommand.Photo -> (if (local.fine) "сделать качественное фото" else "сделать фото") + when (local.phone) { true -> " телефоном"; false -> " очками"; null -> "" }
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
            is LocalCommand.Alarm -> "будильник на ${local.time}" + if (local.days.isEmpty()) "" else ", по дням: " + local.days.joinToString()
            is LocalCommand.Calm -> if (local.on) "включить «Не беспокоить»" else "выключить «Не беспокоить»"
            is LocalCommand.Wifi -> if (local.on) "включить Wi-Fi" else "выключить Wi-Fi"
            is LocalCommand.Bright -> "яркость ${local.percent}%"
            is LocalCommand.Brighter -> if (local.more) "сделать экран ярче" else "сделать экран темнее"
            is LocalCommand.Seek -> (if (local.seconds < 0) "перемотать назад" else "перемотать вперёд") + " на ${kotlin.math.abs(local.seconds)} с"
            LocalCommand.Playing -> "сказать, что играет"
            is LocalCommand.Sleep -> if (local.minutes == 0) "отменить таймер сна" else "остановить плеер через ${local.minutes} мин"
            is LocalCommand.Sum -> "посчитать: ${local.answer.text}"
            is LocalCommand.Keep -> "запомнить: ${local.text}"
            is LocalCommand.Forget -> "забыть: ${local.about}"
            is LocalCommand.Recall -> "сказать, что она помнит"
            is LocalCommand.Event -> "в календарь " + listOf("сегодня", "завтра", "послезавтра")[local.day] + " в ${local.time} на ${local.minutes} мин: ${local.title}"
            is LocalCommand.Cancel -> "отменить " + (if (local.all) "все: " else "") + local.kind.aloud + (local.time?.let { " на $it" } ?: if (local.about.isEmpty()) "" else ": ${local.about}")
            LocalCommand.ListReminders -> "прочитать напоминания"
            is LocalCommand.FindNotes -> if (local.about.isEmpty()) "прочитать последнюю заметку" else "найти заметку: ${local.about}"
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
        "<start_of_turn>developer\n$system<end_of_turn>\n<start_of_turn>user\n${Slots.bare(phrase)}<end_of_turn>\n<start_of_turn>model\n"

    fun plain(phrase: String) = re("[а-яa-z0-9:]+").findAll(phrase.lowercase().replace('ё', 'е')).joinToString(" ") { it.value }

    /** From the model comes what is wanted. Times, names and texts it copies badly, so those are taken from the phrase itself. */
    fun read(answer: String, phrase: String): Understood {
        // The engine stops at the name when the rest is not needed.
        re("<start_function_call>call:([a-z_]+)\\{").matchEntire(answer.trim())?.let { return Understood(local = particular(it.groupValues[1], phrase)) }
        val m = re("<start_function_call>call:([a-z_]+)(\\{[^{}]*\\})<end_function_call>").matchEntire(answer.trim()) ?: return Understood()
        val args = try { JSONObject(m.groupValues[2]) } catch (_: JSONException) { return Understood() }
        fun text(name: String) = args.optString(name).trim()
        fun known(command: LocalCommand?) = Understood(local = command)
        // What is not named in the phrase itself is only a guess.
        if (about[text("action").ifEmpty { text("query") }.ifEmpty { m.groupValues[1] }]?.containsMatchIn(plain(phrase)) == false) return Understood()
        return when (m.groupValues[1]) {
            "device_control" -> {
                val action = text("action")
                val turnsOn = when { action.endsWith("_on") || action.endsWith("_start") || action == "media_play" -> true; action.endsWith("_off") || action.endsWith("_stop") || action == "media_pause" -> false; else -> null }
                if (!Slots.agrees(phrase, turnsOn)) return Understood()
                when (action) {
                    "take_photo" -> if (LocalCommand.look(phrase)) Understood() else known(LocalCommand.Photo(LocalCommand.lens(phrase).second, LocalCommand.fine(phrase).second))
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
                    "set_volume" -> known(args.optInt("value", -1).takeIf { it in 0..100 && "$it" in Slots.figures(plain(phrase)).split(' ') }?.let { LocalCommand.Volume(it) })
                    else -> Understood()
                }
            }
            "device_info" -> known(when (text("query")) { "time" -> LocalCommand.Time; "date" -> LocalCommand.Date; "battery" -> LocalCommand.Battery; "location" -> LocalCommand.Place; else -> null })
            "read_calendar" -> known(if (args.optInt("days", 1) == 1) Slots.day(phrase, args.optInt("day_offset", 0))?.let { LocalCommand.Calendar(it) } else null)
            "recent_calls" -> known(if (args.optBoolean("missed_only")) LocalCommand.MissedCalls else null)
            "read_messages" -> known(if (text("source") == "sms" && args.optBoolean("unread_only") && !args.has("from")) LocalCommand.NewMessages else null)
            else -> known(particular(m.groupValues[1], phrase))
        }
    }

    private const val VIDEO = "видео|запис|запиш|съемк|сним|пиши"
    /** Where the owner is, and not where Prague is. */
    private const val HERE = "(^| )где (же |сейчас |тут )*(я|мы)( (же|сейчас|теперь|тут|есть|стою|стоим|еду|едем|иду|идем))*$|(^| )(я|мы) (сейчас |тут )*(нахожусь|находимся|стою|стоим)( |$)|" +
        "(мой|наш) (текущий |сейчас )?адрес|(мое|наше) (местоположение|место)|(^| )эт(о|а|от) (за )?(улиц|адрес|мест|город)|(улиц|адрес|мест|город)[а-я]* это$"
    private const val VOLUME = "гром|звук|тих|тиш|слыш|прибав|убав|ор(е|и)|крич|глух|оглох"

    /** Of these it is too often mistaken: the subject itself must have been named. */
    private val about: Map<String, Regex> = listOf("time" to "врем|час", "date" to "числ|дат|день", "location" to HERE, "battery" to "заряд|батаре|аккумул|процент|разряд",
        "flashlight_on" to "фонар|свет|темно", "flashlight_off" to "фонар|свет", "media_play" to "(^| )(вкл|продолж|игра|запус|постав|воспр)", "media_pause" to "музык|песн|трек|плеер|пауз|мелоди|спотиф",
        "media_next" to "след|дальше|друг|перекл", "media_prev" to "пред|прошл|назад|верн", "translator_on" to "перевод", "translator_off" to "перевод",
        "meeting_on" to "конспект|встреч|разговор|записывай", "meeting_off" to "конспект|встреч",
        // A scrap of a phrase looks like it too, and then the talk would end without a word.
        "take_photo" to "фот|сним|щелк|кадр|запечатл", "record_video_start" to VIDEO, "record_video_stop" to VIDEO,
        "read_calendar" to "календ|план|дел|встреч|занят|распис|свобод", "recent_calls" to "звон|пропущ|вызов|набирал", "read_messages" to "смс|sms|эсэм|сообщ",
        "volume_up" to VOLUME, "volume_down" to VOLUME, "set_volume" to VOLUME,
        "stop" to "стоп|хват|молч|тих|тиш|стан|прекра|довольн|достат|заткн|отбой|отмен|законч|конч|заверш|не надо|(^| )все( |$)").associate { it.first to Regex(it.second) }

    private fun particular(name: String, phrase: String): LocalCommand? = when (name) {
        "set_timer" -> if (Slots.undoes(phrase)) null else Slots.timer(phrase)
        "set_reminder" -> Slots.remind(phrase)
        "add_note" -> Slots.note(phrase)
        "set_alarm" -> Slots.alarm(phrase)
        "add_calendar_event" -> Slots.event(phrase)
        "open_app" -> if (!Slots.opens(phrase)) null else Slots.app(phrase)?.let { LocalCommand.OpenApp(it) }
        "cancel_timer", "cancel_reminder", "cancel_alarm" -> Slots.cancel(phrase)
        "list_reminders" -> Slots.reminders(phrase)
        "find_notes" -> Slots.notes(phrase)
        // Whom exactly, the contacts decide, and every word must have its place there.
        "call_contact" -> Slots.call(phrase)?.let { LocalCommand.Call(it) }
        else -> null
    }
}
