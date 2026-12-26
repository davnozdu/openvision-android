package com.davnozdu.openvision.text

/** The switches of the phone and its player, by plain words. */
internal object Handy {
    private const val ON = "(?:включи|поставь|активируй|вруби)"
    private const val OFF = "(?:выключи|отключи|убери|сними|выруби)"
    private const val CALM = "(?:режим )?(?:не беспоко[а-я]+|тихий режим|тишин[аыу])"
    private const val WIFI = "(?:вай ?фай|wi ?fi|вайфай)"
    private const val PLAYED = "(?:музыку|книгу|аудиокнигу|подкаст|звук|воспроизведение|плеер|радио|видео)"
    private const val SPAN = "(полчаса|полтора часа|(?:\\d+ )?(?:минут[уы]?|час(?:а|ов)?))"
    private const val MOVE = "(?:(?:отмотай|перемотай|промотай|мотай|вернись|верни|прокрути)(?: (?:книгу|запись|подкаст|видео|музыку))?)"

    private val calmOn = Regex("^(?:$ON )?$CALM$")
    private val calmOff = Regex("^$OFF $CALM$")
    private val wifi = Regex("^(?:($ON)|$OFF) $WIFI$")
    private val brightTo = Regex("^(?:(?:сделай|поставь|установи) )?яркость(?: экрана)? (?:на )?(\\d+|максимум|полную|минимум)(?: процент[а-я]*)?$")
    private val brighter = Regex("^(?:сделай )?(?:экран )?(?:по)?ярче(?: экран)?$|^(?:увеличь|прибавь|подними|добавь) яркость(?: экрана)?$")
    private val darker = Regex("^(?:сделай )?(?:экран )?(?:по)?темнее(?: экран)?$|^(?:уменьши|убавь|снизь|убери) яркость(?: экрана)?$")
    private const val STEP = "(?:на )?(полминуты|(?:\\d+ )?(?:секунд[уы]?|минут[уы]?))"
    private val seek = Regex("^(?:$MOVE )?(назад|вперед) $STEP$|^(?:$MOVE )?$STEP (назад|вперед)$|^$MOVE (назад|вперед)$")
    private val playing = Regex("^(?:какая|что за|как называется)(?: это| эта)? (?:глава|песня|композиция|музыка|книга|серия)(?: играет)?$|^(?:какой|что за)(?: это)? (?:трек|подкаст|выпуск)(?: играет)?$|^(?:что|кто)(?: это)? играет$")
    private val sleep = Regex("^(?:выключи|останови|заглуши)(?: $PLAYED)? через $SPAN$|^через $SPAN (?:выключи|останови|заглуши)(?: $PLAYED)?$|^(?:$ON )?таймер сна (?:на |через )?$SPAN$")
    private val awake = Regex("^(?:отмени|выключи|убери|отключи) таймер сна$")

    fun of(phrase: String): LocalCommand? {
        val text = Slots.figures(phrase)
        wifi.matchEntire(text)?.let { return LocalCommand.Wifi(it.groupValues[1].isNotEmpty()) }
        brightTo.matchEntire(text)?.let { m -> return LocalCommand.Bright(when (val v = m.groupValues[1]) { "максимум", "полную" -> 100; "минимум" -> 1; else -> v.toIntOrNull()?.takeIf { it in 0..100 } ?: return null }) }
        seek.matchEntire(text)?.let { m ->
            val g = m.groupValues
            val back = "назад" in g
            val step = g[2] + g[3]
            val n = Regex("\\d+").find(step)?.value?.toIntOrNull() ?: 1
            val seconds = if (step.isEmpty() || step == "полминуты") 30 else if ("минут" in step) n * 60 else n
            return if (seconds in 1..6 * 3600) LocalCommand.Seek(if (back) -seconds else seconds) else null
        }
        sleep.matchEntire(text)?.let { m -> return LocalCommand.minutes(m.groupValues.drop(1).first { it.isNotEmpty() })?.let { LocalCommand.Sleep(it) } }
        return when {
            calmOff.matches(text) -> LocalCommand.Calm(false)
            calmOn.matches(text) -> LocalCommand.Calm(true)
            brighter.matches(text) -> LocalCommand.Brighter(true)
            darker.matches(text) -> LocalCommand.Brighter(false)
            playing.matches(text) -> LocalCommand.Playing
            awake.matches(text) -> LocalCommand.Sleep(0)
            else -> null
        }
    }
}
