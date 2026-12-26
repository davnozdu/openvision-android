package com.davnozdu.openvision

import com.davnozdu.openvision.text.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class KeptTest {
    private fun of(p: String) = LocalCommand.of(p)
    private val now = LocalDateTime.of(2026, 12, 26, 14, 30)

    @Test fun whatToKeepAndForHowLong() {
        assertEquals(LocalCommand.Keep("машина на третьем этаже", null), of("Запомни, что машина на третьем этаже."))
        assertEquals(LocalCommand.Keep("машина на третьем этаже", Term(dayEnd = true)), of("Запомни, что машина на третьем этаже до вечера"))
        assertEquals(LocalCommand.Keep("ключи у соседа", Term(days = 3)), of("Рая, запомни на три дня, что ключи у соседа"))
        assertEquals(LocalCommand.Keep("код домофона двадцать пять", Term(forever = true)), of("Запомни код домофона двадцать пять навсегда"))
        assertEquals(LocalCommand.Keep("чемодан в ячейке сорок два", Term(days = 7)), of("Запомни, чемодан в ячейке сорок два на неделю"))
        assertTrue(of("Запиши заметку купить хлеб") is LocalCommand.TakeNote)
        assertEquals(Term.DAY, Term.usual("Машина на третьем этаже"))
        assertNull(Term.usual("у Маши аллергия на орехи"))
    }

    @Test fun numbersAndSpellingAreKept() {
        assertEquals(LocalCommand.Keep("Анна Петровна, 8 912 345 67 89", null), of("Запомни: Анна Петровна, 8 912 345 67 89."))
        assertTrue(Kept.number("Анна Петровна, 8 912 345 67 89"))
        assertTrue(Kept.number("восемь девятьсот двенадцать триста сорок пять"))
        assertFalse(Kept.number("Машина на третьем этаже, ряд пять"))
        assertEquals("Анна, 8 912 345", Kept.answer("Какой у меня номер Анны?", listOf("Анна, 8 912 345")) ?: Kept.about("анна", listOf("Анна, 8 912 345")).first())
        assertEquals(LocalCommand.Recall("анну", true), of("Дай послушать про Анну"))
        assertEquals(Keyword.KEEP, Keyword.of("Запиши в память")?.word)
        assertEquals(700, LocalCommand.graceMs("Запиши в память"))
        Keyword.dictating = true
        assertEquals(2500, LocalCommand.graceMs("восемь девятьсот двенадцать"))
        Keyword.dictating = false
    }

    @Test fun termInAnswer() {
        assertEquals(Term(days = 7), Term.answer("На неделю."))
        assertEquals(Term(days = 2), Term.answer("два дня"))
        assertEquals(Term(forever = true), Term.answer("Навсегда"))
        assertEquals(Term(hours = 24), Term.answer("на день"))
        assertNull(Term.answer("Какая погода?"))
        assertEquals("до завтра, до 14:30", Term.DAY.aloud(now))
        assertEquals("до конца дня", Term(dayEnd = true).aloud(now))
        assertEquals("навсегда", Term(forever = true).aloud(now))
        assertEquals("до 2 января", Term(days = 7).aloud(now))
    }

    @Test fun recalledByAQuestion() {
        val kept = listOf("Машина на третьем этаже", "у Маши аллергия на орехи", "Маша живёт в Москве")
        assertEquals(kept[0], Kept.answer("Где моя машина?", kept))
        assertEquals(kept[0], Kept.answer("Рая, где я припарковался?", kept))
        assertEquals(kept[0], Kept.answer("На каком этаже моя машина?", kept))
        assertNull(Kept.answer("Где я?", kept))
        assertNull(Kept.answer("Где Москва?", kept))
        assertNull(Kept.answer("Где мой телефон?", kept))
        assertEquals(LocalCommand.Place, of("Где я?"))
        assertEquals(LocalCommand.Recall(""), of("Что ты помнишь?"))
        assertEquals(LocalCommand.Forget("машину"), of("Забудь про машину"))
        assertEquals(1, Kept.about("машину", kept).size)
        assertNull(of("Забудь всё"))
    }

    @Test fun switchesOfThePhone() {
        assertEquals(LocalCommand.Calm(true), of("Включи режим «Не беспокоить»"))
        assertEquals(LocalCommand.Calm(true), of("Не беспокоить"))
        assertEquals(LocalCommand.Calm(false), of("Выключи не беспокоить"))
        assertEquals(LocalCommand.Wifi(false), of("Выключи вай-фай"))
        assertEquals(LocalCommand.Wifi(true), of("Включи Wi-Fi"))
        assertEquals(LocalCommand.Bright(50), of("Яркость пятьдесят процентов"))
        assertEquals(LocalCommand.Bright(100), of("Яркость на максимум"))
        assertEquals(LocalCommand.Brighter(false), of("Сделай экран темнее"))
    }

    @Test fun thePlayer() {
        assertEquals(LocalCommand.Seek(-30), of("Назад на тридцать секунд"))
        assertEquals(LocalCommand.Seek(-30), of("Отмотай назад"))
        assertEquals(LocalCommand.Seek(120), of("Перемотай на две минуты вперёд"))
        assertEquals(LocalCommand.Seek(-60), of("Отмотай на минуту назад"))
        assertEquals(LocalCommand.Playing, of("Какая сейчас глава?"))
        assertEquals(LocalCommand.Playing, of("Что играет?"))
        assertEquals(LocalCommand.Sleep(20), of("Выключи через двадцать минут"))
        assertEquals(LocalCommand.Sleep(30), of("Выключи книгу через полчаса"))
        assertEquals(LocalCommand.Sleep(45), of("Таймер сна на сорок пять минут"))
        assertEquals(LocalCommand.Sleep(0), of("Отмени таймер сна"))
        assertEquals(LocalCommand.Remind(20, "Время вышло"), of("Таймер на 20 минут"))
        assertNull(of("Выключи свет через 20 минут"))
    }

    @Test fun lettersNeedTheWholePicture() {
        for (p in listOf("Прочитай, что здесь написано", "Сделай фото меню и посоветуй", "Сколько это стоит?", "Переведи вывеску", "Какой номер автобуса?")) assertTrue(p, LocalCommand.letters(p))
        for (p in listOf("Что это?", "Что передо мной?", "Сделай фото и скажи, что это за здание", "Какая это порода?")) assertFalse(p, LocalCommand.letters(p))
    }

    @Test fun confirmedOnceIsDoneAtOnceButStillAsked() {
        val once = Learned.agree(emptyList(), "угомони телефон", "CALM_ON")
        assertEquals("CALM_ON" to Understood(local = LocalCommand.Calm(true)), Learned.guess(once, "Угомони телефон!"))
        assertNull(Learned.find(once, "угомони телефон"))
        val thrice = Learned.agree(Learned.agree(once, "угомони телефон", "CALM_ON"), "угомони телефон", "CALM_ON")
        assertNull(Learned.guess(thrice, "угомони телефон"))
        assertEquals(LocalCommand.Calm(true), Learned.find(thrice, "угомони телефон")?.local)
        assertNull(Learned.guess(Learned.refuse(once, "угомони телефон", "CALM_ON"), "угомони телефон"))
    }
}
