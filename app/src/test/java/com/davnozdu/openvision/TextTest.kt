package com.davnozdu.openvision

import com.davnozdu.openvision.text.AssistantName
import com.davnozdu.openvision.text.SentenceSplitter
import com.davnozdu.openvision.text.SpeechText
import com.davnozdu.openvision.text.Aloud
import com.davnozdu.openvision.text.BargeIn
import com.davnozdu.openvision.text.Learned
import com.davnozdu.openvision.text.Lesson
import com.davnozdu.openvision.text.LocalCommand
import com.davnozdu.openvision.text.Matcher
import com.davnozdu.openvision.text.ModelAnswer
import com.davnozdu.openvision.text.AppName
import com.davnozdu.openvision.text.Facts
import com.davnozdu.openvision.text.Keyword
import com.davnozdu.openvision.text.Scrap
import com.davnozdu.openvision.text.Understood
import com.davnozdu.openvision.text.Verdict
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
        assertEquals(Understood(local = LocalCommand.Call("набери маму чехия")), read("call_contact{\"name\":\"Мама\",\"phone_type\":\"cz\"}", "Набери-ка маму в Чехии"))
        assertEquals(Understood(local = LocalCommand.Remind(20, "суп выключить")), read("set_reminder{\"text\":\"выключить суп\",\"in_minutes\":20}", "Минут через двадцать напомни суп выключить"))
        assertEquals(Understood(local = LocalCommand.RemindAt(1, java.time.LocalTime.of(9, 0), "позвонить врачу")),
            read("set_reminder{\"text\":\"позвонить врачу\",\"day_offset\":1,\"time\":\"09:00\"}", "Напомни завтра в девять позвонить врачу"))
        assertEquals(Understood(local = LocalCommand.Calendar(1)), read("read_calendar{\"day_offset\":1,\"days\":1}", "Чем я занят завтра"))
        assertEquals(Understood(local = LocalCommand.Alarm(java.time.LocalTime.of(6, 45), listOf("mon", "tue"))), read("set_alarm{\"time\":\"06:45\",\"days\":[\"mon\",\"tue\"]}", "Будильник по понедельникам и вторникам на 6 45"))
        for (bad in listOf("device_control{}", "device_control{\"action\":\"wifi_off\"}", "set_timer{\"minutes\":0}",
            "set_timer{\"minutes\":\"много\"}", "read_calendar{\"day_offset\":5}", "set_alarm{\"time\":\"25:00\"}", "set_reminder{\"text\":\"маме\"}", "fly{\"name\":\"Мама\"}", "device_info{", "device_control{\"action\":\"stop\"}} {"))
            assertEquals(bad, false, read(bad, "Позвони маме завтра").known)
        assertEquals(false, ModelAnswer.read("Не команда.", "Позвони маме").known)
        // A name or a number of its own making is not used at all.
        assertEquals(LocalCommand.Call("позвони маме"), read("call_contact{\"number\":\"112\"}", "Позвони маме").local)
    }

    /** The model of 270 million weights says «half past eight» for «полвосьмого» and «Политель» for «Полине»: only its choice of the command counts. */
    @Test fun particularsComeFromThePhrase() {
        fun read(name: String, phrase: String) = ModelAnswer.read("<start_function_call>call:$name{", phrase).local
        fun at(h: Int, m: Int) = java.time.LocalTime.of(h, m)
        assertEquals(LocalCommand.Alarm(at(7, 30), emptyList(), 1), read("set_alarm", "Разбуди меня завтра в полвосьмого"))
        assertEquals(LocalCommand.Alarm(at(11, 45), emptyList()), read("set_alarm", "Можешь завести? Заведи будильник на без пятнадцати двенадцать".substringAfter("? ")))
        assertEquals(LocalCommand.Alarm(at(8, 30), LocalCommand.WEEK), read("set_alarm", "Заведи будильник на каждый день на полдевятого"))
        assertEquals(LocalCommand.Alarm(at(6, 45), listOf("mon", "tue", "wed", "thu", "fri")), read("set_alarm", "Будильник по будням на шесть сорок пять"))
        assertEquals(LocalCommand.RemindAt(0, at(21, 5), "оплатить парковку"), read("set_reminder", "Создай напоминание оплатить парковку на сегодня в девять вечера ноль пять"))
        assertEquals(LocalCommand.Remind(60, "стирку"), read("set_reminder", "Через час напомни про стирку"))
        assertEquals(LocalCommand.Remind(10, "Время вышло"), read("set_timer", "Засеки десять минут для пасты"))
        assertEquals(LocalCommand.Remind(30, "Время вышло"), read("set_timer", "Запусти таймер на пол часа"))
        assertEquals(LocalCommand.Event(1, at(19, 0), 90, "ужин в ресторане"), read("add_calendar_event", "Добавь в календарь ужин в ресторане завтра в семь вечера на полтора часа"))
        assertEquals(LocalCommand.Event(2, at(13, 0), 60, "обед с андреем"), LocalCommand.of("Добавь в календарь обед с Андреем послезавтра в час дня"))
        assertEquals(LocalCommand.TakeNote("купить два кабеля"), LocalCommand.of("Запиши заметку купить два кабеля"))
        assertEquals(LocalCommand.Call("позвони полине"), read("call_contact", "Слушай, позвони-ка Полине, пожалуйста"))
        assertEquals(LocalCommand.OpenApp("maps"), LocalCommand.of("Открой навигатор"))
        assertEquals(LocalCommand.Torch(false), LocalCommand.of("Погаси фонарь на телефоне"))
        assertEquals(LocalCommand.Torch(true), LocalCommand.of("Посвети мне под ноги"))
        assertEquals(LocalCommand.Media("next"), LocalCommand.of("Переключи на следующую песню"))
        assertEquals(LocalCommand.Media("pause"), LocalCommand.of("Поставь музыку на паузу"))
        for (phrase in listOf("Не звони маме", "Щёлкни нас с женой", "Позвони 112")) assertNull(phrase, read("call_contact", phrase))
        for ((name, phrase) in listOf("set_alarm" to "Поставь будильник", "set_alarm" to "Будильник на пять дваддцать", "set_reminder" to "Напомни через неделю позвонить врачу", "set_reminder" to "Напомни столицу Австралии",
            "set_reminder" to "Напомни в пятницу в семь позвонить", "set_timer" to "Засеки 45 секунд", "add_calendar_event" to "Добавь в календарь ужин завтра", "add_calendar_event" to "Добавь в календарь отпуск 5 января в 10",
            "open_app" to "Запечатли этот момент")) assertNull(phrase, read(name, phrase))
        for ((action, phrase) in listOf("media_play" to "Не включай музыку", "flashlight_on" to "Погаси фонарь", "translator_on" to "Больше не надо переводить", "media_play" to "Переключи песню"))
            assertEquals(phrase, false, ModelAnswer.read("<start_function_call>call:device_control{\"action\":\"$action\"}<end_function_call>", phrase).known)
        assertEquals(false, ModelAnswer.read("<start_function_call>call:device_info{\"query\":\"time\"}<end_function_call>", "Чем я занят завтра").known)
    }

    @Test fun simpleCommandIsLearntAfterThreeConfirmations() {
        val torch = Understood(local = LocalCommand.Torch(true))
        val name = Learned.name(torch)!!
        var all = emptyList<Lesson>()
        for (i in 1..3) { assertNull(Learned.find(all, "Посвети мне под ноги")); all = Learned.agree(all, "Посвети мне под ноги, пожалуйста", name) }
        assertEquals(1, all.size)
        assertEquals(torch, Learned.find(all, "Рая, посвети под ноги"))
        assertNull(Learned.find(all, "Посвети под стол"))
        all = Learned.refuse(all, "Посвети под ноги", name)
        assertNull(Learned.find(all, "Посвети под ноги"))
        assertTrue(Learned.refused(all, "Посвети мне под ноги", name))
        assertEquals(false, Learned.alike("Включи свет", "Выключи свет"))
        assertEquals(false, Learned.alike("Громкость двадцать", "Громкость тридцать"))
        for ((_, title) in Learned.choice) assertTrue(title.isNotEmpty())
        for (n in Learned.choice.map { it.first } + "VOLUME 40" + "APP maps") assertEquals(n, Learned.name(Learned.command(n)!!))
        // Different every time: nothing to learn.
        for (c in listOf(LocalCommand.Call("позвони маме"), LocalCommand.TakeNote("хлеб"), LocalCommand.Remind(5, "суп"))) assertNull(Learned.name(Understood(local = c)))
        assertNull(Learned.name(Understood(VoiceCommand.STOP)))
    }

    @Test fun aScrapOfAPhraseDoesNotEndTheTalk() {
        fun stop(phrase: String) = ModelAnswer.read("<start_function_call>call:device_control{\"action\":\"stop\"}<end_function_call>", phrase).voice
        for (t in listOf("Сделай", "Фото", "Ну давай сделай")) assertNull(t, stop(t))
        for (t in listOf("Ладно, хватит болтать", "Помолчи немного", "Всё, остановись")) assertEquals(t, VoiceCommand.STOP, stop(t))
    }

    @Test fun theCallItselfIsNotARequest() {
        for (t in listOf("Хей", "Хей, мета.", "Хеймета", "Hey Meta", "Эй, мэта! Эй, мета!", "Ну", "Э…", "")) assertEquals(t, "", Scrap.clean(t))
        assertEquals("Сделай фото", Scrap.clean("Хей, мета, сделай фото"))
        for (t in listOf("Метан опасен?", "Да", "Нет", "Стоп", "Сделай фото", "Эйнштейн кто такой", "Хватит", "Метро далеко?")) assertEquals(t, Scrap.clean(t))
        assertEquals(true, Scrap.unfinished("Сделай"))
        for (t in listOf("Сделай фото", "Стоп", "Громче")) assertEquals(t, false, Scrap.unfinished(t))
        assertEquals("Сделай фото", Scrap.join("Сделай.", "Фото"))
        assertEquals("Сделай фото", Scrap.join("Сделай", "Сделай фото"))
        fun volume(phrase: String) = ModelAnswer.read("<start_function_call>call:device_control{\"action\":\"volume_up\"}<end_function_call>", phrase).voice
        assertNull(volume("Давай"))
        assertEquals(VoiceCommand.LOUDER, volume("Плохо слышно"))
    }

    @Test fun anyAppIsOpenedByItsName() {
        for (t in listOf("Открой Telegram", "Открой телеграм.", "Запусти Телеграм")) assertEquals(t, LocalCommand.OpenApp("telegram"), LocalCommand.of(t))
        assertEquals(LocalCommand.OpenApp("дискорд"), LocalCommand.of("Открой дискорд"))
        for (t in listOf("Запусти запись", "Запусти переводчик разговора", "Как открыть Telegram", "Открой Telegram и напиши маме привет")) assertNull(t, LocalCommand.of(t)?.takeIf { it != LocalCommand.OpenApp("translator") })
        val labels = listOf("Telegram", "WhatsApp Business", "Discord", "Google Home", "Google Maps", "Госуслуги", "Revolut", "Mi Home")
        fun at(name: String) = AppName.find(name, labels)?.let { labels[it] }
        assertEquals("Discord", at("дискорд"))
        assertEquals("Revolut", at("револют"))
        assertEquals("Госуслуги", at("Госуслуги"))
        assertEquals("WhatsApp Business", at("whatsapp"))
        for (t in listOf("окно", "дверь", "Google", "")) assertNull(t, at(t))
    }

    @Test fun smallPrintIsReadFromTheBestPicture() {
        for (t in listOf("Прочитай, что здесь написано", "Что тут написано?", "Переведи вывеску", "Прочти этот ценник")) assertEquals(t, true, LocalCommand.look(t))
        for (t in listOf("Прочитай новые смс", "Что там написано в сообщении", "Прочитай мои заметки", "Переведи слово кошка", "Прочитай напоминания", "Сделай фото")) assertEquals(t, false, LocalCommand.look(t))
    }

    @Test fun whateverFollowsAPhotoIsAboutIt() {
        for (t in listOf("Сделай фото и сравни цены", "Сделай снимок, а потом проверь, нет ли тут ошибок", "Сфотографируй это и придумай подпись", "Сделай фото, затем оцени, свежая ли рыба",
            "Сними фото этикетки и дай знать про сахар", "Сделай фото, чтобы понять, какой это цветок", "Ну и сделай фото и подумай, куда это повесить")) {
            assertEquals(t, true, LocalCommand.look(t))
            assertNull(t, LocalCommand.of(t))
        }
        for (t in listOf("Сделай фото", "Ну и сделай фото", "Сделай фото и всё", "Сделай фото и сохрани", "Сделай фото и сохрани в галерею", "Сделай фото, пожалуйста", "Сделай фото и", "Сделай фото на память",
            "Запиши заметку сделать фото и отправить", "Напомни сделать фото и распечатать")) assertEquals(t, false, LocalCommand.look(t))
        for (t in listOf("Сделай фото и всё", "Сделай фото и сохрани в галерею", "Сделай фото и")) assertEquals(t, LocalCommand.Photo(), LocalCommand.of(t))
    }

    @Test fun adviceAboutAMenuNeedsAPicture() {
        for (t in listOf("Сделай фотографию и разбери, что мне заказать", "Сделай фото меню и посоветуй, что взять", "Посмотри меню и порекомендуй что-нибудь", "Сфотографируй меню и посоветуй блюдо",
            "Посмотри меню, что ты порекомендуешь", "Сделай фото и разбери меню")) assertEquals(t, true, LocalCommand.look(t))
        for (t in listOf("Посоветуй фильм", "Что мне заказать на ужин", "Сделай фото меню")) assertEquals(t, false, LocalCommand.look(t))
    }

    @Test fun aPhotoIsKnownEvenWhenMisheard() {
        assertEquals(0, LocalCommand.graceMs("Включи фонарик."))
        assertEquals(0, LocalCommand.graceMs("Стоп."))
        assertEquals(0, LocalCommand.graceMs("Команда, который час?"))
        assertEquals(300, LocalCommand.graceMs("Сделай фото."))
        for (t in listOf("Сделай фото и скажи, что на нём", "Напомни завтра в девять", "Позвони маме", "Расскажи")) assertEquals(t, 700, LocalCommand.graceMs(t))
        for (t in listOf("Сделай ходу.", "Сделай хода.")) assertEquals(t, LocalCommand.Photo(), LocalCommand.of(t))
        for (t in listOf("Сделай ход", "Ходу", "Сделай ходу конём")) assertNull(t, LocalCommand.of(t))
        assertNull(LocalCommand.lens("Сделай ходу").second)
        assertEquals(true, LocalCommand.lens("Сними это на телефон").second)
    }

    @Test fun aFinePhotoIsAskedForByWord() {
        assertEquals(LocalCommand.Photo(), LocalCommand.of("Сделай фото"))
        for (t in listOf("Сделай качественное фото", "Сделай фото в хорошем качестве", "Сфотографируй в максимальном качестве")) assertEquals(t, LocalCommand.Photo(fine = true), LocalCommand.of(t))
        assertEquals(LocalCommand.Photo(true, true), LocalCommand.of("Сделай качественное фото на телефон"))
        assertNull(LocalCommand.of("Что такое качественное фото"))
    }

    @Test fun aPhotoWithAQuestionIsForTheAi() {
        for (t in listOf("Сделай снимок и скажи, что это", "Сфотографируй и переведи", "Посмотри, что здесь написано", "Сделай фото и ответь, сколько тут людей")) {
            assertEquals(t, true, LocalCommand.look(t))
            assertEquals(t, false, ModelAnswer.read("<start_function_call>call:device_control{\"action\":\"take_photo\"}<end_function_call>", t).known)
        }
        for (t in listOf("Сделай фото", "Сделай снимок на память", "Сфотографируй это", "Как сделать фото")) assertEquals(t, false, LocalCommand.look(t))
    }

    @Test fun theLastPictureIsKnown() {
        for (t in listOf("Что на последнем снимке?", "Посмотри последний снимок из галереи", "Переведи текст с последнего фото", "Опиши последнюю фотографию")) assertEquals(t, true, LocalCommand.last(t))
        for (t in listOf("Сделай снимок", "Последние новости", "Какой последний фильм Нолана", "Последний фотоаппарат Canon")) assertEquals(t, false, LocalCommand.last(t))
    }

    @Test fun theSecondHalfIsNotLost() {
        val photo = Understood(local = LocalCommand.Photo())
        for (t in listOf("Сделай фото и отправь маме", "Сделай фото, а потом скажи время", "Сфотографируй и скажи, что на нём", "Включи фонарик и открой карты")) assertEquals(t, false, LocalCommand.whole(t, photo).known)
        for (t in listOf("Сделай фото", "Сделай фото на память", "Ну и сделай фото", "А потом сделай фото")) assertEquals(t, true, LocalCommand.whole(t, photo).known)
        val note = Understood(local = LocalCommand.TakeNote("купить хлеб и позвонить маме"))
        assertEquals(note, LocalCommand.whole("Запиши купить хлеб и позвони маме", note))
    }

    @Test fun whatIsSetCanBeTakenBack() {
        fun at(h: Int, m: Int) = java.time.LocalTime.of(h, m)
        val timer = LocalCommand.Kind.TIMER; val alarm = LocalCommand.Kind.ALARM; val reminder = LocalCommand.Kind.REMINDER
        assertEquals(LocalCommand.Cancel(timer), LocalCommand.of("Отмени таймер, пожалуйста"))
        assertEquals(LocalCommand.Cancel(timer, all = true), LocalCommand.of("Отмени все таймеры"))
        assertEquals(LocalCommand.Cancel(alarm), LocalCommand.of("Выключи будильник"))
        assertEquals(LocalCommand.Cancel(alarm, time = at(21, 25)), LocalCommand.of("Удали будильник на девять вечера двадцать пять"))
        assertEquals(LocalCommand.Cancel(reminder, about = "позвонить в банк"), LocalCommand.of("Удали напоминание позвонить в банк"))
        assertEquals(LocalCommand.Cancel(reminder, about = "врача"), LocalCommand.of("Убери напоминание про врача"))
        for (t in listOf("Отмени таймеры", "Отмени таймер через час", "Отмени будильник кроме субботы", "Не отменяй таймер", "Отмени встречу", "Отмени все напоминания про врача")) assertNull(t, LocalCommand.of(t))
        for (t in listOf("Прочитай мои напоминания", "Какие у меня напоминания", "Список напоминаний")) assertEquals(t, LocalCommand.ListReminders, LocalCommand.of(t))
        assertEquals(LocalCommand.FindNotes("домофон"), LocalCommand.of("Что я записывал про домофон?"))
        assertEquals(LocalCommand.FindNotes("вайфай"), LocalCommand.of("Поищи в заметках вайфай"))
        assertEquals(LocalCommand.FindNotes(""), LocalCommand.of("Прочитай последнюю заметку"))
        for (t in listOf("Поставь яркость на семьдесят", "Найди заметку", "Напоминания")) assertNull(t, LocalCommand.of(t))
        assertEquals(LocalCommand.Cancel(timer), ModelAnswer.read("<start_function_call>call:cancel_timer{", "Отмени таймер").local)
        assertNull(ModelAnswer.read("<start_function_call>call:cancel_timer{", "Останови это").local)
        assertNull(ModelAnswer.read("<start_function_call>call:device_control{\"action\":\"take_photo\"}<end_function_call>", "Сделай что-нибудь").local)
    }

    @Test fun onlyWhatIsAskedAboutIsSentAlong() {
        assertEquals(listOf(Facts.CALENDAR), Facts.of("Когда у меня встреча с Андреем?"))
        assertEquals(listOf(Facts.PLACE), Facts.of("Какая завтра погода?"))
        assertEquals(listOf(Facts.PLACE), Facts.of("Где ближайшая аптека?"))
        assertEquals(listOf(Facts.NOTES), Facts.of("О чём мои заметки за неделю?"))
        assertEquals(listOf(Facts.MESSAGES), Facts.of("Кто мне написал?"))
        for (t in listOf("Какая погода в Токио?", "Кто написал Войну и мир".replace("написал", "сочинил"), "Расскажи анекдот", "Сколько лет Пушкину?", "Планета Марс большая?")) assertEquals(t, emptyList<Facts>(), Facts.of(t))
        assertEquals(8, Facts.days("Что у меня в пятницу"))
    }

    @Test fun keywordsSayWhatIsWanted() {
        fun known(k: Keyword, rest: String, text: String) = assertEquals(text, Keyword.Found(k, rest), Keyword.of(text))
        known(Keyword.ORDER, "сделай фото", "Команда, сделай фото")
        known(Keyword.ORDER, "Включи фонарик.", "Рая, команду. Включи фонарик.")
        known(Keyword.ORDER, "", "Команда…")
        known(Keyword.QUESTION, "почему небо синее?", "Вопрос: почему небо синее?")
        known(Keyword.QUESTION, "какая высота у Эвереста", "Хочу спросить, какая высота у Эвереста")
        known(Keyword.QUESTION, "что приготовить?", "Рая, у меня есть вопрос. что приготовить?")
        known(Keyword.QUESTION, "", "Вопрос.")
        known(Keyword.QUESTION, "", "Режим диалога")
        for (t in listOf("Конец связи.", "Спасибо, конец связи", "Конец связи, Рая")) assertTrue(t, Keyword.over(t))
        for (t in listOf("Нет связи", "Чем кончается фильм?", "")) assertEquals(t, false, Keyword.over(t))
        known(Keyword.LOOK, "что это за цветок?", "Взгляни, что это за цветок?")
        known(Keyword.NOTE, "купить хлеб", "Заметка: купить хлеб")
        for (t in listOf("Сделай фото", "Командир корабля", "Какая команда победила?", "Вопросы на завтра", "Хочу спать", "Какой вопрос он задал", "Заметки про хлеб")) assertNull(t, Keyword.of(t))
        try {
            Keyword.QUESTION.set("узнай, скажи мне, ")
            known(Keyword.QUESTION, "который час в Токио", "Скажи мне, который час в Токио")
            assertNull(Keyword.of("Вопрос, почему"))
            Keyword.QUESTION.set(" , ")
            known(Keyword.QUESTION, "почему", "Вопрос, почему")
        } finally { Keyword.QUESTION.set(Keyword.QUESTION.usual) }
    }

    @Test fun answerToIsItRight() {
        assertEquals(Verdict(true, ""), Verdict.of("Да, всё верно."))
        assertEquals(Verdict(false, ""), Verdict.of("Нет, не то"))
        assertEquals(Verdict(false, ""), Verdict.of("Не так"))
        assertEquals(Verdict(false, "выключи фонарик"), Verdict.of("Нет, выключи фонарик"))
        assertEquals(Verdict(true, "а какая погода?"), Verdict.of("Да, а какая погода?"))
        for (t in listOf("Не включай музыку", "Какая погода?", "Дай пять")) assertNull(t, Verdict.of(t))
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

    /** The small model may name the wrong command; the phrase itself decides. */
    @Test fun wrongGuessesAreNotCarriedOut() {
        fun read(name: String, phrase: String) = ModelAnswer.read("<start_function_call>call:$name{", phrase).local
        for (t in listOf("Закрой телеграм", "Не открывай ютуб", "Что мне пришло в телеграм")) assertNull(t, read("open_app", t))
        for (t in listOf("Зайди в телеграм", "Открой-ка телеграм")) assertEquals(t, LocalCommand.OpenApp("telegram"), read("open_app", t))
        for (t in listOf("Отмени таймер на 5 минут", "Не ставь таймер на 5 минут")) assertNull(t, read("set_timer", t))
        assertEquals(LocalCommand.Remind(10, "Время вышло"), read("set_timer", "Засеки десять минут для пасты"))
        assertTrue(Keyword.named("Чтобы закончить, скажите: конец связи."))
    }
}
