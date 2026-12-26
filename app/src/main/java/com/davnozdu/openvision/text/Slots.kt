package com.davnozdu.openvision.text

import java.time.LocalTime

/** The particulars of a command, taken from the words of the owner: the small model knows well what is wanted, but it
 * copies times and names badly. What is not understood for certain is null, and the phrase goes to the AI. */
object Slots {
    private const val HOURS = "часов|часа|час"
    private val units = listOf("ноль", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять", "десять", "одиннадцать", "двенадцать",
        "тринадцать", "четырнадцать", "пятнадцать", "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать")
    private val tens = listOf("двадцать", "тридцать", "сорок", "пятьдесят", "шестьдесят", "семьдесят", "восемьдесят", "девяносто")
    private val cases = listOf("", "часа", "двух", "трех", "четырех", "пяти", "шести", "семи", "восьми", "девяти", "десяти", "одиннадцати", "двенадцати")
    private val halves = listOf("", "первого", "второго", "третьего", "четвертого", "пятого", "шестого", "седьмого", "восьмого", "девятого", "десятого", "одиннадцатого", "двенадцатого")
    private val week = listOf("воскресень", "понедельник", "вторник", "сред", "четверг", "пятниц", "суббот")
    private val part = "(?: (утра|дня|вечера|ночи))?"
    private val otherDay = Regex("(^| )(через (\\S+ )?(день|дня|дней|недел\\S*|месяц\\S*|год\\S*)|недел\\S*|\\d+ (января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря)|числа|январ\\S*|феврал\\S*|вчера)( |$)")

    /** Said for politeness or out of habit: it changes nothing. */
    private val idle = setOf("рая", "а", "ну", "пожалуйста", "плиз", "окей", "слушай", "эй", "давай", "ка", "ладно", "можешь", "быстро", "короче", "сейчас")

    /** «двадцать пять» → «25», so that a time has one form. */
    internal fun figures(text: String): String {
        val out = mutableListOf<String>()
        var ten = false
        for (raw in text.replace("пол часа", "полчаса").split(' ')) {
            val w = if (raw == "одну") "один" else if (raw == "две") "два" else raw
            val unit = units.indexOf(w)
            val round = tens.indexOf(w)
            if (ten && unit in 1..9) { out[out.size - 1] = (out.last().toInt() + unit).toString(); ten = false; continue }
            ten = round >= 0
            out += if (round >= 0) "${(round + 2) * 10}" else if (unit >= 0) "$unit" else raw
        }
        // «минут через двадцать»
        return out.joinToString(" ").replace(re("(^| )(минут|$HOURS) через (\\d+)(?= |$)"), "$1через $3 $2")
    }

    /** The phrase without the words that mean nothing at its ends. */
    fun trimmed(phrase: String): String = ModelAnswer.plain(phrase).split(' ').dropWhile { it in idle }.dropLastWhile { it in idle }.joinToString(" ")
    fun bare(phrase: String): String = ModelAnswer.plain(phrase).split(' ').filter { it !in idle }.joinToString(" ")

    private class Found<T>(val value: T, val at: IntRange)

    private val before = Regex("(?:^| )(?:на |в )?без (\\S+)(?: минут)? (\\S+)$part(?= |$)")
    private val half = Regex("(?:^| )(?:на |в |к )?(?:пол |половину |половина |половине )?(пол)?(\\S+го)$part(?= |$)")
    private val clock = Regex("(?:^| )(?:на |в |к )?(\\d{1,2}):(\\d{2})$part(?= |$)")
    private val hours = Regex("(?:^| )(?:(?:на|в|к) )?(\\d{1,2})(?: ($HOURS))?$part(?: (?:и )?(0 )?(\\d{1,2})(?: минут[уы]?)?)?(?: (ровно|0 0))?(?= |$)")
    private val one = Regex("(?:^| )(?:на|в) час$part(?: (0 )?(\\d{1,2})(?: минут[уы]?)?)?(?= |$)")

