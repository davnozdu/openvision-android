package com.davnozdu.openvision.text

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Sums, counted on the phone: at once, without the network, and never by a guess as a language model would.
 * Only a phrase of which every word is a part of the sum counts; anything else is for the AI. */
object Sums {
    private class Wrong(message: String) : ArithmeticException(message)
    private val exact = MathContext(24)

    private val words: Map<String, Int> = buildMap {
        fun put(n: Int, vararg forms: String) = forms.forEach { put(it, n) }
        put(0, "ноль", "нуля", "нулю", "нуль"); put(1, "один", "одна", "одно", "одну", "одного", "одной", "одному"); put(2, "два", "две", "двух", "двум"); put(3, "три", "трех", "трем"); put(4, "четыре", "четырех", "четырем")
        listOf("пят", "шест", "сем", "восем", "девят", "десят").forEachIndexed { i, w -> put(i + 5, w + "ь", (if (w == "восем") "восьм" else w) + "и") }
        listOf("одиннадцат", "двенадцат", "тринадцат", "четырнадцат", "пятнадцат", "шестнадцат", "семнадцат", "восемнадцат", "девятнадцат", "двадцат").forEachIndexed { i, w -> put(i + 11, w + "ь", w + "и") }
        put(30, "тридцать", "тридцати"); put(40, "сорок", "сорока"); put(90, "девяносто", "девяноста"); put(100, "сто", "ста", "сотня", "сотню")
        listOf("пят" to 50, "шест" to 60, "сем" to 70, "восем" to 80).forEach { (w, n) -> put(n, w + "ьдесят", (if (w == "восем") "восьм" else w) + "идесяти") }
        put(200, "двести", "двухсот", "двумстам"); put(300, "триста", "трехсот", "тремстам"); put(400, "четыреста", "четырехсот", "четыремстам")
        listOf("пят" to 500, "шест" to 600, "сем" to 700, "восем" to 800, "девят" to 900).forEach { (w, n) -> put(n, w + "ьсот", (if (w == "восем") "восьм" else w) + "исот", (if (w == "восем") "восьм" else w) + "истам") }
    }
    private val scales = listOf(Regex("тысяч[аиуе]?|тысячам") to 1_000L, Regex("миллион(?:а|ов|у|ам)?|млн") to 1_000_000L, Regex("миллиард(?:а|ов|у|ам)?|млрд") to 1_000_000_000L)
    private val powers = listOf("нулевой", "первой", "второй", "третьей", "четвертой", "пятой", "шестой", "седьмой", "восьмой", "девятой", "десятой", "одиннадцатой", "двенадцатой")
    private val units = Regex("крон[ауы]?|рубл(?:ь|я|ей)|евро|доллар(?:а|ов)?|грив(?:на|ны|ен|ну)|злот(?:ый|ых)|фунт(?:а|ов)?|метр(?:а|ов)?|километр(?:а|ов)?|км|грамм(?:а|ов)?|килограмм(?:а|ов)?|кг|литр(?:а|ов)?|штук[аиу]?")

    private const val N = "(-?\\d+(?:\\.\\d+)?)"
    /** What was counted last, and when: «плюс десять» goes on from there. */
    @Volatile private var last: Pair<BigDecimal, Long>? = null
    private const val GOES_ON_MS = 5 * 60_000L
    fun remember(value: BigDecimal, now: Long = System.currentTimeMillis()) { last = value to now }

