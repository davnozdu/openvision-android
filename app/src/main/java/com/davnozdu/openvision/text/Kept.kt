package com.davnozdu.openvision.text

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** For how long something is kept in mind. */
data class Term(val hours: Int = 0, val days: Int = 0, val dayEnd: Boolean = false, val forever: Boolean = false) {
    /** null: until it is told to be forgotten. */
    fun until(now: LocalDateTime): LocalDateTime? = when {
        forever -> null
        dayEnd -> now.toLocalDate().plusDays(days + 1L).atStartOfDay()
        else -> now.plusDays(days.toLong()).plusHours(hours.toLong())
    }

    fun aloud(now: LocalDateTime): String {
        val end = until(now) ?: return "навсегда"
        val last = end.minusMinutes(1).toLocalDate()
        return when {
            dayEnd && days == 0 -> "до конца дня"
            dayEnd && days == 1 -> "до конца завтрашнего дня"
            last == now.toLocalDate() -> "до " + end.format(clock)
            last == now.toLocalDate().plusDays(1) -> "до завтра, до " + end.format(clock)
            else -> "до " + Aloud.day(last)
        }
    }

    companion object {
        private val clock = DateTimeFormatter.ofPattern("HH:mm")
        val DAY = Term(hours = 24)
        val MONTH = Term(days = 30)
        private const val WORDS = "навсегда|насовсем|надолго|до (?:вечера|ночи|конца дня)|до (?:завтра|завтрашнего дня)|на (?:сегодня|завтра|сутки|день|полчаса|полгода|(?:\\d+ )?(?:час(?:а|ов)?|дн(?:я|ей)|день|сут(?:ки|ок)|недел[юиь]|месяц(?:а|ев)?|год(?:а)?))"
        private val whole = Regex("^(?:$WORDS)$")
        private val last = Regex(" ($WORDS)$")
        private val first = Regex("^($WORDS) (?:что )?")

        private fun of(words: String): Term {
            val n = Regex("\\d+").find(words)?.value?.toIntOrNull()?.coerceIn(1, 1000) ?: 1
            return when {
                words == "навсегда" || words == "насовсем" || words == "надолго" -> Term(forever = true)
                words.startsWith("до завтра") || words == "на завтра" -> Term(days = 1, dayEnd = true)
                words.startsWith("до ") || words == "на сегодня" -> Term(dayEnd = true)
                words == "на полчаса" -> Term(hours = 1)
                words == "на полгода" -> Term(days = 182)
                "час" in words -> Term(hours = n)
                "недел" in words -> Term(days = 7 * n)
                "месяц" in words -> Term(days = 30 * n)
                "год" in words -> Term(days = 365 * n)
                "сут" in words || "день" in words && n == 1 -> Term(hours = 24 * n)
                else -> Term(days = n)
            }
        }

        /** The answer to «На сколько запомнить?». */
        fun answer(phrase: String): Term? {
            val text = Slots.figures(Slots.bare(phrase)).replace(Regex("^(?:запомни|на срок|только) "), "")
            return (whole.find(text) ?: whole.find("на $text"))?.let { of(it.value) }
        }

        /** What is to be remembered, and for how long when that was said: at the very end or right after «запомни». */
        internal fun cut(text: String): Pair<String, Term?> {
            first.find(text)?.let { return text.substring(it.range.last + 1) to of(it.groupValues[1]) }
            last.find(text)?.let { return text.substring(0, it.range.first) to of(it.groupValues[1]) }
            return text to null
        }

        private val passing = Regex("(?:^| )(?:машин|припарк|парковк|стоянк|паркинг|ячейк|шкафчик|камер[аеу] хранени|гардероб|номерок|столик)")
        /** Where the car stands is of no use the day after. null: her owner is asked. */
        fun usual(text: String): Term? = if (passing.containsMatchIn(ModelAnswer.plain(text))) DAY else null
    }
}

/** What she was told to keep in mind: «запомни, что машина на третьем этаже», later «где моя машина?». */
object Kept {
    private val order = Regex("^запомни(?:ть)?(?: (?:мне|себе|пожалуйста))*(?: (?:что|то что|вот что))? (.+)$")

    /** [kept] with the capitals and commas that it had in [phrase]. */
    private fun spelt(phrase: String, kept: String): String {
        val words = phrase.trim().split(Regex("\\s+"))
        for (from in 0..minOf(8, words.size)) for (to in words.size downTo maxOf(from, words.size - 6)) {
            val part = words.subList(from, to).joinToString(" ")
            if (ModelAnswer.plain(part.replace(colon, " ")) == kept) return part.trimEnd('.', ',', ' ')
        }
        return kept
    }

    fun of(phrase: String): LocalCommand? = (understood(phrase) as? LocalCommand.Keep)?.let { it.copy(text = spelt(phrase, it.text)) }

