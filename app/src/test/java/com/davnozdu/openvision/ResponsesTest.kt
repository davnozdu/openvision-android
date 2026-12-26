package com.davnozdu.openvision

import com.davnozdu.openvision.llm.Responses
import com.davnozdu.openvision.llm.StreamedReply
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ResponsesTest {
    private val tools = JSONArray("""[{"type":"function","function":{"name":"look","description":"d","parameters":{"type":"object"}}}]""")

    @Test fun talkInTheFormOfThePlan() {
        val body = Responses.request("m", listOf(
            JSONObject().put("role", "system").put("content", "правила"),
            JSONObject("""{"role":"user","content":[{"type":"text","text":"что это"},{"type":"image_url","image_url":{"url":"data:x"}}]}""")), tools)
        assertEquals("правила", body.getString("instructions"))
        assertFalse(body.getBoolean("store"))
        val content = body.getJSONArray("input").getJSONObject(0).getJSONArray("content")
        assertEquals("input_text", content.getJSONObject(0).getString("type"))
        assertEquals("data:x", content.getJSONObject(1).getString("image_url"))
        val group = body.getJSONArray("tools").getJSONObject(0)
        assertEquals("namespace", group.getString("type"))
        assertEquals("look", group.getJSONArray("tools").getJSONObject(0).getString("name"))
    }

    @Test fun chatGptSearchesItself() {
        val both = JSONArray("""[{"type":"function","function":{"name":"web_search"}},{"type":"function","function":{"name":"look"}}]""")
        val own = Responses.request("m", emptyList(), both).getJSONArray("tools")
        assertEquals("web_search", own.getJSONObject(1).getString("type"))
        assertEquals(1, own.getJSONObject(0).getJSONArray("tools").length())
        val ours = Responses.request("m", emptyList(), both, ownSearch = false).getJSONArray("tools")
        assertEquals(1, ours.length())
        assertEquals(2, ours.getJSONObject(0).getJSONArray("tools").length())
    }

    @Test fun thinksAsBrieflyAsTheModelCan() {
        assertEquals("none", Responses.effort("none") { false })
        assertEquals("low", Responses.effort("none") { it == "none" })
        assertEquals(null, Responses.effort("none") { true })
        assertEquals(false, Responses.request("m", emptyList(), null, effort = null).has("reasoning"))
    }

    @Test fun picksTheQuickModel() {
        assertEquals("gpt-6.1-terra", Responses.quick(listOf("gpt-6.3-astra", "gpt-6.2-sol", "gpt-6.1-terra", "gpt-6-luna")))
        assertEquals("gpt-6.3-astra", Responses.quick(listOf("gpt-6.3-astra", "gpt-6.2-sol")))
        assertEquals(null, Responses.quick(emptyList()))
        assertEquals("gpt-6.2-sol", Responses.clever(listOf("gpt-6.3-astra", "gpt-6.2-sol", "gpt-6.1-terra", "gpt-6-luna")))
        assertEquals(true, Responses.alwaysThinks("gpt-6.2-sol"))
        assertEquals(false, Responses.alwaysThinks("gpt-6.1-terra"))
    }

    @Test fun callComesBackAsItCame() {
        val item = JSONObject("""{"type":"function_call","call_id":"c1","namespace":"ochki","name":"look","arguments":"{\"a\":1}"}""")
        val reply = StreamedReply()
        assertEquals("Смотрю", reply.accept(Responses.chunk(JSONObject().put("type", "response.output_text.delta").put("delta", "Смотрю"))!!))
        reply.accept(Responses.chunk(JSONObject().put("type", "response.output_item.done").put("item", item))!!)
        val call = reply.toolCalls().single()
        assertEquals("look", call.name)
        assertEquals(1, call.arguments.getInt("a"))
        val input = Responses.request("m", listOf(reply.message(), JSONObject().put("role", "tool").put("tool_call_id", "c1").put("content", "ок")), null).getJSONArray("input")
        assertEquals("Смотрю", input.getJSONObject(0).getString("content"))
        assertEquals("ochki", input.getJSONObject(1).getString("namespace"))
        assertEquals("c1", input.getJSONObject(2).getString("call_id"))
        assertNull(Responses.chunk(JSONObject().put("type", "response.created")))
    }
}
