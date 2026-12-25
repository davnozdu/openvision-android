package com.davnozdu.openvision.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Tavily or Exa when there is a key, told apart by its look: real results. Without one, DuckDuckGo's reference answers: facts and definitions, no news. */
object WebSearch {
    suspend fun search(query: String, key: String): String = withContext(Dispatchers.IO) {
        try {
            if (key.startsWith("tvly-")) tavily(query, key)
            else if (key.isNotEmpty()) exa(query, key)
            else reference(JSONObject(get(URL("https://api.duckduckgo.com/?format=json&no_html=1&skip_disambig=1&q=" + URLEncoder.encode(query, "UTF-8")), null, null)))
                ?: "Ничего не найдено. Для новостей, погоды и цен нужен ключ поиска: Настройки, Поиск в интернете."
        } catch (e: IOException) { "Поиск не удался: ${e.message}" } catch (e: JSONException) { "Поиск прислал непонятный ответ" }
    }

    private fun tavily(query: String, key: String): String {
        val body = JSONObject().put("query", query).put("include_answer", true).put("max_results", 5)
        return found(JSONObject(get(URL("https://api.tavily.com/search"), key, body.toString())))
    }

    private fun exa(query: String, key: String): String {
        val body = JSONObject().put("query", query).put("numResults", 5).put("contents", JSONObject().put("highlights", true))
        return found(JSONObject(get(URL("https://api.exa.ai/search"), key, body.toString())))
    }

    fun found(reply: JSONObject): String {
        val out = StringBuilder(if (reply.isNull("answer")) "" else reply.optString("answer"))
        val results = reply.optJSONArray("results")
        for (i in 0 until (results?.length() ?: 0)) results!!.getJSONObject(i).let {
            val lines = it.optJSONArray("highlights")
            val text = if (lines == null) it.optString("content") else (0 until lines.length()).joinToString("\n", transform = lines::optString)
            out.append("\n\n${it.optString("title")}\n${text.take(800)}")
        }
        return out.toString().trim().ifEmpty { "Ничего не найдено" }
    }

    fun reference(reply: JSONObject): String? {
        for (field in listOf("Answer", "AbstractText", "Definition")) (reply.opt(field) as? String)?.takeIf { it.isNotBlank() }?.let { return it }
        val topics = reply.optJSONArray("RelatedTopics") ?: return null
        return (0 until topics.length()).mapNotNull { topics.optJSONObject(it)?.optString("Text")?.takeIf(String::isNotBlank) }.take(3).joinToString("\n").ifEmpty { null }
    }

    private fun get(url: URL, key: String?, body: String?): String {
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 15_000
        try {
            if (key != null) c.setRequestProperty("Authorization", "Bearer $key")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            if (c.responseCode !in 200..299) throw IOException(if (c.responseCode == 401) "ключ поиска не подошёл" else "код ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}
