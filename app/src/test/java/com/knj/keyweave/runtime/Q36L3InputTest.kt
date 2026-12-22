package com.knj.keyweave.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Q36L3InputTest {
    @Test fun emitsOneDownAndOneUpAcrossRepeatedReports() {
        val input = Q36L3Input()

        assertNull(input.sample(frame()))
        assertEquals(true, input.sample(frame(0x96)))
        repeat(100) { assertNull(input.sample(frame(0x96))) }
        assertTrue(input.pressed)
        assertEquals(false, input.sample(frame()))
        repeat(100) { assertNull(input.sample(frame())) }
        assertFalse(input.pressed)
    }

    @Test fun keepsL3HeldWhileOtherPhysicalKeysChangeOrMoveItToAnotherSlot() {
        val input = Q36L3Input()

        assertEquals(true, input.sample(frame(0x96)))
        assertNull(input.sample(frame(0xA2, 0x96)))
        assertNull(input.sample(frame(0xA6, 0xA4, 0x96)))
        assertNull(input.sample(frame(0x96)))
        assertEquals(false, input.sample(frame(0xA2)))
    }

    @Test fun ignoresOrdinaryButtons() {
        val input = Q36L3Input()

        for (key in listOf(0xA2, 0xA6, 0xA4)) {
            assertNull(input.sample(frame(key)))
            assertNull(input.sample(frame()))
        }
        assertFalse(input.pressed)
    }

    @Test fun malformedReportsCannotReleaseAPressedL3() {
        val input = Q36L3Input()
        input.sample(frame(0x96))

        assertNull(input.sample(frame().copyOf(19)))
        assertNull(input.sample(frame(1)))
        assertNull(input.sample(frame(2, 0x96)))
        assertNull(input.sample(frame(3)))
        assertTrue(input.pressed)
        assertEquals(false, input.sample(frame()))
    }

    @Test fun handlesCapturedCompactKeyboardFormat() {
        val input = Q36L3Input()
        val down = frame(0xA2, 0x96).also { it[1] = 0x20 }
        val up = frame(0xA2).also { it[1] = 0x20 }

        assertEquals(true, input.sample(down))
        assertNull(input.sample(down))
        assertEquals(false, input.sample(up))
    }

    private fun frame(vararg keys: Int): ByteArray = ByteArray(20).apply {
        this[0] = 0x11
        this[1] = 0x14
        this[2] = 0x0F
        for (index in 3..6) this[index] = 0x80.toByte()
        keys.forEachIndexed { index, key -> this[9 + index] = key.toByte() }
    }
}
