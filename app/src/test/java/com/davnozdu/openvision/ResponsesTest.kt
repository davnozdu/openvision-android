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
