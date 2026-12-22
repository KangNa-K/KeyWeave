package com.knj.keyweave.bridge.service

import org.junit.Assert.*
import org.junit.Test

internal fun stylusCapabilities(path: String = "/dev/input/event37", key: String = "BTN_DIGI"): String = """
    add device 1: $path
      name: "test-pen"
      events:
        KEY (0001): KEY_HOMEPAGE
                    $key BTN_TOUCH BTN_TOOL_RUBBER
        ABS (0003): ABS_X : value -4, min -100, max 16714, fuzz 4, flat 0, resolution 0
                    ABS_Y : value 200, min -200, max 26712, fuzz 4, flat 0, resolution 0
      input props:
        <none>
""".trimIndent()


internal fun samsungHoverCapabilities(path: String = "/dev/input/event12"): String = """
    add device 1: $path
      name: "sec_e-pen"
      events:
        KEY (0001): KEY_HOMEPAGE 00fd BTN_DIGI* BTN_TOOL_RUBBER
                    BTN_TOUCH BTN_STYLUS
        ABS (0003): ABS_X : value 10287, min 0, max 16714, fuzz 4, flat 0, resolution 0
                    ABS_Y : value 22018, min 0, max 26712, fuzz 4, flat 0, resolution 0
                    ABS_PRESSURE : value 0, min 0, max 4095, fuzz 0, flat 0, resolution 0
                    ABS_DISTANCE : value 83, min 0, max 255, fuzz 0, flat 0, resolution 0
      input props:
        <none>
""".trimIndent()

class GeteventStylusParserTest {
    @Test fun subscriptionDuringAnExistingPenStrokeSeedsRangeAndContactFromPressedCapabilities() {
        for (alias in listOf("BTN_DIGI", "BTN_TOOL_PEN", "BTN_TOOL_RUBBER", "0140", "0141")) {
            val device = GeteventStylusDevices.parse(stylusCapabilities(key = "$alias*").replace("BTN_TOUCH", "BTN_TOUCH*")).single()
            val parser = GeteventStylusParser(device)
            assertTrue(parser.snapshot(100).inRange)
            assertTrue(parser.snapshot(100).touching)

            parser.accept("EV_ABS ABS_X 00000020", 101)
            val moved = requireNotNull(parser.accept("EV_SYN SYN_REPORT 00000000", 102))
            assertTrue(moved.inRange)
            assertTrue(moved.touching)
            parser.accept("EV_KEY BTN_TOUCH UP", 103)
            assertFalse(requireNotNull(parser.accept("EV_SYN SYN_REPORT 00000000", 104)).touching)
        }
    }

    @Test fun samsungDistanceOnlyHoverCommitsTheSameFdSeedAtSynWithoutInventingContact() {
        for (code in listOf("ABS_DISTANCE", "0019")) {
            val parser = GeteventStylusParser(GeteventStylusDevices.parse(samsungHoverCapabilities()).single())
            assertTrue(parser.hasObservedContact)
            assertNull(parser.accept("[  361811.095636] EV_ABS $code 00000052", 101))
            val frame = requireNotNull(parser.accept("[  361811.095636] EV_SYN SYN_REPORT 00000000", 102))
            assertEquals(10287f, frame.rawX)
            assertEquals(22018f, frame.rawY)
            assertTrue(frame.inRange)
            assertFalse(frame.touching)
            assertEquals(102L, frame.uptimeMillis)
        }
    }

    @Test fun distanceDoesNotEstablishUnknownRangeOrTurnAnExistingStrokeIntoALift() {
        val unknown = parser()
        unknown.accept("EV_ABS ABS_DISTANCE 00000053", 100)
        unknown.accept("EV_SYN SYN_REPORT 00000000", 100)
        assertFalse(unknown.hasObservedContact)
        val down = GeteventStylusParser(GeteventStylusDevices.parse(
            samsungHoverCapabilities().replace("BTN_TOUCH", "BTN_TOUCH*"),
        ).single())
        down.accept("EV_ABS ABS_DISTANCE 00000000", 101)
        assertTrue(requireNotNull(down.accept("EV_SYN SYN_REPORT 00000000", 101)).touching)
        down.accept("EV_ABS ABS_DISTANCE invalid", 102)
        assertNull(down.accept("EV_SYN SYN_REPORT 00000000", 102))
    }

    @Test fun discoveryRequiresPenAndBothAbsoluteAxesPerDevice() {
        val touch = stylusCapabilities("/dev/input/event2", "BTN_TOOL_FINGER").replace("BTN_TOOL_RUBBER", "BTN_STYLUS")
        val noY = stylusCapabilities("/dev/input/event3").replace("ABS_Y", "ABS_PRESSURE")
        val invalid = stylusCapabilities("/dev/input/event4").replace("max 16714", "max -100")
        val output = touch + "\n" + noY + "\n" + invalid + "\n" +
            stylusCapabilities("/dev/input/event91", "BTN_TOOL_PEN") + "\n" +
            stylusCapabilities("/dev/input/event8", "BTN_DIGI")
        val devices = GeteventStylusDevices.parse(output)
        assertEquals(listOf("/dev/input/event91", "/dev/input/event8"), devices.map { it.path })
        assertEquals(-100f, devices[0].minX)
        assertEquals(-200f, devices[0].minY)
        assertEquals(26712f, devices[0].maxY)
        assertEquals(-4f, devices[0].initialX)
        assertEquals(200f, devices[0].initialY)
    }

