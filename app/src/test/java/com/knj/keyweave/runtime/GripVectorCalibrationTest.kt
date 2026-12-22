package com.knj.keyweave.runtime

import com.knj.keyweave.model.GyroGripCalibration
import org.junit.Assert.assertEquals
import org.junit.Test

class GripVectorCalibrationTest {
    @Test fun fourGripOrientationsKeepScreenDirectionsConsistent() {
        assertVector(1f to 0f, GripVectorCalibration.apply(1f, 0f, GyroGripCalibration()))
        assertVector(0f to 1f, GripVectorCalibration.apply(1f, 0f, GyroGripCalibration(rotationQuarterTurns = 1)))
        assertVector(-1f to 0f, GripVectorCalibration.apply(1f, 0f, GyroGripCalibration(rotationQuarterTurns = 2)))
        assertVector(0f to -1f, GripVectorCalibration.apply(1f, 0f, GyroGripCalibration(rotationQuarterTurns = 3)))
    }

    @Test fun optionalAxisFlipsAreAppliedBeforeTheGripRotation() {
        assertVector(-1f to -1f, GripVectorCalibration.apply(1f, 1f,
            GyroGripCalibration(horizontalFlip = true, verticalFlip = true)))
    }

    private fun assertVector(expected: Pair<Float, Float>, actual: Pair<Float, Float>) {
        assertEquals(expected.first, actual.first, .001f)
        assertEquals(expected.second, actual.second, .001f)
    }
}
