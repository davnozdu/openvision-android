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

    /** The language of the last words, when the session listens to several. */
    var language = "ru"

    /** What has been heard so far, for the screen and for interrupting. */
    val live: String get() = join(done.toString(), open)

    /** [events] for the last [audioMs] of audio; returns a finished utterance or null. */
    fun accept(events: String?, audioMs: Int): String? {
        quietMs += audioMs
        if (events != null) {
            val list = JSONArray(events)
            for (i in 0 until list.length()) {
                val e = list.getJSONObject(i)
                when (e.optString("type")) {
                    "language" -> language = e.optString("lang", language)
                    "commit" -> { append(words(e.optJSONArray("words"))); open = ""; quietMs = 0 }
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

    fun reset() { done.setLength(0); open = ""; quietMs = 0 }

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
}
