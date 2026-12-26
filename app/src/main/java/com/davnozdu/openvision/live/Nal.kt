// From Visor by macedonga (https://github.com/macedonga/visor), Hevc.kt and VideoCodec.kt, shortened for this app.
// SPDX-License-Identifier: AGPL-3.0-only, see docs/licenses/AGPL-3.0.txt
package com.davnozdu.openvision.live

import java.io.ByteArrayOutputStream

/** What RTMP must know about HEVC and H.264: their units with lengths instead of start codes, and the decoder's settings as a record. */
object Nal {
    /** The units of an Annex-B buffer, without their start codes. */
    fun units(data: ByteArray): List<ByteArray> {
        val starts = ArrayList<Int>()
        val ends = ArrayList<Int>()
        var i = 0
        while (i + 2 < data.size) {
            if (data[i] == ZERO && data[i + 1] == ZERO && data[i + 2] == ONE) {
                // A four-byte start code leaves its leading zero on the unit before.
                if (starts.isNotEmpty()) ends += if (i > 0 && data[i - 1] == ZERO) i - 1 else i
                starts += i + 3
                i += 3
            } else i++
        }
        if (starts.isEmpty()) return emptyList()
        ends += data.size
        return starts.indices.filter { ends[it] - starts[it] >= 2 }.map { data.copyOfRange(starts[it], ends[it]) }
    }

    private fun hevcType(unit: ByteArray) = (unit[0].toInt() shr 1) and 0x3F
    private fun avcType(unit: ByteArray) = unit[0].toInt() and 0x1F

    /** Four-byte lengths before the units, as RTMP carries them; HEVC parameter sets go separately. */
    fun withLengths(data: ByteArray, dropHevcSets: Boolean): ByteArray {
        val out = ByteArrayOutputStream(data.size + 16)
        for (unit in units(data)) {
            if (dropHevcSets && hevcType(unit) in 32..34) continue
            for (shift in intArrayOf(24, 16, 8, 0)) out.write(unit.size ushr shift)
            out.write(unit)
        }
        return out.toByteArray()
    }

    class Sps(val width: Int, val height: Int, val profile: ByteArray, val chroma: Int, val depthLuma: Int, val depthChroma: Int)

    /** Width and height out of HEVC parameter sets: the glasses do not always send the size that was asked for. */
    fun size(config: ByteArray): Pair<Int, Int>? = sps(config)?.let { it.width to it.height }

    private fun sps(config: ByteArray): Sps? = units(config).firstOrNull { hevcType(it) == 33 }?.let(::hevcSps)

    private fun hevcSps(unit: ByteArray): Sps? = try {
        val r = Bits(unescape(unit), 2)
        r.bits(4)
        val layers = r.bits(3)
        r.bits(1)
        val profile = ByteArray(12) { r.bits(8).toByte() }
        val present = BooleanArray(layers)
        val levels = BooleanArray(layers)
        for (i in 0 until layers) { present[i] = r.bits(1) == 1; levels[i] = r.bits(1) == 1 }
        if (layers > 0) r.skip(2 * (8 - layers))
        for (i in 0 until layers) { if (present[i]) r.skip(88); if (levels[i]) r.skip(8) }
        r.ue()
        val chroma = r.ue()
        if (chroma == 3) r.bits(1)
        var width = r.ue()
        var height = r.ue()
        if (r.bits(1) == 1) {
            val across = if (chroma == 1 || chroma == 2) 2 else 1
            val down = if (chroma == 1) 2 else 1
            width -= across * (r.ue() + r.ue())
            height -= down * (r.ue() + r.ue())
        }
        Sps(width, height, profile, chroma, r.ue() + 8, r.ue() + 8)
    } catch (_: IndexOutOfBoundsException) { null }

    /** HEVCDecoderConfigurationRecord, ISO/IEC 14496-15. */
    fun hevcRecord(config: ByteArray): ByteArray? {
        val sets = units(config).groupBy(::hevcType)
        val sps = sps(config) ?: return null
        val out = ByteArrayOutputStream()
        out.write(1)
        out.write(sps.profile)
        out.write(0xF0); out.write(0)
        out.write(0xFC)
        out.write(0xFC or sps.chroma)
        out.write(0xF8 or (sps.depthLuma - 8))
        out.write(0xF8 or (sps.depthChroma - 8))
        out.write(0); out.write(0) // average frame rate unknown
        out.write(0x0F) // one temporal layer, four-byte lengths
        val types = listOf(32, 33, 34).filter { sets[it] != null }
        out.write(types.size)
        for (type in types) {
            out.write(0x80 or type)
            val units = sets.getValue(type)
            out.write(units.size ushr 8); out.write(units.size)
            for (u in units) { out.write(u.size ushr 8); out.write(u.size); out.write(u) }
        }
        return out.toByteArray()
    }

    /** AVCDecoderConfigurationRecord out of SPS and PPS. */
    fun avcRecord(config: ByteArray): ByteArray? {
        val units = units(config)
        val sps = units.firstOrNull { avcType(it) == 7 && it.size >= 4 } ?: return null
        val pps = units.filter { avcType(it) == 8 }.ifEmpty { return null }
        val out = ByteArrayOutputStream()
        out.write(1)
        out.write(sps, 1, 3)
        out.write(0xFF); out.write(0xE1)
        out.write(sps.size ushr 8); out.write(sps.size); out.write(sps)
        out.write(pps.size)
        for (p in pps) { out.write(p.size ushr 8); out.write(p.size); out.write(p) }
        return out.toByteArray()
    }

    /** Without the bytes that keep start codes out of a unit's inside. */
    private fun unescape(unit: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(unit.size)
        var zeros = 0
        for (b in unit) {
            if (zeros >= 2 && b == 3.toByte()) { zeros = 0; continue }
            out.write(b.toInt())
            zeros = if (b == ZERO) zeros + 1 else 0
        }
        return out.toByteArray()
    }

    private class Bits(private val data: ByteArray, startByte: Int) {
        private var at = startByte * 8
        fun bits(n: Int): Int {
            var v = 0
            repeat(n) { v = (v shl 1) or ((data[at ushr 3].toInt() shr (7 - (at and 7))) and 1); at++ }
            return v
        }
        fun skip(n: Int) { at += n }
        fun ue(): Int {
            var zeros = 0
            while (bits(1) == 0) zeros++
            return (1 shl zeros) - 1 + bits(zeros)
        }
    }

    private const val ZERO: Byte = 0
    private const val ONE: Byte = 1
}
