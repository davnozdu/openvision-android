package com.davnozdu.openvision

import com.davnozdu.openvision.text.AssistantName
import com.davnozdu.openvision.text.SentenceSplitter
import com.davnozdu.openvision.text.SpeechText
import com.davnozdu.openvision.text.Aloud
import com.davnozdu.openvision.text.BargeIn
import com.davnozdu.openvision.text.LocalCommand
import com.davnozdu.openvision.text.Matcher
import com.davnozdu.openvision.text.ModelAnswer
import com.davnozdu.openvision.text.Understood
import com.davnozdu.openvision.text.VoiceCommand
import com.davnozdu.openvision.text.WakePhrase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun simpleRequestsStayOnThePhone() {
        assertEquals(VoiceCommand.RECORD, VoiceCommand.of("Рая, сделай видео."))
        assertEquals(VoiceCommand.CAMERA_ON, VoiceCommand.of("Запусти камеру"))
        for (t in listOf("Сделай фото", "Рая, сделай, пожалуйста, фотографию.", "Сфотографируй", "Сфотографируй на память")) assertEquals(t, LocalCommand.Photo(), LocalCommand.of(t))
        assertEquals(LocalCommand.Photo(phone = true), LocalCommand.of("Сделай фото на телефон"))
        assertEquals(LocalCommand.Photo(phone = true), LocalCommand.of("Сфотографируй это камерой телефона"))
        assertEquals(LocalCommand.Photo(phone = false), LocalCommand.of("Рая, сделай фото через очки!"))
        assertNull(LocalCommand.of("Сфотографируй телефон"))
        for (t in listOf("Сколько времени?", "Который сейчас час?", "Скажи, сколько сейчас времени")) assertEquals(t, LocalCommand.Time, LocalCommand.of(t))
        assertEquals(LocalCommand.Date, LocalCommand.of("Какой сегодня день недели?"))
        assertEquals(LocalCommand.Date, LocalCommand.of("Какое сегодня число?"))
        assertEquals(LocalCommand.Battery, LocalCommand.of("Какой заряд телефона?"))
        assertEquals(LocalCommand.Place, LocalCommand.of("Где я нахожусь?"))
        assertEquals(LocalCommand.MissedCalls, LocalCommand.of("Кто мне звонил?"))
        assertEquals(LocalCommand.NewMessages, LocalCommand.of("Прочитай новые СМС"))
        assertEquals(LocalCommand.Calendar(1), LocalCommand.of("Что у меня завтра в календаре?"))
        assertEquals(LocalCommand.Calendar(2), LocalCommand.of("Планы на послезавтра"))
        assertEquals(LocalCommand.Call("позвони маме"), LocalCommand.of("Позвони маме"))
        assertEquals(LocalCommand.Remind(5, "Время вышло"), LocalCommand.of("Поставь таймер на пять минут"))
        assertEquals(LocalCommand.Remind(25, "Время вышло"), LocalCommand.of("Засеки двадцать пять минут"))
        assertEquals(LocalCommand.Remind(120, "Время вышло"), LocalCommand.of("Таймер на 2 часа"))
        assertEquals(LocalCommand.Remind(30, "выключить суп"), LocalCommand.of("Напомни мне через полчаса выключить суп"))
        assertEquals("пятница, двадцать пятое декабря", Aloud.date(java.time.LocalDate.of(2026, 12, 25)))
        assertEquals("21 минуту", Aloud.count(21, "минуту", "минуты", "минут"))
        assertEquals("12 минут", Aloud.count(12, "минуту", "минуты", "минут"))
    }

    @Test fun otherQuestionsGoToTheModel() {
        for (t in listOf("Сколько времени лететь до Праги?", "Сделай фото и скажи, что на нём", "Кто звонил Гагарину?", "Который час в Токио?", "Какая завтра погода?",
            "Что такое календарь?", "Напомни, кто написал Войну и мир", "Время собирать камни", "Поставь таймер на много минут")) assertNull(t, LocalCommand.of(t))
    }

    @Test fun ownerMayBreakInButHerOwnVoiceMayNot() {
        val answer = "Сегодня в Праге облачно, около 7 градусов. Вечером возможен небольшой дождь, поэтому лучше взять зонт."
        for (echo in listOf("сегодня в праге облачно", "около семи градусов вечером", "возможен небольшой дождь поэтому", "лучше взять зон", "дождь", "ага"))
            assertEquals(echo, false, BargeIn.by(echo, answer))
        assertEquals(false, BargeIn.by("сейчас семнадцать четырнадцать", "Сейчас 17:14."))
        for (own in listOf("подожди скажи лучше про завтра", "сделай фото", "какой заряд телефона", "лучше взять зонт а какая погода в брно")) assertEquals(own, true, BargeIn.by(own, answer))
        assertEquals("а что в брно", BargeIn.words("лучше взять зонт а что в брно", answer))
        assertEquals("сегодня какое число", BargeIn.words("сегодня какое число", answer))
    }

    @Test fun smallModelIsTrustedOnlyWithinItsRules() {
        fun read(call: String, phrase: String) = ModelAnswer.read("<start_function_call>call:$call<end_function_call>", phrase)
        assertEquals("<start_of_turn>developer\nS<end_of_turn>\n<start_of_turn>user\nсделай еще фото<end_of_turn>\n<start_of_turn>model\n", ModelAnswer.prompt("S", "Сделай ещё фото!"))
        assertEquals(Understood(local = LocalCommand.Photo()), read("device_control{\"action\":\"take_photo\"}", "Щёлкни-ка нас"))
        assertEquals(Understood(local = LocalCommand.Photo(true)), read("device_control{\"action\":\"take_photo\"}", "Щёлкни-ка нас на телефон"))
        assertEquals(Understood(VoiceCommand.RECORD), read("device_control{\"action\":\"record_video_start\"}", "Снимай всё, что происходит"))
        assertEquals(Understood(local = LocalCommand.Call("позвони мама чехия")), read("call_contact{\"name\":\"Мама\",\"phone_type\":\"cz\"}", "Набери-ка маму в Чехии"))
        assertEquals(Understood(local = LocalCommand.Remind(20, "выключить суп")), read("set_reminder{\"text\":\"выключить суп\",\"in_minutes\":20}", "Минут через двадцать напомни суп выключить"))
        assertEquals(Understood(local = LocalCommand.RemindAt(1, java.time.LocalTime.of(9, 0), "позвонить врачу")),
            read("set_reminder{\"text\":\"позвонить врачу\",\"day_offset\":1,\"time\":\"09:00\"}", "Напомни завтра в девять позвонить врачу"))
        assertEquals(Understood(local = LocalCommand.Calendar(1)), read("read_calendar{\"day_offset\":1,\"days\":1}", "Чем я занят завтра"))
        assertEquals(Understood(local = LocalCommand.Alarm(java.time.LocalTime.of(6, 45), listOf("mon", "tue"))), read("set_alarm{\"time\":\"06:45\",\"days\":[\"mon\",\"tue\"]}", "Будильник"))
        for (bad in listOf("device_control{}", "device_control{\"action\":\"wifi_off\"}", "call_contact{}", "call_contact{\"name\":\"Папа\"}", "call_contact{\"number\":\"112\"}", "set_timer{\"minutes\":0}",
            "set_timer{\"minutes\":\"много\"}", "read_calendar{\"day_offset\":5}", "set_alarm{\"time\":\"25:00\"}", "set_reminder{\"text\":\"маме\"}", "fly{\"name\":\"Мама\"}", "device_info{", "device_control{\"action\":\"stop\"}} {"))
            assertEquals(bad, false, read(bad, "Позвони маме завтра").known)
        assertEquals(false, ModelAnswer.read("Не команда.", "Позвони маме").known)
    }

    /** Phrases that are not among the examples: a command may be missed, but never mistaken. */
    @Test fun matcherWouldRatherSayNothing() {
        val matcher = Matcher(java.io.File("src/main/assets/commands.txt").readText())
        val phrases = java.io.File("src/test/resources/commands.txt").readLines().flatMap { l -> l.split('|').let { all -> all.drop(1).map { it to all[0] } } }
        var missed = 0
        for ((phrase, label) in phrases) {
            val found = matcher.find(phrase)
            if (found == null) { if (label != "OTHER") missed++ } else assertEquals(phrase, label, found)
        }
        assertTrue("missed $missed", missed <= 12)
        for (l in java.io.File("src/main/assets/commands.txt").readLines()) l.substringBefore('|').let {
            assertTrue(it, it == "OTHER" || VoiceCommand.alike(it) != null || LocalCommand.alike(it) != null) }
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
