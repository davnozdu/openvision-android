package com.davnozdu.openvision

import com.davnozdu.openvision.speech.Loudness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class LoudnessTest {
    private fun tone(peak: Double, n: Int = 1600) = ShortArray(n) { (sin(2 * PI * it / 40) * peak * 32767).toInt().toShort() }

    @Test fun `quiet and loud phrases come out equally loud`() {
        val l = Loudness()
        val a = Loudness.level(l.apply(tone(0.05)), 1600)
        val b = Loudness.level(l.apply(tone(0.6)), 1600)
        assertEquals(-20f, a, 0.5f)
        assertEquals(a, b, 0.5f)
    }

    @Test fun `noise makes it louder, without clipping`() {
        val l = Loudness()
        val calm = Loudness.level(l.apply(tone(0.3)), 1600)
        repeat(1000) { l.hear(tone(0.1), 1600) }
        val out = l.apply(tone(0.3))
        assertTrue(Loudness.level(out, out.size) > calm + 4)
        assertTrue(out.all { it > -32768 && it < 32767 })
        repeat(30) { l.hear(tone(0.001), 1600) }
        assertEquals(0f, l.extra, 0.1f)
    }

    @Test fun `silence stays silence`() {
        assertTrue(Loudness().apply(ShortArray(100)).all { it.toInt() == 0 })
        assertEquals(0, Loudness().apply(ShortArray(0)).size)
    }
}
