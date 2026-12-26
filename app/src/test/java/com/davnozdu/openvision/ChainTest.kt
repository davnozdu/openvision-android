package com.davnozdu.openvision

import com.davnozdu.openvision.llm.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ChainTest {
    private var time = 0L
    private var kept = ""
    private val health = Health({ kept }, { kept = it }, { time })
    private val question = listOf(JSONObject().put("role", "user").put("content", "Почему небо синее?"))

    private class Fake(var act: suspend () -> String) : Model {
        var asked = 0
        override suspend fun reply(messages: List<JSONObject>, tools: JSONArray?, onText: suspend (String) -> Unit): StreamedReply {
            asked++
            val text = act()
            onText(text)
            return StreamedReply().apply { accept(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", text))))) }
        }
        override suspend fun models() = emptyList<String>()
    }

    private fun chain(vararg links: Pair<String, Model>) = Chain(links.map { Chain.Link(it.first, it.second) }, health)
    private fun Chain.ask() = runBlocking { reply(question, null) {}.content }

    @Test fun theNextOneAnswersAndTheChoiceIsRemembered() {
        val gpt = Fake { throw LlmException("Лимит исчерпан", Why.LIMIT) }
        val gemini = Fake { "Рассеяние." }
        val chain = chain("chatgpt" to gpt, "gemini" to gemini)
        assertEquals("Рассеяние.", chain.ask())
        assertEquals("Рассеяние.", chain.ask())
        // Asked once only; the second question went straight to the spare one.
        assertEquals(1, gpt.asked)
        assertEquals("Лимит исчерпан", health.rest("chatgpt")?.why)
        // Later it is looked at after an answer, and when it is well it answers again.
        gpt.act = { "Из-за воздуха." }
        time += 21 * 60_000
        assertEquals("Рассеяние.", chain.ask())
        for (i in 0 until 100) { if (health.rest("chatgpt") == null) break; Thread.sleep(10) }
        assertEquals("Из-за воздуха.", chain.ask())
    }

    @Test fun withoutANetworkNobodyIsBlamed() {
        val chain = chain("chatgpt" to Fake { throw IOException("no network") }, "gemini" to Fake { throw IOException("no network either") })
        try { chain.ask(); fail() } catch (e: IOException) { assertEquals("no network", e.message) }
        assertEquals("", kept)
    }

    @Test fun aConnectionThatBrokeAtOnceIsTriedOnceMore() {
        var times = 0
        val gpt = Fake { if (++times == 1) throw IOException("unexpected end of stream"); "Рассеяние." }
        assertEquals("Рассеяние.", chain("chatgpt" to gpt).ask())
        assertEquals(2, gpt.asked)
        // A refusal is a refusal.
        val refuses = Fake { throw LlmException("нет") }
        try { chain("chatgpt" to refuses).ask(); fail() } catch (_: LlmException) { }
        assertEquals(1, refuses.asked)
    }

    @Test fun halfAnAnswerIsNotBegunAnew() {
        val spare = Fake { "другой ответ" }
        val broken = object : Model {
            override suspend fun reply(messages: List<JSONObject>, tools: JSONArray?, onText: suspend (String) -> Unit): StreamedReply { onText("Небо"); throw LlmException("оборвалось") }
            override suspend fun models() = emptyList<String>()
        }
        try { chain("chatgpt" to broken, "gemini" to spare).ask(); fail() } catch (_: LlmException) { }
        assertEquals(0, spare.asked)
    }

    @Test fun theSilentOneIsLeftBehind() {
        val began = System.currentTimeMillis()
        assertEquals("тут", chain("chatgpt" to Fake { delay(60_000); "" }, "gemini" to Fake { "тут" }).ask())
        assertTrue(System.currentTimeMillis() - began < Chain.PATIENCE_MS + 2000)
        assertNotNull(health.rest("chatgpt"))
    }

    @Test fun reasons() {
        assertEquals(Why.LIMIT, LlmException.why(429, ""))
        assertEquals(Why.LIMIT, LlmException.why(400, "Your credit balance is too low"))
        assertEquals(Why.KEY, LlmException.why(401, ""))
        assertEquals(Why.BUSY, LlmException.why(503, ""))
        assertEquals(Why.OTHER, LlmException.why(400, "bad schema"))
    }

    @Test fun callsOfAnotherServiceFitGemini() {
        val call = JSONObject().put("role", "assistant").put("tool_calls", JSONArray().put(JSONObject().put("id", "1").put("extra_content", JSONObject().put("openai_item", JSONObject()))))
        val forGemini = Chain.fit(listOf(call), "gemini")[0].getJSONArray("tool_calls").getJSONObject(0).getJSONObject("extra_content")
        assertFalse(forGemini.has("openai_item")); assertTrue(forGemini.has("google"))
        assertFalse(Chain.fit(listOf(call), "claude")[0].getJSONArray("tool_calls").getJSONObject(0).has("extra_content"))
        assertSame(call, Chain.fit(listOf(call), "chatgpt")[0])
    }
}
