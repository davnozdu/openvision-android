package com.davnozdu.openvision

import com.davnozdu.openvision.speech.UtteranceAssembler
import com.davnozdu.openvision.text.Hints
import com.davnozdu.openvision.text.LocalCommand
import com.davnozdu.openvision.text.Misheard
import com.davnozdu.openvision.text.VoiceCommand
import com.davnozdu.openvision.text.WakePhrase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeardTest {
    private fun words(text: String) = text.split(' ').joinToString(",") { """{"text":"$it"}""" }
    private fun open(text: String) = """[{"type":"partial","open":[${words(text)}],"tail":[]}]"""
    private fun doubt(p: Double) = """[{"type":"eou","at":1,"p":$p}]"""
    private fun last(text: String) = """[{"type":"commit","words":[${words(text)}]},{"type":"partial","open":[],"tail":[]}]"""

    @Test fun aWholeCommandIsNotHeldBack() {
        val a = UtteranceAssembler(LocalCommand::graceMs)
        a.accept(open("Открой YouTube..."), 80, 1000)
        assertNull(a.accept(doubt(0.44), 80, 50))
        repeat(4) { assertNull(a.accept(null, 80, 60)); assertFalse(a.stuck) }
        a.accept(null, 80, 60)
        assertTrue(a.stuck)
        assertEquals("Открой YouTube.", a.close(last("Открой YouTube.")))
        assertEquals("", a.live)
        assertFalse(a.stuck)
    }

    @Test fun whoGoesOnIsNotCutShort() {
        val a = UtteranceAssembler(LocalCommand::graceMs)
        a.accept(open("Сделай фото"), 80, 1000)
        a.accept(doubt(0.4), 80, 50)
        a.accept(null, 80, 900)
        repeat(30) { a.accept(null, 80, 60) }
        assertFalse(a.stuck)
    }

    @Test fun aQuestionWaitsLongerAndAnUnfinishedOneIsLeftToTheEngine() {
        fun waits(text: String, p: Double): Int {
            val a = UtteranceAssembler(LocalCommand::graceMs)
            a.accept(open(text), 80, 1000); a.accept(doubt(p), 80, 50)
            for (i in 1..60) { a.accept(null, 80, 50); if (a.stuck) return i * 80 }
            return 0
        }
        assertEquals(1040, waits("Почему небо голубое", 0.45))
        assertEquals(0, waits("Почему небо голубое", 0.1))
        assertEquals(0, waits("Поставь таймер на", 0.45))
        assertEquals(400, waits("Рай, открой телеграм", 0.1))
    }

    @Test fun aNameMisheardIsTakenOff() {
        for (said in listOf("Рай, открой телеграм.", "Край открой телеграм.", "Пора открой телеграм.", "Вторая, открой телеграм.", "Покрой телеграм."))
            assertEquals(said, LocalCommand.OpenApp("telegram"), LocalCommand.of(Misheard.mend(said)))
        assertEquals(VoiceCommand.DICTATE_STOP, VoiceCommand.of(Misheard.mend("Топ-диктофон.")))
        assertEquals(VoiceCommand.LOUDER, VoiceCommand.of(Misheard.mend("Делаю погромче.")))
        assertEquals(LocalCommand.Photo(), LocalCommand.of(Misheard.mend("Фотографируй это.")))
        assertEquals("Напомни завтра в 9:00 купить молоко.", Misheard.mend("Напомни завтра в 9:0 купить молоко."))
        assertEquals("Какая погода?", WakePhrase(WakePhrase.DEFAULT).strip("Рай, какая погода?"))
    }

    @Test fun ordinaryWordsStay() {
        for (said in listOf("Пора домой.", "Край стола отломался.", "Вторая машина стоит во дворе.", "Белое вино к рыбе?", "Открою дверь сам.", "Делаю уроки.", "Встреча в 9:05."))
            assertEquals(said, Misheard.mend(said))
    }

    @Test fun herOwnNameIsAmongTheHints() {
        val words = Hints.of("окей рая, джарвис").split(' ')
        assertTrue("Джарвис" in words)
        assertEquals(1, words.count { it == "Рая" })
        assertTrue(words.size <= 32)
    }
}
