package com.davnozdu.openvision.llm

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** Which AI services do not answer now, and when to look at them again. [save] keeps it over a restart. */
class Health(private val load: () -> String, private val save: (String) -> Unit, private val now: () -> Long = System::currentTimeMillis) {
    data class Rest(val until: Long, val why: String)

    @Synchronized private fun all(): Map<String, Rest> = load().lines().mapNotNull { line ->
        val part = line.split('\t')
        if (part.size == 3) part[0] to Rest(part[1].toLongOrNull() ?: return@mapNotNull null, part[2]) else null
    }.toMap()
    @Synchronized private fun put(all: Map<String, Rest>) = save(all.entries.joinToString("\n") { "${it.key}\t${it.value.until}\t${it.value.why.replace(Regex("\\s+"), " ").take(160)}" })

    /** It stays aside until it is seen to answer again, not only until the time is over. */
    fun rest(id: String): Rest? = all()[id]
    fun due(id: String) = rest(id)?.let { now() >= it.until } == true
    @Synchronized fun ill(id: String, forMs: Long, why: String) = put(all() + (id to Rest(now() + forMs, why)))
    @Synchronized fun well(id: String) { val all = all(); if (id in all) put(all - id) }
}

/** Several AI services one after another: when the first refuses or is silent, the next one answers, and nothing is said about it.
 * The one that has refused is remembered and not asked with every question. It is looked at again right after a later answer, while the
 * phone and its network are awake anyway: no alarm and no wake-up of its own. */
class Chain(private val links: List<Link>, private val health: Health, private val patienceMs: Long = PATIENCE_MS, private val log: (String) -> Unit = {}) : Model {
    class Link(val id: String, val model: Model)
    private class Slow : IOException("ИИ долго молчит")

    private fun order() = links.sortedBy { if (health.rest(it.id) == null) 0 else 1 }

    override suspend fun warm() { order().firstOrNull()?.model?.warm() }
    override suspend fun models(): List<String> = links.firstOrNull()?.model?.models().orEmpty()

    override suspend fun reply(messages: List<JSONObject>, tools: JSONArray?, onText: suspend (String) -> Unit): StreamedReply {
        val order = order()
        var first: Exception? = null
        var got: StreamedReply? = null
        val refused = mutableListOf<Pair<String, Exception>>()
        for ((i, link) in order.withIndex()) {
            var spoke = false
            suspend fun once(): Exception? = try {
                val patience = if (i == order.lastIndex) null else if (messages.any { it.opt("content") is JSONArray }) maxOf(SEEING_MS, patienceMs) else patienceMs
                val reply = within(patience, { sign -> link.model.reply(fit(messages, link.id), tools) { spoke = true; sign(); onText(it) } })
                // Only now is it known that the network is there and the fault was theirs.
                for ((id, e) in refused) pause(id, e)
                health.well(link.id)
                if (i > 0 || refused.isNotEmpty()) log("${link.id} has answered")
                lookAgain(link.id)
                got = reply
                null
            } catch (e: CancellationException) { throw e } catch (e: IOException) { e } catch (e: JSONException) { e }
            val began = System.nanoTime()
            var trouble = once()
            // Wi-Fi gave way to the mobile network, or the server closed an old connection: at once the same again.
            if (trouble != null && !spoke && trouble !is LlmException && trouble !is Slow && trouble is IOException && System.nanoTime() - began < HASTE_NS) {
                log("${link.id}: ${trouble.message}, once more")
                delay(300)
                trouble = once()
            }
            if (trouble == null) return got!!
            log("${link.id}: ${trouble.message}")
            // Half of an answer has been spoken already: another one from the beginning would only confuse.
            if (spoke) throw trouble
            refused += link.id to trouble
            // The owner's first choice is what the complaint is about, not the last straw.
            if (first == null || link.id == links.first().id) first = trouble
        }
        throw first ?: LlmException("Не выбран ИИ")
    }

    private fun pause(id: String, e: Exception) {
        val why = (e as? LlmException)?.why
        val ms = when {
            why == Why.LIMIT -> if (Regex("per ?minute", RegexOption.IGNORE_CASE).containsMatchIn(e.message.orEmpty())) MINUTE else 20 * MINUTE
            why == Why.KEY -> 60 * MINUTE
            why == Why.BUSY || e !is LlmException -> 3 * MINUTE
            // Something about this very question.
            else -> return
        }
        health.ill(id, ms, e.message ?: "Нет ответа")
    }

    /** Those before the one that has answered may be well again: one short question, seldom. */
    private fun lookAgain(answered: String) {
        for (link in links.takeWhile { it.id != answered }) {
            if (!health.due(link.id)) continue
            val before = health.rest(link.id) ?: continue
            // Not twice at once.
            health.ill(link.id, MINUTE, before.why)
            aside.launch {
                try {
                    withTimeoutOrNull(15_000) { link.model.reply(listOf(ask("system", "Ответь одним словом."), ask("user", "Ты здесь?")), null) {} } ?: throw Slow()
                    health.well(link.id)
                    log("${link.id} is back")
                } catch (e: IOException) { log("${link.id} still: ${e.message}"); pause(link.id, e) } catch (_: JSONException) { }
            }
        }
    }

    private fun ask(role: String, text: String) = JSONObject().put("role", role).put("content", text)

    /** [patience]: until the first sign of an answer. The silent one is left behind at once, its socket closes by itself. */
    private suspend fun <T> within(patience: Long?, work: suspend (sign: () -> Unit) -> T): T {
        val sign = CompletableDeferred<Unit>()
        val job = aside.async { work { sign.complete(Unit) } }
        job.invokeOnCompletion { sign.complete(Unit) }
        try {
            if (patience != null && withTimeoutOrNull(patience) { sign.await() } == null) throw Slow()
            return job.await()
        } finally { job.cancel() }
    }

    companion object {
        const val PATIENCE_MS = 7_000L
        /** The clever one thinks before its first word. */
        const val DEEP_MS = 45_000L
        const val SEEING_MS = 15_000L
        private const val MINUTE = 60_000L
        private const val HASTE_NS = 2_000_000_000L
        private val aside = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** The marks that one service leaves on its calls are not understood by another. */
        internal fun fit(messages: List<JSONObject>, id: String): List<JSONObject> = messages.map { m ->
            if (!m.has("tool_calls") || id == "chatgpt") return@map m
            JSONObject(m.toString()).also { copy ->
                val calls = copy.getJSONArray("tool_calls")
                for (i in 0 until calls.length()) {
                    val call = calls.getJSONObject(i)
                    val google = call.optJSONObject("extra_content")?.optJSONObject("google")
                    call.remove("extra_content")
                    // Gemini refuses a call without its signature; for calls of others it has this word.
                    if (id == "gemini") call.put("extra_content", JSONObject().put("google", google ?: JSONObject().put("thought_signature", "skip_thought_signature_validator")))
                }
            }
        }
    }
}
