package com.davnozdu.openvision.text

import com.davnozdu.openvision.Line

/** What stands in the small window over the other apps: the question as it is being heard, and the answer to it.
 * One for one talk: what was said before [begin] is not shown. */
class PanelWords {
    data class Shown(val question: String, val answer: String)

    private var before: Line? = null
    private var asked: Line? = null
    /** Heard, but not among the lines yet: the phone is still thinking what was meant. */
    private var heard = ""

    fun begin(lines: List<Line>) { before = lines.lastOrNull(); asked = null; heard = "" }

    /** [listening]: otherwise the microphone hears her own answer, and that is not the question. */
    fun next(lines: List<Line>, live: String, listening: Boolean, translating: Boolean): Shown {
        // Taken away with the old talk: then everything is new.
        val fresh = lines.subList(before.let { b -> if (b == null) 0 else lines.indexOfLast { it === b } + 1 }, lines.size)
        val at = fresh.indexOfLast { it.fromUser }
        val last = fresh.getOrNull(at)
        if (last !== asked) { asked = last; heard = "" }
        if (listening && live.isNotEmpty()) heard = live
        if (translating) return Shown(heard, plain(fresh.lastOrNull { !it.fromUser }?.text.orEmpty()))
        if (heard.isNotEmpty()) return Shown(heard, "")
        return Shown(last?.text.orEmpty(), fresh.drop(at + 1).map { plain(it.text) }.filter { it.isNotEmpty() }.joinToString("\n"))
    }

    private fun plain(text: String) = link.replace(text, "$1").trim()
    private companion object { val link = Regex("\\[([^\\]]+)]\\(https?://[^)\\s]+\\)") }
}
