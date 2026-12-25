package com.davnozdu.openvision.text

/** Cuts a streamed answer into phrases, so that speaking starts with the first sentence. */
class SentenceSplitter(private val limit: Int = 220) {
    private val buffer = StringBuilder()

    fun feed(delta: String): List<String> {
        buffer.append(delta)
        val out = mutableListOf<String>()
        while (true) {
            val end = cut() ?: break
            buffer.substring(0, end).trim().takeIf { it.isNotEmpty() }?.let(out::add)
            buffer.delete(0, end)
        }
        return out
    }

    fun finish(): List<String> {
        val rest = buffer.toString().trim()
        buffer.setLength(0)
        return if (rest.isEmpty()) emptyList() else listOf(rest)
    }

    private fun cut(): Int? {
        for (i in buffer.indices) {
            val c = buffer[i]
            if (c == '\n') return i + 1
            // The next character must be here: «3.5», «т.е.» and «?!» are not ends.
            if (c in ".!?…" && i + 1 < buffer.length && buffer[i + 1].isWhitespace() && !abbreviation(i)) return i + 1
            if (i >= limit) {
                val head = buffer.substring(0, limit)
                val soft = head.lastIndexOfAny(charArrayOf(',', ';', ':'))
                if (soft > limit / 3) return soft + 1
                return head.lastIndexOf(' ').takeIf { it > 0 }?.plus(1) ?: limit
            }
        }
        return null
    }

    /** A single letter before the dot: initials and «г.», «д.». */
    private fun abbreviation(dot: Int) = buffer[dot] == '.' && dot >= 1 && buffer[dot - 1].isLetter() &&
        (dot == 1 || !buffer[dot - 2].isLetter())
}
