package com.davnozdu.openvision.tools

import com.davnozdu.openvision.llm.LlmClient
import com.davnozdu.openvision.llm.LlmException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/** Gemini with Google's own search, by the owner's Gemini key. It looks the thing up and answers in one go, so the question is not asked
 * twice. The model is the one whose searches have a free number a day; a key without billing is simply refused after that and costs nothing. */
object GoogleSearch {
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta/models"
    /** The second only when the first is no longer offered. */
    private val models = listOf("gemini-2.5-flash-lite", "gemini-flash-lite-latest")
    @Volatile private var model = models[0]

    /** [sources] and [queries] are for the eyes. */
    class Found(val text: String, val sources: List<Pair<String, String>>, val queries: List<String>) {
        /** As the talk on the screen shows links. */
        fun cited() = sources.distinctBy { it.first }.take(4).joinToString(", ") { (title, url) -> "[${title.replace(Regex("[\\[\\]]"), "")}]($url)" }.let { if (it.isEmpty()) "" else "\n($it)" } +
            queries.take(3).joinToString(", ") { "[$it](https://www.google.com/search?q=${URLEncoder.encode(it, "UTF-8")})" }.let { if (it.isEmpty()) "" else "\nВ Google: ($it)" }
    }

    fun body(orders: String, talk: List<Pair<Boolean, String>>, question: String): JSONObject {
        fun part(text: String) = JSONArray().put(JSONObject().put("text", text))
        val contents = JSONArray()
        for ((mine, text) in talk + (true to question)) contents.put(JSONObject().put("role", if (mine) "user" else "model").put("parts", part(text)))
        return JSONObject().put("systemInstruction", JSONObject().put("parts", part(orders))).put("contents", contents)
            .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
    }

    /** [talk]: what was said before, true for the owner's words. */
    suspend fun ask(key: String, orders: String, talk: List<Pair<Boolean, String>>, question: String, onText: suspend (String) -> Unit): Found {
        val body = body(orders, talk, question)
        return try { stream(key, body, onText) } catch (e: Gone) {
            model = models.firstOrNull { it != model } ?: throw e
            stream(key, body, onText)
        }
    }

    private class Gone(message: String) : LlmException(message)

    private suspend fun stream(key: String, body: JSONObject, onText: suspend (String) -> Unit): Found =
        LlmClient.request("$BASE/$model:streamGenerateContent?alt=sse", key, body, ::explain, connectMs = 5_000, readMs = 10_000, header = "x-goog-api-key") { connection ->
            val all = Gathered()
            connection.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    currentCoroutineContext().ensureActive()
                    if (!line.startsWith("data:")) continue
                    val text = try { all.accept(JSONObject(line.substring(5).trim())) } catch (_: JSONException) { continue }
                    if (text.isNotEmpty()) onText(text)
                }
            }
            if (all.text.isBlank()) throw IOException("Google ничего не ответил")
            all.found()
        }

    /** The answer comes in pieces, what it is based on with the last of them. */
    class Gathered {
        val text = StringBuilder()
        private val sources = mutableListOf<Pair<String, String>>()
        private val queries = mutableListOf<String>()

        fun accept(piece: JSONObject): String {
            val candidate = piece.optJSONArray("candidates")?.optJSONObject(0) ?: return ""
            candidate.optJSONObject("groundingMetadata")?.let { g ->
                g.optJSONArray("groundingChunks")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.optJSONObject("web")?.let { sources += it.optString("title") to it.optString("uri") } }
                g.optJSONArray("webSearchQueries")?.let { a -> for (i in 0 until a.length()) queries += a.optString(i) }
            }
            val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: return ""
            val said = (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.takeIf { p -> !p.optBoolean("thought") }?.optString("text") }.joinToString("")
            text.append(said)
            return said
        }

        fun found() = Found(text.toString().trim(), sources.filter { it.first.isNotBlank() && it.second.startsWith("https://") }, queries.filter { it.isNotBlank() }.distinct())
    }

    private fun explain(code: Int, body: String): LlmException {
        val detail = runCatching { JSONObject(body.trim().removePrefix("[").removeSuffix("]")).getJSONObject("error").getString("message") }.getOrDefault("").take(200)
        if (code == 404 || "no longer available" in detail || "new users" in detail) return Gone("Нет модели для поиска: $detail")
        return LlmException("Поиск Google отказал ($code): $detail", LlmException.why(code, detail))
    }
}
