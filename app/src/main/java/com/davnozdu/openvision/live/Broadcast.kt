// After Visor by macedonga (https://github.com/macedonga/visor), Broadcast.kt, reworked for this app.
// SPDX-License-Identifier: AGPL-3.0-only, see docs/licenses/AGPL-3.0.txt
package com.davnozdu.openvision.live

import com.davnozdu.openvision.camera.LiveTap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/** Turns the HEVC of the glasses into H.264, for the services that take nothing else. */
interface Transcoder {
    val failed: Boolean
    /** false: there was no room for the frame, and only a key frame is of use now. */
    fun feed(data: ByteArray, timeUs: Long): Boolean
    fun release()
}

/** [settings] gets SPS and PPS, [frame] each frame: its time, whether it is a key one, and the data. */
typealias MakeTranscoder = (width: Int, height: Int, config: ByteArray, bitrate: Int, frameRate: Int, settings: (ByteArray) -> Unit, frame: (Long, Boolean, ByteArray) -> Unit) -> Transcoder

/** The video of the glasses on its way to a server. Frames wait in a queue, so a slow network never holds up the glasses; far behind,
 * it leaves out video up to the next key frame. A broken connection is tried again [RETRIES] times. */
class Broadcast(private val scope: CoroutineScope, private val url: String, private val key: String, private val hevc: Boolean,
                private val frameRate: Int, private val bitrate: Int, private val transcoder: MakeTranscoder) : LiveTap {
    enum class Phase { CONNECTING, LIVE, RECONNECTING, FAILED, ENDED }
    data class State(val phase: Phase = Phase.CONNECTING, val kbps: Int = 0, val problem: String = "")

    private class Item(val data: ByteArray, val timeUs: Long, val key: Boolean, val config: ByteArray, val sound: Boolean)

    private val now = MutableStateFlow(State())
    val state: StateFlow<State> = now
    private val queue = Channel<Item>(Channel.UNLIMITED)
    private val queued = AtomicLong()
    private var job: Job? = null
    @Volatile private var rtmp: Rtmp? = null
    @Volatile private var skipping = false

    fun start() { job = scope.launch(Dispatchers.IO) { run() } }

    override fun video(data: ByteArray, timeUs: Long, key: Boolean, config: ByteArray) {
        // Whoever writes may hang in the write itself, so it is looked after from here.
        rtmp?.let { if (it.stuck) it.abort() }
        if (queued.get() > BEHIND) skipping = true
        if (skipping) { if (!key || queued.get() > BEHIND / 2) return; skipping = false }
        put(Item(data, timeUs, key, config, false))
    }

    override fun sound(data: ByteArray, timeUs: Long, config: ByteArray) = put(Item(data, timeUs, false, config, true))

    private fun put(item: Item) {
        if (now.value.phase == Phase.FAILED || now.value.phase == Phase.ENDED) return
        if (item.sound && queued.get() > BEHIND) return
        queued.addAndGet(item.data.size.toLong())
        if (!queue.trySend(item).isSuccess) queued.addAndGet(-item.data.size.toLong())
    }

    private fun taken(item: Item) = item.also { queued.addAndGet(-it.data.size.toLong()) }

    fun stop() {
        now.update { it.copy(phase = Phase.ENDED, kbps = 0) }
        job?.cancel()
        queue.close()
        // Blocking calls do not hear of the cancelling: after a second for the goodbye they are cut off.
        rtmp?.let { scope.launch { delay(1_000); it.abort() } }
    }

    private suspend fun run() {
        var tries = 0
        while (currentCoroutineContext().isActive) {
            val connection = Rtmp(url, key).also { rtmp = it }
            try {
                connection.connect(scope)
                send(connection) { tries = 0 }
                return
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) return
                val why = connection.failure ?: (e as? IOException)?.message ?: "Сервер не отвечает"
                if (++tries > RETRIES) {
                    now.value = State(Phase.FAILED, problem = why)
                    queue.close()
                    return
                }
                now.update { if (it.phase == Phase.ENDED) it else State(if (it.phase == Phase.CONNECTING) it.phase else Phase.RECONNECTING, problem = why) }
                delay(minOf(1_000L shl tries, 16_000L))
                // What has piled up meanwhile is old: begin again with a key frame.
                skipping = true
                while (true) taken(queue.tryReceive().getOrNull() ?: break)
            } finally { connection.close() }
        }
    }

    private suspend fun send(to: Rtmp, onLive: () -> Unit) {
        var first = -1L
        var config = ByteArray(0)
        var size = 0 to 0
        var soundConfig: ByteArray? = null
        var making: Transcoder? = null
        var waitForKey = true
        var sent = 0L
        var since = System.nanoTime()
        fun ms(timeUs: Long) = ((timeUs - first) / 1000).coerceAtLeast(0)
        try {
            for (item in queue) {
                taken(item)
                to.failure?.let { throw IOException(it) }
                if (item.sound) {
                    if (first < 0 || item.timeUs < first) continue
                    // Another microphone has another rate, and the server must know it first.
                    if (soundConfig?.contentEquals(item.config) != true) { to.soundSettings(item.config); soundConfig = item.config }
                    to.sound(ms(item.timeUs), item.data)
                } else {
                    if (waitForKey && !item.key) continue
                    if (!config.contentEquals(item.config)) {
                        val real = Nal.size(item.config) ?: throw IOException("Видео с очков не читается")
                        // Servers do not take another size in the middle: begin anew.
                        if (first >= 0 && real != size) throw IOException("Размер видео изменился")
                        config = item.config
                        size = real
                        if (first < 0) to.describe(size.first, size.second, frameRate, hevc)
                        if (hevc) to.videoSettings(true, Nal.hevcRecord(config)!!)
                    }
                    if (first < 0) first = item.timeUs
                    if (hevc) {
                        val units = Nal.withLengths(item.data, dropHevcSets = true)
                        if (units.isNotEmpty()) to.video(true, ms(item.timeUs), item.key, units)
                        waitForKey = false
                    } else {
                        val codec = making ?: transcoder(size.first, size.second, config, bitrate, frameRate,
                            { settings -> try { Nal.avcRecord(settings)?.let { to.videoSettings(false, it) } } catch (_: IOException) { to.abort() } },
                            { time, isKey, data -> try { to.video(false, ms(time), isKey, Nal.withLengths(data, dropHevcSets = false)) } catch (_: IOException) { to.abort() } }).also { making = it }
                        if (codec.failed) throw IOException("Кодировщик телефона остановился")
                        waitForKey = !codec.feed(item.data, item.timeUs)
                    }
                    if (now.value.phase != Phase.LIVE) { onLive(); now.update { if (it.phase == Phase.ENDED) it else State(Phase.LIVE) } }
                }
                sent += item.data.size
                val passed = (System.nanoTime() - since) / 1_000_000
                if (passed >= 1_000) {
                    val kbps = (sent * 8 / passed).toInt()
                    now.update { if (it.phase == Phase.LIVE) it.copy(kbps = kbps) else it }
                    sent = 0; since = System.nanoTime()
                }
            }
        } finally { making?.release() }
    }

    private companion object {
        const val RETRIES = 5
        /** About eight seconds of video. */
        const val BEHIND = 4_000_000L
    }
}
