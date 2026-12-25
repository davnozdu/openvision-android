package com.davnozdu.openvision.text

/** What is heard before the request itself: the end of «Hey Meta», which opened the microphone, a sigh, a verb before a pause.
 * The small model would take any of these for some command, «хей» even for «стоп». */
object Scrap {
    private val greeting = Regex("^[\\s,.!?…-]*(?:(?:хей|хэй|эй|ей|хай|hey|hi)[\\s,.!-]*(?:м[еэи]т[аеуы]|meta)|(?:хей|хэй|хай|hey)|(?:х[еэ]й|хи|эй)м[еэи]т[аеуы]|м[еэ]та|meta)(?![а-яёa-z])[\\s,.!?…-]*", RegexOption.IGNORE_CASE)
    private val sighs = setOf("э", "ээ", "эм", "м", "мм", "ммм", "ну", "а", "и", "эй", "ей", "ой", "ага", "угу", "так")
    private val verbs = setOf("сделай", "делай", "включи", "выключи", "поставь", "открой", "закрой", "запусти", "добавь", "запиши", "покажи")

    private fun words(text: String) = Regex("[а-яёa-z0-9]+").findAll(text.lowercase()).map { it.value }.toList()

    /** Without the greeting; empty when nothing was asked yet. */
    fun clean(text: String): String {
        var rest = text
        while (true) rest = greeting.find(rest)?.takeIf { it.value.isNotEmpty() }?.let { rest.substring(it.range.last + 1) } ?: break
        return if (words(rest).all { it in sighs }) "" else rest.trim().replaceFirstChar { it.uppercaseChar() }
    }

    /** «Сделай…» and a pause: the rest is still to come. */
    fun unfinished(text: String) = words(text).filter { it !in sighs }.let { it.size == 1 && it[0] in verbs }

    /** [begun] before the pause, [text] after it; who began anew is not made to say it twice. */
    fun join(begun: String, text: String) =
        if (begun.isEmpty() || words(text).firstOrNull() in verbs) text else begun.trimEnd(' ', '.', ',', '!', '?', '…') + " " + text.replaceFirstChar { it.lowercaseChar() }
}
