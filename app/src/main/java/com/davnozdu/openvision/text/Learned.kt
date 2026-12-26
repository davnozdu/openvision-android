package com.davnozdu.openvision.text

/** A phrase that the small model understood, and what its owner said to that. After [ENOUGH] times «да» it is known by its
 * wording, without the model. [refused]: «нет», this meaning of the phrase is not offered again. */
data class Lesson(val phrase: String, val command: String, val agreed: Int = 0, val refused: Boolean = false) {
    val known get() = !refused && agreed >= ENOUGH

    companion object { const val ENOUGH = 3 }
}

/** Learns simple commands from their owner. A live broadcast is not among them: only its own exact words begin it. Those with particulars, like a call or an entry in the calendar, are different every
 * time and are never learnt: [Slots] understands them. */
object Learned {
    private const val MOST = 300

    private val fixed: Map<String, Understood> = VoiceCommand.entries.filter { it != VoiceCommand.STOP && it != VoiceCommand.END && it != VoiceCommand.ON_AIR && it != VoiceCommand.OFF_AIR }.associate { it.name to Understood(voice = it) } +
        listOf("PHOTO", "TIME", "DATE", "BATTERY", "PLACE", "MISSED", "SMS", "TODAY", "TOMORROW").associateWith { Understood(local = LocalCommand.alike(it)) } +
        mapOf("PHOTO_PHONE" to LocalCommand.Photo(true), "PHOTO_GLASSES" to LocalCommand.Photo(false), "AFTER_TOMORROW" to LocalCommand.Calendar(2),
            "TORCH_ON" to LocalCommand.Torch(true), "TORCH_OFF" to LocalCommand.Torch(false), "PLAY" to LocalCommand.Media("play"), "PAUSE" to LocalCommand.Media("pause"),
            "CALM_ON" to LocalCommand.Calm(true), "CALM_OFF" to LocalCommand.Calm(false), "WIFI_ON" to LocalCommand.Wifi(true), "WIFI_OFF" to LocalCommand.Wifi(false),
            "BRIGHTER" to LocalCommand.Brighter(true), "DARKER" to LocalCommand.Brighter(false), "PLAYING" to LocalCommand.Playing,
            "BACK" to LocalCommand.Seek(-30), "FORWARD" to LocalCommand.Seek(30),
            "NEXT" to LocalCommand.Media("next"), "PREV" to LocalCommand.Media("prev")).mapValues { Understood(local = it.value) }
    private val names = fixed.entries.associate { it.value to it.key }

    /** What the owner may choose from on the page of the commands. */
    val choice: List<Pair<String, String>> = fixed.map { it.key to it.value.title() }

    /** The name under which a command is kept; null for what cannot be learnt. */
    fun name(u: Understood): String? = names[u] ?: when (val c = u.local) { is LocalCommand.Volume -> "VOLUME ${c.percent}"; is LocalCommand.OpenApp -> "APP ${c.app}"; else -> null }

    fun command(name: String): Understood? = fixed[name] ?: when {
        name.startsWith("VOLUME ") -> name.substringAfter(' ').toIntOrNull()?.takeIf { it in 0..100 }?.let { Understood(local = LocalCommand.Volume(it)) }
        name.startsWith("APP ") -> Understood(local = LocalCommand.OpenApp(name.substringAfter(' ')))
        else -> null
    }

    /** The same phrase but for politeness, endings and the order of the words. */
    fun alike(a: String, b: String): Boolean {
        val one = words(a)
        val other = words(b).toMutableList()
        if (one.isEmpty() || one.size != other.size) return false
        return one.all { w -> other.indexOfFirst { it == w || !w[0].isDigit() && !it[0].isDigit() && Matcher.same(it, w) }.let { i -> i >= 0 && other.removeAt(i) != "" } }
    }

    private val small = setOf("в", "во", "на", "с", "со", "к", "ко", "по", "о", "об", "от", "до", "из", "у", "за", "для", "и", "мне")
    private fun words(text: String) = Slots.figures(Slots.bare(text)).split(' ').filter { it.isNotEmpty() && it !in small }

    fun find(all: List<Lesson>, phrase: String): Understood? = all.firstOrNull { it.known && alike(it.phrase, phrase) }?.let { command(it.command) }

    /** Confirmed already, but not often enough: it is done at once, and asked about once more. */
    fun guess(all: List<Lesson>, phrase: String): Pair<String, Understood>? =
        all.firstOrNull { !it.refused && !it.known && it.agreed > 0 && alike(it.phrase, phrase) }?.let { l -> command(l.command)?.let { l.command to it } }

    fun refused(all: List<Lesson>, phrase: String, command: String) = all.any { it.refused && it.command == command && alike(it.phrase, phrase) }

    /** «Да»: once more. Another meaning than before begins anew. */
    fun agree(all: List<Lesson>, phrase: String, command: String, times: Int = 1): List<Lesson> {
        val old = all.firstOrNull { alike(it.phrase, phrase) }
        val next = if (old != null && old.command == command && !old.refused) old.copy(agreed = minOf(Lesson.ENOUGH, old.agreed + times)) else Lesson(old?.phrase ?: Slots.bare(phrase), command, minOf(Lesson.ENOUGH, times))
        return (listOf(next) + all.filter { it !== old }).take(MOST)
    }

    fun refuse(all: List<Lesson>, phrase: String, command: String): List<Lesson> =
        (listOf(Lesson(Slots.bare(phrase), command, refused = true)) + all.filter { !alike(it.phrase, phrase) }).take(MOST)
}

/** The answer to «Верно?», and what else was said after it. */
data class Verdict(val right: Boolean, val rest: String) {
    companion object {
        private val yes = setOf("да", "ага", "угу", "верно", "правильно")
        private val no = setOf("нет", "неверно", "неправильно")
        private val more = yes + no + setOf("все", "это", "так", "не", "то", "точно", "конечно", "спасибо", "ну")

        fun of(text: String): Verdict? {
            val words = text.trim().split(Regex("\\s+"))
            val plain = words.map { ModelAnswer.plain(it) }
            val first = plain.firstOrNull { it.isNotEmpty() && it != "ну" } ?: return null
            val denied = first in no || first == "не" && plain.getOrNull(plain.indexOf(first) + 1) in setOf("то", "так", "верно", "правильно")
            if (!denied && first !in yes) return null
            val rest = words.drop(plain.takeWhile { it.isEmpty() || it in more }.size).joinToString(" ")
            return Verdict(!denied, rest)
        }
    }
}
