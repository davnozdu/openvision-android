package com.davnozdu.openvision.text

/** What of the phone a question is plainly about. It is sent along with the question: otherwise the AI asks for it first,
 * and is asked a second time, which takes as long again. When in doubt nothing is sent, and it asks. */
enum class Facts(cue: String) {
    CALENDAR("календар|расписани|(^| )план(ы|ов|ах)( |$)|встреч|запланир|(^| )(я|буду) (занят|свобод)|(занят|свобод)[а-я]* (ли )?я( |$)"),
    PLACE("рядом|поблизости|ближайш|недалеко|неподалеку|где я( |$)|погод|дожд|зонт|градус"),
    NOTES("заметк|конспект|я (записывал|записал)"),
    REMINDERS("напоминани|таймер"),
    MESSAGES("(кто|что|какие|есть|прочитай|прочти|новые) .*(написал|пишет|пишут|сообщени|уведомлени)");

    private val cue = Regex(cue)

    companion object {
        fun of(phrase: String): List<Facts> = ModelAnswer.plain(phrase).let { text ->
            // «Погода в Токио» has its place already.
            entries.filter { it.cue.containsMatchIn(text) && !(it == PLACE && Regex(" во? [а-я]+").containsMatchIn(text) && !Regex("рядом|ближайш").containsMatchIn(text)) }
        }

        /** How many days of the calendar are asked about. */
        fun days(phrase: String) = if (Regex("недел|понедельн|вторник|сред[уыа]|четверг|пятниц|суббот|воскресен|выходн").containsMatchIn(ModelAnswer.plain(phrase))) 8 else 3
    }
}
