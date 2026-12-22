package com.knj.keyweave.runtime

import com.knj.keyweave.model.HidMode
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.PhysicalControl
import com.knj.keyweave.model.slotKey
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class JoystickWheelTest {
    @Test fun motionThresholdSelectsSmallTiltsAndRetainsBoundaryHysteresis() {
        val wheel = JoystickWheel(activationThreshold = .15f, centerThreshold = .12f)
        wheel.move(0f, 0f)
        wheel.move(.14f, 0f)
        assertNull(wheel.slot)
        wheel.move(.16f, 0f)
        assertEquals(2, wheel.slot)
        wheel.move(.15f, -.07f)
        assertEquals(2, wheel.slot)
        wheel.move(.13f, -.13f)
        assertEquals(1, wheel.slot)
        wheel.move(0f, 0f)
        assertTrue(wheel.centered)
        assertNull(wheel.slot)
    }

    @Test fun allEightDirectionsMatchTheWheelClockwiseFromTop() {
        val motion = JoystickWheel()
        motion.move(0f, 0f)
        listOf(0f to -1f, 1f to -1f, 1f to 0f, 1f to 1f,
            0f to 1f, -1f to 1f, -1f to 0f, -1f to -1f).forEachIndexed { slot, (x, y) ->
            motion.move(x, y)
            assertEquals(slot, motion.slot)
            assertFalse(motion.centered)
        }
    }

    @Test fun openingWithADeflectedStickRequiresRecenteringBeforeSelection() {
        val motion = JoystickWheel()
        motion.move(1f, 0f)
        motion.move(0f, -1f)
        assertEquals(0, motion.slot)
    }

    @Test fun driftDoesNotSelectAndReturningToCenterRetainsTheCandidateForConfirmation() {
        val motion = JoystickWheel()
        motion.move(0f, 0f)
        motion.move(.25f, 0f)
        assertNull(motion.slot)
        motion.move(1f, -1f)
        motion.move(.1f, -.1f)
        assertTrue(motion.centered)
        assertNull(motion.slot)
        motion.clearSelection()
        assertNull(motion.slot)
    }

    @Test fun crossingSectorBoundaryRequiresHysteresisAndWrapsAtNorth() {
        val motion = JoystickWheel()
        fun at(degrees: Double) {
            val radians = Math.toRadians(degrees)
            motion.move(sin(radians).toFloat(), -cos(radians).toFloat())
        }
        motion.move(0f, 0f)
        at(0.0)
        at(25.0)
        assertEquals(0, motion.slot)
        at(30.0)
        assertEquals(1, motion.slot)
        at(20.0)
        assertEquals(1, motion.slot)
        at(15.0)
        assertEquals(0, motion.slot)
        at(350.0)
        assertEquals(0, motion.slot)
        at(330.0)
        assertEquals(7, motion.slot)
    }

    @Test fun invalidSamplesCannotReplaceOrConfirmAValidSelection() {
        val motion = JoystickWheel()
        motion.move(0f, 0f)
        motion.move(1f, 0f)
        motion.move(Float.NaN, 0f)
        motion.move(0f, Float.POSITIVE_INFINITY)
        assertEquals(2, motion.slot)
        assertFalse(motion.centered)
    }

    @Test fun calibratedKeyboardDirectionsUseScanCodesEvenWhenAndroidLayoutChanges() {
        val settings = HidSettings(mode = HidMode.SCAN_CODE, bindings = listOf(
            PhysicalControl(1, InputControl.Key(51, 17)),
            PhysicalControl(6, InputControl.Key(30, 48)),
            PhysicalControl(9, InputControl.Key(45, 16)),
            PhysicalControl(10, InputControl.Key(33, 18)),
        ))
        assertEquals(JoystickWheelKey.UP, joystickWheelKey(InputControl.Key(54, 17), settings, false))
        assertEquals(JoystickWheelKey.CANCEL, joystickWheelKey(InputControl.Key(30, 48), settings, false))
        assertEquals(JoystickWheelKey.PREVIOUS_GROUP, joystickWheelKey(InputControl.Key(45, 16), settings, false))
        assertEquals(JoystickWheelKey.NEXT_GROUP, joystickWheelKey(InputControl.Key(33, 18), settings, false))
        assertNull(joystickWheelKey(InputControl.Key(51, 99), settings, false))
    }

    @Test fun ordinaryKeyboardKeysArePreservedAndCalibratedBindingsTakePrecedence() {
        assertNull(joystickWheelKey(InputControl.Key(19), HidSettings(), false))
        assertNull(joystickWheelKey(InputControl.Key(96), HidSettings(), false))
        val settings = HidSettings(bindings = listOf(PhysicalControl(10, InputControl.Key(97, 305))))
        assertEquals(JoystickWheelKey.NEXT_GROUP, joystickWheelKey(InputControl.Key(97, 305), settings, true))
        assertEquals(JoystickWheelKey.CANCEL, joystickWheelKey(InputControl.Key(97, 999), settings, true))
    }

    @Test fun gamepadSupportsDirectionsConfirmCancelAndGroups() {
        val settings = HidSettings()
        val keys = mapOf(19 to JoystickWheelKey.UP, 20 to JoystickWheelKey.DOWN,
            21 to JoystickWheelKey.LEFT, 22 to JoystickWheelKey.RIGHT,
            96 to JoystickWheelKey.CONFIRM, 106 to JoystickWheelKey.CONFIRM,
            97 to JoystickWheelKey.CANCEL, 102 to JoystickWheelKey.PREVIOUS_GROUP,
            103 to JoystickWheelKey.NEXT_GROUP)
        keys.forEach { (code, key) ->
            assertEquals(key, joystickWheelKey(InputControl.Key(code), settings, true))
        }
        assertNull(joystickWheelKey(InputControl.Key(99), settings, true))
    }

    @Test fun directionVectorsSelectAllEightSectorsAndCommandsHaveNoDirection() {
        val directions = listOf(JoystickWheelKey.UP, JoystickWheelKey.UP_RIGHT, JoystickWheelKey.RIGHT,
            JoystickWheelKey.DOWN_RIGHT, JoystickWheelKey.DOWN, JoystickWheelKey.DOWN_LEFT,
            JoystickWheelKey.LEFT, JoystickWheelKey.UP_LEFT)
        val motion = JoystickWheel()
        motion.move(0f, 0f)
        directions.forEachIndexed { slot, key ->
            assertTrue(key.isDirection)
            motion.move(key.x, key.y)
            assertEquals(slot, motion.slot)
        }
        listOf(JoystickWheelKey.CONFIRM, JoystickWheelKey.CANCEL,
            JoystickWheelKey.PREVIOUS_GROUP, JoystickWheelKey.NEXT_GROUP).forEach { key ->
            assertFalse(key.isDirection)
            assertEquals(0f, key.x, 0f)
            assertEquals(0f, key.y, 0f)
        }
    }

    @Test fun topRowCalibrationRecognizesIndependentNineAfterEightIsReleased() {
        val settings = numericSettings(InputControl.Key(15), InputControl.Key(9),
            InputControl.Key(11), InputControl.Key(13))
        val up = requireNotNull(joystickWheelKey(InputControl.Key(15), settings, false))
        val motion = JoystickWheel()
        motion.move(0f, 0f)
        motion.move(up.x, up.y)
        assertEquals(0, motion.slot)

        motion.move(0f, 0f)
        val diagonal = requireNotNull(joystickWheelKey(InputControl.Key(16), settings, false))
        assertEquals(JoystickWheelKey.UP_RIGHT, diagonal)
        motion.move(diagonal.x, diagonal.y)
        assertEquals(1, motion.slot)
        assertFalse(motion.centered)
        motion.move(0f, 0f)
        assertTrue(motion.centered)
        assertNull(motion.slot)
    }

    @Test fun numericFamiliesWithoutScanCodesRecognizeAllFourDiagonals() {
        for (base in listOf(7, 144)) {
            val settings = numericSettings(InputControl.Key(base + 8), InputControl.Key(base + 2),
                InputControl.Key(base + 4), InputControl.Key(base + 6))
            val diagonals = mapOf(7 to JoystickWheelKey.UP_LEFT, 9 to JoystickWheelKey.UP_RIGHT,
                1 to JoystickWheelKey.DOWN_LEFT, 3 to JoystickWheelKey.DOWN_RIGHT)
            diagonals.forEach { (digit, direction) ->
                assertEquals(direction, joystickWheelKey(InputControl.Key(base + digit), settings, false))
            }
            assertNull(joystickWheelKey(InputControl.Key(base + 5), settings, false))
        }
    }

    @Test fun keypadNumLockChangesPreserveDiagonalsThroughPhysicalScanCodes() {
        val numLockOn = numericSettings(InputControl.Key(152, 72), InputControl.Key(146, 80),
            InputControl.Key(148, 75), InputControl.Key(150, 77))
        val numLockOff = numericSettings(InputControl.Key(19, 72), InputControl.Key(20, 80),
            InputControl.Key(21, 75), InputControl.Key(22, 77))
        for (settings in listOf(numLockOn, numLockOff)) {
            val diagonals = listOf(
                Triple(InputControl.Key(151, 71), InputControl.Key(122, 71), JoystickWheelKey.UP_LEFT),
                Triple(InputControl.Key(153, 73), InputControl.Key(92, 73), JoystickWheelKey.UP_RIGHT),
                Triple(InputControl.Key(145, 79), InputControl.Key(123, 79), JoystickWheelKey.DOWN_LEFT),
                Triple(InputControl.Key(147, 81), InputControl.Key(93, 81), JoystickWheelKey.DOWN_RIGHT),
            )
            diagonals.forEach { (on, off, direction) ->
                assertEquals(direction, joystickWheelKey(on, settings, false))
                assertEquals(direction, joystickWheelKey(off, settings, false))
            }
            assertEquals(JoystickWheelKey.UP, joystickWheelKey(InputControl.Key(19, 72), settings, false))
            assertEquals(JoystickWheelKey.UP, joystickWheelKey(InputControl.Key(152, 72), settings, false))
            assertNull(joystickWheelKey(InputControl.Key(122, 102), settings, false))
        }
    }

    @Test fun numericScanCodesSurviveLayoutChangesWithoutClaimingOtherPhysicalKeys() {
        val settings = numericSettings(InputControl.Key(0, 9), InputControl.Key(0, 3),
            InputControl.Key(0, 5), InputControl.Key(0, 7))
        assertEquals(JoystickWheelKey.UP_RIGHT, joystickWheelKey(InputControl.Key(54, 10), settings, false))
        assertEquals(JoystickWheelKey.UP_LEFT, joystickWheelKey(InputControl.Key(0, 8), settings, false))
        assertNull(joystickWheelKey(InputControl.Key(16, 99), settings, false))
        assertNull(joystickWheelKey(InputControl.Key(153, 73), settings, false))
    }

    @Test fun inferenceRequiresAllFourCardinalsFromTheSameNumericFamily() {
        val topRow = numericSettings(InputControl.Key(15, 9), InputControl.Key(9, 3),
            InputControl.Key(11, 5), InputControl.Key(13, 7))
        val wrongCardinals = listOf(InputControl.Key(150, 77), InputControl.Key(13, 99), InputControl.Key(15, 9))
        val incomplete = (1..4).map { missing -> topRow.copy(bindings = topRow.bindings.filter { it.slot != missing }) }
        val mismatched = wrongCardinals.map { right ->
            topRow.copy(bindings = topRow.bindings.dropLast(1) + PhysicalControl(4, right))
        }
        for (settings in incomplete + mismatched) {
            assertNull(joystickWheelKey(InputControl.Key(16, 10), settings, false))
        }
        assertNull(joystickWheelKey(InputControl.Key(153, 73), topRow, false))
        val keypad = numericSettings(InputControl.Key(152), InputControl.Key(146),
            InputControl.Key(148), InputControl.Key(150))
        assertNull(joystickWheelKey(InputControl.Key(16, 10), keypad, false))
    }

    @Test fun explicitIndividualBindingsOverrideNumericDiagonalInference() {
        val topRow = numericSettings(InputControl.Key(15, 9), InputControl.Key(9, 3),
            InputControl.Key(11, 5), InputControl.Key(13, 7))
        val settings = topRow.copy(bindings = topRow.bindings + listOf(
            PhysicalControl(6, InputControl.Key(16, 10)),
            PhysicalControl(8, InputControl.Key(14, 8)),
        ))
        assertEquals(JoystickWheelKey.CANCEL, joystickWheelKey(InputControl.Key(16, 10), settings, false))
        assertNull(joystickWheelKey(InputControl.Key(14, 8), settings, false))
        assertEquals(JoystickWheelKey.DOWN_LEFT, joystickWheelKey(InputControl.Key(8, 2), settings, false))
    }

    @Test fun ordinaryKeyboardsAndNonNumericCalibrationKeepTheirDigits() {
        val letters = numericSettings(InputControl.Key(51, 17), InputControl.Key(47, 31),
            InputControl.Key(29, 30), InputControl.Key(32, 32))
        val navigation = numericSettings(InputControl.Key(19), InputControl.Key(20),
            InputControl.Key(21), InputControl.Key(22))
        for (settings in listOf(HidSettings(), letters, navigation)) {
            for (code in listOf(8, 10, 14, 16, 145, 147, 151, 153, 92, 93, 122, 123)) {
                assertNull(joystickWheelKey(InputControl.Key(code), settings, false))
            }
        }
    }

    @Test fun syntheticUsbSlotsUsePhysicalRolesOnlyInUsbButtonsMode() {
        val usb = HidSettings(mode = HidMode.USB_BUTTONS)
        val roles = mapOf(1 to JoystickWheelKey.UP, 2 to JoystickWheelKey.DOWN,
            3 to JoystickWheelKey.LEFT, 4 to JoystickWheelKey.RIGHT,
            5 to JoystickWheelKey.CONFIRM, 15 to JoystickWheelKey.CONFIRM,
            6 to JoystickWheelKey.CANCEL, 9 to JoystickWheelKey.PREVIOUS_GROUP,
            10 to JoystickWheelKey.NEXT_GROUP)
        roles.forEach { (slot, role) ->
            assertEquals(role, joystickWheelKey(slotKey(slot), usb, false))
            for (mode in listOf(HidMode.AUTO, HidMode.KEY_CODE, HidMode.SCAN_CODE)) {
                assertNull(joystickWheelKey(slotKey(slot), usb.copy(mode = mode), true))
            }
        }
        assertNull(joystickWheelKey(slotKey(8), usb, false))
        assertEquals(JoystickWheelKey.UP, joystickWheelKey(InputControl.Key(19), usb, true))
    }

    private fun numericSettings(vararg cardinals: InputControl.Key) = HidSettings(
        bindings = cardinals.mapIndexed { index, signal -> PhysicalControl(index + 1, signal) },
    )
}
