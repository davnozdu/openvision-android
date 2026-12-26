package com.davnozdu.openvision

import com.davnozdu.openvision.text.BargeIn
import com.davnozdu.openvision.text.LocalCommand
import com.davnozdu.openvision.text.ModelAnswer
import com.davnozdu.openvision.text.PanelWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelTest {
    @Test fun theWindowShowsOnlyThisTalk() {
        val old = listOf(Line(true, "2+2."), Line(false, "4."))
        val w = PanelWords().apply { begin(old) }
        fun at(lines: List<Line>, live: String = "", listening: Boolean = true) = w.next(lines, live, listening, false).let { it.question to it.answer }
        assertEquals("" to "", at(old))
        assertEquals("Где находится" to "", at(old, "Где находится"))
        // The phone thinks what was meant: the words stay.
        assertEquals("Где находится" to "", at(old, "", false))
        val asked = old + Line(true, "Где находится Прага?")
        assertEquals("Где находится Прага?" to "", at(asked, "", false))
        val answered = asked + Line(false, "В Чехии.\n([Вики](https://a.b/c))")
        // Her own voice in the microphone is no question.
        assertEquals("Где находится Прага?" to "В Чехии.\n(Вики)", at(answered, "в чехии", false))
        assertEquals("А Брно" to "", at(answered, "А Брно"))
        // Another talk has begun meanwhile, and the old lines are gone.
        assertEquals("Привет" to "", at(listOf(Line(true, "Привет")), "", false))
    }

    @Test fun whereAmIAndWhereIsPrague() {
        fun place(phrase: String) = ModelAnswer.read("<start_function_call>call:device_info{\"query\":\"location\"}<end_function_call>", phrase).local
        for (p in listOf("Где я?", "Где мы сейчас?", "Где я нахожусь?", "Скажи мой адрес", "Какой это адрес?", "Что это за улица?", "Определи, где я")) assertEquals(p, LocalCommand.Place, place(p))
        for (p in listOf("Где находится Прага?", "Адрес больницы Мотол", "На какой улице находится музей?", "Где я оставил ключи?", "Где находится ближайшая аптека?")) assertNull(p, place(p))
    }

    @Test fun herOwnWordsAreNoQuestion() {
        val said = listOf("Верно?", "Поняла, больше так не сделаю. Скажите по-другому.")
        assertTrue(BargeIn.echo("Поняла больше?", said))
        assertFalse(BargeIn.echo("Открой календарь", said))
        // «Верно?» does not confirm itself, but the owner may say the same word a moment later.
        assertTrue(BargeIn.echo("Верно.", listOf("Открываю.", "Верно?"), 300))
        assertFalse(BargeIn.echo("Верно.", listOf("Открываю.", "Верно?"), 1500))
        assertFalse(BargeIn.echo("Да.", listOf("Открываю.", "Верно?"), 300))
        assertTrue(BargeIn.echo("Скажите по другому", said, 1500))
        assertFalse(BargeIn.echo("А в Брно?", listOf("Завтра в Праге дождь."), 1500))
        assertFalse(BargeIn.echo("Завтра утром", listOf("Завтра утром или вечером?")))
    }
}
