package com.davnozdu.openvision.text

/** Finds the wake phrase at the start of an utterance, forgiving a wrong letter or two from the recogniser. */
class WakePhrase(phrases: String) {
    private val variants = phrases.split(',', '\n').map { words(it).map { w -> w.value } }.filter { it.isNotEmpty() }.sortedByDescending { it.size }

    /** The utterance without the wake phrase ("" when nothing else was said), or null when it isn't there. */
    fun strip(utterance: String): String? {
        val heard = words(utterance)
        for (phrase in variants) for (start in 0..MAX_LEAD) {
            if (heard.size < start + phrase.size) continue
            if (phrase.indices.all { same(phrase[it], heard[start + it].value) }) {
                val rest = utterance.substring(heard[start + phrase.size - 1].end).trimStart(' ', ',', '.', '!', '?', '-', '—', '…', ':')
                return rest.replaceFirstChar { it.uppercaseChar() }
            }
        }
        return null
    }

    private class Word(val value: String, val end: Int)

    private fun words(text: String) = WORD.findAll(text).map { Word(normal(it.value), it.range.last + 1) }.toList()

    private fun normal(word: String) = when (val w = word.lowercase().replace('ё', 'е')) {
        "ok", "okay", "ок", "о'кей", "окэй" -> "окей"
        // The recogniser drops the short ending.
        "рай" -> "рая"
        else -> w
    }

    private fun same(a: String, b: String): Boolean {
        val allowed = when { a.length <= 3 -> 0; a.length <= 7 -> 1; else -> 2 }
        return a == b || (a.first() == b.first() && distance(a, b) <= allowed)
    }

    private fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row[b.length]
    }

    companion object {
        /** The name alone too: the recogniser loses a short «эй» before it. */
        const val DEFAULT = "окей рая, привет рая, слушай рая, эй рая, рая, окей очки, привет очки, слушай очки, эй очки"
        /** Words allowed before the phrase («Ну, окей, очки…»). */
        private const val MAX_LEAD = 1
        private val WORD = Regex("[\\p{L}\\p{N}']+")
    }
}
