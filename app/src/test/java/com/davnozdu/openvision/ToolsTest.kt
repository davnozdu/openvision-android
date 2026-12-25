package com.davnozdu.openvision

import com.davnozdu.openvision.tools.Reminders
import com.davnozdu.openvision.tools.Tools
import com.davnozdu.openvision.tools.WebSearch
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class ToolsTest {
    private val now = LocalDateTime.of(2026, 12, 25, 18, 0)
    private fun moment(json: String) = Reminders.moment(JSONObject(json), now)

    @Test fun reminderTimes() {
        assertEquals(now.plusMinutes(10), moment("""{"in_minutes":10}"""))
        assertEquals(now.plusSeconds(30), moment("""{"in_minutes":0.5}"""))
        assertEquals(LocalDateTime.of(2026, 12, 26, 9, 0), moment("""{"at":"2026-12-26T09:00"}"""))
        assertEquals(LocalDateTime.of(2026, 12, 26, 9, 0), moment("""{"at":"2026-12-26T09:00:00Z"}"""))
    }

    @Test fun senselessTimesAreRefused() {
        for (args in listOf("{}", """{"in_minutes":-5}""", """{"at":"2026-12-25T17:00:00"}""", """{"at":"завтра"}""")) assertNull(args, moment(args))
    }

    @Test fun searchReplies() {
        assertEquals("Да.\n\nА\nб", WebSearch.found(JSONObject("""{"answer":"Да.","results":[{"title":"А","content":"б"}]}""")))
        assertEquals("А\nб\nв", WebSearch.found(JSONObject("""{"results":[{"title":"А","highlights":["б","в"]}]}""")))
        assertEquals("Ничего не найдено", WebSearch.found(JSONObject("""{"answer":null,"results":[]}""")))
        assertEquals("Столица", WebSearch.reference(JSONObject("""{"Answer":{"id":"x"},"AbstractText":"Столица"}""")))
        assertNull(WebSearch.reference(JSONObject("""{"Answer":"","RelatedTopics":[]}""")))
    }

    @Test fun toolListIsValid() = assertEquals(7, Tools.LIST.length())

    @Test fun notesSurviveTheFile() {
        val all = listOf(Note(2, "Встреча", "Итог", "раз\nдва"), Note(1, "Код", "12"))
        assertEquals(all, Notes.parse(Notes.format(all)))
    }
}
