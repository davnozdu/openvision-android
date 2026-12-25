package com.davnozdu.openvision

import com.davnozdu.openvision.camera.Pacer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PacerTest {
    private val step = 33_333L

    @Test fun evenFramesAreNotHeld() {
        val pacer = Pacer()
        for (i in 0 until 300L) assertTrue(pacer.showAt(i * step, 5_000_000 + i * step) - (5_000_000 + i * step) < 100)
    }

    @Test fun burstsComeOutEven() {
        val pacer = Pacer()
        // Every third frame is on time, the others are 20 and 40 ms late.
        val shown = (0 until 90L).map { pacer.showAt(it * step, 1_000_000 + it * step + it % 3 * 20_000) }
        for ((a, b) in shown.drop(10).zipWithNext()) assertEquals(step.toDouble(), (b - a).toDouble(), 1_500.0)
    }

    @Test fun neverBeforeArrivalAndNeverLongAfter() {
        val pacer = Pacer()
        for (i in 0 until 200L) {
            val arrived = i * step + (i * 7919 % 400) * 1000
            assertTrue(pacer.showAt(i * step, arrived) - arrived in 0..130_000)
        }
    }

    @Test fun aPauseStartsAfresh() {
        val pacer = Pacer()
        pacer.showAt(0, 0)
        assertEquals(9_000_000, pacer.showAt(step, 9_000_000))
    }
}