    @Test fun rubberOnlyAndNumericCapabilitiesAreRecognized() {
        assertEquals(1, GeteventStylusDevices.parse(stylusCapabilities(key = "BTN_TOOL_RUBBER")).size)
        val numeric = stylusCapabilities(key = "0140").replace("ABS_X", "0000").replace("ABS_Y", "0001")
        assertEquals(1, GeteventStylusDevices.parse(numeric).size)
    }

    @Test fun bothPenAliasesCommitOnlyAtSynWithSignedHexAndCachedAxes() {
        for (alias in listOf("BTN_DIGI", "BTN_TOOL_PEN")) {
            val parser = parser()
            assertNull(parser.accept("[ 999.123] /dev/input/event37: EV_KEY $alias DOWN", 10L))
            assertNull(parser.accept("EV_ABS ABS_X fffffff6", 11L))
            assertNull(parser.accept("EV_ABS ABS_Y 00000100", 12L))
            assertNull(parser.accept("EV_ABS ABS_X 0000000f", 13L))
            val frame = requireNotNull(parser.accept("EV_SYN SYN_REPORT 00000000", 14L))
            assertEquals(15f, frame.rawX)
            assertEquals(256f, frame.rawY)
            assertEquals(14L, frame.uptimeMillis)
            assertTrue(frame.inRange)
            assertFalse(frame.touching)
            assertNull(parser.accept("EV_SYN SYN_REPORT 00000000", 15L))
            parser.accept("EV_ABS ABS_X fffffff6", 16L)
            val next = requireNotNull(parser.accept("EV_SYN SYN_REPORT 00000000", 17L))
            assertEquals(-10f, next.rawX)
            assertEquals(256f, next.rawY)
        }
    }

    @Test fun touchRangeLiftAndExitHaveIndependentFramesAndRetainPosition() {
        val parser = parser()

        parser.accept("EV_KEY BTN_TOUCH DOWN", 1)
        parser.accept("EV_KEY BTN_DIGI DOWN", 1)
        val down = requireNotNull(parser.accept("EV_SYN SYN_REPORT 00000000", 2))
        assertTrue(down.touching)
        assertEquals(-4f, down.rawX)
        parser.accept("EV_KEY BTN_TOUCH UP", 3)
        val lift = requireNotNull(parser.accept("EV_SYN SYN_REPORT 00000000", 4))
        assertTrue(lift.inRange)
        assertFalse(lift.touching)
        parser.accept("EV_KEY BTN_DIGI UP", 5)
        val exit = requireNotNull(parser.accept("EV_SYN SYN_REPORT 00000000", 6))
        assertFalse(exit.inRange)
        assertFalse(exit.touching)
        assertEquals(lift.rawX, exit.rawX)
        assertEquals(lift.rawY, exit.rawY)
    }

    @Test fun eraserSwitchDoesNotLoseRangeAndRangeExitClearsStaleTouch() {
        val parser = parser()
        parser.accept("EV_KEY BTN_TOOL_PEN DOWN", 1)
        parser.accept("EV_KEY BTN_TOUCH DOWN", 1)
        parser.accept("EV_SYN SYN_REPORT 00000000", 1)
        parser.accept("EV_KEY BTN_TOOL_RUBBER DOWN", 2)
        parser.accept("EV_KEY BTN_TOOL_PEN UP", 2)
        assertTrue(requireNotNull(parser.accept("EV_SYN SYN_REPORT 00000000", 2)).touching)
        parser.accept("EV_KEY BTN_TOOL_RUBBER UP", 3)
        assertFalse(requireNotNull(parser.accept("EV_SYN SYN_REPORT 00000000", 3)).touching)
        parser.accept("EV_KEY BTN_TOOL_PEN DOWN", 4)
        assertFalse(requireNotNull(parser.accept("EV_SYN SYN_REPORT 00000000", 4)).touching)
    }

    @Test fun otherDevicesUnknownAxesAndMalformedLinesCannotChangeTheFrame() {
        val parser = parser()
        parser.accept("/dev/input/event38: EV_ABS ABS_X 000003ff", 1)
        parser.accept("EV_ABS ABS_PRESSURE 00000010", 1)
        parser.accept("EV_ABS ABS_X nothex", 1)
        assertNull(parser.accept("EV_SYN SYN_REPORT 00000000", 1))
        parser.accept("0001 0140 00000001", 2)
        assertTrue(requireNotNull(parser.accept("0000 0000 00000000", 3)).inRange)
    }

    @Test fun droppedKernelFramesRequireANewSession() {
        assertThrows(IllegalStateException::class.java) { parser().accept("EV_SYN SYN_DROPPED 00000000", 1) }
    }

    private fun parser() = GeteventStylusParser(GeteventStylusDevices.parse(stylusCapabilities()).single())
}
