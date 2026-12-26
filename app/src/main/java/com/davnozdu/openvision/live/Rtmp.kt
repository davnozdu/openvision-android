// From Visor by macedonga (https://github.com/macedonga/visor), Rtmp.kt and RtmpLink.android.kt, reworked for this app.
// SPDX-License-Identifier: AGPL-3.0-only, see docs/licenses/AGPL-3.0.txt
package com.davnozdu.openvision.live

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.withLock
import kotlin.random.Random

/** Sends live video to an RTMP server, rtmp:// or rtmps://. HEVC goes out as enhanced RTMP, H.264 and AAC the classic way.
 * One instance is one connection: it throws at the first failure and is not used again. */
class Rtmp(private val url: String, private val key: String) {
    private lateinit var socket: Socket
    private lateinit var input: DataInputStream
    private lateinit var output: OutputStream
    @Volatile private var tcp: Socket? = null
    private val writing = ReentrantLock()
    private var chunkOut = 128
    private var chunkIn = 128
    private var stream = 0
    private var call = 1.0
    private val waiting = HashMap<Double, CompletableDeferred<List<Any?>>>()
    private val published = CompletableDeferred<String>()
    private var reader: Job? = null
    private var received = 0L
    private var acknowledged = 0L
    private var window = 2_500_000L
    /** When the write that still goes on began; 0: none. */
    @Volatile private var writingSince = 0L

    /** Why it ended, once it has. */
    @Volatile var failure: String? = null
        private set

    /** The network takes nothing for so long that waiting on is useless. */
    val stuck get() = writingSince.let { it != 0L && System.nanoTime() - it > STUCK_NS }

    suspend fun connect(scope: CoroutineScope) = withContext(Dispatchers.IO) {
        val server = server(url) ?: throw IOException("Адрес сервера неверный")
        open(server)
        handshake()
        socket.soTimeout = 0
        reader = scope.launch(Dispatchers.IO) { read() }
        send(2, 0, SET_CHUNK, 0, int32(CHUNK))
        chunkOut = CHUNK
        withTimeout(ANSWER_MS) {
            ask("connect", linkedMapOf("app" to server.path.trim('/'), "type" to "nonprivate", "flashVer" to "FMLE/3.0 (compatible; Raya)",
                "tcUrl" to url.trim().trimEnd('/'), "fourCcList" to listOf("hvc1")))
        }
        tell("releaseStream", null, key)
        tell("FCPublish", null, key)
        stream = (withTimeout(ANSWER_MS) { ask("createStream", null) }.getOrNull(1) as? Double)?.toInt() ?: 1
        command(stream, "publish", 0.0, null, key, "live")
        val status = withTimeout(ANSWER_MS) { published.await() }
        if (status != STARTED) throw IOException(failure ?: status)
    }

