package com.knj.keyweave.runtime

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.q36ControlForSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Q36ButtonInputTest {
    @Test fun calibratedButtonsFollowPhysicalPositionsAndReleaseIndependently() {
        val input = Q36ButtonInput()
        val calibration = listOf(
            0xA2 to 7, 0xA6 to 5, 0xA4 to 6, 0xA0 to 8,
            0x9E to 9, 0x9C to 11, 0x9A to 10, 0x98 to 12,
            0x88 to 13, 0x8A to 14, 0x96 to 15, 0x86 to 16,
        )

        for ((rawKey, slot) in calibration) {
            assertEquals(listOf(Q36ButtonChange(rawKey, slot, true)), input.sample(report(rawKey)))
            assertEquals(emptyList<Q36ButtonChange>(), input.sample(report(rawKey)))
            assertEquals(listOf(Q36ButtonChange(rawKey, slot, false)), input.sample(report()))
        }
    }

    @Test fun mapsCalibratedFaceButtonsAndL3ToDiagramSlots() {
        val input = Q36ButtonInput()

        assertEquals(
            listOf(Q36ButtonChange(0xA6, 5, true), Q36ButtonChange(0x96, 15, true)),
            input.sample(report(0xA6, 0x96)),
        )
        assertEquals(
            listOf(Q36ButtonChange(0x96, 15, false), Q36ButtonChange(0xA6, 5, false)),
            input.sample(report()),
        )
    }

    @Test fun emitsOnlyTransitionsWhenButtonCombinationChanges() {
        val input = Q36ButtonInput()

        assertEquals(listOf(Q36ButtonChange(0xA2, 7, true)), input.sample(report(0xA2)))
        assertEquals(emptyList<Q36ButtonChange>(), input.sample(report(0xA2)))
        assertEquals(
            listOf(Q36ButtonChange(0xA2, 7, false), Q36ButtonChange(0xA0, 8, true)),
            input.sample(report(0xA0)),
        )
        assertEquals(listOf(Q36ButtonChange(0xA0, 8, false)), input.sample(report()))
    }

    @Test fun compactKeyboardReportsAreAccepted() {
        val input = Q36ButtonInput()

        assertEquals(listOf(Q36ButtonChange(0x86, 16, true)), input.sample(report(0x86, compact = true)))
    }

    @Test fun invalidFramesDoNotReleaseHeldButtons() {
        val input = Q36ButtonInput()
        assertEquals(listOf(Q36ButtonChange(0x96, 15, true)), input.sample(report(0x96)))

        assertNull(input.sample(byteArrayOf(0x11, 0x14, 0x10)))
        assertEquals(listOf(0x96), input.reset())
        assertEquals(emptyList<Int>(), input.reset())
    }

    @Test fun unknownKeysDoNotCreateOrClearKnownButtonStates() {
        val input = Q36ButtonInput()

        assertEquals(
            listOf(Q36ButtonChange(0xA6, 5, true), Q36ButtonChange(0x55, null, true)),
            input.sample(report(0xA6, 0x55)),
        )
        assertEquals(listOf(Q36ButtonChange(0x55, null, false)), input.sample(report(0xA6)))
        assertEquals(emptyList<Q36ButtonChange>(), input.sample(report(0xA6)))
        assertEquals(listOf(Q36ButtonChange(0xA6, 5, false)), input.sample(report()))
    }

    @Test fun capturedStickDirectionsFollowPhysicalPositionsAndReleaseAtCenter() {
        val input = Q36ButtonInput()
        val directions = listOf(
            Triple(128, 200, 1), Triple(133, 58, 2),
            Triple(47, 116, 3), Triple(217, 156, 4),
        )
        for ((x, y, slot) in directions) {
            assertEquals(listOf(Q36ButtonChange(-slot, slot, true)), input.sample(report(x = x, y = y)))
            assertEquals(emptyList<Q36ButtonChange>(), input.sample(report(x = x, y = y)))
            assertEquals(listOf(Q36ButtonChange(-slot, slot, false)), input.sample(report()))
        }
    }

    @Test fun diagonalAndButtonInputsReleaseIndependently() {
        val input = Q36ButtonInput()
        assertEquals(
            listOf(Q36ButtonChange(-3, 3, true), Q36ButtonChange(-1, 1, true),
                Q36ButtonChange(0xA2, 7, true), Q36ButtonChange(0x96, 15, true)),
            input.sample(report(0xA2, 0x96, x = 0, y = 255)),
        )
        assertEquals(listOf(Q36ButtonChange(-3, 3, false), Q36ButtonChange(-1, 1, false)),
            input.sample(report(0xA2, 0x96)))
        assertEquals(listOf(Q36ButtonChange(0x96, 15, false)), input.sample(report(0xA2)))
        assertEquals(listOf(Q36ButtonChange(0xA2, 7, false)), input.sample(report()))
    }

    @Test fun preservesVendorReportOrderForAChordReportedInOneFrame() {
        val input = Q36ButtonInput()

        assertEquals(
            listOf(Q36ButtonChange(0xA6, 5, true), Q36ButtonChange(0xA2, 7, true)),
            input.sample(report(0xA6, 0xA2)),
        )
    }

    @Test fun reportedPrefixThenTriggerMatchesTheQ36ChordRule() {
        val device = DeviceIdentity("q36", "Q36 Pro for KM Keyboard", Transport.HID)
        val prefix = requireNotNull(q36ControlForSlot(5))
        val trigger = requireNotNull(q36ControlForSlot(7))
        val rule = Rule(
            "q36-chord", device.id, Trigger(trigger, prefix),
            action = OutputAction.KeyStroke(listOf(29)),
        )
        val router = RuleRouter().apply {
            updateProfile(Profile("default", "Q36", devices = listOf(device), rules = listOf(rule)))
        }
        val input = Q36ButtonInput()

        val matches = input.sample(report(0xA6, 0xA2)).orEmpty()
            .filter { it.down }
            .mapIndexed { index, change ->
                val control = requireNotNull(q36ControlForSlot(requireNotNull(change.slot)))
                router.down(RuleRouter.Input("hid:1", control), index + 1L, false, device.id, "paint").match.rule
            }

        assertEquals(listOf(null, rule), matches)
    }

    @Test fun stickPrefixIsRoutedBeforeButtonsReportedInTheSameFrame() {
        val device = DeviceIdentity("q36", "Q36 Pro for KM Keyboard", Transport.HID)
        val prefix = requireNotNull(q36ControlForSlot(4))
        val trigger = requireNotNull(q36ControlForSlot(5))
        val rule = Rule(
            "q36-stick-chord", device.id, Trigger(trigger, prefix),
            action = OutputAction.KeyStroke(listOf(29)),
        )
        val router = RuleRouter().apply {
            updateProfile(Profile("default", "Q36", devices = listOf(device), rules = listOf(rule)))
        }
        val input = Q36ButtonInput()

        val matches = input.sample(report(0xA6, x = 255)).orEmpty()
            .filter { it.down }
            .mapIndexed { index, change ->
                val control = requireNotNull(q36ControlForSlot(requireNotNull(change.slot)))
                router.down(RuleRouter.Input("hid:1", control), index + 1L, false, device.id, "paint").match.rule
            }

        assertEquals(listOf(null, rule), matches)
    }

    @Test fun oppositeDirectionReleasesBeforePressingTheNewDirection() {
        val input = Q36ButtonInput()
        input.sample(report(x = 255))
        assertEquals(listOf(Q36ButtonChange(-4, 4, false), Q36ButtonChange(-3, 3, true)),
            input.sample(report(x = 0)))
    }

    @Test fun stickThresholdHysteresisFiltersCenterDriftAndBoundaryNoise() {
        val input = Q36ButtonInput()
        assertEquals(emptyList<Q36ButtonChange>(), input.sample(report(x = 132, y = 125)))
        assertEquals(emptyList<Q36ButtonChange>(), input.sample(report(x = 190)))
        assertEquals(listOf(Q36ButtonChange(-4, 4, true)), input.sample(report(x = 192)))
        assertEquals(emptyList<Q36ButtonChange>(), input.sample(report(x = 180)))
        assertEquals(emptyList<Q36ButtonChange>(), input.sample(report(x = 173)))
        assertEquals(listOf(Q36ButtonChange(-4, 4, false)), input.sample(report(x = 172)))
        assertEquals(emptyList<Q36ButtonChange>(), input.sample(report(x = 180)))
    }

    @Test fun compactKeyboardUpdatesDoNotPressOrReleaseStickDirections() {
        val input = Q36ButtonInput()
        assertEquals(listOf(Q36ButtonChange(-1, 1, true)), input.sample(report(y = 255)))
        assertEquals(listOf(Q36ButtonChange(0x96, 15, true)),
            input.sample(report(0x96, compact = true, x = 0, y = 0)))
        assertEquals(listOf(Q36ButtonChange(0x96, 15, false)), input.sample(report(compact = true)))
        assertEquals(listOf(Q36ButtonChange(-1, 1, false)), input.sample(report()))
    }

    @Test fun resetClearsBothStickAndButtonsAndAllowsTheSamePressAfterReconnect() {
        val input = Q36ButtonInput()
        val frame = report(0x96, x = 0, y = 255)
        val changes = input.sample(frame)
        assertNull(input.sample(byteArrayOf(0x11, 0x14, 0x0F)))
        assertEquals(listOf(-3, -1, 0x96), input.reset())
        assertEquals(emptyList<Q36ButtonChange>(), input.sample(report().copyOf(7).apply { this[1] = 7 }))
        assertEquals(emptyList<Q36ButtonChange>(), input.sample(report(compact = true)))
        assertEquals(changes, input.sample(frame))
    }

    @Test fun shortStickFramesUpdateDirectionsAndReleaseAtCenter() {
        val input = Q36ButtonInput()
        assertEquals(listOf(Q36ButtonChange(-4, 4, true)), input.sample(report(x = 255)))
        assertEquals(listOf(Q36ButtonChange(-4, 4, false)), input.sample(report().copyOf(7).apply {
            this[1] = 7
        }))
        assertEquals(listOf(Q36ButtonChange(-3, 3, true)), input.sample(report(x = 0).copyOf(7).apply {
            this[1] = 7
        }))
        assertEquals(listOf(-3), input.reset())
    }

    @Test fun shortStickFramesPreserveButtonsUntilAKeyboardReportArrives() {
        val input = Q36ButtonInput()
        input.sample(report(0xA6, x = 255))
        assertEquals(listOf(Q36ButtonChange(-4, 4, false)), input.sample(report().copyOf(7).apply {
            this[1] = 7
        }))
        assertEquals(listOf(Q36ButtonChange(0xA6, 5, false)), input.sample(report()))
        assertEquals(emptyList<Int>(), input.reset())
    }

    private fun report(vararg keys: Int, compact: Boolean = false, x: Int = 128, y: Int = 128): ByteArray {
        val frame = ByteArray(20)
        frame[0] = 0x11
        frame[1] = if (compact) 0x20 else 0x14
        frame[2] = 0x0F
        frame[3] = x.toByte()
        frame[4] = y.toByte()
        frame[5] = 128.toByte()
        frame[6] = 128.toByte()
        keys.take(6).forEachIndexed { index, key -> frame[9 + index] = key.toByte() }
        return frame
    }
}
