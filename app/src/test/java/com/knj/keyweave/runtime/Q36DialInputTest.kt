package com.knj.keyweave.runtime

import com.knj.keyweave.model.Q36MotionAxis
import com.knj.keyweave.runtime.Q36DialInput.Direction
import com.knj.keyweave.ui.PadRotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Q36DialInputTest {
    @Test fun joyConTiltUsesIntegratedMotionAndStopsOnReturnToNeutral() {
        for (axis in Q36MotionAxis.entries) {
            val motion = GyroMotion(.12f, 1f)
            val dial = Q36DialInput(.12f, 1f, PadRotation.Normal, axis)
            val horizontal = axis == Q36MotionAxis.HORIZONTAL
            fun sample(time: Long, rate: Float): Direction? {
                val x = if (horizontal) 0f else rate
                val y = if (horizontal) rate else 0f
                val (roll, pitch) = motion.tilt(x, y, 0f, time * 1_000_000L) ?: return null
                dial.sampleTilt(roll, pitch)
                return dial.step(time)
            }
            assertNull(sample(1, 0f))
            assertNull(sample(51, 2f))
            val positive = if (horizontal) Direction.RIGHT else Direction.DOWN
            assertEquals(positive, sample(101, 2f))
            assertNull(sample(90, -20f))
            assertNull(sample(151, 0f))
            assertEquals(positive, sample(211, 0f))
            assertNull(sample(261, -4f))
            assertNull(dial.direction)
            assertEquals(if (horizontal) Direction.LEFT else Direction.UP, sample(311, -4f))
        }
    }

    @Test fun capturesTheOpeningPostureAndIgnoresSmallOrVerticalMotion() {
        val dial = Q36DialInput(.12f, 1f, PadRotation.Normal)
        dial.sample(.3f, -.2f)
        assertNull(dial.step(0))
        dial.sample(.22f, -.2f)
        assertNull(dial.step(10))
        dial.sample(.12f, .3f)
        assertNull(dial.step(20))
        dial.sample(.1f, -.2f)
        assertEquals(Direction.RIGHT, dial.step(30))
    }

    @Test fun repeatsWhileTiltedAndStopsWhenCentered() {
        val dial = Q36DialInput(.12f, 1f, PadRotation.Normal)
        dial.sample(0f, 0f)
        dial.sample(.2f, 0f)
        assertEquals(Direction.LEFT, dial.step(100))
        assertNull(dial.step(209))
        assertEquals(Direction.LEFT, dial.step(210))
        dial.sample(0f, 0f)
        assertNull(dial.step(400))
    }

    @Test fun reversingDirectionEmitsImmediatelyAndUsesTheCorrectShortcut() {
        val dial = Q36DialInput(.12f, 1f, PadRotation.Normal)
        dial.sample(0f, 0f)
        dial.sample(-.2f, 0f)
        assertEquals(Direction.RIGHT, dial.step(100))
        dial.sample(.2f, 0f)
        assertEquals(Direction.LEFT, dial.step(101))
    }

    @Test fun aStepWaitingForTheKeyboardExpiresOrIsInvalidatedByNewMotion() {
        val dial = Q36DialInput(.12f, 1f, PadRotation.Normal)
        dial.sampleTilt(.25f, 0f)
        assertEquals(Direction.RIGHT, dial.step(100))
        assertTrue(dial.canSend(Direction.RIGHT, 100, 209))
        assertFalse(dial.canSend(Direction.RIGHT, 100, 210))

        dial.sampleTilt(-.25f, 0f)
        assertFalse(dial.canSend(Direction.RIGHT, 100, 120))
        assertEquals(Direction.LEFT, dial.step(120))
        dial.sampleTilt(0f, 0f)
        assertFalse(dial.canSend(Direction.LEFT, 120, 130))
    }

    @Test fun selectedVerticalAxisIgnoresHorizontalMotionAndReportsUpAndDown() {
        val dial = Q36DialInput(.12f, 1f, PadRotation.Normal, Q36MotionAxis.VERTICAL)
        dial.sample(0f, 0f)
        dial.sample(.3f, 0f)
        assertNull(dial.step(100))
        dial.sample(0f, -.2f)
        assertEquals(Direction.UP, dial.step(200))
        dial.sample(0f, .2f)
        assertEquals(Direction.DOWN, dial.step(201))
    }

    @Test fun selectedAxisMustDominateDiagonalMotion() {
        val dial = Q36DialInput(.12f, 1f, PadRotation.Normal, Q36MotionAxis.VERTICAL)
        dial.sample(0f, 0f)
        dial.sample(.2f, .25f)
        assertEquals(Direction.DOWN, dial.step(100))
        dial.sample(.25f, .2f)
        assertNull(dial.step(200))
    }

    @Test fun verticalDirectionsFollowAllFourPadRotations() {
        val upSamples = mapOf(
            PadRotation.Normal to (0f to -.2f),
            PadRotation.Right to (-.2f to 0f),
            PadRotation.Inverted to (0f to .2f),
            PadRotation.Left to (.2f to 0f),
        )

        for ((rotation, upSample) in upSamples) {
            val upDial = Q36DialInput(.12f, 1f, rotation, Q36MotionAxis.VERTICAL)
            upDial.sample(0f, 0f)
            upDial.sample(upSample.first, upSample.second)
            assertEquals("$rotation maps upward tilt", Direction.UP, upDial.step(100))

            val downDial = Q36DialInput(.12f, 1f, rotation, Q36MotionAxis.VERTICAL)
            downDial.sample(0f, 0f)
            downDial.sample(-upSample.first, -upSample.second)
            assertEquals("$rotation maps downward tilt", Direction.DOWN, downDial.step(100))
        }
    }
}
