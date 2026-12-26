package com.davnozdu.openvision.text

/** Whether a question is worth the clever and slow AI. Told by its words, in no time and without the network. When in doubt it is a light one:
 * the quick AI answers at once and may itself hand the question on. */
object Weight {
    private val quick = Regex("(^| )(быстро|быстренько|коротко|кратко|вкратце|в двух словах|одним словом)( |$)")
    private val deep = Regex("анализ|(^| )(разбер|разбор|сравн|подробн|обоснуй|аргумент|плюсы и минусы|за и против|преимуществ|недостатк|стоит ли|что (мне |нам )?(лучше|выгодне)|" +
        "посовету|порекоменд|стратеги|составь|разработай|придумай|спланируй|исследу|изучи|углуб|глубо|подумай|поразмысли|докажи|последстви|" +
        "объясни|в чем (разниц|отлич|причин|смысл|суть)|что будет если|как (бы |мне |нам |лучше )+[а-я ]*(сделать|поступить|решить|выбрать|организовать)|" +
        "налог|договор|симптом|диагноз|лечени|лекарств|инвестиц|статистик|найди и |собери (информац|все|данные)|расскажи все)")
    private val fact = Regex("^(а |и |ну |рая )*(где|когда|кто|сколько|во сколько|какой|какая|какое|какие|как зовут|как называется|что такое) ")
    private const val LONG = 25
    private const val SHORT = 7

    /** [before]: the question before it in this talk was a deep one, and «а почему?» belongs to it. */
    fun deep(question: String, before: Boolean = false): Boolean {
        val said = ModelAnswer.plain(question)
        val words = said.split(' ').size
        return when {
            quick.containsMatchIn(said) -> false
            deep.containsMatchIn(said) || words >= LONG -> true
            else -> before && !(words <= SHORT && fact.containsMatchIn("$said "))
        }
    }
}
