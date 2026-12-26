package com.davnozdu.openvision.text

/** Simple requests that the phone fulfils by itself: at once, without the network and without a model. Only a phrase that is
 * understood whole counts; anything else goes on to the AI, which costs a second but not a mistake. */
sealed interface LocalCommand {
    /** [phone]: with the phone's camera or the glasses'; null when it was not said. */
    data class Photo(val phone: Boolean? = null, val fine: Boolean = false) : LocalCommand
    data object Time : LocalCommand
    data object Date : LocalCommand
    data object Battery : LocalCommand
    data object Place : LocalCommand
    data object MissedCalls : LocalCommand
    data object NewMessages : LocalCommand
    /** Days from today. */
    data class Calendar(val day: Int) : LocalCommand
    data class Remind(val minutes: Int, val text: String) : LocalCommand
    /** Today is day 0. */
    data class RemindAt(val day: Int, val time: java.time.LocalTime, val text: String) : LocalCommand
    /** «позвони маме»: who that is, is found out from the contacts. */
    data class Call(val order: String) : LocalCommand
    data class Torch(val on: Boolean) : LocalCommand
    /** play, pause, next or prev. */
    data class Media(val action: String) : LocalCommand
    data class Volume(val percent: Int) : LocalCommand
    data class TakeNote(val text: String) : LocalCommand
    /** [days] by [WEEK]; none for a single time. [day]: from today, when it was said. */
    data class Alarm(val time: java.time.LocalTime, val days: List<String>, val day: Int? = null) : LocalCommand
    data class Event(val day: Int, val time: java.time.LocalTime, val minutes: Int, val title: String) : LocalCommand
    /** By the names of the small model: maps, telegram… */
    data class OpenApp(val app: String) : LocalCommand
    enum class Kind(val aloud: String) { TIMER("таймер"), REMINDER("напоминание"), ALARM("будильник") }
    /** [about]: the words of the reminder; [time]: of the alarm. Neither: the only one there is. */
    data class Cancel(val kind: Kind, val all: Boolean = false, val about: String = "", val time: java.time.LocalTime? = null) : LocalCommand
    data object ListReminders : LocalCommand
    data class FindNotes(val about: String) : LocalCommand
    /** Do not disturb. */
    data class Calm(val on: Boolean) : LocalCommand
    data class Wifi(val on: Boolean) : LocalCommand
    data class Bright(val percent: Int) : LocalCommand
    data class Brighter(val more: Boolean) : LocalCommand
    /** Back when below zero. */
    data class Seek(val seconds: Int) : LocalCommand
    data object Playing : LocalCommand
    /** The player falls silent after so many minutes; 0 takes that back. */
    data class Sleep(val minutes: Int) : LocalCommand
    data class Sum(val answer: Sums.Answer) : LocalCommand
    /** [term]: null when it was not said. */
    data class Keep(val text: String, val term: Term?) : LocalCommand
    data class Forget(val about: String) : LocalCommand
    /** Everything kept, or what has [about] in it; [sound]: as it was said. */
    data class Recall(val about: String, val sound: Boolean = false) : LocalCommand

