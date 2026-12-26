package com.davnozdu.openvision.speech

import org.json.JSONArray
import org.json.JSONObject

/** Joins tinyasr's events into whole utterances. The engine closes a sentence at every end of turn; people pause inside
 * a question too, so an utterance is over only after [graceMs] of audio in which no new words appeared.
 * [grace]: how long to wait after these words; the engine has already waited for half a second itself. */
class UtteranceAssembler(private val grace: (String) -> Int = { 700 }) {
    constructor(graceMs: Int) : this({ graceMs })

    private val done = StringBuilder()
    private var open = ""
    private var quietMs = 0

    /** How sure the engine is that the phrase is over, when it is not sure enough: then it keeps the words back for three
     * seconds of silence. Below zero: no such doubt. */
    private var doubt = -1f
    private var doubtMs = 0
    private var floor = 0

    /** The words are here, and it is silent, but the engine still waits for more: see [close]. */
    val stuck: Boolean get() = doubt >= 0 && open.isNotEmpty() && doubtMs >= patience()

    /** A command that is whole needs nothing more; the rest gets a second, unless its last word or the voice promises more. */
    private fun patience() = grace(live).let { g -> if (g <= 300) 400 else if (g <= 700 && doubt >= UNCERTAIN) g + 300 else Int.MAX_VALUE }

    /** The language of the last words, when the session listens to several. */
    var language = "ru"

    /** What has been heard so far, for the screen and for interrupting. */
    val live: String get() = join(done.toString(), open)

    /** [events] for the last [audioMs] of audio; returns a finished utterance or null. [level]: how loud that audio was. */
    fun accept(events: String?, audioMs: Int, level: Int = 0): String? {
        quietMs += audioMs
        if (doubt >= 0) {
            doubtMs += audioMs
            // Speech again: the engine was right, and the phrase goes on.
            if (level > maxOf(floor * 3, LEAST_VOICE)) doubt = -1f
        }
        if (events != null) {
            val list = JSONArray(events)
            for (i in 0 until list.length()) {
                val e = list.getJSONObject(i)
                when (e.optString("type")) {
                    "language" -> language = e.optString("lang", language)
                    "eou" -> { doubt = e.optDouble("p", 1.0).toFloat().takeIf { it <= 0.5f } ?: -1f; doubtMs = 0; floor = level }
                    "commit" -> { doubt = -1f; append(words(e.optJSONArray("words"))); open = ""; quietMs = 0 }
                    "partial" -> {
                        open = join(words(e.optJSONArray("open")), words(e.optJSONArray("tail")))
                        if (open.isNotEmpty()) quietMs = 0
                    }
                }
            }
        }
        if (done.isEmpty() || open.isNotEmpty() || quietMs < grace(done.toString())) return null
        return done.toString().also { reset() }
    }

    /** The phrase was ended by us: [events] with its last words. */
    fun close(events: String?): String? {
        accept(events, 0)
        val said = live.removeSuffix("...").trim()
        reset()
        return said.ifEmpty { null }
    }

    fun reset() { done.setLength(0); open = ""; quietMs = 0; doubt = -1f }

    private fun append(text: String) { val all = join(done.toString(), text); done.setLength(0); done.append(all) }

    private fun words(array: JSONArray?): String {
        val out = StringBuilder()
        for (i in 0 until (array?.length() ?: 0)) {
            val w: JSONObject = array!!.getJSONObject(i)
            if (out.isNotEmpty() && !w.optBoolean("join")) out.append(' ')
            out.append(w.optString("text"))
        }
        return out.toString()
    }

    private fun join(a: String, b: String) = if (a.isEmpty()) b else if (b.isEmpty()) a else "$a $b"

    private companion object {
        /** Below this the voice clearly goes on. */
        const val UNCERTAIN = 0.3f
        const val LEAST_VOICE = 200
    }
}