    /** «Запомни: …», but not «10:30». */
    private val colon = Regex(":(?!\\d)")

    private fun understood(phrase: String): LocalCommand? {
        val text = Slots.trimmed(phrase.replace(colon, " "))
        val said = order.matchEntire(text)?.groupValues?.get(1) ?: return null
        if (Regex("^(?:в )?(?:заметк|блокнот)|^(?:это|эту|этот|его|ее)$").containsMatchIn(said)) return null
        // The numbers of the term only; what is kept stays as it was said.
        val (plain, term) = Term.cut(Slots.figures(said))
        if (term == null) return LocalCommand.Keep(said, null)
        val words = plain.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val spelt = said.split(' ')
        val start = (0..spelt.size).firstOrNull { Slots.figures(spelt.drop(it).joinToString(" ")) == plain }
        val end = (0..spelt.size).firstOrNull { Slots.figures(spelt.dropLast(it).joinToString(" ")) == plain }
        return LocalCommand.Keep(when { start != null -> spelt.drop(start).joinToString(" "); end != null -> spelt.dropLast(end).joinToString(" "); else -> plain }, term)
    }

    private val digit = Regex("\\d|(?:^| )(?:ноль|од[ие]н|одна|дв[ае]|три|четыре|пять|шесть|семь|восемь|девять|[а-я]+надцать|десять|двадцать|тридцать|сорок|девяносто|[а-я]+десят|сто|двести|триста|четыреста|[а-я]+сот)(?= |$)")
    /** A telephone number, a code: one misheard figure spoils it, so it is played as it was said. */
    fun number(text: String) = digit.findAll(ModelAnswer.plain(text)).count() >= 3

    private val play = Regex("^(?:дай послушать|дай прослушать|послушать|прослушать|прослушай|проиграй запись|включи запись|воспроизведи запись|покажи запись)(?: запись)?(?: (?:про|о|об) (.+))?$")

    private val forget = Regex("^забудь (?:(?:про то|о том|про|о|об|что|где|как) )*(.+)$")
    fun forget(phrase: String): LocalCommand? = forget.matchEntire(Slots.trimmed(phrase))?.groupValues?.get(1)?.takeIf { stems(it).isNotEmpty() }?.let { LocalCommand.Forget(it) }

    private val all = Regex("^(?:что|чего) (?:ты )?(?:помнишь|запомнила|запомнил)(?: (?:про|о|об) (.+))?$")
    fun recall(phrase: String): LocalCommand? = Slots.trimmed(phrase).let { text ->
        all.matchEntire(text)?.let { LocalCommand.Recall(it.groupValues[1]) } ?: play.matchEntire(text)?.let { LocalCommand.Recall(it.groupValues[1], true) }
    }

    private val empty = setOf("рая", "где", "какой", "какая", "какое", "какие", "каком", "какую", "куда", "сколько", "когда", "как", "кто", "что", "мой", "моя", "мое", "мои", "мою", "моего", "меня", "мне", "наш", "наша", "нашу", "она", "оно",
        "есть", "находится", "стоит", "лежит", "оставил", "оставила", "поставил", "поставила", "положил", "положила", "напомни", "скажи", "подскажи", "сейчас", "свой", "свою", "свое", "эту", "все", "это", "для", "про", "под", "над", "при")
    private fun stems(text: String) = ModelAnswer.plain(text).split(' ').filter { it.length > 2 && it !in empty }.map { if (Regex("^(?:припарк|парковк|паркинг|стоянк)").containsMatchIn(it)) "машин" else it.take(5) }.toSet()

    private val own = Regex("^(?:напомни )?(?:где|куда|как(?:ой|ая|ое|ие)|на как(?:ом|ой)|в как(?:ом|ой)|сколько|когда) (?:.* )?(?:я|мы|мо[йяеию]|мою|наш[аеиу]?|у меня|машина|припаркован[аы]?)(?: |$)")

    /** The one that answers the question about something of the owner's own; null leaves it to the AI, which knows them all. */
    fun answer(phrase: String, kept: List<String>): String? = if (own.containsMatchIn(Slots.trimmed(phrase))) about(phrase, kept).firstOrNull() else null

    /** «Анна» and «Анну», «ключ» and «ключи», but not «Маша» and «машина». */
    private fun alike(a: String, b: String): Boolean {
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return a == b || long.length <= 5 && (short.length == long.length && short.length in 3..4 && short.dropLast(1) == long.dropLast(1) || long.dropLast(1) == short && long.last() in "аеиоуыюя")
    }

    /** Those with every word of [what], in the order they came. */
    fun about(what: String, kept: List<String>): List<String> {
        val wanted = stems(what)
        return if (wanted.isEmpty()) emptyList() else kept.filter { k -> val has = stems(k); wanted.all { w -> has.any { alike(it, w) } } }
    }
}