    companion object {
        /** What a timer says when it is over. */
        const val TIMER = "Время вышло"
        val WEEK = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
        private val filler = setOf("рая", "ну", "пожалуйста", "окей", "слушай", "скажи", "подскажи", "мне", "давай", "а", "сейчас", "быстро")
        private val small = listOf("ноль", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять", "десять", "одиннадцать", "двенадцать",
            "тринадцать", "четырнадцать", "пятнадцать", "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать")
        private val tens = mapOf("двадцать" to 20, "тридцать" to 30, "сорок" to 40, "пятьдесят" to 50, "шестьдесят" to 60)
        private const val SPAN = "(полчаса|полтора часа|(?:[а-я0-9]+ ){0,2}(?:минут[уы]?|час(?:а|ов)?))"
        private val timer = Regex("^(?:(?:поставь|заведи|включи|запусти|установи) )?таймер (?:на )?$SPAN$|^засеки $SPAN$")
        private val remind = Regex("^напомни через $SPAN (.+)$")

        private val lens = Regex("(?:^| )(?:на|через|с|со|камерой)(?: (?:мой|мои|моего|моих|камеру|камеры|камерой))* (телефон[а-я]*|смартфон[а-я]*|очки|очков|очками)(?= |$)")

        /** «сделай фото на телефон»: the phrase without the camera, and whether it is the phone's. */
        internal fun lens(phrase: String): Pair<String, Boolean?> {
            val text = ModelAnswer.plain(phrase)
            val m = lens.find(text) ?: return text to null
            return text.removeRange(m.range).trim() to !m.groupValues[1].startsWith("очк")
        }

        private val fine = Regex("(?:^| )(?:(?:в|с) )?(?:(?:самом|очень) )?(?:качественн[а-я]+|(?:хорошем|высоком|лучшем|отличном|максимальном|полном) (?:качестве|размере|разрешении))(?= |$)")

        /** «Сделай качественное фото»: the phrase without that, and whether it was said. */
        internal fun fine(phrase: String): Pair<String, Boolean> {
            val text = ModelAnswer.plain(phrase)
            val m = fine.find(text) ?: return text to false
            return text.removeRange(m.range).trim() to true
        }

        private val look = Regex("^(?:(?:сделай|сними|снимай) (?:фото|фотку|фотографию|снимок)|сфотографируй|сфоткай|посмотри)(?: это)? .*(?:посоветуй|порекомендуй|разбери|подбери|выбери|помоги|скажи|расскажи|ответь|отвечай|опиши|объясни|прочитай|прочти|переведи|определи|узнай|посчитай|что|кто|как(?:ой|ая|ое|ие)?|сколько|где)(?: |$)")

        private val dangling = Regex("(?:^| )(?:в|во|на|к|ко|с|со|у|о|об|от|из|за|под|для|до|про|через|и|а|но|или|что|чтобы|если|плюс|минус|мой|мою|моё|моего)$")

        /** How long to wait for more words after these. A plain command has nothing to add to it; after «сделай фото» often comes «и скажи, что там». */
        fun graceMs(heard: String): Int {
            val said = Misheard.mend(heard)
            // «Поставь таймер на…»: such a word is never the last one.
            if (dangling.containsMatchIn(ModelAnswer.plain(said))) return 1500
            val key = Keyword.of(said)
            if (key?.word == Keyword.QUESTION || key?.word == Keyword.NOTE) return 700
            if (key?.word == Keyword.HOME || (key?.word == Keyword.PHONE || key?.word == Keyword.LOOK) && key.rest.isNotEmpty()) return 300
            // A number is dictated with pauses.
            if (Keyword.dictating) return if (VoiceCommand.of(said) != null) 0 else 2500
            if (key?.word == Keyword.KEEP) return if (key.rest.isEmpty()) 700 else 1500
            val text = key?.rest ?: said
            if (VoiceCommand.of(text) != null) return 0
            return when (val order = of(text)) {
                Time, Date, Battery, Place, MissedCalls, NewMessages, is Torch, is Media, is Calm, is Wifi, is Brighter, Playing -> 0
                is Photo, is Calendar, is Seek, is Bright, is Sleep, is Volume, is Cancel, ListReminders -> 300
                // «Открой домашнюю…» may be the beginning of a longer name.
                is OpenApp -> if (Slots.app(text) != null) 300 else 700
                is Remind -> if (order.text == TIMER) 300 else 700
                else -> 700
            }
        }

        /** «Сделай снимок и скажи, что это»: the picture is wanted at once, for the answer. */
        fun look(phrase: String) = what.matches(ModelAnswer.plain(phrase).split(' ').filter { it !in filler }.joinToString(" ")) || ModelAnswer.plain(phrase).split(' ').filter { it == "скажи" || it !in filler }.joinToString(" ").let { look.containsMatchIn(it) || then.containsMatchIn(plainly(it)) || print.containsMatchIn(it) && !kept.containsMatchIn(it) }

        /** The first words after which a camera may be wanted: it opens while the rest is being said. */
        private val camera = Regex("^(?:сдела(?:й|ть)|сним(?:и|ай)|снять|сфот[а-я]*|щелкни|запи(?:ши|сать) видео|взгляни|посмотри|прочитай|прочти|что (?:это|здесь|тут|там|передо)|(?:используй )?камер[ау]|используй телефон|через телефон)(?: |$)")
        fun nearsCamera(live: String) = camera.containsMatchIn(ModelAnswer.plain(live).split(' ').filter { it !in filler }.joinToString(" "))

        /** «Сделай фото и …»: whatever comes after that is wanted of the picture. */
        private val what = Regex("что (?:это|передо мной|я вижу)(?: такое)?")
        private val then = Regex("^(?:и )?(?:(?:сделай|сними|снимай) (?:фото|фотку|фотографию|снимок)|сфотографируй|сфоткай|сфотай|щелкни)(?: \\S+){0,5}? (?:и|а|потом|затем|чтобы|чтоб) \\S")

        /** «…и всё», «…и сохрани в галерею» ask for nothing more: every photo is kept. */
        private val nothing = Regex("(?: (?:и|а|потом|затем))+(?: (?:все|хватит|готово|сохрани(?: (?:его|ее))?(?: в (?:галерею|галерее|телефон|телефоне))?))?$")
        private fun plainly(text: String) = text.replace(nothing, "")

        /** «Прочитай, что здесь написано»: small print needs the best picture, not the quickest. */
        private val print = Regex("^(?:прочитай|прочти|переведи) (?:(?:мне|это|этот|эту|эти) )*(?:что (?:здесь|тут|там) написано|вывеск|надпис|меню(?: |$)|ценник|этикетк|табличк|документ|страниц|инструкци|объявлени)|^что (?:здесь|тут|там) написано")
        private val letters = Regex("(?:^| )(?:про|пере)?(?:чита|чти|чест|чита|веди|вод)|написан|надпис|текст|меню|цен[аыу]?(?: |$)|ценник|стоит|состав|этикет|вывеск|табличк|документ|инструкци|номер|цифр|чек|счет|расписани|срок|посоветуй|порекомендуй|выбери|подробн|разбери|разгляд|мелк")

        /** Whether the answer may hang on small letters: then the picture is sent whole, otherwise a lighter one, which is quicker. */
        fun letters(phrase: String) = letters.containsMatchIn(ModelAnswer.plain(phrase))
        private val kept = Regex("сообщени|смс|sms|заметк|напоминани|уведомлени|календар|письм")

        private val more = Regex(" (?:и|а|потом|затем)(?: (?:и|а|потом|затем|еще|сразу|мне|после этого))* (?:посоветуй|порекомендуй|разбери|подбери|выбери|помоги|скажи|расскажи|ответь|отвечай|опиши|объясни|прочитай|прочти|переведи|определи|узнай|посчитай|посмотри|найди|проверь|" +
            "отправь|пошли|перешли|скинь|напиши|позвони|запиши|напомни|добавь|включи|выключи|поставь|открой|закрой|запусти|сделай|покажи|спроси|что|кто|как|какой|какая|какое|какие|сколько|где|куда|когда|почему|зачем|чей|чья)(?: |$)")

        /** «Сделай фото и отправь маме»: one command is not all of it, and the rest must not be lost. What is dictated may hold anything. */
        fun whole(phrase: String, understood: Understood): Understood = when (understood.local) {
            is Sum, is TakeNote, is Remind, is RemindAt, is Event, is Call, is Keep -> understood
            else -> if (understood.known && more.containsMatchIn(ModelAnswer.plain(phrase).split(' ').dropWhile { it in filler || it == "и" || it == "потом" }.joinToString(" "))) Understood() else understood
        }

        private val last = Regex("(?:^| )последн[а-я]+ (?:снимок|снимк[а-я]+|фото|фотк[а-я]+|фотографи[а-я]+|кадр[а-я]*)(?: |$)")

        /** «Что на последнем снимке?»: about the picture that is in the gallery already. */
        fun last(phrase: String) = last.containsMatchIn(ModelAnswer.plain(phrase))

        // «Сделай ходу» or «хода» is how the recogniser heard «сделай фото»; nobody says that by itself.
        private val photo = Regex("^(сделай|сделать|сними|снять|снимай) (фото|фотку|фотографию|снимок)( на память)?$|^сделай ход[уа]$|^(сфотографируй|сфоткай|сфотай|щелкни)( это| на память)?$|^(фото|снимок)$")

        fun of(utterance: String): LocalCommand? {
            val (asked, fine) = fine(utterance)
            val (rest, phone) = lens(asked)
            if (photo.matches(plainly(rest.split(' ').filter { it !in filler }.joinToString(" ")))) return Photo(phone, fine)
            val text = re("[а-яa-z0-9]+").findAll(utterance.lowercase().replace('ё', 'е')).map { it.value }.filter { it !in filler }.joinToString(" ")
            Handy.of(text)?.let { return it }
            Sums.of(utterance)?.let { return Sum(it) }
            (Kept.of(utterance) ?: Kept.forget(utterance) ?: Kept.recall(utterance))?.let { return it }
            return when {
                re("^(сколько времени|который час|какое время|время)$").matches(text) -> Time
                re("^(какое|какая) (сегодня )?(число|дата|день)( сегодня)?$|^какой (сегодня )?день( недели)?( сегодня)?$").matches(text) -> Date
                re("^(какой |сколько )?(заряд|зарядки|зарядка|батареи|батарея)( у)?( телефона| на телефоне| батареи| осталось)*$").matches(text) -> Battery
                re("^где я( нахожусь)?$|^(какой|назови) (это |мой )?адрес$|^на какой я улице$").matches(text) -> Place
                re("^(кто( мне)? звонил|(есть |какие |прочитай |покажи )?пропущенные( звонки| вызовы)?)$").matches(text) -> MissedCalls
                re("^(прочитай|прочти|есть|какие|покажи)( новые| непрочитанные)? (смс|sms|эсэмэс|эсэмэски|смски)$|^новые (смс|sms|эсэмэс|смски)$").matches(text) -> NewMessages
                re("^что( у меня)?( есть)? (сегодня|завтра|послезавтра)( в календаре| по планам| запланировано)?$|^(какие )?(планы|дела|встречи) на (сегодня|завтра|послезавтра)$|^чем я занят (сегодня|завтра|послезавтра)$").matches(text) ->
                    Calendar(if ("послезавтра" in text) 2 else if ("завтра" in text) 1 else 0)
                re("^(включи|зажги|выключи|погаси|отключи) (фонарик|фонарь)( на телефоне)?$|^посвети( под ноги)?$").matches(text) -> Torch(re("^(включи|зажги|посвети)").containsMatchIn(text))
                re("^((включи|поставь|переключи|верни)( на)? )?(следующ|предыдущ)[а-я]+ (трек|песн[юя]|композици[юя])$|^следующ(ий|ая)$").matches(text) -> Media(if ("следующ" in text) "next" else "prev")
                re("^(поставь )?(музыку )?(на )?паузу?$").matches(text) -> Media("pause")
                re("^(позвони|набери|звони|вызови) .+").matches(text) -> Call(text)
                else -> {
                    timer.matchEntire(text)?.let { m -> return minutes(m.groupValues[1].ifEmpty { m.groupValues[2] })?.let { Remind(it, TIMER) } }
                    remind.matchEntire(text)?.let { m -> minutes(m.groupValues[1])?.let { Remind(it, m.groupValues[2]) } } ?: particular(utterance)
                }
            }
        }

        /** What is different every time: the order is plain, and the rest of the phrase is its particulars. */
        private fun particular(utterance: String): LocalCommand? {
            val text = Slots.trimmed(utterance)
            return when {
                re("^(добавь|запиши|внеси|поставь|создай|занеси|запланируй) .*календар").containsMatchIn(text) -> Slots.event(utterance)
                re("^(напомни|(поставь|создай|сделай|добавь) (мне )?напоминание) ").containsMatchIn(text) -> Slots.remind(utterance)
                re("^((поставь|заведи|установи) )?будильник |^разбуди ").containsMatchIn(text) -> Slots.alarm(utterance)
                re("^(запиши|создай|сделай|добавь) (мне |себе )?(в )?(новую )?(заметк[уи]|блокнот) |^(запиши|пометь|отметь) себе ").containsMatchIn(text) -> Slots.note(utterance)
                re("^(открой|запусти) (мне )?(приложение )?\\S+( \\S+)?$").matches(text) && Slots.app(text) != null -> Slots.app(text)?.let { OpenApp(it) }
                Slots.otherApp(utterance) != null -> Slots.otherApp(utterance)?.let { OpenApp(it) }
                else -> Slots.cancel(utterance) ?: Slots.reminders(utterance) ?: Slots.notes(utterance)
            }
        }

        /** The command by its name in commands.txt. */
        fun alike(label: String?): LocalCommand? = when (label) {
            "PHOTO" -> Photo(); "TIME" -> Time; "DATE" -> Date; "BATTERY" -> Battery; "PLACE" -> Place
            "MISSED" -> MissedCalls; "SMS" -> NewMessages; "TODAY" -> Calendar(0); "TOMORROW" -> Calendar(1)
            else -> null
        }

        internal fun minutes(span: String): Int? {
            if (span == "полчаса") return 30
            if (span == "полтора часа") return 90
            val words = span.split(' ')
            val number = words.dropLast(1)
            val n = when {
                number.isEmpty() -> 1
                number.size == 1 -> number[0].toIntOrNull() ?: tens[number[0]] ?: unit(number[0]) ?: return null
                else -> (tens[number[0]] ?: return null) + (unit(number[1])?.takeIf { it in 1..9 } ?: return null)
            }
            return (if (words.last().startsWith("час")) n * 60 else n).takeIf { it in 1..24 * 60 }
        }

        private fun unit(word: String) = small.indexOf(when (word) { "одну" -> "один"; "две" -> "два"; else -> word }).takeIf { it > 0 }
    }
}

/** Short answers that need no model. */
object Aloud {
    fun day(d: java.time.LocalDate) = "${d.dayOfMonth} ${months[d.monthValue - 1]}"
    private val days = listOf("понедельник", "вторник", "среда", "четверг", "пятница", "суббота", "воскресенье")
    private val months = listOf("января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря")
    private val dates = listOf("первое", "второе", "третье", "четвёртое", "пятое", "шестое", "седьмое", "восьмое", "девятое", "десятое", "одиннадцатое", "двенадцатое",
        "тринадцатое", "четырнадцатое", "пятнадцатое", "шестнадцатое", "семнадцатое", "восемнадцатое", "девятнадцатое", "двадцатое").let { first ->
        first + first.take(9).map { "двадцать $it" } + listOf("тридцатое", "тридцать первое") }

    fun date(d: java.time.LocalDate) = "${days[d.dayOfWeek.value - 1]}, ${dates[d.dayOfMonth - 1]} ${months[d.monthValue - 1]}"

    fun count(n: Int, one: String, few: String, many: String) = "$n " + when {
        n % 100 in 11..14 -> many
        n % 10 == 1 -> one
        n % 10 in 2..4 -> few
        else -> many
    }
}
