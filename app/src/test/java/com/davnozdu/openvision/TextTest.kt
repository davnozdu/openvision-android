package com.davnozdu.openvision

import com.davnozdu.openvision.text.AssistantName
import com.davnozdu.openvision.text.SentenceSplitter
import com.davnozdu.openvision.text.SpeechText
import com.davnozdu.openvision.text.VoiceCommand
import com.davnozdu.openvision.text.WakePhrase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextTest {
    private val wake = WakePhrase(WakePhrase.DEFAULT)

    @Test fun wakePhraseIsCutOff() {
        assertEquals("Что я вижу?", wake.strip("Окей, очки, что я вижу?"))
        assertEquals("Включи камеру!", wake.strip("Привет, очки! Включи камеру!"))
        assertEquals("", wake.strip("Окей, очки."))
        assertEquals("Который час?", wake.strip("Ну, OK, очки. Который час?"))
    }

    @Test fun wakePhraseForgivesSmallErrorsOnly() {
        assertEquals("Стоп", wake.strip("Окей, очкы, стоп"))
        assertNull(wake.strip("Где мои очки?"))
        assertNull(wake.strip("Окей, хорошо, пойдём"))
        assertEquals("Что это?", wake.strip("Окей, Рая, что это?"))
        assertEquals("Переведи вывеску.", wake.strip("Рая, переведи вывеску."))
        assertNull(wake.strip("Мы купили это в раю"))
        assertNull(wake.strip("Я сказал ему окей, очки остались дома"))
    }

    @Test fun anotherAssistantByName() {
        assertEquals(AssistantName.GEMINI, AssistantName.of("Позови Джимине."))
        assertEquals(AssistantName.CHATGPT, AssistantName.of("Чат ГПТ"))
        assertNull(AssistantName.of("Что такое джемини?"))
        assertNull(AssistantName.of("Открой чат с мамой"))
    }

    @Test fun commands() {
        assertEquals(VoiceCommand.STOP, VoiceCommand.of("Да, стоп."))
        assertEquals(VoiceCommand.STOP, VoiceCommand.of("Стоп, хватит."))
        assertEquals(VoiceCommand.STOP, VoiceCommand.of("Рая, стоп!"))
        assertEquals(VoiceCommand.END, VoiceCommand.of("Всё, спасибо."))
        assertEquals(VoiceCommand.END, VoiceCommand.of("До свидания"))
        assertNull(VoiceCommand.of("Спасибо, а какая завтра погода?"))
        assertNull(VoiceCommand.of("Где находится стоп-кран?"))
        assertEquals(VoiceCommand.CAMERA_ON, VoiceCommand.of("Включи камеру!"))
        assertEquals(VoiceCommand.CAMERA_OFF, VoiceCommand.of("Выключи, пожалуйста, камеру"))
        assertEquals(VoiceCommand.TRANSLATOR_ON, VoiceCommand.of("Включи переводчик."))
        assertEquals(VoiceCommand.TRANSLATOR_OFF, VoiceCommand.of("Окей, очки, выключи переводчика"))
        assertEquals(VoiceCommand.RECORD, VoiceCommand.of("Начни запись."))
        assertEquals(VoiceCommand.RECORD_STOP, VoiceCommand.of("Стоп, запись!"))
        assertEquals(VoiceCommand.MEETING_ON, VoiceCommand.of("Начни конспект встречи."))
        assertEquals(VoiceCommand.MEETING_OFF, VoiceCommand.of("Стоп, конспект."))
        assertNull(VoiceCommand.of("Не надо вести конспект"))
        assertNull(VoiceCommand.of("Какую камеру купить?"))
        assertEquals(VoiceCommand.LOUDER, VoiceCommand.of("Сделай погромче, пожалуйста"))
        assertEquals(VoiceCommand.QUIETER, VoiceCommand.of("Потише."))
        assertEquals(VoiceCommand.STOP, VoiceCommand.of("Тихо!"))
        assertNull(VoiceCommand.of("Кто поёт громче всех?"))
    }

    @Test fun sentencesComeAsSoonAsTheyEnd() {
        val s = SentenceSplitter()
        assertEquals(emptyList<String>(), s.feed("Это кофей"))
        assertEquals(emptyList<String>(), s.feed("ня."))
        assertEquals(listOf("Это кофейня."), s.feed(" Она откры"))
        assertEquals(listOf("Она открыта!"), s.feed("та!\nЗаходите"))
        assertEquals(listOf("Заходите"), s.finish())
    }

    @Test fun numbersAndInitialsDoNotEndASentence() {
        val s = SentenceSplitter()
        assertEquals(emptyList<String>(), s.feed("В 3.5 км дом А. С. Пушкина"))
        assertEquals(listOf("В 3.5 км дом А. С. Пушкина"), s.finish())
    }

    @Test fun endlessPhraseIsCutAtSpace() {
        val parts = SentenceSplitter(50).run { feed("слово ".repeat(30)) + finish() }
        assertEquals("слово ".repeat(30).trim(), parts.joinToString(" "))
        assertEquals(true, parts.all { it.length <= 50 })
    }

    @Test fun speechTextHasNoMarkupAndNoLatin() {
        assertEquals("Важно: смотрите сайт.", SpeechText.prepare("**Важно**: смотрите [сайт](https://a.b/c)."))
        assertEquals("минус 5 градусов", SpeechText.prepare("-5°C"))
        assertEquals("Сегодня дождь.", SpeechText.prepare("Сегодня дождь ([chmi.cz](https://www.chmi.cz/?utm_source=openai))."))
        assertEquals("в 21 30, цена 1500 евро", SpeechText.prepare("в 21:30, цена 1 500 €"))
        assertEquals("ю эс би", SpeechText.prepare("USB"))
        assertEquals(false, SpeechText.prepare("Starbucks и Prague Castle").any { it in 'a'..'z' })
    }
}
