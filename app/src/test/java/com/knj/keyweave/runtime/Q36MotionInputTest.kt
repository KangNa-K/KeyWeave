package com.knj.keyweave.runtime

import com.knj.keyweave.ui.PadRotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.hypot

class Q36MotionInputTest {
    @Test fun openingPostureBecomesNeutralAndSmallMotionIsImmediatelyUsable() {
        val input = Q36MotionInput(.12f, 1f)
        assertNull(input.sample(-.16f, .18f))
        assertEquals(0f to 0f, input.sample(-.15f, .17f))
        val tilt = requireNotNull(input.sample(-.32f, .18f))
        assertEquals(-.16f, tilt.first, .001f)
        val wheel = JoystickWheel(Q36MotionInput.activationThreshold(.12f), .12f)
        wheel.move(0f, 0f)
        val screen = Q36MotionInput.screenVector(PadRotation.Normal, tilt.first, tilt.second)
        wheel.move(screen.first, screen.second)
        assertEquals(2, wheel.slot)
    }

    @Test fun invalidSamplesCannotSetTheOpeningPosture() {
        val input = Q36MotionInput(.12f, 1f)
        assertNull(input.sample(Float.NaN, 0f))
        assertNull(input.sample(0f, Float.POSITIVE_INFINITY))
        assertNull(input.sample(.2f, .3f))
        assertEquals(0f to 0f, input.sample(.2f, .3f))
    }

    @Test fun sensitivityScalesOnceAndLargeTiltsPreserveTheirDirection() {
        val input = Q36MotionInput(.02f, 2f)
        input.sample(0f, 0f)
        assertEquals(.2f, requireNotNull(input.sample(.1f, 0f)).first, .001f)
        val large = requireNotNull(input.sample(1f, .5f))
        assertEquals(1f, hypot(large.first, large.second), .001f)
        assertEquals(2f, large.first / large.second, .001f)
    }

    @Test fun mirrorCorrectionMatchesAllEightWheelDirections() {
        listOf(0f to -1f, -1f to -1f, -1f to 0f, -1f to 1f,
            0f to 1f, 1f to 1f, 1f to 0f, 1f to -1f).forEachIndexed { expected, raw ->
            val input = Q36MotionInput(.12f, 1f)
            input.sample(0f, 0f)
            val relative = requireNotNull(input.sample(raw.first, raw.second))
            val screen = Q36MotionInput.screenVector(PadRotation.Normal, relative.first, relative.second)
            val wheel = JoystickWheel(Q36MotionInput.activationThreshold(.12f), .12f)
            wheel.move(0f, 0f)
            wheel.move(screen.first, screen.second)
            assertEquals(expected, wheel.slot)
        }
    }

    @Test fun horizontalCorrectionUsesScreenAxesAfterEveryDiagramRotation() {
        for (rotation in PadRotation.entries) {
            val expected = rotation.rotateVector(.25f, -.5f)
            val actual = Q36MotionInput.screenVector(rotation, .25f, -.5f)
            assertEquals(-expected.first, actual.first, .001f)
            assertEquals(expected.second, actual.second, .001f)
        }
    }

    @Test fun returningToNeutralAllowsTheNextSmallTiltWithoutMovingTheOrigin() {
        val input = Q36MotionInput(.12f, 1f)
        input.sample(.1f, -.2f)
        assertEquals(.3f, requireNotNull(input.sample(.4f, -.2f)).first, .001f)
        assertEquals(0f to 0f, input.sample(.1f, -.2f))
        assertEquals(-.16f, requireNotNull(input.sample(-.06f, -.2f)).first, .001f)
    }
}
