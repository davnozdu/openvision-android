package com.davnozdu.openvision.text

/** Finds an app by the name that its owner says: «дискорд» is Discord, «домашнюю бухгалтерию» is nobody's. */
object AppName {
    private val letters = "абвгдежзийклмнопрстуфхцчшщъыьэюя".toList().zip(listOf("a", "b", "v", "g", "d", "e", "j", "z", "i", "i", "k", "l", "m", "n", "o", "p", "r", "s", "t", "u", "f",
        "h", "c", "ch", "sh", "sh", "", "i", "", "e", "u", "ia")).toMap()

    /** Both spellings of a name come to the same letters. */
    internal fun key(name: String) = ModelAnswer.plain(name).replace(" ", "").map { letters[it] ?: it.toString() }.joinToString("")
        .replace("ck", "k").replace("ph", "f").replace("w", "v").replace(Regex("c(?!h)"), "k").replace('y', 'i').replace(Regex("(.)\\1"), "$1")

    /** The place of the app in [labels]; null when there is none, or it is not clear which. */
    fun find(name: String, labels: List<String>): Int? {
        val said = key(name)
        if (said.length < 2) return null
        val keys = labels.map(::key)
        keys.indices.filter { keys[it] == said }.let { if (it.isNotEmpty()) return it.singleOrNull() }
        // «Открой Home» may be any of several: only the one that begins so.
        return if (said.length < 4) null else keys.indices.filter { keys[it].startsWith(said) }.singleOrNull()
    }
}
