package com.davnozdu.openvision.text

/** The few commands that must work without the network and without a guess by the model. */
enum class VoiceCommand {
    STOP, END, CAMERA_ON, CAMERA_OFF, TRANSLATOR_ON, TRANSLATOR_OFF, RECORD, RECORD_STOP, MEETING_ON, MEETING_OFF, NEW_CHAT, LOUDER, QUIETER, ON_AIR, OFF_AIR, DICTATE, DICTATE_STOP;

    companion object {
        private val stop = setOf("стоп", "хватит", "замолчи", "тихо", "отмена", "помолчи")
        /** Ends the talk, but does not cut an answer short: these words occur in answers too. */
        private val end = setOf("спасибо", "пока", "до", "свидания", "достаточно", "закончили", "закончи", "отбой", "конец", "свободна")
        private val filler = setOf("рая", "да", "ну", "все", "очки", "окей", "пожалуйста", "а", "и")

        /** The command by its name in commands.txt. */
        fun alike(label: String?) = entries.firstOrNull { it.name == label }

        fun of(utterance: String): VoiceCommand? {
            val words = re("[а-яё]+").findAll(utterance.lowercase()).map { it.value.replace('ё', 'е') }.toList()
            val core = words.filter { it !in filler }
            val text = core.joinToString(" ")
            return when {
                core.isNotEmpty() && core.size <= 3 && core.all { it in stop } -> STOP
                core.isNotEmpty() && core.size <= 4 && core != listOf("до") && core.all { it in end || it in stop } -> END
                words == listOf("все") || words == listOf("это", "все") || words == listOf("все", "это", "все") -> END
                re("^(включи|открой|запусти) (камеру|видео|режим камеры)$").matches(text) -> CAMERA_ON
                re("^(выключи|закрой|отключи|останови) (камеру|видео|режим камеры)$").matches(text) -> CAMERA_OFF
                re("^(включи|запусти) (переводчик|переводчика|режим переводчика)$").matches(text) -> TRANSLATOR_ON
                re("^(выключи|останови|отключи) (переводчик|переводчика|режим переводчика)$").matches(text) -> TRANSLATOR_OFF
                re("^(начни|начинай|включи|запусти) (запись|запись видео|видеозапись|съемку|съемку видео|видеосъемку)$|^(запиши|записать|записывай|снимай|сними|снять|сделай|сделать|пиши) (видео|видеоролик|ролик)$").matches(text) -> RECORD
                re("^(останови|выключи|закончи|заверши|стоп|прекрати) (запись|запись видео|видеозапись|съемку|съемку видео|видеосъемку)$|^конец (видео)?записи$").matches(text) -> RECORD_STOP
                re("^(начни|начинай|веди|включи|запусти) (конспект|конспект встречи|конспект разговора)$|^конспектируй$").matches(text) -> MEETING_ON
                re("^(закончи|останови|заверши|выключи|прекрати|стоп) (конспект|конспект встречи|конспект разговора)$").matches(text) -> MEETING_OFF
                re("^(начни|начинай|включи|запусти) (эфир|прямой эфир|трансляцию|прямую трансляцию|стрим)$|^(выйди|выходи|выходим) в (прямой )?эфир$").matches(text) -> ON_AIR
                re("^(закончи|заканчивай|останови|заверши|выключи|прекрати|стоп) (эфир|прямой эфир|трансляцию|прямую трансляцию|стрим)$|^конец (прямого )?(эфира|трансляции|стрима)$").matches(text) -> OFF_AIR
                re("^(режим )?диктофона?$|^(включи|запусти|начни|открой) (диктофон|режим диктофона|запись звука|запись аудио|аудиозапись|запись голоса)$|^(запиши|записать|записывай|пиши) (звук|аудио|голос|разговор)$|^(запиши|записать|записывай|пиши) ((звук|аудио|голос|разговор) )?на диктофон$|^((запиши|сделай|начни|новая) )?(аудиозаметк[ау]|аудио заметк[ау]|голосов(ая|ую) заметк[ау]|звуков(ая|ую) заметк[ау])$").matches(text) -> DICTATE
                re("^(выключи|останови|закончи|заверши|прекрати|стоп) (диктофон|режим диктофона|запись звука|запись аудио|аудиозапись|запись голоса|аудиозаметку)$").matches(text) -> DICTATE_STOP
                re("^(новый разговор|начни новый разговор|начни сначала|забудь разговор)$").matches(text) -> NEW_CHAT
                re("^(сделай |говори |давай )?(погромче|громче)$|^(прибавь|увеличь|добавь) (громкость|звук)$").matches(text) -> LOUDER
                re("^(сделай |говори |давай )?(потише|тише)$|^(убавь|уменьши|сбавь) (громкость|звук)$").matches(text) -> QUIETER
                else -> null
            }
        }
    }
}
