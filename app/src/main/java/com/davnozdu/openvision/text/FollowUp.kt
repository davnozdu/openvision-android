package com.davnozdu.openvision.text

/** What is said after an answer, while she still listens without having been called. */
object FollowUp {
    private val enough = setOf("нет", "не", "надо", "нужно", "ничего", "понятно", "ясно", "понял", "поняла", "хорошо", "ладно", "окей", "ок", "отлично", "супер", "класс", "больше", "это", "все",
        "я", "спасибо", "благодарю", "пока", "конец", "связи", "достаточно", "хватит", "стоп", "рая", "ну", "большое", "тебе")
    private val not = Regex("(^| )не (понял|поняла|понятно|ясно|все|хорошо|достаточно)( |$)")
    private val asks = Regex("(^| )(где|кто|что|чего|чем|как|какой|какая|какое|какие|какую|каком|сколько|когда|почему|зачем|куда|откуда|чей|ли|можно|нужно ли|есть ли)( |$)|" +
        "(^| )(расскажи|объясни|скажи|найди|поищи|посмотри|покажи|сравни|поясни|уточни|повтори|подробнее|продолжи|продолжай|дальше|добавь|посчитай|умножь|раздели|прибавь|вычти|плюс|минус|переведи|" +
        "открой|закрой|включи|выключи|сделай|поставь|запиши|запомни|напомни|позвони|придумай|посоветуй|прочитай|проверь|узнай|назови|перечисли|опиши)( |$)")

    /** «Спасибо», «всё, понятно»: the talk is over, and nothing is to be answered. */
    fun closes(text: String): Boolean {
        val words = ModelAnswer.plain(text).split(' ')
        return words.size in 1..5 && words.all { it in enough } && words != listOf("не") && words != listOf("больше") && words != listOf("я") && !not.containsMatchIn(words.joinToString(" ")) || Keyword.over(text)
    }

    /** Whether it sounds as said to her. Nobody looks at the screen, and people nearby talk too. */
    fun meant(text: String): Boolean = '?' in text || asks.containsMatchIn(ModelAnswer.plain(text)) || LocalCommand.of(text) != null || VoiceCommand.of(text) != null
}
