package com.davnozdu.openvision.speech

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

/** AAC packets one after another, each with a header of its own: such a file is readable to its last whole packet, however it broke off. */
object Adts {
    /** Samples in one packet. */
    const val PACKET = 1024
    private val RATES = listOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000)

    /** Before a packet of [size] bytes; AAC-LC, one channel. */
    fun header(rate: Int, size: Int): ByteArray {
        val all = size + 7
        return byteArrayOf(0xFF.toByte(), 0xF1.toByte(), (0x40 or (RATES.indexOf(rate) shl 2)).toByte(), (0x40 or (all shr 11)).toByte(),
            (all shr 3).toByte(), ((all and 7 shl 5) or 0x1F).toByte(), 0xFC.toByte())
    }

    /** The AudioSpecificConfig for the same sound. */
    fun config(rate: Int): ByteArray = RATES.indexOf(rate).let { byteArrayOf((0x10 or (it shr 1)).toByte(), ((it and 1 shl 7) or 0x08).toByte()) }

    /** The next packet, or null at the end or where the file broke off. */
    fun next(from: InputStream): ByteArray? = try {
        val head = from.exactly(7)
        val size = ((head[3].toInt() and 3) shl 11) or ((head[4].toInt() and 0xFF) shl 3) or ((head[5].toInt() and 0xFF) shr 5)
        if (head[0] != 0xFF.toByte() || head[1] != 0xF1.toByte() || size <= 7) null else from.exactly(size - 7)
    } catch (_: EOFException) { null }

    private fun InputStream.exactly(n: Int) = ByteArray(n).also { DataInputStream(this).readFully(it) }
}
