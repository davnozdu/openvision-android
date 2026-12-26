package com.davnozdu.openvision

import com.davnozdu.openvision.text.HomePhrase
import com.davnozdu.openvision.text.Keyword
import com.davnozdu.openvision.text.Thing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeTest {
    private val things = listOf(
        Thing("light.kitchen", "Свет кухня", "Кухня"), Thing("light.kitchen_night", "Свет кухня Ночник", "Кухня"),
        Thing("light.hall", "Свет в зале", "Гостиная"), Thing("light.hall_tv", "Свет в зале Ambilight", "Гостиная"),
        Thing("humidifier.bedroom", "Увлажнитель спальня", "Спальня"), Thing("light.humidifier_bedroom", "Увлажнитель спальня", "Спальня"),
        Thing("humidifier.hall", "Увлажнитель Зал", "Гостиная"), Thing("switch.socket", "Розетка", "Коридор"),
        Thing("switch.robot_alarm", "Пылесос Alarm", "Гостиная"), Thing("vacuum.robot", "Пылесос X20 Robot", "Гостиная"), Thing("cover.blind", "Шторы", "Спальня"), Thing("lock.door", "Замок", "Коридор"),
        Thing("script.off", "Выключить плеер в зале", ""), Thing("script.jazz", "Джаз в спальне", ""), Thing("automation.kitchen", "Выключить свет кухня", ""))

    private fun told(phrase: String) = HomePhrase.parse(phrase, things)?.let { it.service + " " + it.ids.joinToString(",") }

    @Test fun plainOrdersNeedNoServerToBeUnderstood() {
        for ((phrase, order) in listOf(
            "Выключи свет на кухне." to "light/turn_off light.kitchen", "включи ночник на кухне" to "light/turn_on light.kitchen_night",
            "Включи, пожалуйста, свет в зале" to "light/turn_on light.hall", "включи увлажнитель в спальне" to "humidifier/turn_on humidifier.bedroom",
            "включи пылесос" to "vacuum/start vacuum.robot", "останови пылесос" to "vacuum/return_to_base vacuum.robot",
            "закрой шторы в спальне" to "cover/close_cover cover.blind", "открой замок" to "lock/unlock lock.door",
            "выключи плеер в зале" to "script/turn_on script.off", "запусти джаз в спальне" to "script/turn_on script.jazz",
            "выключи весь свет" to "light/turn_off light.kitchen,light.kitchen_night,light.hall,light.hall_tv,light.humidifier_bedroom")) assertEquals(phrase, order, told(phrase))
    }

    @Test fun whatIsNotClearIsNotGuessed() {
        for (t in listOf("включи увлажнитель", "выключи свет", "какая температура на кухне", "включи кухню", "включи свет на кухне на половину", "не выключай свет на кухне",
            "включи свет в гараже", "выключи розетку через час", "свет", "")) assertNull(t, told(t))
    }

    @Test fun locksAndGatesAreAskedAbout() {
        for (t in listOf("открой замок", "Закрой ворота.", "открой входную дверь", "сними с сигнализации", "выключи плиту", "включи газ")) assertEquals(t, true, HomePhrase.grave(t))
        for (t in listOf("включи свет", "запусти газонокосилку", "включи камин")) assertEquals(t, false, HomePhrase.grave(t))
    }

    @Test fun theHomeHasItsOwnWord() {
        assertEquals(Keyword.Found(Keyword.HOME, "выключи свет"), Keyword.of("Дом, выключи свет"))
        assertEquals(Keyword.HOME, Keyword.of("Умный дом, включи свет")?.word)
        assertNull(Keyword.of("Домой далеко?"))
    }

    @Test fun aKeyBrokenIntoLinesIsMended() {
        assertEquals("abc.DEF-1_2", Settings.pasted(" abc.\n  DEF\r\n-1\u00a0_2\u200b "))
    }

    @Test fun anAddressIsCleanedAndWeighed() {
        assertEquals("https://home.example.org", SmartHome.address(" home.example.org/ "))
        assertEquals("http://home.example.org:8123", SmartHome.address("http://home.example.org:8123/lovelace/0"))
        for (t in listOf("", "ftp://home.example.org", "http://a:b@home.example.org", "два слова")) assertEquals(t, "", SmartHome.address(t))
        for (t in listOf("http://home.example.org:8123", "http://8.8.8.8", "http://172.32.0.1")) assertEquals(t, true, SmartHome.bare(t))
        for (t in listOf("https://home.example.org", "http://192.168.1.5:8123", "http://172.16.0.1", "http://homeassistant.local:8123")) assertEquals(t, false, SmartHome.bare(t))
    }
}
