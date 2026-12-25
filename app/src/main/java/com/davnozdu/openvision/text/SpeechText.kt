package com.davnozdu.openvision.text

/** Makes an answer sayable: the voice knows only Cyrillic letters, digits and punctuation. */
object SpeechText {
    fun prepare(text: String): String {
        // The source after a found fact is for the eyes.
        var t = Regex("\\s*\\((?:\\[[^\\]]+]\\([^)]*\\)[,;\\s]*)+\\)").replace(text, "")
        t = Regex("\\[([^\\]]+)]\\([^)]*\\)").replace(t, "$1")
        t = Regex("https?://\\S+").replace(t, "ссылка")
        t = Regex("[*_`#>|~]+").replace(t, " ")
        t = Regex("(?m)^\\s*[-•]\\s+").replace(t, "")
        t = Regex("(\\d)[ \\u00a0\\u202f](?=\\d{3}(?!\\d))").replace(t, "$1")
        t = Regex("(\\d+):(\\d{2})(?!\\d)").replace(t) { m -> m.groupValues[1] + " " + minutes(m.groupValues[2]) }
        t = Regex("(\\d+)[.,](\\d+)").replace(t, "$1 и $2")
        t = Regex("(?<=^|[\\s(])[-−–](?=\\d)").replace(t, "минус ")
        for ((sign, word) in signs) t = t.replace(sign, " $word ")
        t = Regex("[A-Za-z]+").replace(t) { latin(it.value) }
        return t.replace(Regex("[ \\t\\u00a0]+"), " ").replace(Regex(" (?=[.,!?…;:])"), "").trim()
    }

    private fun minutes(m: String) = when { m == "00" -> "ровно"; m[0] == '0' -> "ноль ${m[1]}"; else -> m }

    private val signs = listOf("°C" to "градусов", "°" to "градусов", "№" to "номер", "€" to "евро", "$" to "долларов",
        "₽" to "рублей", "£" to "фунтов", "&" to "и", "+" to "плюс", "=" to "равно", "/" to ",")

    private val letters = mapOf('a' to "эй", 'b' to "би", 'c' to "си", 'd' to "ди", 'e' to "и", 'f' to "эф", 'g' to "джи", 'h' to "эйч",
        'i' to "ай", 'j' to "джей", 'k' to "кей", 'l' to "эл", 'm' to "эм", 'n' to "эн", 'o' to "оу", 'p' to "пи", 'q' to "кью",
        'r' to "ар", 's' to "эс", 't' to "ти", 'u' to "ю", 'v' to "ви", 'w' to "дабл ю", 'x' to "экс", 'y' to "уай", 'z' to "зет")
    private val pairs = listOf("tion" to "шн", "sch" to "ш", "sh" to "ш", "ch" to "ч", "th" to "т", "ph" to "ф", "ck" to "к", "oo" to "у",
        "ee" to "и", "ea" to "и", "ou" to "ау", "ay" to "эй", "ai" to "эй", "qu" to "кв", "wh" to "в")
    private val single = mapOf('a' to "а", 'b' to "б", 'c' to "к", 'd' to "д", 'e' to "е", 'f' to "ф", 'g' to "г", 'h' to "х", 'i' to "и",
        'j' to "дж", 'k' to "к", 'l' to "л", 'm' to "м", 'n' to "н", 'o' to "о", 'p' to "п", 'q' to "к", 'r' to "р", 's' to "с",
        't' to "т", 'u' to "у", 'v' to "в", 'w' to "в", 'x' to "кс", 'y' to "и", 'z' to "з")

    /** A fallback for names the model left in Latin: abbreviations by letters, the rest by sound, roughly. */
    private fun latin(word: String): String {
        if (word.length == 1 || (word.length <= 4 && word.all { it.isUpperCase() })) return word.lowercase().map { letters.getValue(it) }.joinToString(" ")
        val w = word.lowercase()
        val out = StringBuilder()
        var i = 0
        while (i < w.length) {
            val pair = pairs.firstOrNull { w.startsWith(it.first, i) }
            if (pair != null) { out.append(pair.second); i += pair.first.length }
            else {
                val silent = w[i] == 'e' && i == w.lastIndex && w.length > 3
                if (!silent) out.append(single.getValue(w[i]))
                i++
            }
        }
        return out.toString()
    }
}
