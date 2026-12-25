package com.davnozdu.openvision.text

import kotlin.math.ln
import kotlin.math.sqrt

/** Finds a simple command in a phrase that is worded or heard a little differently: «начинай запись», «сделай мне фотку».
 * It learns from [examples], one command a line with its phrases, by pieces of words; the same way as the first stage of
 * the author's voice assistant for the home. It takes milliseconds and would rather say nothing than guess. */
class Matcher(examples: String) {
    private val vocabulary = HashMap<String, MutableSet<String>>()
    private val rarity: Map<String, Double>
    private val centres: Map<String, Map<String, Double>>

    init {
        val phrases = examples.lines().filter { '|' in it }.flatMap { line -> line.split('|').let { all -> all.drop(1).map { words(it) to all[0] } } }
        val seen = HashMap<String, Int>()
        for ((p, label) in phrases) { vocabulary.getOrPut(label, ::HashSet) += p; pieces(p).toSet().forEach { seen.merge(it, 1, Int::plus) } }
        rarity = seen.mapValues { (_, n) -> ln((1.0 + phrases.size) / (1.0 + n)) + 1 }
        centres = phrases.groupBy({ it.second }, { it.first }).mapValues { (_, all) ->
            val sum = HashMap<String, Double>()
            for (p in all) weigh(p).forEach { (g, v) -> sum.merge(g, v, Double::plus) }
            unit(sum)
        }
    }

    fun find(utterance: String): String? {
        val said = words(utterance)
        if (said.isEmpty() || said.size > MOST_WORDS) return null
        val phrase = unit(weigh(said))
        val order = centres.map { (label, centre) -> phrase.entries.sumOf { (g, v) -> v * (centre[g] ?: 0.0) } to label }.sortedByDescending { it.first }
        val (best, label) = order.first()
        if (label == OTHER || best < LEAST || 1 - order[1].first / best < LEAD) return null
        // «Какой день победы» looks like a question about the date, but for one word. A strange word means another question.
        val known = vocabulary.getValue(label)
        return label.takeIf { said.all { w -> w in polite || known.any { same(it, w) } } }
    }

    private fun weigh(phrase: List<String>): Map<String, Double> = pieces(phrase).groupingBy { it }.eachCount()
        .mapNotNull { (g, n) -> rarity[g]?.let { g to (1 + ln(n.toDouble())) * it } }.toMap()

    private fun unit(v: Map<String, Double>): Map<String, Double> { val size = sqrt(v.values.sumOf { it * it }); return if (size == 0.0) v else v.mapValues { it.value / size } }

    companion object {
        private const val OTHER = "OTHER"
        private const val MOST_WORDS = 8
        private const val LEAST = 0.35
        private const val LEAD = 0.1
        private val polite = setOf("рая", "ну", "пожалуйста", "окей", "слушай", "скажи", "подскажи", "мне", "давай", "а", "сейчас", "быстро", "ка", "это", "вот",
            "этого", "там", "у", "нас", "меня", "все", "вообще", "чуть", "по", "на", "в", "и", "мой")

        private fun words(text: String) = Regex("[а-яa-z0-9]+").findAll(text.lowercase().replace('ё', 'е')).map { it.value }.toList()
        private fun pieces(words: List<String>) = words.flatMap { w -> " $w ".let { p -> (2..minOf(5, p.length)).flatMap { n -> p.windowed(n) } } }
        internal fun same(a: String, b: String): Boolean =
            a == b || a.commonPrefixWith(b).length >= maxOf(3, minOf(a.length, b.length) - 2) && kotlin.math.abs(a.length - b.length) <= 3
    }
}
