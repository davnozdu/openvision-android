package com.davnozdu.openvision.text

/** A thing of the smart home as its server names it: «light.kitchen», «Свет кухня», «Кухня». */
data class Thing(val id: String, val name: String, val area: String) { val domain get() = id.substringBefore('.') }

/** What the server is told: a service, «light/turn_off», and the things. */
data class HomeOrder(val service: String, val ids: List<String>, val title: String)

/** Simple orders for the home are understood on the phone: one thing or one script, switched by its name and room. It would rather
 * say nothing than guess: then the home's own assistant is asked. */
object HomePhrase {
    private val small = setOf("в", "во", "на", "с", "со", "к", "ко", "по", "у", "и", "для", "мне", "нас", "пожалуйста", "там", "сейчас", "а", "ну", "рая")
    private val on = listOf("включи", "зажги", "вруби", "включай", "включить")
    private val off = listOf("выключи", "погаси", "отключи", "выруби", "потуши", "выключай", "выключить")
    private val open = listOf("открой", "подними", "открыть")
    private val shut = listOf("закрой", "опусти", "закрыть")
    private val start = listOf("запусти", "выполни", "активируй", "начни", "поставь", "запустить")
    private val stop = listOf("останови", "верни", "остановить")
    private val everywhere = setOf("весь", "везде", "всюду", "все")
    /** Asked about once more before it is done. */
    private val grave = Regex("(?:^| )(?:замо?к|ворот|гараж|двер|калитк|сигнализац|охран|плит[ауые]|духовк|кот[её]?л|газ(?= |$))")
    /** Of things with one and the same name the first of these is meant: a humidifier has a lamp and switches of its own. */
    private val order = listOf("humidifier", "climate", "cover", "valve", "vacuum", "fan", "light", "media_player", "lock", "switch", "input_boolean", "scene", "script", "input_button")

    private val helpers = setOf("switch", "input_boolean", "input_button")

    fun grave(phrase: String) = grave.containsMatchIn(ModelAnswer.plain(phrase))

    fun parse(phrase: String, things: List<Thing>): HomeOrder? {
        val said = words(phrase)
        if (said.size < 2) return null
        // «Выключить плеер в зале» is itself the name of a script.
        val named = things.filter { it.domain in setOf("script", "scene") && words(it.name).let { n -> n.size == said.size && covers(said, n) } }
        if (named.isNotEmpty()) return named.singleOrNull()?.let { HomeOrder("${it.domain}/turn_on", listOf(it.id), it.name) }
        val verb = said.first()
        val rest = said.drop(1)
        val kinds: (Thing) -> String? = when (verb) {
            in on -> { t -> service(t.domain, "on") }
            in off -> { t -> service(t.domain, "off") }
            in open -> { t -> service(t.domain, "open") }
            in shut -> { t -> service(t.domain, "shut") }
            in start -> { t -> if (t.domain in setOf("script", "scene", "vacuum", "input_button")) service(t.domain, "on") else null }
            in stop -> { t -> if (t.domain == "vacuum") service(t.domain, "off") else null }
            else -> return null
        }
        if (verb in off && rest.any { it in everywhere } && rest.filter { it !in everywhere && it != "дома" } == listOf("свет"))
            return things.filter { it.domain == "light" }.map { it.id }.takeIf { it.isNotEmpty() }?.let { HomeOrder("light/turn_off", it, "Весь свет") }
        val fit = things.mapNotNull { t -> kinds(t)?.let { s -> left(rest, t)?.let { Triple(t, s, it) } } }
        val least = fit.minOfOrNull { it.third } ?: return null
        val close = if (least % 100 == 0) fit.filter { it.third == least } else {
            // «Пылесос Xiaomi X20» and its switch «Пылесос Alarm»: the thing itself is meant.
            val near = fit.filter { it.third / 100 == least / 100 }
            near.filter { it.first.domain !in helpers }.ifEmpty { near }
        }
        val best = close.minOf { it.third }.let { l -> close.filter { it.third == l } }
        val names = best.map { words(it.first.name).toSet() to it.first.area }.distinct()
        val one = if (names.size == 1) best.groupBy { it.first.domain }.minByOrNull { order.indexOf(it.key) }?.value?.singleOrNull() else null
        return one?.let { (t, s) -> HomeOrder(s, listOf(t.id), t.name) }
    }

    private fun service(domain: String, act: String): String? = when (domain) {
        "cover", "valve" -> when (act) { "on", "open" -> "$domain/open_$domain"; else -> "$domain/close_$domain" }
        "lock" -> when (act) { "open" -> "lock/unlock"; "shut" -> "lock/lock"; else -> null }
        "vacuum" -> when (act) { "on" -> "vacuum/start"; "off" -> "vacuum/return_to_base"; else -> null }
        "input_button" -> if (act == "on") "input_button/press" else null
        "script", "scene" -> if (act == "on") "$domain/turn_on" else null
        // An automation is called like what it does, «Включить свет в коридоре»: it is never meant.
        "light", "switch", "fan", "humidifier", "climate", "media_player", "input_boolean" -> when (act) { "on" -> "$domain/turn_on"; "off" -> "$domain/turn_off"; else -> null }
        else -> null
    }

    /** How much of the name was not said; null when something was said that is neither in the name nor the room. */
    private fun left(said: List<String>, t: Thing): Int? {
        val name = words(t.name).toMutableList()
        val area = words(t.area)
        var own = false
        var room = false
        for (w in said) {
            val i = name.indexOfFirst { same(it, w) }
            if (i >= 0) name.removeAt(i)
            if (area.any { same(it, w) }) room = true else if (i >= 0) own = true else return null
        }
        // The room alone names nothing in it.
        if (!own) return null
        // A room that was said need not be said twice; model names and the like nobody says aloud.
        val rest = name.filter { n -> !room || area.none { same(it, n) } }
        val spoken = rest.count { w -> w.any { it in 'а'..'я' } }
        return if (spoken > 2) null else spoken * 100 + rest.size - spoken
    }

    private fun covers(said: List<String>, name: List<String>): Boolean {
        val open = name.toMutableList()
        return said.all { w -> open.indexOfFirst { same(it, w) }.let { i -> i >= 0 && open.removeAt(i) != "" } }
    }

    private fun same(a: String, b: String) = a == b || !a[0].isDigit() && !b[0].isDigit() && Matcher.same(a, b)
    private fun words(text: String) = Slots.figures(ModelAnswer.plain(text)).split(' ').filter { it.isNotEmpty() && it !in small }
}
