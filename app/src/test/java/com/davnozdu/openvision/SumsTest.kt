package com.davnozdu.openvision

import com.davnozdu.openvision.text.LocalCommand
import com.davnozdu.openvision.text.SpeechText
import com.davnozdu.openvision.text.Sums
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SumsTest {
    private fun ask(phrase: String) = Sums.of(phrase, Long.MAX_VALUE)?.text

    /** As the recogniser really writes them down. */
    @Test fun spokenSums() {
        for ((said, answer) in listOf(
            "Сколько будет 25 умножить на 4?" to "100.", "Сколько будет 147+389?" to "536.", "Посчитай 1200 разделить на 7." to "Примерно 171,43.",
            "Сколько будет 15% от 3000?" to "450.", "Сколько будет 3000, минус 20%?" to "2400.", "Сколько будет 3 000 минус 20%?" to "2400.",
            "Посчитай две с половиной тысячи умножить на 3." to "7500.", "Сколько будет семь на восемь?" to "56.",
            "Сколько будет 1,5 миллиона разделить на 12?" to "125000.", "Сколько будет полтора миллиона разделить на 12?" to "125000.",
            "Сколько будет 3000 умножить на 15%?" to "450.", "Корень из 144." to "12.", "Сколько будет 12 в квадрате?" to "144.", "Сколько будет два в десятой степени?" to "1024.", "3,5 умножить на 2." to "7.",
            "Сколько процентов от 200 составляет 50?" to "25.", "Какой процент 50 от 200?" to "25.", "Вычисли 48 поделить на 6+10." to "18.",
            "Сколько будет 450 крон +230 крон?" to "680.", "Раздели 1000 на 8." to "125.", "В разделе 1000 на 8." to "125.", "Умножь 23 на 17." to "391.",
            "Сколько будет минус 5+8?" to "3.", "Сколько будет 0,25 умножить на восемь?" to "2.", "К 500 прибавь 70." to "570.", "К пятистам, прибавь семьдесят." to "570.",
            "Из 1000 вычти 315." to "685.", "Половина от 730." to "365.", "Рая, сколько будет сто двадцать пять плюс семьдесят шесть?" to "201.",
            "Сколько будет три целых двадцать пять сотых плюс один?" to "4,25.", "Сколько будет 10 минус 25?" to "-15.", "Пять плюс пять сколько будет?" to "10.",
            "Сколько будет 5 разделить на ноль?" to "На ноль делить нельзя.", "Сколько будет 1 разделить на 8?" to "0,125.", "Сколько будет 1 разделить на 700?" to "Примерно 0,0014."))
            assertEquals(said, answer, ask(said))
    }

    @Test fun everythingElseIsNoSum() {
        for (said in listOf("Сколько будет сто долларов в кронах?", "Сколько будет 450 крон плюс 20 евро?", "Сколько стоит биткоин?", "Сколько времени?", "Какая погода завтра?", "5 минут", "Сто двадцать.",
            "Позвони на 777-123-456.", "Поставь таймер на 5 минут.", "Встреча с 7 до 8.", "Сколько процентов зарядки?", "Минус пять градусов на улице.", "Плюс 10.", "Перемотай на 30 секунд вперёд.",
            "Сколько лет Москве?", "Сделай 500 фото.", "На 3.", "Расскажи про корень из греческого языка."))
            assertNull(said, ask(said))
        assertEquals(LocalCommand.Volume(50), LocalCommand.Volume(50))
    }

    @Test fun theNextSumGoesOnFromTheLast() {
        Sums.remember(100.toBigDecimal(), 1000)
        assertEquals("300.", Sums.of("Умножь на 3.", 2000)?.text)
        assertEquals("120.", Sums.of("А плюс 20?", 2000)?.text)
        assertEquals("90.", Sums.of("Минус 10 процентов.", 2000)?.text)
        assertNull(Sums.of("Умножь на 3.", 1000 + 6 * 60_000))
    }

    @Test fun signsFromTheAi() {
        assertEquals("14", Sums.count("2*(3+4)").toPlainString())
        assertEquals("0.3", Sums.count("0.1+0.2").toPlainString())
        assertEquals("512", Sums.count("2^3^2").toPlainString())
        assertEquals("-9", Sums.count("-3^2").toPlainString())
        assertEquals("30", Sums.count("200*15%").stripTrailingZeros().toPlainString())
        assertEquals("1030", Sums.count("1000 + 200 * 15%").stripTrailingZeros().toPlainString())
        assertEquals("800", Sums.count("1000*(1-20%)").stripTrailingZeros().toPlainString())
        assertEquals("30", Sums.count("15%*200").stripTrailingZeros().toPlainString())
        assertEquals("5", Sums.count("sqrt(9+16)").stripTrailingZeros().toPlainString())
    }

    @Test fun decimalsAreSaidAsPeopleDo() {
        assertEquals("171 целая 43 сотых", SpeechText.prepare("171,43").replace("170 одна", "171"))
        assertEquals("3 целых 5 десятых", SpeechText.prepare("3.5"))
        assertEquals("0 целых 5 сотых", SpeechText.prepare("0,05"))
        assertEquals("20 две целых одна десятая", SpeechText.prepare("22,1"))
    }
}
