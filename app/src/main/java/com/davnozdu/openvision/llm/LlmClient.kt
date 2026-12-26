package com.davnozdu.openvision.llm

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

open class LlmException(message: String) : IOException(message)

/** Whoever answers. */
interface Model {
    /** Called when a question is about to come. */
    suspend fun warm() {}
    /** Streams one reply; [onText] gets the text as it arrives. */
    suspend fun reply(messages: List<JSONObject>, tools: JSONArray?, onText: suspend (String) -> Unit): StreamedReply
    suspend fun models(): List<String>
}

/** Any chat with an OpenAI-compatible /chat/completions: Gemini, Claude, OpenAI, OpenRouter, one's own server. */
class LlmClient(baseUrl: String, private val key: String, private val model: String) : Model {
    private val base = baseUrl.trim().trimEnd('/')

    override suspend fun reply(messages: List<JSONObject>, tools: JSONArray?, onText: suspend (String) -> Unit): StreamedReply {
        val body = JSONObject().put("model", model).put("stream", true).put("messages", JSONArray(messages))
        if (tools != null) body.put("tools", tools)
        return request("$base/chat/completions", key, body, this::explain) { connection ->
            val reply = StreamedReply()
            var closed = false
            connection.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    currentCoroutineContext().ensureActive()
                    if (!line.startsWith("data:")) continue
                    val data = line.substring(5).trim()
                    if (data == "[DONE]") { closed = true; break }
                    if (data.isEmpty()) continue
                    val text = reply.accept(JSONObject(data))
                    if (text.isNotEmpty()) onText(text)
                }
            }
            reply.check(closed)
            reply
        }
    }

    override suspend fun models(): List<String> = request("$base/models", key, null, this::explain) { connection ->
        val list = JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).getJSONArray("data")
        (0 until list.length()).map { list.getJSONObject(it).getString("id").removePrefix("models/") }.sorted()
    }

    private fun explain(code: Int, body: String): LlmException {
        val detail = runCatching {
            val text = body.trim()
            val root = if (text.startsWith("[")) JSONArray(text).getJSONObject(0) else JSONObject(text)
            root.optJSONObject("error")?.optString("message") ?: root.optString("message")
        }.getOrNull().orEmpty().take(200)
        val reason = when (code) {
            401, 403 -> "Ключ не подошёл"
            404 -> "Не найдена модель или адрес"
            429 -> "Превышен лимит запросов"
            in 500..599 -> "Сервер ИИ сейчас недоступен"
            else -> "Ошибка сервера ИИ $code"
        }
        return LlmException(if (detail.isEmpty()) reason else "$reason: $detail")
    }

    companion object {
        internal suspend fun <T> request(url: String, key: String, body: JSONObject?, explain: (Int, String) -> LlmException, connectMs: Int = 15_000, readMs: Int = 60_000, read: suspend (HttpURLConnection) -> T): T = withContext(Dispatchers.IO) {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = connectMs
            connection.readTimeout = readMs
            connection.setRequestProperty("Authorization", "Bearer $key")
            try {
                // Blocking I/O does not notice cancellation: «стоп» closes the socket instead.
                val code = suspendCancellableCoroutine { continuation ->
                    continuation.invokeOnCancellation { thread { connection.disconnect() } }
                    try {
                        if (body != null) {
                            connection.requestMethod = "POST"
                            connection.doOutput = true
                            connection.setRequestProperty("Content-Type", "application/json")
                            connection.outputStream.use { it.write(body.toString().toByteArray()) }
                        }
                        continuation.resume(connection.responseCode)
                    } catch (e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
                if (code !in 200..299) throw explain(code, connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty())
                // After a whole answer the connection is kept for the next question.
                coroutineScope {
                    var whole = false
                    // The server may fall silent in the middle: then too the socket is closed, or it would be waited for a minute.
                    val guard = launch { try { awaitCancellation() } finally { if (!whole) thread { connection.disconnect() } } }
                    read(connection).also { whole = true; guard.cancel() }
                }
            } catch (t: Throwable) {
                connection.disconnect()
                // Closed by «стоп», it is not a failure of the network.
                currentCoroutineContext().ensureActive()
                throw t
            }
        }

        fun message(role: String, text: String): JSONObject = JSONObject().put("role", role).put("content", text)

        fun image(text: String, jpeg: ByteArray): JSONObject = JSONObject().put("role", "user").put("content", JSONArray()
            .put(JSONObject().put("type", "text").put("text", text))
            .put(JSONObject().put("type", "image_url").put("image_url",
                JSONObject().put("url", "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP)))))
    }
}
