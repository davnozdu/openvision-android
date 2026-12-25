package com.davnozdu.openvision

import com.davnozdu.openvision.llm.StreamedReply
import com.davnozdu.openvision.speech.UtteranceAssembler
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class StreamsTest {
    private fun commit(vararg words: String) = """[{"type":"eou","at":1,"p":0.9},{"type":"commit","words":[""" +
        words.joinToString(",") { """{"text":"$it","start":0,"end":1}""" } + """]},{"type":"partial","open":[],"tail":[]}]"""

    @Test fun utteranceEndsAfterAPause() {
        val a = UtteranceAssembler(700)
        assertNull(a.accept(commit("Окей,", "очки."), 100))
        assertEquals("Окей, очки.", a.live)
        repeat(6) { assertNull(a.accept(null, 100)) }
        assertEquals("Окей, очки.", a.accept(null, 100))
        assertEquals("", a.live)
        repeat(20) { assertNull(a.accept(null, 100)) }
    }

    @Test fun speechThatGoesOnIsOneUtterance() {
        val a = UtteranceAssembler(700)
        a.accept(commit("Окей,", "очки."), 100)
        repeat(4) { a.accept(null, 100) }
        assertNull(a.accept("""[{"type":"partial","open":[{"text":"Что"}],"tail":[{"text":"это"}]}]""", 100))
        assertEquals("Окей, очки. Что это", a.live)
        repeat(9) { assertNull(a.accept(null, 100)) }
        a.accept(commit("Что", "это?"), 100)
        repeat(6) { assertNull(a.accept(null, 100)) }
        assertEquals("Окей, очки. Что это?", a.accept(null, 100))
    }

    @Test fun historySurvivesTheFile() {
        val all = listOf(Conversation(5, listOf(Line(true, "Что \"это\"?"), Line(false, "Кофейня.\nОткрыта.", listOf("1.jpg", "content://media/2")))), Conversation(1, emptyList()))
        assertEquals(all, History.parse(History.format(all)))
    }

    private fun chunk(delta: String) = JSONObject("""{"choices":[{"delta":$delta}]}""")

    @Test fun textArrivesInPieces() {
        val r = StreamedReply()
        assertEquals("", r.accept(chunk("""{"role":"assistant","content":null}""")))
        assertEquals("При", r.accept(chunk("""{"content":"При"}""")))
        assertEquals("вет", r.accept(chunk("""{"content":"вет"}""")))
        assertEquals("", r.accept(JSONObject("""{"choices":[],"usage":{}}""")))
        assertEquals("Привет", r.content)
        assertFalse(r.message().has("tool_calls"))
    }

    @Test fun openAiCallInPieces() {
        val r = StreamedReply()
        r.accept(chunk("""{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"take_photo","arguments":""}}]}"""))
        r.accept(chunk("""{"tool_calls":[{"index":0,"function":{"arguments":"{\"sa"}}]}"""))
        r.accept(chunk("""{"tool_calls":[{"index":0,"function":{"arguments":"ve\":true}"}}]}"""))
        val call = r.toolCalls().single()
        assertEquals("c1", call.id)
        assertEquals("take_photo", call.name)
        assertEquals(true, call.arguments.getBoolean("save"))
    }

    @Test fun geminiCallKeepsItsSignature() {
        val r = StreamedReply()
        r.accept(chunk("""{"tool_calls":[{"id":"g1","type":"function","function":{"name":"take_photo","arguments":"{}"},"extra_content":{"google":{"thought_signature":"abc"}}}]}"""))
        val sent = r.message().getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("abc", sent.getJSONObject("extra_content").getJSONObject("google").getString("thought_signature"))
        assertFalse(sent.has("index"))
    }

    @Test fun callWithoutArgumentsIsValidJson() {
        val r = StreamedReply()
        r.accept(chunk("""{"tool_calls":[{"index":0,"function":{"name":"take_photo"}}]}"""))
        val sent = r.message().getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("call_0", sent.getString("id"))
        assertEquals("{}", sent.getJSONObject("function").getString("arguments"))
    }

    /** A connection that broke off in the middle of an order: nothing may be carried out. */
    @Test fun brokenCallIsNotCarriedOut() {
        fun reply(arguments: String, reason: String? = null) = StreamedReply().apply {
            accept(JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("finish_reason", reason ?: JSONObject.NULL).put("delta", JSONObject().put("tool_calls", org.json.JSONArray()
                .put(JSONObject().put("index", 0).put("id", "a").put("function", JSONObject().put("name", "take_photo").put("arguments", arguments))))))))
        }
        fun refused(what: () -> Unit) = try { what(); false } catch (_: com.davnozdu.openvision.llm.LlmException) { true }
        assertEquals(true, refused { reply("{\"sa").toolCalls() })
        assertEquals(true, refused { reply("{\"sa").message() })
        assertEquals(true, refused { reply("{}").check(closed = false) })
        assertEquals(true, refused { reply("{}", "length").check(closed = true) })
        assertEquals(false, refused { reply("{}").check(closed = true) })
        assertEquals(false, refused { reply("", "tool_calls").apply { check(closed = false) }.toolCalls() })
        assertEquals(false, refused { StreamedReply().check(closed = false) })
    }
}
