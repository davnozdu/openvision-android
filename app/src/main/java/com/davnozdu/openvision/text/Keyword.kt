package com.davnozdu.openvision.text

/** The first words of a phrase say what is wanted of her: «Команда, сделай фото», «Вопрос: почему небо синее?». Its owner may change them. */
enum class Keyword(val title: String, val usual: String) {
    /** Done, and no talk about it. */
    ORDER("Выполнить команду", "команда"),
    /** At once to the AI, and the talk goes on after the answer. */
    QUESTION("Начать диалог", "вопрос, диалог, режим диалога, есть вопрос, у меня вопрос, у меня есть вопрос, хочу спросить, хочу тебя спросить, хочу задать вопрос, можно спросить"),
    /** A picture first, and the question goes with it. */
    LOOK("Посмотреть через камеру и ответить", "взгляни, посмотри сюда, посмотри на это"),
    /** The same with the phone's camera, whatever else is worn; «сними видео» after it is a video of the phone's. */
    PHONE("Снять или посмотреть камерой телефона", "камера телефона, используй телефон, используй камеру телефона, через телефон"),
    /** Written down word for word. */
    NOTE("Записать заметку", "заметка, запиши заметку"),
    /** Kept in mind for a while, with its sound, see [Kept]. */
    KEEP("Запомнить: звук и текст", "запомни, запиши в память, сохрани в память, добавь в память, запиши на память, голосовая заметка"),
    /** For the smart home, when one is connected. */
    HOME("Управлять умным домом", "дом, умный дом"),
    /** The sound itself is written, for as long as needed: the word begins it at once. */
    SOUND("Записать звук", "диктофон, аудиозаметка"),
    /** The end of what [SOUND] began, alone or as the last words of a phrase, see [enough]. */
    SOUND_END("Закончить запись звука", "конец записи, закончи запись, останови запись"),
    /** The end of the talk that began with [QUESTION]; it may also stand at the end of a phrase, see [over]. */
    END("Закончить диалог", "конец связи");

    @Volatile private var phrases = plain(usual)
    @Volatile private var known: List<Regex>? = null

    /** Through commas; nothing means the usual ones. */
    fun set(words: String) { phrases = plain(words).ifEmpty { plain(usual) }; known = null }
    private fun known() = known ?: phrases.map { begins(it) }.also { known = it }

    /** [rest]: what came after the key word, empty when only the word itself was said so far. */
    data class Found(val word: Keyword, val rest: String)

    companion object {
        /** «Запиши в память» was said alone: now something longer is dictated, with pauses. */
        @Volatile var dictating = false
        private const val GAP = "[\\s,.!?:;…—-]"

        private fun begins(phrase: String): Regex {
            // «Команду», «команды» is how the recogniser hears «команда».
            val said = phrase.split(' ').joinToString("$GAP+") { w -> (if (w.length > 3 && w.endsWith('а')) w.dropLast(1) + "[ауы]" else w).replace("е", "[её]") }
            return Regex("^\\s*(?:(?:рая|ну|так|слушай)$GAP+)*$said(?![а-яёa-z0-9])$GAP*", RegexOption.IGNORE_CASE)
        }

        /** The longest of the key words with which [text] begins; null when there is none. */
        fun of(text: String): Found? = entries.filter { it != END && it != SOUND_END }.flatMap { k -> k.known().mapNotNull { r -> r.find(text)?.let { k to it.range.last + 1 } } }
            .maxByOrNull { it.second }?.let { (k, end) -> Found(k, text.substring(end).trim()) }

        /** She says the end phrase herself, so hearing it proves nothing. */
        fun named(answer: String) = ModelAnswer.plain(answer).let { said -> END.phrases.any { it in said } }

        /** «Ну всё, конец записи»: only the last words count, for anything may be said in a recording. */
        fun enough(text: String): Boolean {
            val said = ModelAnswer.plain(text)
            return SOUND_END.phrases.any { said == it || said.endsWith(" $it") || Learned.alike(said, it) }
        }

        /** «Спасибо, конец связи». */
        fun over(text: String): Boolean {
            val said = ModelAnswer.plain(text)
            return END.phrases.any { said.startsWith("$it ") || said.endsWith(" $it") || Learned.alike(said, it) }
        }
    }
}

private fun plain(words: String) = words.split(',').map { ModelAnswer.plain(it) }.filter { it.isNotEmpty() }
