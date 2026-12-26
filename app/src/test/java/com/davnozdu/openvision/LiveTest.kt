package com.davnozdu.openvision

import com.davnozdu.openvision.live.Broadcast
import com.davnozdu.openvision.live.Nal
import com.davnozdu.openvision.live.Rtmp
import com.davnozdu.openvision.live.Transcoder
import com.davnozdu.openvision.text.Learned
import com.davnozdu.openvision.text.VoiceCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class LiveTest {
    /** A server that takes one publisher after another and keeps what they send. */
    private class Server(private val refuse: Boolean = false, private val hangUpAfter: Int = Int.MAX_VALUE) : AutoCloseable {
        class Message(val type: Int, val time: Int, val body: ByteArray)
        private val socket = ServerSocket(0)
        val url = "rtmp://127.0.0.1:${socket.localPort}/live"
        val got = CopyOnWriteArrayList<Message>()
        @Volatile var visits = 0
        init { thread(isDaemon = true) { try { while (true) socket.accept().use { visits++; serve(it, visits == 1) } } catch (_: java.io.IOException) { } } }

        private fun serve(client: Socket, first: Boolean) {
            val input = DataInputStream(client.getInputStream().buffered()); val out = DataOutputStream(client.getOutputStream())
            try {
                input.readByte(); val c1 = ByteArray(1536).also(input::readFully)
                out.write(3); out.write(ByteArray(1536)); out.write(c1); out.flush()
                input.readFully(ByteArray(1536))
                var chunk = 128; var media = 0
                class Part { var time = 0; var type = 0; var length = 0; val body = ByteArrayOutputStream() }
                val parts = HashMap<Int, Part>()
                fun three() = (input.readUnsignedByte() shl 16) or input.readUnsignedShort()
                while (true) {
                    val head = input.readUnsignedByte(); val p = parts.getOrPut(head and 63) { Part() }
                    if (head ushr 6 == 0) { p.time = three(); p.length = three(); p.type = input.readUnsignedByte(); input.readInt() }
                    val piece = ByteArray(minOf(chunk, p.length - p.body.size())).also(input::readFully); p.body.write(piece)
                    if (p.body.size() < p.length) continue
                    val body = p.body.toByteArray(); p.body.reset()
                    got += Message(p.type, p.time, body)
                    when (p.type) {
                        1 -> chunk = DataInputStream(body.inputStream()).readInt()
                        20 -> {
                            val said = Rtmp.values(body)
                            when (said[0]) {
                                "connect" -> answer(out, "_result", said[1] as Double, "NetConnection.Connect.Success", "ok")
                                "createStream" -> answer(out, "_result", said[1] as Double, null, null)
                                "publish" -> if (refuse) answer(out, "onStatus", 0.0, "NetStream.Publish.BadName", "live/SECRET is busy") else answer(out, "onStatus", 0.0, "NetStream.Publish.Start", "go")
                            }
                        }
                        8, 9 -> if (first && ++media >= hangUpAfter) return
                    }
                }
            } catch (_: java.io.IOException) { }
        }

        private fun answer(out: DataOutputStream, name: String, id: Double, code: String?, words: String?) {
            val body = ByteArrayOutputStream(); val data = DataOutputStream(body)
            fun text(s: String) { data.writeShort(s.length); data.writeBytes(s) }
            data.write(2); text(name); data.write(0); data.writeDouble(id); data.write(5)
            if (code == null) { data.write(0); data.writeDouble(1.0) } else {
                data.write(3); text("code"); data.write(2); text(code); text("description"); data.write(2); text(words!!); data.write(byteArrayOf(0, 0, 9))
            }
            val b = body.toByteArray()
            out.write(3); out.write(byteArrayOf(0, 0, 0)); out.write(b.size ushr 16); out.writeShort(b.size); out.write(20); out.writeInt(0)
            b.toList().chunked(128).forEachIndexed { i, part -> if (i > 0) out.write(0xC3); out.write(part.toByteArray()) }
            out.flush()
        }
        override fun close() = socket.close()
    }

    private fun hex(s: String) = s.filter { !it.isWhitespace() }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    /** VPS, SPS and PPS of a 1088×1920 picture, made by x265. */
    private val config = hex(CONFIG)
    private val key = config + hex("00000001 2601") + ByteArray(9000) { (it % 250 + 1).toByte() }
    private val plain = hex("00000001 0201 11223344")
    private val aac = hex("1188")

    @Test fun sizeAndRecordOfTheVideo() {
        assertEquals(1088 to 1920, Nal.size(config))
        val record = Nal.hevcRecord(config)!!
        assertEquals(1, record[0].toInt()); assertEquals(3, record[22].toInt())
        assertNull(Nal.size(plain)); assertNull(Nal.hevcRecord(byteArrayOf()))
        assertArrayEquals(hex("00000006 0201 11223344"), Nal.withLengths(plain, true))
        assertEquals(9002 + 4, Nal.withLengths(key, true).size)
    }

    @Test fun recordOfH264() {
        val sps = hex("6742C01FAB"); val pps = hex("68CE3C80")
        assertArrayEquals(hex("0142C01F FFE1 0005 6742C01FAB 01 0004 68CE3C80"), Nal.avcRecord(hex("00000001") + sps + hex("00000001") + pps))
        assertNull(Nal.avcRecord(hex("00000001") + sps))
    }

    @Test fun addresses() {
        assertNotNull(Rtmp.server(" rtmps://a.rtmps.youtube.com:443/live2/ "))
        for (bad in listOf("", "http://a/live", "rtmp://a", "rtmp:///live", "не адрес")) assertNull(bad, Rtmp.server(bad))
        for (s in Settings.LIVE) if (s.url.isNotEmpty()) assertNotNull(s.title, Rtmp.server(s.url))
    }

    private fun live(server: Server, hevc: Boolean = true, test: suspend (Broadcast) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cast = Broadcast(scope, server.url, "SECRET", hevc, 30, 5_000_000) { _, _, _, _, _, settings, frame ->
            object : Transcoder {
                override val failed = false
                override fun feed(data: ByteArray, timeUs: Long): Boolean {
                    if (data === key) settings(hex("00000001 6742C01FAB 00000001 68CE3C80"))
                    frame(timeUs, data === key, hex("00000001 65AABB")); return true
                }
                override fun release() = Unit
            }
        }
        try { withTimeout(20_000) { test(cast) } } finally { cast.stop(); scope.cancel() }
    }

    @Test fun hevcGoesOutWithSoundFromTheFirstKeyFrame() = Server().use { server ->
        live(server) { cast ->
            cast.start()
            cast.sound(byteArrayOf(9), 900_000, aac)
            cast.video(plain, 950_000, false, config)
            cast.video(key, 1_000_000, true, config)
            cast.sound(byteArrayOf(7, 7), 1_020_000, aac)
            cast.video(plain, 1_033_000, false, config)
            cast.state.first { it.phase == Broadcast.Phase.LIVE }
            while (server.got.count { it.type == 9 } < 3 || server.got.count { it.type == 8 } < 2) delay(10)
            val video = server.got.filter { it.type == 9 }
            assertEquals(listOf(0, 0, 33), video.map { it.time })
            assertArrayEquals(hex("90") + "hvc1".toByteArray() + Nal.hevcRecord(config)!!, video[0].body)
            assertArrayEquals(hex("93") + "hvc1".toByteArray() + Nal.withLengths(key, true), video[1].body)
            assertEquals(0xA3.toByte(), video[2].body[0])
            val sound = server.got.filter { it.type == 8 }
            assertArrayEquals(hex("AF00 1188"), sound[0].body)
            assertArrayEquals(hex("AF01 0707"), sound[1].body); assertEquals(20, sound[1].time)
        }
    }

    @Test fun h264IsMadeOnThePhone() = Server().use { server ->
        live(server, hevc = false) { cast ->
            cast.start(); cast.video(key, 5_000_000, true, config); cast.video(plain, 5_040_000, false, config)
            while (server.got.count { it.type == 9 } < 3) delay(10)
            val video = server.got.filter { it.type == 9 }
            assertEquals(0x17, video[0].body[0].toInt()); assertEquals(0, video[0].body[1].toInt())
            assertArrayEquals(hex("17 01 000000 00000003 65AABB"), video[1].body)
            assertEquals(0x27, video[2].body[0].toInt()); assertEquals(40, video[2].time)
        }
    }

    @Test fun aBrokenConnectionIsTakenUpAgainWithAKeyFrame() = Server(hangUpAfter = 3).use { server ->
        live(server) { cast ->
            cast.start()
            var t = 0L
            while (server.visits < 2 || server.got.count { it.type == 9 && it.body[0] == 0x90.toByte() } < 2) {
                cast.video(if (t % 10 == 0L) key else plain, t * 33_000, t % 10 == 0L, config); t++; delay(10)
            }
            cast.state.first { it.phase == Broadcast.Phase.LIVE }
        }
    }

    @Test fun aRefusalIsToldWithoutTheKey() = Server(refuse = true).use { server ->
        live(server) { cast ->
            cast.start()
            val problem = cast.state.first { it.problem.isNotEmpty() }.problem
            assertTrue(problem, "busy" in problem); assertFalse(problem, "SECRET" in problem)
        }
    }

    @Test fun onlyExactWordsBeginABroadcast() {
        for (t in listOf("Начни эфир.", "Рая, начни прямую трансляцию", "Выйди в прямой эфир!", "Запусти стрим")) assertEquals(t, VoiceCommand.ON_AIR, VoiceCommand.of(t))
        for (t in listOf("Закончи эфир", "Стоп, трансляция!".replace("трансляция", "трансляцию"), "Конец эфира")) assertEquals(t, VoiceCommand.OFF_AIR, VoiceCommand.of(t))
        for (t in listOf("Когда начнётся прямой эфир?", "Не начинай эфир", "Включи прямой эфир Первого канала", "Эфир")) assertNull(t, VoiceCommand.of(t))
        assertNull(Learned.command("ON_AIR"))
    }

    private companion object { const val CONFIG = "0000000140010c01ffff01600000030090000003000003007892809000000001420101016000000300900000030000030078a00220801e05964a924caf016808000003000800000300f040000000014401c172b46240" }
}