    private fun open(server: URI) {
        val secure = server.scheme.equals("rtmps", ignoreCase = true)
        val plain = Socket().apply { tcpNoDelay = true }
        tcp = plain
        plain.connect(InetSocketAddress(server.host, if (server.port > 0) server.port else if (secure) 443 else 1935), 8_000)
        // For a server that lets in and never answers.
        plain.soTimeout = ANSWER_MS.toInt()
        socket = if (!secure) plain else {
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, server.host, plain.port, true) as SSLSocket
            tls.startHandshake()
            // The socket itself checks the chain of certificates but not the name.
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(server.host, tls.session)) { tls.close(); throw SSLPeerUnverifiedException("Чужой сертификат сервера") }
            tls
        }
        input = DataInputStream(socket.getInputStream().buffered(1 shl 16))
        output = BufferedOutputStream(socket.getOutputStream(), 1 shl 16)
    }

    private fun handshake() {
        val ours = Random.nextBytes(1536)
        ours.fill(0, 0, 8)
        output.write(3); output.write(ours); output.flush()
        if (input.readUnsignedByte() != 3) throw IOException("Это не сервер RTMP")
        val theirs = ByteArray(1536).also(input::readFully)
        output.write(theirs); output.flush()
        input.readFully(ByteArray(1536))
    }

    /** What the stream is, once, before the video. */
    fun describe(width: Int, height: Int, frameRate: Int, hevc: Boolean) {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        amf(data, "@setDataFrame")
        amf(data, "onMetaData")
        val words = linkedMapOf<String, Any?>("width" to width, "height" to height, "framerate" to frameRate,
            "videocodecid" to if (hevc) HVC1.fold(0) { n, c -> (n shl 8) or c.code } else 7, "audiocodecid" to 10, "encoder" to "Raya")
        data.write(8); data.writeInt(words.size)
        properties(data, words)
        send(4, 0, DATA, stream, out.toByteArray())
    }

    /** The decoder's settings: a record out of [Nal]. */
    fun videoSettings(hevc: Boolean, record: ByteArray) =
        send(6, 0, VIDEO, stream, (if (hevc) byteArrayOf(0x90.toByte()) + HVC1.toByteArray() else byteArrayOf(0x17, 0, 0, 0, 0)) + record)

    /** One frame with lengths before its units, [ms] from the beginning. */
    fun video(hevc: Boolean, ms: Long, key: Boolean, units: ByteArray) =
        send(6, ms, VIDEO, stream, (if (hevc) byteArrayOf((if (key) 0x93 else 0xA3).toByte()) + HVC1.toByteArray() else byteArrayOf(if (key) 0x17 else 0x27, 1, 0, 0, 0)) + units)

    fun soundSettings(config: ByteArray) = send(4, 0, AUDIO, stream, byteArrayOf(AAC, 0) + config)
    fun sound(ms: Long, frame: ByteArray) = send(4, ms, AUDIO, stream, byteArrayOf(AAC, 1) + frame)

    fun close() {
        // A writer that hangs holds the lock: then no goodbye is said.
        if (stream != 0 && failure == null && writing.tryLock(500, TimeUnit.MILLISECONDS)) try {
            tell("FCUnpublish", null, key)
            command(0, "deleteStream", 0.0, null, stream.toDouble())
        } catch (_: IOException) { } finally { writing.unlock() }
        reader?.cancel()
        abort()
    }

    /** From any thread, even under a read or a write that hangs. */
    fun abort() { try { tcp?.close() } catch (_: IOException) { } }

    private suspend fun ask(name: String, vararg args: Any?): List<Any?> {
        val answer = CompletableDeferred<List<Any?>>()
        val id = call++
        synchronized(waiting) { failure?.let { throw IOException(it) }; waiting[id] = answer }
        command(0, name, id, *args)
        return answer.await()
    }

    private fun tell(name: String, vararg args: Any?) = command(0, name, call++, *args)

    private fun command(on: Int, name: String, id: Double, vararg args: Any?) {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        amf(data, name); amf(data, id)
        for (a in args) amf(data, a)
        send(if (on == 0) 3 else 5, 0, COMMAND, on, out.toByteArray())
    }

    /** One message in pieces: a full header first, the shortest ones after it. */
    private fun send(channel: Int, ms: Long, type: Int, on: Int, body: ByteArray) = writing.withLock {
        writingSince = System.nanoTime()
        try {
            val long = ms >= 0xFFFFFF
            fun number(v: Int, bytes: Int) { for (i in bytes - 1 downTo 0) output.write(v ushr (8 * i)) }
            output.write(channel)
            number(if (long) 0xFFFFFF else ms.toInt(), 3)
            number(body.size, 3)
            output.write(type)
            for (i in 0..3) output.write(on ushr (8 * i))
            if (long) number(ms.toInt(), 4)
            var at = 0
            while (at < body.size) {
                if (at > 0) { output.write(0xC0 or channel); if (long) number(ms.toInt(), 4) }
                val n = minOf(chunkOut, body.size - at)
                output.write(body, at, n)
                at += n
            }
            output.flush()
        } finally { writingSince = 0 }
    }

    private class Partial { var type = 0; var length = 0; var long = false; val body = ByteArrayOutputStream() }

    private fun read() {
        val partial = HashMap<Int, Partial>()
        fun three() = (input.readUnsignedByte() shl 16) or input.readUnsignedShort()
        val why = try {
            while (true) {
                val first = input.readUnsignedByte()
                val channel = when (val id = first and 0x3F) { 0 -> 64 + input.readUnsignedByte(); 1 -> 64 + input.readUnsignedByte() + input.readUnsignedByte() * 256; else -> id }
                val header = first ushr 6
                val p = partial.getOrPut(channel) { Partial() }
                if (header <= 2) p.long = three() == 0xFFFFFF
                if (header <= 1) { p.length = three(); p.type = input.readUnsignedByte() }
                if (header == 0) input.readInt()
                if (p.long) input.readInt()
                val piece = ByteArray(minOf(chunkIn, p.length - p.body.size())).also(input::readFully)
                p.body.write(piece)
                received += piece.size + 12
                if (received - acknowledged >= window / 2) { acknowledged = received; send(2, 0, ACK, 0, int32(received.toInt())) }
                if (p.body.size() >= p.length) { val body = p.body.toByteArray(); p.body.reset(); heard(p.type, body) }
            }
            @Suppress("UNREACHABLE_CODE") ""
        } catch (e: Exception) { if (e is java.io.EOFException) "Сервер закрыл связь" else "Связь с сервером прервалась" }
        synchronized(waiting) {
            if (failure == null) failure = why
            waiting.values.forEach { it.completeExceptionally(IOException(failure)) }
        }
        published.completeExceptionally(IOException(failure))
    }

    private fun heard(type: Int, body: ByteArray) {
        fun int() = DataInputStream(ByteArrayInputStream(body)).readInt()
        when (type) {
            SET_CHUNK -> chunkIn = (int() and Int.MAX_VALUE).coerceAtLeast(1)
            WINDOW -> window = int().toLong().coerceAtLeast(2)
            // «Are you there?»
            CONTROL -> if (body.size >= 6 && body[1].toInt() == 6) send(2, 0, CONTROL, 0, byteArrayOf(0, 7) + body.copyOfRange(2, 6))
            COMMAND -> {
                val said = values(body)
                val info = said.getOrNull(3) as? Map<*, *>
                // Servers like to repeat the key in their answers, and it is a secret.
                val words = (info?.get("description") ?: info?.get("code") ?: "Сервер отказал").toString().replace(key, "…")
                val answer = { synchronized(waiting) { waiting.remove(said.getOrNull(1) as? Double ?: 0.0) } }
                when (said.getOrNull(0)) {
                    "_result" -> answer()?.complete(said.drop(2))
                    "_error" -> answer()?.let { failure = words; it.completeExceptionally(IOException(words)) }
                    "onStatus" -> {
                        val code = info?.get("code")?.toString().orEmpty()
                        if (code == STARTED) published.complete(code)
                        else if (code.startsWith("NetStream.Publish") || info?.get("level") == "error") { failure = words; published.complete(code) }
                    }
                }
            }
        }
    }

    companion object {
        private const val STARTED = "NetStream.Publish.Start"
        private const val HVC1 = "hvc1"
        private const val AAC: Byte = 0xAF.toByte()
        private const val SET_CHUNK = 1
        private const val ACK = 3
        private const val CONTROL = 4
        private const val WINDOW = 5
        private const val AUDIO = 8
        private const val VIDEO = 9
        private const val DATA = 18
        private const val COMMAND = 20
        private const val CHUNK = 4096
        private const val ANSWER_MS = 10_000L
        private const val STUCK_NS = 10_000_000_000L

        /** null: not the address of an RTMP server, which has a host and the name of an application, like rtmp://host/live. */
        fun server(url: String): URI? = try {
            URI(url.trim().trimEnd('/')).takeIf { (it.scheme.equals("rtmp", true) || it.scheme.equals("rtmps", true)) && !it.host.isNullOrEmpty() && it.path.orEmpty().trim('/').isNotEmpty() }
        } catch (_: URISyntaxException) { null }

        private fun int32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

        private fun amf(out: DataOutputStream, value: Any?) {
            when (value) {
                null -> out.write(5)
                is Number -> { out.write(0); out.writeDouble(value.toDouble()) }
                is Map<*, *> -> { out.write(3); properties(out, value) }
                is List<*> -> { out.write(10); out.writeInt(value.size); value.forEach { amf(out, it) } }
                else -> { out.write(2); text(out, value.toString()) }
            }
        }
        private fun properties(out: DataOutputStream, values: Map<*, *>) {
            for ((k, v) in values) { text(out, k.toString()); amf(out, v) }
            out.write(byteArrayOf(0, 0, 9))
        }
        private fun text(out: DataOutputStream, s: String) { val b = s.toByteArray(); out.writeShort(b.size); out.write(b) }

        /** The values of a command; what comes after something unknown is left out. */
        internal fun values(body: ByteArray): List<Any?> {
            val input = DataInputStream(ByteArrayInputStream(body))
            val out = ArrayList<Any?>()
            try { while (input.available() > 0) out += value(input) } catch (_: IOException) { }
            return out
        }
        private fun word(input: DataInputStream, size: Int): String {
            if (size < 0 || size > input.available()) throw IOException("ends early")
            return String(ByteArray(size).also(input::readFully))
        }
        private fun value(input: DataInputStream): Any? = when (input.readUnsignedByte()) {
            0 -> input.readDouble()
            1 -> input.readUnsignedByte() != 0
            2 -> word(input, input.readUnsignedShort())
            3 -> fields(input)
            5, 6 -> null
            8 -> { input.readInt(); fields(input) }
            12 -> word(input, input.readInt())
            else -> throw IOException("unknown value")
        }
        private fun fields(input: DataInputStream): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            while (true) {
                val name = word(input, input.readUnsignedShort())
                if (name.isEmpty()) { input.readUnsignedByte(); return out }
                out[name] = value(input)
            }
        }
    }
}