    /** The sum as signs, «(25)*4»; null when the phrase is anything else. */
    internal fun signs(phrase: String, before: BigDecimal? = null): String? {
        var t = decimals(phrase.lowercase().replace('ё', 'е'))
        t = re("(\\d)[ \\u00a0\\u202f](?=\\d{3}(?!\\d))").replace(t, "$1")
        t = t.replace(re("[−–—]"), "-").replace(re("[×·*]"), " * ").replace("÷", " / ").replace("²", " в квадрате ").replace("³", " в кубе ").replace("+", " + ").replace("%", " % ").replace("=", " ")
            .replace(re("(?<=\\d) ?[xх] ?(?=\\d)"), " * ").replace(re("(?<=\\d)-(?=\\d)|(?<= )-(?= )"), " - ")
        t = t.replace(re("[?!;:»«\"]|[.,](?!\\d)"), " ").replace(re("\\s+"), " ").trim()
        val asked = re("^(?:(?:рая|ну|а|и|так|окей|слушай|скажи|подскажи|мне|пожалуйста|если|теперь|еще|потом|ка|давай|это) )+").replace(t, "")
        val asks = re("^(?:(?:сколько(?: это)?(?: будет)?|посчитай|подсчитай|просчитай|сосчитай|рассчитай|вычисли|чему рав(?:но|ен|на)|итого) ?)+").find(asked)
        t = numbers(if (asks == null) asked else asked.substring(asks.range.last + 1).trim())
        t = re("(?: (?:равно|будет|сколько(?: это)?(?: будет)?|пожалуйста|получится|чему равно))+$").replace(t, "")
        // «450 крон + 230 крон»: one kind of thing may be left out, two kinds are an exchange.
        val kinds = units.findAll(t).filter { m -> t.getOrNull(m.range.first - 1).let { it == null || it == ' ' } && t.getOrNull(m.range.last + 1).let { it == null || it == ' ' } }.map { it.value.take(3) }.toSet()
        if (kinds.size > 1) return null
        if (kinds.size == 1) t = t.split(' ').filter { !units.matches(it) }.joinToString(" ")

        re("^(?:какой процент|сколько процентов|сколько %)(?: составля[её]т| будет)? $N от $N$").matchEntire(t)?.let { m -> return "${m.groupValues[1]}/${m.groupValues[2]}*100" }
        val whole = if (asks == null) t else asked
        re("^(?:сколько|какой) (?:процент(?:ов|а)?|%)(?: это)? от $N (?:составля[её]т|будет|это) $N$").matchEntire(numbers(whole))?.let { m -> return "${m.groupValues[2]}/${m.groupValues[1]}*100" }
        re("^(?:сделай|к|ко) $N (?:прибавь|прибавить|добавь|добавить|плюс) $N$").matchEntire(t)?.let { m -> return "${m.groupValues[1]}+${m.groupValues[2]}" }
        re("^(?:из|от) $N (?:вычти|вычесть|отними|отнять|минус) $N$").matchEntire(t)?.let { m -> return "${m.groupValues[1]}-${m.groupValues[2]}" }
        re("^(?:умножь|умножить|перемножь) $N (?:на|и) $N$").matchEntire(t)?.let { m -> return "${m.groupValues[1]}*${m.groupValues[2]}" }
        re("^(?:в )?(?:раздели|разделить|подели|поделить|разделе) $N на $N$").matchEntire(t)?.let { m -> return "${m.groupValues[1]}/${m.groupValues[2]}" }

        t = t.replace(re("(?:умноженн?о?е?|умножить|умножь|помножить|помножь|перемножить) на"), "*").replace(re("(?:разделить|раздели|поделить|подели|делить|деленн?о?е?|разделенн?о?е?) на"), "/")
            .replace(re("(?<= |^)(?:плюс|прибавить|прибавь|добавить|добавь)(?= )"), "+").replace(re("(?<= |^)(?:минус|отнять|отними|вычесть|вычти)(?= )"), "-")
            .replace(re("(?:квадратный )?корень (?:квадратный )?(?:из|от) "), "sqrt ").replace(re(" в квадрате"), " ^2").replace(re(" в кубе"), " ^3")
            .replace(re(" (?:в степени|в степень) $N"), " ^$1")
            .replace(re("процент(?:ов|а)?"), "%").replace(re("половин[ау] (?:от |из )?"), "0.5 * ").replace(re("четверть (?:от |из )?"), "0.25 * ").replace(re("треть (?:от |из )?"), "1/3 * ")
            .replace(re("% (?:от|из) "), "%of ")
        // «Семь на восемь» is a sum only when it was asked how much that is.
        if (asks != null) t = t.replace(re("(?<=\\d) на (?=\\d)"), " * ")
        if (before != null && re("^[*/+-] ").containsMatchIn(t)) t = "( ${before.toPlainString()} ) $t"
        val signs = t.replace(" ", "").replace("%of", "%o")
        if (!re("[-0-9.+*/^%()osqrt]+").matches(signs) || !re("\\d").containsMatchIn(signs)) return null
        // A number alone is no sum.
        return signs.takeIf { re("(?<=[\\d)%])[+*/^-]|sqrt|%o").containsMatchIn(it) }
    }

