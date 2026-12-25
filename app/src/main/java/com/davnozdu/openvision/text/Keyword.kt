package com.davnozdu.openvision.text

/** The first words of a phrase say what is wanted of her: «Команда, сделай фото», «Вопрос: почему небо синее?». Its owner may change them. */
enum class Keyword(val title: String, val usual: String) {
    /** Done, and no talk about it. */
    ORDER("Выполнить команду", "команда"),
    /** At once to the AI, and the talk goes on after the answer. */
    QUESTION("Задать вопрос и продолжить разговор", "вопрос, есть вопрос, у меня вопрос, у меня есть вопрос, хочу спросить, хочу тебя спросить, хочу задать вопрос, можно спросить"),
    /** A picture first, and the question goes with it. */
    LOOK("Посмотреть через камеру и ответить", "взгляни, посмотри сюда, посмотри на это"),
    /** Written down word for word. */
    NOTE("Записать заметку", "заметка, запиши заметку");

    @Volatile private var set: List<Regex>? = null
    private val known get() = set ?: read(usual).also { set = it }

    /** Through commas; nothing means the usual ones. */
    fun set(words: String) { set = read(words).ifEmpty { null } }

    /** [rest]: what came after the key word, empty when only the word itself was said so far. */
    data class Found(val word: Keyword, val rest: String)

    companion object {
        private const val GAP = "[\\s,.!?:;…—-]"

        private fun read(words: String) = words.split(',').map { ModelAnswer.plain(it) }.filter { it.isNotEmpty() }.map { phrase ->
            // «Команду», «команды» is how the recogniser hears «команда».
            val said = phrase.split(' ').joinToString("$GAP+") { w -> (if (w.length > 3 && w.endsWith('а')) w.dropLast(1) + "[ауы]" else w).replace("е", "[её]") }
            Regex("^\\s*(?:(?:рая|ну|так|слушай)$GAP+)*$said(?![а-яёa-z0-9])$GAP*", RegexOption.IGNORE_CASE)
        }

        /** The longest of the key words with which [text] begins; null when there is none. */
        fun of(text: String): Found? = entries.flatMap { k -> k.known.mapNotNull { r -> r.find(text)?.let { k to it.range.last + 1 } } }
            .maxByOrNull { it.second }?.let { (k, end) -> Found(k, text.substring(end).trim()) }
    }
}
