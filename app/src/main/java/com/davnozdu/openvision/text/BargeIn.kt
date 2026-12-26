package com.davnozdu.openvision.text

/** While she answers, the microphone hears her own voice too. Tells the words of the owner from the words of the answer. */
object BargeIn {
    /** One strange word may be a mishearing. */
    private const val LEAST = 2
    private const val AT_ONCE_MS = 700L
    private const val LATE_MS = 2_000L
    /** She reads figures aloud in words, which her text does not have. */
    private val figures = listOf("ноль", "один", "одна", "одно", "два", "две", "три", "четыр", "пят", "шест", "сем", "восем", "девят", "десят", "сорок", "сто", "двест", "тысяч",
        "двадцат", "тридцат", "надцат", "половин", "процент", "градус", "ровно")

    fun by(heard: String, answer: String): Boolean {
        val words = words(words(heard, answer))
        val own = own(answer)
        val strange = words.count { w -> own.none { Matcher.same(it, w) } && figures.none { it in w } }
        return strange >= LEAST && strange * 10 >= words.size * 6
    }

    /** What the owner said, without a piece of the answer that was heard before it. */
    fun words(heard: String, answer: String): String {
        val all = heard.trim().split(re("\\s+"))
        val own = own(answer)
        val lead = all.takeWhile { w -> words(w).all { p -> own.any { Matcher.same(it, p) } } }.size
        // A word or two in common is chance: «а что это».
        return if (lead >= 3) all.drop(lead).joinToString(" ") else heard.trim()
    }

    /** Her own last answer from its beginning on, heard with a delay: «Поняла больше?» after «Поняла, больше так не сделаю». After a question
     * of hers the same words may be the choice of the owner. */
    fun echo(heard: String, answers: List<String>, sinceMs: Long = Long.MAX_VALUE): Boolean {
        val said = words(heard)
        if (said.isEmpty() || answers.isEmpty()) return false
        // Her voice has only just ended, and nobody can have said anything yet: «Верно?» must not be answered by its own «верно».
        if (sinceMs < AT_ONCE_MS && said.all { w -> own(answers.joinToString(" ")).any { Matcher.same(it, w) } }) return true
        // A little later it may still be the end of what she said, recognised late.
        if (sinceMs < LATE_MS && !answers.last().trimEnd().endsWith("?") && said.all { w -> own(answers.joinToString(" ")).any { Matcher.same(it, w) } }) return true
        return said.size >= LEAST && answers.any { !it.trimEnd().endsWith("?") && words(it).take(said.size) == said }
    }

    /** Asked for with every new word that is heard, while the answer stays the same. */
    @Volatile private var last: Pair<String, Set<String>> = "" to emptySet()
    private fun own(answer: String): Set<String> = last.takeIf { it.first == answer }?.second
        ?: words(answer + " " + SpeechText.prepare(answer)).toSet().also { last = answer to it }
    private fun words(text: String) = ModelAnswer.plain(text).split(' ', ':').filter { it.isNotEmpty() }
}
