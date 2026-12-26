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

    @Test fun simpleOrdersNeedNoCloud() {
        for (t in listOf("Сделай фото", "Сделать фото.", "Рая, сделай фото")) assertEquals(t, LocalCommand.Photo(), LocalCommand.of(t))
        for (t in listOf("Сделай видео", "Сделать видео", "Сними видео", "Запиши видео")) assertEquals(t, VoiceCommand.RECORD, VoiceCommand.of(t))
        for (t in listOf("Стоп видео", "Стоп, видео!", "Видео стоп", "Закончи видео", "Хватит снимать", "Останови запись")) assertEquals(t, VoiceCommand.RECORD_STOP, VoiceCommand.of(t))
        for (t in listOf("Стоп диктофон", "Стоп, диктофон.", "Диктофон, стоп!", "Останови диктофон", "Стоп звук")) assertEquals(t, VoiceCommand.DICTATE_STOP, VoiceCommand.of(t))
        for (t in listOf("Запиши звук", "Записать звук.", "Запиши на диктофон", "Запиши звук на диктофон")) assertEquals(t, VoiceCommand.DICTATE, VoiceCommand.of(t))
        for (t in listOf("Что это?", "Скажи, что это?", "Что передо мной?")) assertEquals(t, true, LocalCommand.look(t))
        assertEquals(false, LocalCommand.look("Что это значит?"))
    }

    @Test fun theCameraOpensAtTheFirstWord() {
        for (t in listOf("Сделай", "Сделай фо", "Камера", "Взгляни", "Рая, сними", "Что это")) assertEquals(t, true, LocalCommand.nearsCamera(t))
        for (t in listOf("Который час", "Запиши звук", "Позвони маме", "Что нового")) assertEquals(t, false, LocalCommand.nearsCamera(t))
    }

    @Test fun theTranslatorCanBeStopped() {
        for (t in listOf("Выключи переводчик", "Стоп, переводчик!", "Хватит переводить", "Переводчик, стоп", "Останови перевод")) assertEquals(t, VoiceCommand.TRANSLATOR_OFF, VoiceCommand.of(t))
        for (t in listOf("Переведи вывеску", "Мне нужен переводчик")) assertEquals(t, null, VoiceCommand.of(t))
    }
}
