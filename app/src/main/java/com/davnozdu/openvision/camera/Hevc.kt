package com.davnozdu.openvision.camera

import java.io.ByteArrayOutputStream

/** The little that must be known about an Annex-B HEVC frame to put it into MP4. */
object Hevc {
    /** A frame that a player can start from. */
    fun isKey(frame: ByteArray): Boolean = units(frame).any { it.type in 16..23 }

    /** VPS, SPS and PPS out of [frame], with their start codes; null when it has none. */
    fun config(frame: ByteArray): ByteArray? {
        val sets = units(frame).filter { it.type in 32..34 }
        if (sets.isEmpty()) return null
        return ByteArrayOutputStream().also { out -> sets.forEach { out.write(frame, it.start, it.end - it.start) } }.toByteArray()
    }

    private class Unit(val type: Int, val start: Int, val end: Int)

    /** Units up to the first picture slice: nothing of interest comes after it, and slices are long. */
    private fun units(b: ByteArray): List<Unit> {
        val out = mutableListOf<Unit>()
        var at = next(b, 0)
        while (at >= 0) {
            val head = if (b[at + 2] == 1.toByte()) at + 3 else at + 4
            if (head >= b.size) break
            val type = (b[head].toInt() shr 1) and 0x3f
            val following = if (type < 32) -1 else next(b, head)
            out += Unit(type, at, if (following < 0) b.size else following)
            at = following
        }
        return out
    }

    /** Where the next 00 00 01 or 00 00 00 01 begins, or -1. */
    private fun next(b: ByteArray, from: Int): Int {
        val zero = 0.toByte()
        for (i in from..b.size - 4) if (b[i] == zero && b[i + 1] == zero && (b[i + 2] == 1.toByte() || (b[i + 2] == zero && b[i + 3] == 1.toByte()))) return i
        return -1
    }
}
