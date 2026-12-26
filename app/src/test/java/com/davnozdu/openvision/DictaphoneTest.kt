package com.davnozdu.openvision

import com.davnozdu.openvision.speech.Adts
import com.davnozdu.openvision.text.Keyword
import com.davnozdu.openvision.text.Learned
import com.davnozdu.openvision.text.VoiceCommand
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DictaphoneTest {
    @Test fun aBrokenOffFileKeepsItsWholePackets() {
        val packets = listOf(3, 200, 1500, 8000).map { n -> ByteArray(n) { it.toByte() } }
        val file = packets.fold(ByteArray(0)) { all, p -> all + Adts.header(16_000, p.size) + p }
        val whole = file.inputStream()
        for (p in packets) assertArrayEquals(p, Adts.next(whole))
        assertNull(Adts.next(whole))
        val broken = file.copyOf(file.size - 1).inputStream()
        repeat(3) { assertNotNull(Adts.next(broken)) }
        assertNull(Adts.next(broken))
        assertNull(Adts.next(ByteArray(0).inputStream()))
        // AAC-LC, 16 kHz, one channel.
        assertArrayEquals(byteArrayOf(0x14, 0x08), Adts.config(16_000))
    }

    @Test fun words() {
        for (t in listOf("Запиши звук", "Рая, диктофон!", "Включи диктофон.", "Режим диктофона", "Сделай аудиозаметку", "Запиши голосовую заметку", "Начни запись звука")) assertEquals(t, VoiceCommand.DICTATE, VoiceCommand.of(t))
        for (t in listOf("Останови диктофон", "Закончи запись звука", "Стоп, диктофон")) assertEquals(t, VoiceCommand.DICTATE_STOP, VoiceCommand.of(t))
        for (t in listOf("Какой диктофон купить?", "Запиши заметку", "Прибавь звук", "Начни запись", "Запиши видео")) assertEquals(t, false, VoiceCommand.of(t) == VoiceCommand.DICTATE)
        assertEquals(Keyword.SOUND, Keyword.of("Диктофон.")?.word)
        assertEquals(Keyword.NOTE, Keyword.of("Заметка, купить хлеб")?.word)
        for (t in listOf("Конец записи.", "Ну всё, конец записи!", "Останови запись")) assertEquals(t, true, Keyword.enough(t))
        for (t in listOf("Это был конец записи альбома", "Запись идёт", "Конец связи", "Стоп")) assertEquals(t, false, Keyword.enough(t))
        assertNull(Keyword.of("Конец записи"))
        Keyword.SOUND_END.set("хватит писать")
        try { assertEquals(true, Keyword.enough("Так, хватит писать")); assertEquals(false, Keyword.enough("Конец записи")) } finally { Keyword.SOUND_END.set("") }
        // It can be given words of its own.
        assertEquals(VoiceCommand.DICTATE, Learned.command("DICTATE")?.voice)
    }
}
