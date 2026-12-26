package com.davnozdu.openvision

import com.davnozdu.openvision.tools.Device
import com.davnozdu.openvision.tools.Phone
import com.davnozdu.openvision.tools.Reminders
import com.davnozdu.openvision.tools.Tools
import com.davnozdu.openvision.tools.WebSearch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ToolsTest {
    private val now = LocalDateTime.of(2026, 12, 25, 18, 0)
    private fun moment(json: String) = Reminders.moment(JSONObject(json), now)

    @Test fun googlesAnswerAndItsSources() {
        val all = com.davnozdu.openvision.tools.GoogleSearch.Gathered()
        assertEquals("Завтра ", all.accept(JSONObject("""{"candidates":[{"content":{"parts":[{"text":"Завтра "}],"role":"model"}}]}""")))
        all.accept(JSONObject("""{"candidates":[{"content":{"parts":[{"text":"дождь."}]},"groundingMetadata":{"webSearchQueries":["погода Прага"],"groundingChunks":[{"web":{"uri":"https://a.b/c","title":"chmi.cz"}}]}}]}"""))
        val found = all.found()
        assertEquals("Завтра дождь.", found.text)
        assertEquals("\n([chmi.cz](https://a.b/c))\nВ Google: ([погода Прага](https://www.google.com/search?q=%D0%BF%D0%BE%D0%B3%D0%BE%D0%B4%D0%B0+%D0%9F%D1%80%D0%B0%D0%B3%D0%B0))", found.cited())
        val body = com.davnozdu.openvision.tools.GoogleSearch.body("коротко", listOf(true to "Привет", false to "Да?"), "Погода?")
        assertEquals("model", body.getJSONArray("contents").getJSONObject(1).getString("role"))
        assertEquals(3, body.getJSONArray("contents").length())
        for (q in listOf("Какая погода завтра?", "Курс евро", "Найди в интернете отзывы", "Последние новости", "Сколько стоит биткоин?")) assertTrue(q, com.davnozdu.openvision.text.Facts.web(q))
        for (q in listOf("Почему небо голубое?", "Расскажи анекдот", "Найди заметку про отпуск")) assertTrue(q, !com.davnozdu.openvision.text.Facts.web(q))
    }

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

    @Test fun callsOnlyAfterConsent() {
        assertEquals(4, JSONArray(Phone.LIST).length())
        assertEquals(5, JSONArray(Device.LIST).length())
        for (t in listOf("Да", "Да, звони.", "Ага, давай")) assertEquals(t, true, Phone.agrees(t))
        for (t in listOf("Нет", "Не звони", "Да нет, не надо", "А какая завтра погода?", "Да, но другому")) assertEquals(t, false, Phone.agrees(t))
        assertEquals("+420123456789", Phone.number("+420 123-456-789"))
        assertNull(Phone.number("*21*123456789#"))
    }

    @Test fun namedOutright() {
        assertEquals(true, Phone.asksToCall("Позвони маме"))
        assertEquals(false, Phone.asksToCall("Прочитай новые сообщения"))
        assertEquals(false, Phone.asksToCall("Не звони маме"))
        val mum = Phone.words("Позвони маме")
        assertEquals(true, Phone.names("Мама", mum))
        assertEquals(false, Phone.names("Мама Чехия", mum))
        assertEquals(false, Phone.names("Мария", mum))
        assertEquals(true, Phone.names("Мама Чехия", Phone.words("позвони мама Чехия")))
        assertEquals(true, Phone.names("Аня", Phone.words("набери Аню")))
        assertEquals(false, Phone.names("Александр", Phone.words("позвони Алексею")))
    }

    @Test fun codesStayOnThePhone() {
        assertEquals("Ваш код: [скрыто]. Никому не сообщайте", Phone.withoutCodes("Ваш код: 482913. Никому не сообщайте"))
        assertEquals(false, "482913" in Phone.withoutCodes("G-482913 is your Google verification code"))
        assertEquals("Буду в 18:30, дом 12", Phone.withoutCodes("Буду в 18:30, дом 12"))
    }

    @Test fun toolListIsValid() {
        val names = (0 until Tools.LIST.length()).map { Tools.LIST.getJSONObject(it).getJSONObject("function").getString("name") }
        assertEquals(9, names.distinct().size)
        assertTrue("calculate" in names && "web_search" in names)
    }

    @Test fun notesSurviveTheFile() {
        val all = listOf(Note(2, "Встреча", "Итог", "раз\nдва"), Note(1, "Код", "12"))
        assertEquals(all, Notes.parse(Notes.format(all)))
    }
}
