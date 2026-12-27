package com.knj.keyweave.runtime

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.GyroGripCalibration
import com.knj.keyweave.model.Q36MotionAxis
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.withDeviceDefault
import com.knj.keyweave.ui.PadRotation
import org.junit.Assert.assertEquals
import org.junit.Test

class GripVectorCalibrationTest {
    private val leftJoyCon = DeviceIdentity("left", "Nintendo Switch Left Joy-Con", Transport.HID, 0x057e, 0x2006)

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

    @Test fun uprightJoyConTiltSelectsTheSameScreenDirectionInTheWheelAndDial() {
        val rightJoyCon = leftJoyCon.copy(id = "right", name = "Nintendo Switch Right Joy-Con", productId = 0x2007)
        for (device in listOf(leftJoyCon, rightJoyCon)) {
            val grip = GyroGripCalibration().withDeviceDefault(device)
            for ((gyro, direction, slot) in listOf(
                Triple(-3f to 0f, Q36DialInput.Direction.LEFT, 6),
                Triple(3f to 0f, Q36DialInput.Direction.RIGHT, 2),
                Triple(0f to 3f, Q36DialInput.Direction.UP, 0),
                Triple(0f to -3f, Q36DialInput.Direction.DOWN, 4),
            )) {
                val motion = GyroMotion(.12f, 1f)
                val tilt = { roll: Float, pitch: Float -> GripVectorCalibration.apply(roll, pitch, grip) }
                motion.wheel(0f, 0f, 0f, 1L, tilt)
                motion.wheel(gyro.first, gyro.second, 0f, 50_000_001L, tilt)
                assertEquals(slot, motion.wheel(gyro.first, gyro.second, 0f, 100_000_001L, tilt).slot)

                val (horizontal, vertical) = tilt(gyro.second, gyro.first)
                val axis = if (slot == 2 || slot == 6) Q36MotionAxis.HORIZONTAL else Q36MotionAxis.VERTICAL
                val dial = Q36DialInput(.12f, 1f, PadRotation.Normal, axis)
                dial.sampleTilt(horizontal, vertical)
                assertEquals(direction, dial.step(1L))
            }
        }
    }

    @Test fun deviceDefaultsPreserveExistingGripOverridesAndOtherControllers() {
        val saved = GyroGripCalibration(calibrated = true, rotationQuarterTurns = 0, verticalFlip = true)
        assertEquals(saved, saved.withDeviceDefault(leftJoyCon))
        val generic = DeviceIdentity("other", "Control Pad", Transport.HID)
        val default = GyroGripCalibration()
        assertEquals(default, default.withDeviceDefault(generic))
    }

    private fun assertVector(expected: Pair<Float, Float>, actual: Pair<Float, Float>) {
        assertEquals(expected.first, actual.first, .001f)
        assertEquals(expected.second, actual.second, .001f)
    }
}
