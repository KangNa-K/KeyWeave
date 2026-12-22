package com.knj.keyweave.runtime

import com.knj.keyweave.model.Q36MotionAxis
import com.knj.keyweave.runtime.Q36DialInput.Direction
import com.knj.keyweave.ui.PadRotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Q36DialInputTest {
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
