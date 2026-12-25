package com.davnozdu.openvision.text

/** The few commands that must work without the network and without a guess by the model. */
enum class VoiceCommand {
    STOP, END, CAMERA_ON, CAMERA_OFF, TRANSLATOR_ON, TRANSLATOR_OFF, RECORD, RECORD_STOP, MEETING_ON, MEETING_OFF, NEW_CHAT, LOUDER, QUIETER;

    companion object {
        private val stop = setOf("стоп", "хватит", "замолчи", "тихо", "отмена", "помолчи")
        /** Ends the talk, but does not cut an answer short: these words occur in answers too. */
        private val end = setOf("спасибо", "пока", "до", "свидания", "достаточно", "закончили", "закончи", "отбой", "конец", "свободна")
        private val filler = setOf("рая", "да", "ну", "все", "очки", "окей", "пожалуйста", "а", "и")

        /** The command by its name in commands.txt. */
        fun alike(label: String?) = entries.firstOrNull { it.name == label }

        fun of(utterance: String): VoiceCommand? {
            val words = Regex("[а-яё]+").findAll(utterance.lowercase()).map { it.value.replace('ё', 'е') }.toList()
            val core = words.filter { it !in filler }
            val text = core.joinToString(" ")
            return when {
                core.isNotEmpty() && core.size <= 3 && core.all { it in stop } -> STOP
                core.isNotEmpty() && core.size <= 4 && core != listOf("до") && core.all { it in end || it in stop } -> END
                words == listOf("все") || words == listOf("это", "все") || words == listOf("все", "это", "все") -> END
                Regex("^(включи|открой|запусти) (камеру|видео|режим камеры)$").matches(text) -> CAMERA_ON
                Regex("^(выключи|закрой|отключи|останови) (камеру|видео|режим камеры)$").matches(text) -> CAMERA_OFF
                Regex("^(включи|запусти) (переводчик|переводчика|режим переводчика)$").matches(text) -> TRANSLATOR_ON
                Regex("^(выключи|останови|отключи) (переводчик|переводчика|режим переводчика)$").matches(text) -> TRANSLATOR_OFF
                Regex("^(начни|начинай|включи|запусти) (запись|запись видео|видеозапись|съемку|съемку видео|видеосъемку)$|^(запиши|записывай|снимай|сними|сделай|пиши) (видео|видеоролик|ролик)$").matches(text) -> RECORD
                Regex("^(останови|выключи|закончи|заверши|стоп|прекрати) (запись|запись видео|видеозапись|съемку|съемку видео|видеосъемку)$").matches(text) -> RECORD_STOP
                Regex("^(начни|начинай|веди|включи|запусти) (конспект|конспект встречи|конспект разговора)$|^конспектируй$").matches(text) -> MEETING_ON
                Regex("^(закончи|останови|заверши|выключи|прекрати|стоп) (конспект|конспект встречи|конспект разговора)$").matches(text) -> MEETING_OFF
                Regex("^(новый разговор|начни новый разговор|начни сначала|забудь разговор)$").matches(text) -> NEW_CHAT
                Regex("^(сделай |говори |давай )?(погромче|громче)$|^(прибавь|увеличь|добавь) (громкость|звук)$").matches(text) -> LOUDER
                Regex("^(сделай |говори |давай )?(потише|тише)$|^(убавь|уменьши|сбавь) (громкость|звук)$").matches(text) -> QUIETER
                else -> null
            }
        }
    }
}
