package com.davnozdu.openvision

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class BackupTest {
    private fun packed(parts: Map<String, ByteArray>) = ByteArrayOutputStream().also { Archive.write(it, parts) }.toByteArray()

    @Test fun whatGoesInComesOut() {
        val parts = mapOf("settings.json" to "{}".toByteArray(), "notes.json" to "[]".toByteArray(), "kept/1766750000000.wav" to ByteArray(200_000) { it.toByte() }, "history/1_2.jpg" to byteArrayOf(1, 2))
        val back = Archive.read(ByteArrayInputStream(packed(parts)))
        assertEquals(parts.keys, back.keys)
        for ((k, v) in parts) assertArrayEquals(k, v, back[k])
        assertEquals(Archive.mark(parts), Archive.mark(back))
        assertNotEquals(Archive.mark(parts), Archive.mark(parts + ("notes.json" to "[1]".toByteArray())))
    }

    @Test fun nothingReachesOutOfItsFolder() {
        val back = Archive.read(ByteArrayInputStream(packed(mapOf("settings.json" to "{}".toByteArray(), "../evil.json" to byteArrayOf(1), "kept/../../x" to byteArrayOf(1), "kept/.." to byteArrayOf(1), "commands.gguf" to byteArrayOf(1)))))
        assertEquals(setOf("settings.json"), back.keys)
    }

    @Test fun anotherFileIsRefused() {
        for (bytes in listOf(packed(mapOf("notes.json" to byteArrayOf(1))), "просто текст".toByteArray(), ByteArray(0)))
            try { Archive.read(ByteArrayInputStream(bytes)); fail() } catch (_: IOException) { }
    }

    @Test fun theNameTellsTheTime() {
        val name = Archive.name(java.util.Date())
        assertNotNull(Archive.title(name))
        assertEquals("26.12.2026, 14:05", Archive.title("Рая 2026-12-26 14-05-09.zip"))
        assertEquals("26.12.2026, 14:05", Archive.title("Рая 2026-12-26 14-05-09 (1).zip"))
        for (other in listOf("отпуск.zip", "Рая.zip", "Рая 2026-12-26 14-05-09.zip.txt", "raya-camera.zip")) assertNull(other, Archive.title(other))
    }

    @Test fun soundIsAnOrdinaryWav() {
        val pcm = ByteArray(3200) { it.toByte() }
        assertArrayEquals(pcm, Archive.pcm(Archive.wav(pcm)))
        val format = javax.sound.sampled.AudioSystem.getAudioInputStream(ByteArrayInputStream(Archive.wav(pcm))).format
        assertEquals(16_000f, format.sampleRate); assertEquals(1, format.channels)
    }
}
