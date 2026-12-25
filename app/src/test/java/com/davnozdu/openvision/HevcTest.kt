package com.davnozdu.openvision

import com.davnozdu.openvision.camera.Hevc
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HevcTest {
    private fun unit(type: Int, vararg body: Int, long: Boolean = true) =
        ((if (long) listOf(0, 0, 0, 1) else listOf(0, 0, 1)) + (type shl 1) + 1 + body.toList()).map { it.toByte() }.toByteArray()

    private val sets = unit(32, 5) + unit(33, 6, 7, long = false) + unit(34, 8)

    @Test fun keyFrameWithParameterSets() {
        val frame = sets + unit(19, 1, 2, 3)
        assertTrue(Hevc.isKey(frame))
        assertArrayEquals(sets, Hevc.config(frame))
    }

    @Test fun ordinaryFrameAndLoneConfig() {
        assertFalse(Hevc.isKey(unit(1, 9, 9, 9)))
        assertNull(Hevc.config(unit(1, 9, 9, 9)))
        assertFalse(Hevc.isKey(sets))
        assertArrayEquals(sets, Hevc.config(sets))
    }

    @Test fun rubbishIsHarmless() {
        for (b in listOf(byteArrayOf(), byteArrayOf(0, 0, 1), byteArrayOf(0, 0, 0, 1), byteArrayOf(1, 2, 3, 4, 5))) {
            assertFalse(Hevc.isKey(b))
            assertNull(Hevc.config(b))
        }
    }
}
