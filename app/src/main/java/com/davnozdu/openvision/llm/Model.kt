package com.davnozdu.openvision.llm

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Why an AI service does not answer: its limit or money is over, the key or the address is wrong, or it is out of order. */
enum class Why { LIMIT, KEY, BUSY, OTHER }

open class LlmException(message: String, val why: Why = Why.OTHER) : IOException(message) {
    companion object {
        fun why(code: Int, detail: String) = when {
            // Some say «no money» with 400 or 403.
            code == 429 || code == 402 || Regex("quota|credit|billing|usage.?limit", RegexOption.IGNORE_CASE).containsMatchIn(detail) -> Why.LIMIT
            code == 401 || code == 403 || code == 404 -> Why.KEY
            code >= 500 || code == 408 -> Why.BUSY
            else -> Why.OTHER
        }
    }
}

/** Whoever answers. */
interface Model {
    /** Called when a question is about to come. */
    suspend fun warm() {}
    /** Streams one reply; [onText] gets the text as it arrives. */
    suspend fun reply(messages: List<JSONObject>, tools: JSONArray?, onText: suspend (String) -> Unit): StreamedReply
    suspend fun models(): List<String>
}
