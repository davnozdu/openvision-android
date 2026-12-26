package com.davnozdu.openvision.text

/** Words that are said to her often, but that the recogniser hears as others: «Рая» as «рай», «стоп» as «сток», «открой» as «покрой».
 * It leans to them a little, so ordinary speech stays as it is. It takes no more than 32 of them, and common short words not at all. */
object Hints {
    private const val USUAL = "Рая телеграм ютуб YouTube ватсап календарь диктофон переводчик фото снимок сфотографируй стоп открой сделай потише погромче " +
        "запомни напомни таймер будильник спальне беспокоить хватит спасибо"

    /** [phrases]: the names that the owner has given her. */
    fun of(phrases: String) = (USUAL.split(' ') + Regex("[а-яё]{3,}", RegexOption.IGNORE_CASE).findAll(phrases).map { w -> w.value.replaceFirstChar { it.uppercaseChar() } })
        .distinctBy { it.lowercase() }.joinToString(" ")
}