    /** A time of the day; [text] has gone through [figures]. More than one means that it is not clear. */
    private fun time(text: String): Found<LocalTime>? {
        fun at(hour: Int, minute: Int, part: String): LocalTime? {
            val h = when (part) {
                "дня" -> if (hour in 1..6) hour + 12 else hour
                "вечера" -> if (hour in 4..11) hour + 12 else return null
                "ночи" -> if (hour == 12) 0 else hour
                else -> hour
            }
            return if (h in 0..23 && minute in 0..59) LocalTime.of(h, minute) else null
        }
        fun number(word: String) = word.toIntOrNull() ?: cases.indexOf(word).takeIf { it > 0 }
        clock.find(text)?.let { m -> return at(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3])?.let { Found(it, m.range) } }
        before.find(text)?.let { m ->
            val less = if (m.groupValues[1] == "четверти") 15 else if (m.groupValues[1] == "двадцати") 20 else if (m.groupValues[1] == "пятнадцати") 15 else number(m.groupValues[1]) ?: return null
            val hour = if (m.groupValues[2] == "час") 1 else number(m.groupValues[2]) ?: return null
            if (hour !in 1..24 || less !in 1..59) return null
            return at(hour, 0, m.groupValues[3])?.minusMinutes(less.toLong())?.let { Found(it, m.range) }
        }
        for (m in half.findAll(text)) {
            val hour = halves.indexOf(m.groupValues[2].removePrefix("пол")).takeIf { it > 0 } ?: continue
            if ("пол" !in m.value) continue
            val full = at(hour, 0, m.groupValues[3]) ?: return null
            return Found(full.minusMinutes(30), m.range)
        }
        one.find(text)?.let { m ->
            return at(if (m.groupValues[1].isEmpty()) 13 else 1, m.groupValues[3].ifEmpty { "0" }.toInt(), m.groupValues[1])?.let { Found(it, m.range) }
        }
        // «купить 2 кабеля»: a bare number is a time only with «в», «на», an hour or a part of the day.
        val all = hours.findAll(text).filter { m -> m.groupValues[3].isNotEmpty() || re("^ ?(на|в|к) ").containsMatchIn(m.value) }.toList()
        val m = all.singleOrNull() ?: return null
        val minute = m.groupValues[5].ifEmpty { "0" }.toInt()
        return at(m.groupValues[1].toInt(), minute, m.groupValues[3])?.let { Found(it, m.range) }
    }

    private val span = Regex("(?:^| )(?:(через|на) )?(?:(полчаса|полтора часа)|(?:(\\d+) )?($HOURS)(?: (?:и )?(\\d+) минут[уы]?)?|(?:(\\d+) )?минут[уы]?)(?= |$)")

    /** «через 2 часа», «на полчаса». */
    private fun span(text: String, word: String): Found<Int>? {
        val m = span.findAll(text).filter { it.groupValues[1] == word }.toList().singleOrNull() ?: return null
        val g = m.groupValues
        val (whole, hours, hour, more, minutes) = g.subList(2, 7)
        val n = when {
            whole == "полчаса" -> 30
            whole.isNotEmpty() -> 90
            hour.isNotEmpty() -> (hours.ifEmpty { "1" }.toIntOrNull() ?: return null) * 60 + more.ifEmpty { "0" }.toInt()
            else -> minutes.ifEmpty { "1" }.toIntOrNull() ?: return null
        }
        return if (n in 1..24 * 60) Found(n, m.range) else null
    }

    private val dayWord = Regex("(?:^| )(?:на )?(сегодня|завтра|послезавтра)(?= |$)")

    private fun day(text: String): Found<Int>? = dayWord.findAll(text).toList().singleOrNull()?.let { m -> Found(listOf("сегодня", "завтра", "послезавтра").indexOf(m.groupValues[1]), m.range) }

    /** From today; null when another day is meant. */
    fun day(phrase: String, model: Int): Int? {
        if (model !in 0..2) return null
        val text = figures(ModelAnswer.plain(phrase))
        if (otherDay.containsMatchIn(text) || week.any { " $it" in " $text" }) return null
        return day(text)?.value ?: model.takeIf { it == 0 }
    }

    /** «засеки десять минут для пасты»; seconds are for the AI. */
    fun timer(phrase: String): LocalCommand? {
        val text = figures(trimmed(phrase))
        if ("секунд" in text) return null
        return (span(text, "на") ?: span(text, "через") ?: span(text, ""))?.let { LocalCommand.Remind(it.value, LocalCommand.TIMER) }
    }

    private fun String.without(range: IntRange) = (substring(0, range.first) + " " + substring(range.last + 1)).replace(re(" +"), " ").trim()

    private val note = Regex("^(?:(?:запиши|создай|сделай|добавь|запомни|пометь|отметь|занеси|внеси|новая)(?: (?:мне|себе|в|новую|одну))*(?: (?:заметку|заметки|заметка|блокнот))?)(?: (?:что|про то что))? ")
    private val remind = Regex("^(?:(?:поставь|создай|сделай|добавь|заведи|установи) (?:мне )?(?:напоминание|напоминалку)|напомни(?:те)?|напомнить)(?: мне)?(?= )")
    private val event = Regex("^(?:добавь|запиши|внеси|поставь|создай|занеси|запланируй)(?: мне)?(?: (?:новое )?(?:событие|встречу(?= в календар)))?(?: в (?:мой )?календар[ьея])?(?= )")
    private val alarm = Regex("^(?:(?:поставь|заведи|установи|включи|сделай|создай)(?: мне)? )?будильник(?= )|^(?:разбуди|подними|буди)(?: меня)?(?= )")

    /** «запиши заметку купить хлеб»: only the text. */
    fun note(phrase: String): LocalCommand? {
        val text = trimmed(phrase)
        val m = note.find(text) ?: return null
        return text.substring(m.range.last + 1).trim().takeIf { it.isNotEmpty() && it !in setOf("заметку", "что") }?.let { LocalCommand.TakeNote(it) }
    }

    fun remind(phrase: String): LocalCommand? {
        val text = figures(trimmed(phrase))
        val order = remind.find(text)
        // «через час напомни про стирку»: the time may come first.
        val said = if (order != null) text.substring(order.range.last + 1).trim() else re("(^.*) (?:напомни|напомнить)(?: мне)? (.+$)").matchEntire(text)?.let { it.groupValues[1] + " " + it.groupValues[2] } ?: return null
        if (otherDay.containsMatchIn(said.replace(re("через \\d+ (час|минут)\\S*"), "")) || days(said) != null) return null
        span(said, "через")?.let { s ->
            if (day(said) != null) return null
            return text(said.without(s.at), phrase)?.let { LocalCommand.Remind(s.value, it) }
        }
        if ("через" in said.split(' ')) return null
        val at = time(said) ?: return null
        val rest = said.without(at.at)
        val day = day(rest)
        return text(if (day == null) rest else rest.without(day.at), phrase)?.let { LocalCommand.RemindAt(day?.value ?: 0, at.value, it) }
    }

    /** «добавь в календарь ужин завтра в семь вечера на полтора часа» */
    fun event(phrase: String): LocalCommand? {
        val text = figures(trimmed(phrase))
        if ("календар" !in text) return null
        val order = event.find(text) ?: return null
        var said = text.substring(order.range.last + 1).trim()
        if (otherDay.containsMatchIn(said) || days(said) != null) return null
        val long = span(said, "на")
        if (long != null) said = said.without(long.at)
        val day = day(said) ?: return null
        said = said.without(day.at)
        val at = time(said) ?: return null
        return text(said.without(at.at), phrase)?.let { LocalCommand.Event(day.value, at.value, long?.value ?: 60, it) }
    }

    fun alarm(phrase: String): LocalCommand? {
        val text = figures(trimmed(phrase))
        val order = alarm.find(text) ?: return null
        var said = text.substring(order.range.last + 1).trim()
        if (otherDay.containsMatchIn(said)) return null
        val repeat = days(said)
        if (repeat != null) said = said.without(repeat.at)
        val day = day(said)
        if (day != null) said = said.without(day.at)
        val at = time(said) ?: return null
        // A name of the alarm is no loss, but a word like «кроме» or a misheard number is.
        if (said.without(at.at).split(' ').any { it in setOf("кроме", "не", "или", "если") || "дцат" in it || "десят" in it }) return null
        return LocalCommand.Alarm(at.value, repeat?.value.orEmpty(), day?.value)
    }

    private val everyDay = Regex("(?:^| )(?:на )?(?:каждый день|ежедневно)(?= |$)")
    private val workdays = Regex("(?:^| )(?:по |на )?(?:будням|будни|рабочим дням)(?= |$)")
    private val weekend = Regex("(?:^| )(?:по |на )?(?:выходным|выходные)(?= |$)")
    private val named = Regex("(?:^| )(?:(?:в|во|на|по|и|каждый|каждую|каждое) )*(?:${week.joinToString("|")})[а-я]*(?= |$)")

    private fun days(text: String): Found<List<String>>? {
        everyDay.find(text)?.let { return Found(LocalCommand.WEEK, it.range) }
        workdays.find(text)?.let { return Found(LocalCommand.WEEK.subList(1, 6), it.range) }
        weekend.find(text)?.let { return Found(listOf("sat", "sun"), it.range) }
        // «в пятницу» once and «по пятницам» always are two things: Android can only do the second.
        val all = named.findAll(text).toList()
        if (all.isEmpty()) return null
        return Found(all.map { m -> LocalCommand.WEEK[week.indexOfFirst { it in m.value }] }, all.first().range.first..all.last().range.last)
    }

    /** The owner's own spelling: numbers that were words are words again. */
    private fun text(rest: String, phrase: String): String? {
        val words = ModelAnswer.plain(phrase).split(' ')
        val spelt = rest.split(' ').filter { it.isNotEmpty() }.dropWhile { it in idle || it == "что" || it == "о" || it == "про" }.dropLastWhile { it in idle }
        if (spelt.isEmpty() || spelt.all { it.length < 3 }) return null
        return spelt.joinToString(" ") { w ->
            if (w in words || w.toIntOrNull() == null) w else words.indices.firstNotNullOfOrNull { i ->
                (1..2).firstNotNullOfOrNull { n -> words.subList(i, minOf(words.size, i + n)).joinToString(" ").takeIf { figures(it) == w } } } ?: w
        }
    }

    private val cancel = Regex("^(?:отмени|отменить|удали|убери|сбрось|останови|выключи|отключи|сними)(?: мне| мой| мое| мои)?( все)?(?: мои)? (таймер|таймеры|напоминание|напоминания|напоминалку|напоминалки|будильник|будильники)(?: (.+))?$")

    /** «отмени таймер», «удали напоминание про врача», «убери будильник на семь» */
    fun cancel(phrase: String): LocalCommand? {
        val m = cancel.matchEntire(figures(trimmed(phrase))) ?: return null
        val kind = when { m.groupValues[2].startsWith("тайм") -> LocalCommand.Kind.TIMER; m.groupValues[2].startsWith("буд") -> LocalCommand.Kind.ALARM; else -> LocalCommand.Kind.REMINDER }
        val all = m.groupValues[1].isNotEmpty()
        val rest = m.groupValues[3]
        if (rest.isEmpty()) return if (all || !re("[ыи]$|ия$").containsMatchIn(m.groupValues[2])) LocalCommand.Cancel(kind, all) else null
        if (all) return null
        return when (kind) {
            LocalCommand.Kind.TIMER -> null
            LocalCommand.Kind.ALARM -> time(rest)?.takeIf { rest.without(it.at).isEmpty() }?.let { LocalCommand.Cancel(kind, time = it.value) }
            LocalCommand.Kind.REMINDER -> text(rest.removePrefix("об "), phrase)?.let { LocalCommand.Cancel(kind, about = it) }
        }
    }

    private val reminders = Regex("^(?:(?:покажи|прочитай|прочти|назови|перечисли)(?: мне)?(?: все)?(?: мои)? напоминания|(?:какие|есть ли)(?: у меня)?(?: есть)? (?:напоминания|таймеры)|список напоминаний|что(?: у меня)? в напоминаниях)$")
    fun reminders(phrase: String): LocalCommand? = LocalCommand.ListReminders.takeIf { reminders.matches(trimmed(phrase)) }

    private val notes = Regex("^(?:(?:найди|поищи|прочитай|прочти|покажи)(?: мне)?(?: мою| мои)? (?:заметк[уи]|в заметках)|что я (?:записывал|записал|записывала|записала))(?: (?:про|о|об|насчет))? (.+)$")
    private val newest = Regex("^(?:прочитай|прочти|покажи|найди)(?: мне)?(?: мою| мои)? последн(?:юю|ие) заметк[уи]$|^(?:какие у меня|покажи(?: мои)?|прочитай(?: мои)?) заметки$")
    fun notes(phrase: String): LocalCommand? = trimmed(phrase).let { text ->
        if (newest.matches(text)) LocalCommand.FindNotes("") else notes.matchEntire(text)?.let { LocalCommand.FindNotes(it.groupValues[1]) }
    }

    private val ring = Regex("(^| )(позвони|звони|звякни|набери|набрать|вызови|соедини|дозвонись|перезвони)")

    /** «набери-ка маму в Чехии» → «набери маму чехия»: whom, the contacts decide. */
    fun call(phrase: String): String? = bare(phrase).takeIf { ring.containsMatchIn(it) && !re("(^| )не |\\d").containsMatchIn(it) }?.split(' ')?.filter { it !in setOf("в", "на", "по", "номер", "телефон") }?.joinToString(" ") { w ->
        when { w.startsWith("чеш") || w.startsWith("чехи") -> "чехия"; w.startsWith("русск") || w.startsWith("росси") -> "россия"; w.startsWith("сотов") -> "мобильный"; else -> w }
    }

    /** The names of the apps as the small model gives them, and how they are called aloud. */
    private val apps = linkedMapOf("maps" to "карт|навигатор|навигаци", "gallery" to "галере|фотографи", "browser" to "браузер|интернет|хром", "mail" to "почт|джимейл",
        "messages" to "сообщени|смс", "calendar" to "календар", "contacts" to "контакт|адресн", "music" to "музык|плеер", "calculator" to "калькулятор", "camera" to "камер",
        "settings" to "настройк|параметр", "clock" to "час|будильник", "telegram" to "телеграм|телега|телегу|telegram", "whatsapp" to "ватсап|вацап|вотсап|whatsapp", "youtube" to "ютуб|ютьюб|ютюб|youtube",
        "spotify" to "спотифай|spotify", "instagram" to "инстаграм|инсту|instagram", "translator" to "переводчик").mapValues { (_, v) -> re("(^| )($v)") }

    /** The app that the phrase itself names, and only it: the small model guesses. */
    fun app(phrase: String): String? = ModelAnswer.plain(phrase).let { text -> apps.entries.filter { it.value.containsMatchIn(text) }.singleOrNull()?.key }

    private val opening = Regex("^открой(?: мне)?(?: (?:приложение|программу))? (\\S+(?: \\S+){0,2})$|^запусти(?: мне)? (?:приложение|программу) (\\S+(?: \\S+){0,2})$")

    /** Any other app, by its own name; whether there is such a one, the phone knows. */
    fun otherApp(phrase: String): String? = opening.matchEntire(trimmed(phrase))?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }

    private val on = Regex("(^| )(включ|вруб|запус|зажг|начн|начин|посвет|откр|веди|снима)")
    private val off = Regex("(^| )(выключ|отключ|выруб|погас|потуш|стоп|останов|закр|законч|заканч|заверш|прекрат|хватит|переста|убер|больше не)")

    private val undo = Regex("(^| )(не|нельзя)( |$)|(^| )(отмен|удал|убер|убра|сброс|сними|снять|выключ|отключ|останов|прекрат|закр)")
    /** «отмени таймер на 5 минут» sets none, whatever the model says. */
    fun undoes(phrase: String) = undo.containsMatchIn(ModelAnswer.plain(phrase))

    private val open = Regex("(^| )(откр|отвори|запус|включ|вруб|зайди|зайти|заход|перейд|перейти|покаж|разверн|вызов|давай|нуж(ен|на|но|ны)( |$)|хочу)")
    private val asks = Regex("(^| )(что|кто|кого|сколько|когда|почему|зачем|как|где|какой|какая|какие|есть ли)( |$)")
    /** «Что мне пришло в телеграм» names the app too, but does not ask for it to be opened. */
    fun opens(phrase: String) = ModelAnswer.plain(phrase).let { open.containsMatchIn(it) && !asks.containsMatchIn(it) } && !undoes(phrase)

    /** «выключи» was not «включи», whatever the model says; and «не включай» is no order at all. */
    fun agrees(phrase: String, turnsOn: Boolean?): Boolean {
        val text = ModelAnswer.plain(phrase)
        val ends = off.containsMatchIn(text)
        if (re("(^| )(не|нельзя)( |$)").containsMatchIn(text) && !(turnsOn == false && ends)) return false
        return when (turnsOn) { null -> true; true -> !ends; false -> ends || !on.containsMatchIn(text) }
    }
}