    /** A comma between digits is a decimal point. */
    private fun decimals(text: String) = re("(?<=\\d),(?=\\d)").replace(text, ".")

    /** Numbers in words become figures: «две с половиной тысячи» → 2500. */
    private fun numbers(text: String): String {
        val out = mutableListOf<String>()
        val all = text.replace("полтора", "1.5").replace("полторы", "1.5").split(' ')
        var i = 0
        while (i < all.size) {
            var sum = BigDecimal.ZERO; var part: BigDecimal? = null; var step = Int.MAX_VALUE; val from = i
            fun add(n: BigDecimal, size: Int) { part = (part ?: BigDecimal.ZERO) + n; step = size }
            loop@ while (i < all.size) {
                val w = all[i]
                val n = words[w]
                val figure = if (part == null) w.toBigDecimalOrNull() else null
                val scale = scales.firstOrNull { it.first.matches(w) }?.second
                when {
                    n != null -> {
                        // «двадцать пять», but not «пять двадцать».
                        val size = when { n >= 100 -> 100; n >= 20 -> 10; else -> 1 }
                        if (part != null && (size >= step || step == 10 && n >= 10)) break@loop
                        add(n.toBigDecimal(), size)
                    }
                    figure != null -> add(figure, 0)
                    w == "с" && part != null && all.getOrNull(i + 1) == "половиной" -> { part = part!! + BigDecimal("0.5"); step = 0; i++ }
                    scale != null -> { sum += (part ?: BigDecimal.ONE) * scale.toBigDecimal(); part = null; step = Int.MAX_VALUE }
                    // «три целых пять десятых»
                    re("цел(?:ых|ая|ую|ой)").matches(w) && part != null -> {
                        val f = all.getOrNull(i + 1)?.let { words[it] ?: it.toIntOrNull() }
                        val second = all.getOrNull(i + 2)?.let { words[it] }?.takeIf { f != null && f >= 20 && it in 1..9 }
                        val kind = all.getOrNull(i + if (second == null) 2 else 3).orEmpty()
                        val by = when { kind.startsWith("десят") -> 1; kind.startsWith("сот") -> 2; kind.startsWith("тысячн") -> 3; else -> 0 }
                        if (f == null || by == 0) break@loop
                        part = part!! + BigDecimal(f + (second ?: 0)).movePointLeft(by); step = 0
                        i += if (second == null) 2 else 3
                    }
                    else -> break@loop
                }
                i++
            }
            if (i > from) {
                val value = sum + (part ?: BigDecimal.ZERO)
                // «в десятой степени» has its number elsewhere.
                out += value.stripTrailingZeros().toPlainString()
            } else {
                val power = if (all.getOrNull(i + 1)?.startsWith("степен") == true) powers.indexOf(all[i]) else -1
                if (power >= 0 && out.lastOrNull() == "в") { out[out.size - 1] = "в степени"; out += "$power"; i += 2 } else out += all[i++]
            }
        }
        return out.joinToString(" ")
    }

    /** Counts what is written with signs: + - * / ^ % sqrt and brackets. */
    fun count(signs: String): BigDecimal = Reader(signs.replace(re("[\\s_]"), "").replace(',', '.').replace('×', '*').replace('÷', '/').replace("**", "^").lowercase()).all()

