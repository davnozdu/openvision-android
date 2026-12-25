package com.davnozdu.openvision.llm

import org.json.JSONArray
import org.json.JSONObject

/** Puts a streamed chat completion together: its text and its tool calls. */
class StreamedReply {
    private val text = StringBuilder()
    private val calls = mutableListOf<JSONObject>()

    data class Call(val id: String, val name: String, val arguments: JSONObject)

    /** Takes one chunk, returns the text it brought. */
    fun accept(chunk: JSONObject): String {
        chunk.optJSONObject("error")?.let { throw LlmException(it.optString("message", "Ошибка сервера ИИ")) }
        val delta = chunk.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: return ""
        delta.optJSONArray("tool_calls")?.let { list -> for (i in 0 until list.length()) merge(list.getJSONObject(i)) }
        val piece = if (delta.isNull("content")) "" else delta.optString("content")
        text.append(piece)
        return piece
    }

    /** Gemini sends whole calls without "index"; others send one call in pieces under the same index. */
    private fun merge(part: JSONObject) {
        val index = if (part.has("index")) part.getInt("index") else calls.size
        val known = calls.firstOrNull { it.getInt("index") == index }
        val id = part.optString("id")
        val target = if (known != null && (id.isEmpty() || known.optString("id") == id || known.optString("id").isEmpty())) known
        else JSONObject().put("index", if (known == null) index else calls.size).put("id", "").put("type", "function")
            .put("function", JSONObject().put("name", "").put("arguments", "")).also(calls::add)
        if (id.isNotEmpty()) target.put("id", id)
        // Gemini 3 refuses the next request unless its thought signature comes back with the call.
        part.optJSONObject("extra_content")?.let { target.put("extra_content", it) }
        val from = part.optJSONObject("function") ?: return
        val to = target.getJSONObject("function")
        if (from.optString("name").isNotEmpty()) to.put("name", from.getString("name"))
        if (!from.isNull("arguments")) to.put("arguments", to.getString("arguments") + from.optString("arguments"))
    }

    val content get() = text.toString()

    fun toolCalls(): List<Call> = calls.mapIndexed { i, c ->
        if (c.optString("id").isEmpty()) c.put("id", "call_$i")
        val f = c.getJSONObject("function")
        Call(c.getString("id"), f.getString("name"), runCatching { JSONObject(f.getString("arguments")) }.getOrDefault(JSONObject()))
    }

    /** This reply as the assistant message of the next request. */
    fun message(): JSONObject {
        val message = JSONObject().put("role", "assistant").put("content", content)
        if (calls.isEmpty()) return message
        toolCalls()
        val list = JSONArray()
        for (c in calls) list.put(JSONObject(c.toString()).apply {
            remove("index")
            getJSONObject("function").let { if (it.getString("arguments").isBlank()) it.put("arguments", "{}") }
        })
        return message.put("tool_calls", list)
    }
}
