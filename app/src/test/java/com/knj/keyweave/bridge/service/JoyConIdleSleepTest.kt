package com.knj.keyweave.bridge.service

import org.junit.Assert.*
import org.junit.Test

class JoyConIdleSleepTest {
    @Test fun voltageReplyRequiresTheExpectedSubcommandAndValidPayload() {
        val reply = ByteArray(49).apply {
            this[0] = 0x21
            this[2] = 0x76
            this[13] = 0xd0.toByte()
            this[14] = 0x50
            this[15] = 0xe1.toByte()
            this[16] = 0x05
        }
        assertEquals(JoyConControllerState(false, 0x76, 3763), joyConControllerState(reply, 17, 0x50))
        assertNull(joyConControllerState(reply, reply.size))
        assertNull(joyConControllerState(reply, 14, 0x50))
        assertEquals(JoyConControllerState(false, 0x76), joyConControllerState(reply, 16, 0x50))

        reply[13] = 0
        assertNull(joyConControllerState(reply, reply.size, 0x50))
        reply[13] = 0x80.toByte()
        assertNull(joyConControllerState(reply, reply.size, 0x50)?.voltageMillivolts)
        reply[13] = 0xd0.toByte()
        reply[16] = 0
        assertNull(joyConControllerState(reply, reply.size, 0x50)?.voltageMillivolts)
    }

    @Test fun controllerStateCarriesButtonsAndBatteryInAnAcknowledgedReply() {
        val reply = ByteArray(49)
        reply[0] = 0x21
        reply[2] = 0x96.toByte()
        reply[5] = 0x40
        reply[13] = 0x80.toByte()
        assertEquals(JoyConControllerState(true, 0x96), joyConControllerState(reply, reply.size))
        assertNull(joyConControllerState(reply, 14))

        reply[14] = 0x03
        assertNull(joyConControllerState(reply, reply.size))
        reply[14] = 0x00
        reply[13] = 0
        assertNull(joyConControllerState(reply, reply.size))
        reply[13] = 0x80.toByte()
        reply[0] = 0x30
        assertNull(joyConControllerState(reply, reply.size))
    }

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