    private class Reader(val s: String) {
        var at = 0
        private fun eat(c: String) = s.startsWith(c, at).also { if (it) at += c.length }
        fun all(): BigDecimal = sum().also { if (at < s.length) throw Wrong("непонятно: ${s.substring(at)}") }
        private fun sum(): BigDecimal {
            var left = term()
            while (true) {
                val sign = if (eat("+")) 1 else if (eat("-")) -1 else return left
                val right = term()
                // «3000 - 20%» is taken of the 3000.
                left = if (eat("%")) left * (BigDecimal.ONE + BigDecimal(sign) * right.movePointLeft(2)) else if (sign > 0) left + right else left - right
            }
        }
        private fun term(): BigDecimal {
            var left = power()
            while (true) left = when {
                eat("*") -> left.multiply(power(), exact).let { if (s.startsWith("%", at) && !s.startsWith("%o", at)) { at++; it.movePointLeft(2) } else it }
                eat("/") -> { val by = power(); if (by.signum() == 0) throw Wrong("на ноль делить нельзя"); left.divide(by, exact) }
                eat("%o") -> left.movePointLeft(2).multiply(term(), exact)
                // «5% * 200»; after a plus or minus the percents belong to [sum].
                s.startsWith("%*", at) || s.startsWith("%/", at) -> { at++; left.movePointLeft(2) }
                else -> return left
            }
        }
        private fun power(): BigDecimal {
            val base = one()
            if (!eat("^")) return base
            val by = power()
            val n = try { by.intValueExact() } catch (_: ArithmeticException) { return real(Math.pow(base.toDouble(), by.toDouble())) }
            if (n !in -999..999) throw Wrong("слишком большое число")
            if (n < 0 && base.signum() == 0) throw Wrong("на ноль делить нельзя")
            return base.pow(n, exact)
        }
        private fun one(): BigDecimal {
            if (eat("-")) return power().negate()
            if (eat("+")) return power()
            if (eat("sqrt")) return one().let { if (it.signum() < 0) throw Wrong("корня из отрицательного числа нет") else real(Math.sqrt(it.toDouble())) }
            if (eat("(")) return sum().also { if (!eat(")")) throw Wrong("скобка не закрыта") }
            val from = at
            while (at < s.length && (s[at].isDigit() || s[at] == '.')) at++
            return s.substring(from, at).toBigDecimalOrNull() ?: throw Wrong("здесь нет числа")
        }
        private fun real(d: Double) = if (d.isFinite()) BigDecimal(d, MathContext(15)) else throw Wrong("слишком большое число")
    }

    data class Answer(val text: String, val value: BigDecimal?)

    /** null: this is no sum. */
    fun of(phrase: String, now: Long = System.currentTimeMillis()): Answer? {
        val signs = signs(phrase, last?.takeIf { now - it.second < GOES_ON_MS }?.first) ?: return null
        val value = try { count(signs) } catch (e: Wrong) {
            return if (e.message.orEmpty().let { "нет числа" in it || "непонятно" in it || "скобка" in it }) null else Answer(e.message!!.replaceFirstChar { it.uppercaseChar() } + ".", null)
        }
        return Answer(aloud(value) ?: return null, value)
    }

    /** «300», «примерно 171,43»; null when it is too long to be said. */
    fun aloud(value: BigDecimal): String? {
        if (value.abs() >= BigDecimal("1e15")) return null
        val places = if (value.abs() >= BigDecimal("0.1") || value.signum() == 0) 2 else minOf(6, value.scale() - value.precision() + 2)
        val short = value.setScale(maxOf(places, 2), RoundingMode.HALF_UP)
        // Three exact places are still said as they are: 0,125.
        val best = if (value.stripTrailingZeros().scale() <= 3) value else short
        val text = best.stripTrailingZeros().toPlainString().let { if (it == "-0") "0" else it }.replace('.', ',')
        return (if (best.compareTo(value) == 0) "" else "Примерно ") + text + "."
    }
}
