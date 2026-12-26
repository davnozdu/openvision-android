package com.davnozdu.openvision.llm

import android.os.SystemClock
import android.util.Log
import com.davnozdu.openvision.Settings
import java.io.IOException
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Answers paid by the owner's own ChatGPT plan, as OpenAI offers it to open-source apps:
 * https://developers.openai.com/siwc/token-sharing-open-source. The app signs in under its own name. */
class ChatGptPlan(private val settings: Settings) {
    private var saved: JSONObject
        get() = runCatching { JSONObject(settings.chatGpt) }.getOrDefault(JSONObject())
        set(v) { settings.chatGpt = v.toString() }

    val signedIn get() = saved.optString("access").isNotEmpty()
    val email: String get() = saved.optString("email")

    /** The whole sign-in; [open] shows OpenAI's page in the browser, which comes back to a port of this phone only. */
    suspend fun signIn(open: (String) -> Unit) = withContext(Dispatchers.IO) {
        val before = saved
        val host = before.optString("host").ifEmpty { "urn:uuid:" + UUID.randomUUID() }
        saved = before.put("host", host)
        val known = before.optString("client")
        val state = secret(); val nonce = secret(); val verifier = secret()
        val local = InetAddress.getByName("127.0.0.1")
        (try { ServerSocket(PORT, 1, local) } catch (_: IOException) { ServerSocket(0, 1, local) }).use { server ->
            val back = "http://127.0.0.1:${server.localPort}$CALLBACK"
            val ask = mutableListOf("client_id" to known.ifEmpty { "dynamic_agent_client" }, "ext_agent_host_id" to host, "response_type" to "code",
                "redirect_uri" to back, "scope" to "openid profile email offline_access resource.invoke $USE", "resource" to API, "state" to state, "nonce" to nonce,
                "code_challenge" to url64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())), "code_challenge_method" to "S256")
            if (known.isEmpty()) ask += "agent_name_hint" to "Raya"
            else before.optString("id").ifEmpty { null }?.let { ask += "id_token_hint" to it }
            withContext(Dispatchers.Main) { open("$AUTH/authorize?" + form(ask)) }
            val answer = wait(server)
            if (answer["state"] != state) throw LlmException("Ответ пришёл не на этот вход")
            when (answer["error"]) {
                null -> Unit
                "access_denied" -> throw LlmException("Вы не дали разрешение")
                else -> throw LlmException("ChatGPT отказал: ${answer["error_description"] ?: answer["error"]}")
            }
            val issued = answer["client_id"].orEmpty()
            if (known.isNotEmpty() && issued.isNotEmpty() && issued != known) throw LlmException("Ответ пришёл для другого приложения")
            val client = known.ifEmpty { issued }
            if (client.isEmpty() || client == "dynamic_agent_client") throw LlmException("ChatGPT не завершил регистрацию")
            val tokens = token("grant_type" to "authorization_code", "client_id" to client, "code" to answer["code"].orEmpty(),
                "code_verifier" to verifier, "redirect_uri" to back, "resource" to API)
            val claims = verified(tokens.optString("id_token"))
            val audience = claims.optJSONArray("aud")?.let { a -> (0 until a.length()).map(a::getString) } ?: listOf(claims.optString("aud"))
            if (claims.optString("nonce") != nonce || client !in audience || claims.optString("iss").trimEnd('/') != "https://auth.openai.com" ||
                claims.optLong("exp") * 1000 < System.currentTimeMillis()) throw LlmException("Вход не прошёл проверку")
            val who = before.optString("sub")
            if (known.isNotEmpty() && who.isNotEmpty() && who != claims.optString("sub")) throw LlmException("Это другой аккаунт ChatGPT")
            saved = saved.put("client", client).put("sub", claims.optString("sub")).put("email", claims.optString("email"))
            if (USE !in tokens.optString("scope").split(' ')) throw LlmException("ChatGPT не разрешил использовать план")
            keep(tokens)
        }
    }

    private suspend fun wait(server: ServerSocket): Map<String, String> {
        server.soTimeout = 1000
        val until = System.currentTimeMillis() + 10 * 60_000
        while (System.currentTimeMillis() < until) {
            currentContext()
            val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
            val path = socket.use {
                it.soTimeout = 5000
                val line = try { it.getInputStream().bufferedReader().readLine().orEmpty() } catch (_: SocketTimeoutException) { "" }
                val page = "<meta charset=utf-8><meta name=viewport content='width=device-width'><body style='font:20px sans-serif;padding:2em'>Готово. Вернитесь в приложение «Рая»."
                try { it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n$page".toByteArray()) } catch (_: IOException) { }
                line.split(' ').getOrElse(1) { "" }
            }
            if (path.substringBefore('?') == CALLBACK) return query(path.substringAfter('?', ""))
        }
        throw LlmException("Вход не завершён за 10 минут")
    }

    private suspend fun currentContext() = kotlinx.coroutines.currentCoroutineContext().ensureActive()

    /** Ends the session at OpenAI too; the registration stays, so that the next sign-in is one tap. */
    suspend fun signOut() = withContext(Dispatchers.IO) {
        val now = saved
        val refresh = now.optString("refresh")
        saved = now.apply { listOf("access", "refresh", "id", "until").forEach { remove(it) } }
        if (refresh.isNotEmpty()) try {
            val end = JSONObject(read(URL("https://auth.openai.com/.well-known/openid-configuration"))).getString("revocation_endpoint")
            post(end, listOf("token" to refresh, "token_type_hint" to "refresh_token", "client_id" to now.optString("client")))
        } catch (_: IOException) { throw LlmException("На телефоне вы вышли, но OpenAI не ответил. Отключите Raya в настройках ChatGPT") }
        catch (_: JSONException) { throw LlmException("На телефоне вы вышли, но OpenAI не ответил. Отключите Raya в настройках ChatGPT") }
    }

    /** A valid access token. A replaced refresh token must not be lost, so a renewal is always finished. */
    suspend fun access(renew: Boolean = false): String = lock.withLock {
        val now = saved
        val access = now.optString("access")
        if (access.isEmpty()) throw LlmException("Войдите в ChatGPT в настройках", Why.KEY)
        if (!renew && System.currentTimeMillis() < now.optLong("until") - 120_000) return@withLock access
        withContext(NonCancellable + Dispatchers.IO) {
            keep(token("grant_type" to "refresh_token", "client_id" to now.optString("client"), "refresh_token" to now.optString("refresh"), "resource" to API))
            saved.getString("access")
        }
    }

    private fun keep(tokens: JSONObject) {
        val now = saved.put("access", tokens.getString("access_token")).put("until", System.currentTimeMillis() + tokens.optLong("expires_in", 3600) * 1000)
        tokens.optString("refresh_token").ifEmpty { null }?.let { now.put("refresh", it) }
        tokens.optString("id_token").ifEmpty { null }?.let { now.put("id", it) }
        saved = now
    }

    private fun token(vararg fields: Pair<String, String>): JSONObject {
        val (code, text) = post("$AUTH/oauth/token", fields.toList())
        val json = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
        if (code in 200..299) return json
        val error = json.optString("error").ifEmpty { json.optJSONObject("error")?.optString("code").orEmpty() }
        if (fields.first().second == "refresh_token" && error in GONE) {
            saved = saved.apply { listOf("access", "refresh", "until").forEach { remove(it) } }
            throw LlmException("Вход в ChatGPT устарел, войдите снова в настройках", Why.KEY)
        }
        throw LlmException("ChatGPT не ответил на вход ($code)")
    }

    /** The claims of an ID token signed by OpenAI. */
    private fun verified(jwt: String): JSONObject {
        val parts = jwt.split('.')
        if (parts.size != 3) throw LlmException("ChatGPT не сообщил, кто вошёл")
        val decode = Base64.getUrlDecoder()
        val head = JSONObject(String(decode.decode(parts[0])))
        if (head.optString("alg") != "RS256") throw LlmException("Вход не прошёл проверку")
        val keys = JSONObject(read(URL(JSONObject(read(URL("https://auth.openai.com/.well-known/openid-configuration"))).getString("jwks_uri")))).getJSONArray("keys")
        val key = (0 until keys.length()).map(keys::getJSONObject).firstOrNull { it.optString("kid") == head.optString("kid") } ?: throw LlmException("Вход не прошёл проверку")
        val public = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(BigInteger(1, decode.decode(key.getString("n"))), BigInteger(1, decode.decode(key.getString("e")))))
        val good = Signature.getInstance("SHA256withRSA").run { initVerify(public); update("${parts[0]}.${parts[1]}".toByteArray()); verify(decode.decode(parts[2])) }
        if (!good) throw LlmException("Вход не прошёл проверку")
        return JSONObject(String(decode.decode(parts[1])))
    }

    private fun read(url: URL): String = (url.openConnection() as HttpURLConnection).run {
        connectTimeout = 10_000; readTimeout = 20_000
        try { inputStream.bufferedReader().use { it.readText() } } finally { disconnect() }
    }

    private fun post(url: String, fields: List<Pair<String, String>>): Pair<Int, String> = (URL(url).openConnection() as HttpURLConnection).run {
        connectTimeout = 10_000; readTimeout = 20_000
        requestMethod = "POST"; doOutput = true
        setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        try {
            outputStream.use { it.write(form(fields).toByteArray()) }
            val code = responseCode
            code to ((if (code < 400) inputStream else errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally { disconnect() }
    }

    companion object {
        const val API = "https://api.openai.com/v1"
        /** Where the owner sees and limits what the app spends. */
        const val USAGE = "https://chatgpt.com/settings/usage"
        private const val AUTH = "https://auth.openai.com/api/accounts"
        private const val CALLBACK = "/auth/callback"
        private const val PORT = 1455
        private const val USE = "chatgpt.tokens.use.direct"
        private val GONE = setOf("invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired", "refresh_token_invalidated", "refresh_token_reused")
        /** One for all: a refresh token may be used only once. */
        private val lock = Mutex()

        private fun url64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        private fun secret() = url64(ByteArray(48).also(SecureRandom()::nextBytes))
        private fun form(fields: List<Pair<String, String>>) = fields.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8").replace("+", "%20") }
        internal fun query(text: String): Map<String, String> = text.split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
    }
}

/** The same talk as [LlmClient], in the only form that the plan takes: the Responses API, streamed and stored nowhere. */
class PlanClient(private val plan: ChatGptPlan, private val model: String, private val thinking: String = "low", private val deep: Boolean = false) : Model {
    override suspend fun reply(messages: List<JSONObject>, tools: JSONArray?, onText: suspend (String) -> Unit): StreamedReply {
        val name = model.ifBlank { first() }
        while (true) {
            val effort = Responses.effort(thinking) { "$name/$it" in refused || it == "none" && Responses.alwaysThinks(name) }
            try { return ask(Responses.request(name, messages, tools, SEARCH !in refused, effort, if (deep) "medium" else "low"), onText) } catch (e: PlanException) {
                Log.w("ChatGptPlan", "refused: ${e.message}")
                val why = e.message.orEmpty()
                // Not every model can think as briefly as asked, and not every account may search. It is remembered, not asked each time.
                val news = e.code in 400..403 && when {
                    "web_search" in why && "effort" !in why -> refused.add(SEARCH)
                    // «Unsupported value: 'none' is not supported with the … model»: the reason is not always named.
                    effort != null && e.code == 400 -> refused.add("$name/$effort")
                    else -> false
                }
                if (!news) { if (model.isBlank()) offered = null; throw e }
            }
        }
    }

    /** The model for a talk aloud, where a quick answer matters most. Asking for the list before every question would only cost time. */
    private suspend fun first(): String {
        val names = offered?.takeIf { it.first == plan.email }?.second ?: models()
        return (if (deep) Responses.clever(names) else Responses.quick(names)) ?: throw LlmException("План ChatGPT не предложил ни одной модели")
    }

    /** While the question is still being spoken: a fresh token, the model's name and an open connection. */
    override suspend fun warm() { models() }

    private companion object {
        const val SEARCH = "web_search"
        val refused: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        /** Whose plan it is and the models of it. */
        @Volatile var offered: Pair<String, List<String>>? = null
    }

    private suspend fun ask(body: JSONObject, onText: suspend (String) -> Unit) = signed { key ->
        val asked = SystemClock.elapsedRealtime()
        LlmClient.request("${ChatGptPlan.API}/responses", key, body, this::explain) { connection ->
            val reply = StreamedReply()
            var first = true
            var done = false
            connection.inputStream.bufferedReader().use { reader ->
                while (!done) {
                    val line = reader.readLine() ?: break
                    currentCoroutineContextActive()
                    if (!line.startsWith("data:")) continue
                    val event = try { JSONObject(line.substring(5).trim()) } catch (_: JSONException) { continue }
                    when (event.optString("type")) {
                        "response.completed" -> done = true
                        "response.incomplete" -> throw LlmException("Ответ ChatGPT оборвался")
                        "response.failed" -> throw explain(200, event.getJSONObject("response").toString())
                        "error" -> throw explain(200, event.toString())
                        else -> Responses.chunk(event)?.let { val text = reply.accept(it)
                            if (text.isNotEmpty()) {
                                if (first) { first = false; Log.i("ChatGptPlan", "first words after ${SystemClock.elapsedRealtime() - asked} ms") }
                                onText(text)
                            }
                        }
                    }
                }
            }
            if (!done) throw LlmException("Ответ ChatGPT оборвался")
            reply
        }
    }

    private suspend fun currentCoroutineContextActive() = kotlinx.coroutines.currentCoroutineContext().ensureActive()

    override suspend fun models(): List<String> = signed { key ->
        LlmClient.request("${ChatGptPlan.API}/models", key, null, this::explain) { connection ->
            val list = JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).getJSONArray("models")
            (0 until list.length()).map(list::getJSONObject).filter { it.optString("visibility") == "list" }.map { it.getString("slug") }
        }
    }.also { names -> if (names.isNotEmpty()) offered = plan.email to names }

    /** A token may be withdrawn before its time: it is renewed once. */
    private suspend fun <T> signed(call: suspend (String) -> T): T =
        try { call(plan.access()) } catch (e: PlanException) { if (e.code != 401) throw e; call(plan.access(renew = true)) }

    private class PlanException(val code: Int, message: String, why: Why) : LlmException(message, why)

    private fun explain(code: Int, body: String): LlmException {
        val json = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
        val error = json.optJSONObject("error") ?: json
        return PlanException(code, when (error.optString("code")) {
            "subscription_sharing_usage_limit_exceeded" -> "Лимит плана ChatGPT для «Раи» исчерпан. Его видно в настройках ChatGPT, раздел «Использование»"
            "subscription_sharing_user_not_eligible" -> "ChatGPT не даёт использовать ваш план в «Рае». Проверьте раздел «Использование» в его настройках"
            "subscription_sharing_usage_unavailable", "subscription_sharing_user_unavailable" -> "ChatGPT сейчас недоступен, попробуйте позже"
            else -> "ChatGPT ответил ошибкой $code: " + error.optString("message").ifEmpty { json.optString("detail") }.take(200)
        }, when (error.optString("code")) {
            "subscription_sharing_usage_limit_exceeded" -> Why.LIMIT
            "subscription_sharing_user_not_eligible" -> Why.KEY
            "subscription_sharing_usage_unavailable", "subscription_sharing_user_unavailable" -> Why.BUSY
            else -> LlmException.why(code, error.optString("code") + " " + error.optString("message"))
        })
    }
}

/** Between the chat form, in which the talk is kept, and the Responses form. */
object Responses {
    private const val GROUP = "ochki"
    private const val ITEM = "openai_item"
    private const val SEARCH = "web_search"

    /** The wanted length of thinking, or the next one up that the model has not refused; null leaves it to the model. */
    fun effort(wanted: String, refused: (String) -> Boolean): String? = (listOf(wanted, "low").distinct()).firstOrNull { !refused(it) }

    /** By OpenAI's documentation Astra and Sol refuse to answer without thinking, Terra and Luna do not. */
    fun alwaysThinks(model: String) = "astra" in model || "sol" in model

    /** Sol thinks well and does not take as long as Astra. */
    fun clever(models: List<String>): String? = listOf("sol", "astra").firstNotNullOfOrNull { kind -> models.firstOrNull { kind in it } } ?: models.firstOrNull()
    fun light(model: String) = listOf("terra", "luna", "mini").any { it in model }

    /** Terra is the fast one with clear, natural language and good eyes; the list itself begins with the slowest. */
    fun quick(models: List<String>): String? = listOf("terra", "luna", "mini").firstNotNullOfOrNull { kind -> models.firstOrNull { kind in it } } ?: models.firstOrNull()

    fun request(model: String, messages: List<JSONObject>, tools: JSONArray?, ownSearch: Boolean = true, effort: String? = "low", search: String = "low"): JSONObject {
        val input = JSONArray()
        val orders = StringBuilder()
        for (m in messages) when (m.getString("role")) {
            "system" -> orders.append(if (orders.isEmpty()) "" else "\n\n").append(m.getString("content"))
            "tool" -> input.put(JSONObject().put("type", "function_call_output").put("call_id", m.getString("tool_call_id")).put("output", m.getString("content")))
            "assistant" -> {
                if (m.optString("content").isNotEmpty()) input.put(JSONObject().put("role", "assistant").put("content", m.getString("content")))
                m.optJSONArray("tool_calls")?.let { calls ->
                    for (i in 0 until calls.length()) {
                        val c = calls.getJSONObject(i)
                        val f = c.getJSONObject("function")
                        input.put(c.optJSONObject("extra_content")?.optJSONObject(ITEM)
                            ?: JSONObject().put("type", "function_call").put("call_id", c.getString("id")).put("name", f.getString("name")).put("arguments", f.getString("arguments")))
                    }
                }
            }
            else -> input.put(JSONObject().put("role", "user").put("content", content(m.get("content"))))
        }
        val body = JSONObject().put("model", model).put("instructions", orders.toString()).put("input", input).put("store", false).put("stream", true)
        if (effort != null) body.put("reasoning", JSONObject().put("effort", effort))
        if (tools != null && tools.length() > 0) {
            val list = JSONArray()
            for (i in 0 until tools.length()) {
                val f = tools.getJSONObject(i).getJSONObject("function")
                if (!ownSearch || f.getString("name") != SEARCH) list.put(JSONObject(f.toString()).put("type", "function"))
            }
            // The plan takes functions only in a group.
            val all = JSONArray().put(JSONObject().put("type", "namespace").put("name", GROUP).put("description", "Возможности очков и телефона.").put("tools", list))
            if (ownSearch) all.put(JSONObject().put("type", SEARCH).put("search_context_size", search))
            body.put("tools", all)
        }
        return body
    }

    private fun content(c: Any): Any {
        if (c !is JSONArray) return c
        val out = JSONArray()
        for (i in 0 until c.length()) {
            val part = c.getJSONObject(i)
            out.put(if (part.getString("type") == "image_url") JSONObject().put("type", "input_image").put("image_url", part.getJSONObject("image_url").getString("url"))
            else JSONObject().put("type", "input_text").put("text", part.getString("text")))
        }
        return out
    }

    /** One event as a chunk for [StreamedReply], null when it brings nothing for the answer. */
    fun chunk(event: JSONObject): JSONObject? {
        val delta = when (event.optString("type")) {
            "response.output_text.delta" -> JSONObject().put("content", event.getString("delta"))
            "response.output_item.done" -> {
                val item = event.getJSONObject("item")
                if (item.optString("type") != "function_call") return null
                val name = item.getString("name").removePrefix("$GROUP.").removePrefix("${GROUP}__")
                JSONObject().put("tool_calls", JSONArray().put(JSONObject().put("id", item.getString("call_id")).put("extra_content", JSONObject().put(ITEM, item))
                    .put("function", JSONObject().put("name", name).put("arguments", item.optString("arguments")))))
            }
            else -> return null
        }
        return JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", delta)))
    }
}
