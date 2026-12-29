package com.knj.keyweave.bridge.service

import org.junit.Assert.*
import org.junit.Test

class JoyConIdleSleepTest {
    @Test fun leftAndRightUseIndependentDeadlinesAndWakeStartsFresh() {
        var now = 0L
        val left = JoyConIdleActivity { now }
        val right = JoyConIdleActivity { now }
        now = 299_999
        assertEquals(1L, right.remaining(300_000))
        left.key(310, 1)
        left.key(310, 0)
        now++
        assertEquals(0L, right.remaining(300_000))
        assertEquals(299_999L, left.remaining(300_000))
        assertEquals(300_000L, JoyConIdleActivity { now }.remaining(300_000))
    }

    @Test fun heldKeysAndSticksProtectTheControllerUntilReleased() {
        var now = 0L
        val activity = JoyConIdleActivity { now }
        activity.key(313, 1)
        activity.stick(false, .1f, -.4f)
        now = 900_000
        assertNull(activity.remaining(300_000))
        activity.key(313, 0)
        activity.stick(false, .2f, 0f)
        assertNull(activity.remaining(300_000))
        activity.stick(false, .1f, 0f)
        assertEquals(300_000L, activity.remaining(300_000))
        now += 300_000
        activity.stick(false, -.2f, .15f)
        assertEquals(0L, activity.remaining(300_000))
    }

    @Test fun rawReportsIncludeRailButtonsAndIgnoreStatusBitsAndStickJitter() {
        val full = ByteArray(49).apply {
            this[0] = 0x30
            this[4] = 0x80.toByte() // Charging-grip status
            this[6] = 0x45
            this[18] = 0x12
        }
        assertEquals(false, joyConInputButtonsHeld(full, full.size))
        full[3] = 0x20
        assertEquals(true, joyConInputButtonsHeld(full, full.size))
        val simple = ByteArray(12).apply { this[0] = 0x3f; this[3] = 2 }
        assertEquals(false, joyConInputButtonsHeld(simple, simple.size))
        simple[1] = 0x10
        assertEquals(true, joyConInputButtonsHeld(simple, simple.size))
        assertNull(joyConInputButtonsHeld(simple, 11))

        var now = 0L
        val activity = JoyConIdleActivity { now }
        activity.buttons(true)
        now = 300_000
        assertNull(activity.remaining(300_000))
        activity.buttons(false)
        now = 450_000
        activity.buttons(false)
        assertEquals(150_000L, activity.remaining(300_000))
    }
}
