package com.davnozdu.openvision.text

/** «Команда, сделай фото»: the owner wants it done and no talk about it. */
object Order {
    private val word = Regex("^\\s*(?:(?:рая|ну|так)[\\s,.!:]+)?команд[ауы](?![а-яё])[\\s,.!:…—-]*", RegexOption.IGNORE_CASE)

    /** What is ordered, empty when only the word itself was said so far; null when it is not an order. */
    fun of(text: String): String? = word.find(text)?.let { text.substring(it.range.last + 1).trim() }
}
