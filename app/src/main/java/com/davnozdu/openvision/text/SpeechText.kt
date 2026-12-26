package com.davnozdu.openvision.text

/** Makes an answer sayable: the voice knows only Cyrillic letters, digits and punctuation. */
object SpeechText {
    fun prepare(text: String): String {
        // The source after a found fact is for the eyes.
        var t = re("\\s*\\((?:\\[[^\\]]+]\\([^)]*\\)[,;\\s]*)+\\)").replace(text, "")
        t = re("\\[([^\\]]+)]\\([^)]*\\)").replace(t, "$1")
        t = re("https?://\\S+").replace(t, "ссылка")
        t = re("[*_`#>|~]+").replace(t, " ")
        t = re("(?m)^\\s*[-•]\\s+").replace(t, "")
        t = re("(\\d)[ \\u00a0\\u202f](?=\\d{3}(?!\\d))").replace(t, "$1")
        t = re("(\\d+):(\\d{2})(?!\\d)").replace(t) { m -> m.groupValues[1] + " " + minutes(m.groupValues[2]) }
        t = re("(\\d+)[.,](\\d+)(?![.,]?\\d)").replace(t) { m -> decimal(m.groupValues[1], m.groupValues[2]) }
        t = re("(?<=^|[\\s(])[-−–](?=\\d)").replace(t, "минус ")
        for ((sign, word) in signs) t = t.replace(sign, " $word ")
        t = re("[A-Za-z]+").replace(t) { latin(it.value) }
        return t.replace(re("[ \\t\\u00a0]+"), " ").replace(re(" (?=[.,!?…;:])"), "").trim()
    }

    /** «3,5» → «3 целых 5 десятых»: «3 и 5» are two numbers. A long tail is read by its digits. */
    private fun decimal(whole: String, part: String): String {
        val kind = listOf("десят", "сот", "тысячн").getOrNull(part.length - 1)
        if (kind == null || whole.length > 9) return "$whole и " + part.toList().joinToString(" ")
        fun one(n: String) = n.endsWith("1") && !n.endsWith("11")
        fun count(n: String) = n.trimStart('0').ifEmpty { "0" }.let { v ->
            // «одна», «две»: the voice itself would say «один», «два».
            val tail = when { v.endsWith("11") || v.endsWith("12") -> null; v.endsWith("1") -> "одна"; v.endsWith("2") -> "две"; else -> null }
            if (tail == null) v else (v.dropLast(1) + "0").trimStart('0').let { if (it.isEmpty()) tail else "$it $tail" }
        }
        return count(whole) + (if (one(whole)) " целая " else " целых ") + count(part) + " " + kind + if (one(part)) "ая" else "ых"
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
