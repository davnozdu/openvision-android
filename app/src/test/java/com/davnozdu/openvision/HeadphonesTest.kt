package com.davnozdu.openvision

import com.davnozdu.openvision.text.Keyword
import com.davnozdu.openvision.text.LocalCommand
import com.davnozdu.openvision.text.VoiceCommand
import org.junit.Assert.assertEquals
import org.junit.Test

class HeadphonesTest {
    @Test fun onlyTheChosenOnesAreHeard() {
        val chosen = setOf("WF-1000XM6", "Мои наушники")
        for (n in listOf("WF-1000XM6", "WF-1000XM6 ", "Мои наушники")) assertEquals(n, true, Headphones.mine(n, chosen))
        for (n in listOf("Car Audio", "WF-1000XM5", "", null)) assertEquals("$n", false, Headphones.mine(n, chosen))
    }

    @Test fun theGlassesAreNeverHeadphones() {
        for (n in listOf("RB Meta 01BK", "Ray-Ban Stories", "Oakley Meta HSTN")) { assertEquals(n, true, Headphones.glasses(n)); assertEquals(n, false, Headphones.mine(n, setOf(n))) }
        for (n in listOf("WF-1000XM6", null)) assertEquals("$n", false, Headphones.glasses(n))
    }

    @Test fun thePhonesCameraHasItsOwnWord() {
        assertEquals(Keyword.Found(Keyword.PHONE, "что это?"), Keyword.of("Камера телефона, что это?"))
        assertEquals(Keyword.Found(Keyword.PHONE, ""), Keyword.of("Используй камеру телефона"))
        assertEquals(VoiceCommand.RECORD, VoiceCommand.of(Keyword.of("Камеру телефона, сними видео")!!.rest))
        assertEquals("сними видео" to true, LocalCommand.lens("Сними видео на телефон"))
        assertEquals(null, Keyword.of("Какая камера у телефона?"))
    }
}
