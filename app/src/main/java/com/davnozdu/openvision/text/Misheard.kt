package com.davnozdu.openvision.text

/** Commands as the recogniser hears them in noise: «топ диктофон», «делаю погромче», «край, открой телеграм».
 * The first word is put right only when that makes a command of a phrase that was none. */
object Misheard {
    private val first = listOf(
        "(?:рая|рай|край|брай|врай|грай|варай|в рай|вторая|пора я|пора)[\\s,.!-]+" to "",
        "(?:топ|сток|столп)[\\s,-]+" to "Стоп ",
        "(?:делай|делаю|дело|сделаю|белое|белый|белой)[\\s,]+" to "Сделай ",
        "фотографируй(?:те)?(?=[\\s.!]|$)" to "Сфотографируй",
        "(?:покрой|открою|открыл)[\\s,]+" to "Открой ",
        "включ(?:у|ил)[\\s,]+" to "Включи ",
        "выключ(?:у|ил)[\\s,]+" to "Выключи ",
        "напомню[\\s,]+" to "Напомни ",
    ).map { (said, meant) -> Regex("^\\s*$said", RegexOption.IGNORE_CASE) to meant }
    /** «В девять» comes out as 9:0. */
    private val hour = Regex("(?<!\\d)(\\d{1,2}):0(?!\\d)")

    /** «Открой дверь» would be taken for some app, so only the well-known ones count. */
    private fun known(text: String) = VoiceCommand.of(text) != null || LocalCommand.of(text).let { it != null && (it !is LocalCommand.OpenApp || Slots.app(text) != null) }

    fun mend(heard: String): String {
        val text = if (':' in heard) hour.replace(heard, "$1:00") else heard
        var better: String? = null
        for ((said, meant) in first) if (said.containsMatchIn(text)) { better = said.replaceFirst(text, meant).replaceFirstChar { it.uppercaseChar() }; break }
        return if (better != null && better.isNotBlank() && !known(text) && known(better)) better else text
    }
}
