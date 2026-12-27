package com.knj.keyweave.runtime

import com.knj.keyweave.model.GyroSettings
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.isQ36ProXMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GyroMotionTest {
    @Test fun vendorMotionCanUseASmallerSelectionThreshold() {
        val motion = GyroMotion(.12f, 1f, stickActivationThreshold = .15f)
        assertEquals(-1, motion.wheelFromStick(.14f, 0f).slot)
        assertEquals(2, motion.wheelFromStick(.16f, 0f).slot)
        assertEquals(-1, motion.wheelFromStick(0f, 0f).slot)
        assertEquals(-1, GyroMotion(.12f, 1f).wheelFromStick(.16f, 0f).slot)
    }

    @Test fun onlyEnabledWheelsTakeOverButtons() {
        val gyro = GyroSettings(enabled = true, wheelButtonCode = 101, wheelMenuId = "wheel")
        val wheel = ActionMenu("wheel", "工具", wheel = true)
        assertFalse(gyro.hasEnabledWheelFor(102, emptyList()))
        assertFalse(gyro.hasEnabledWheelFor(101, emptyList()))
        assertFalse(gyro.hasEnabledWheelFor(101, listOf(wheel.copy(enabled = false))))
        assertFalse(gyro.hasEnabledWheelFor(101, listOf(wheel.copy(wheel = false))))
        assertTrue(gyro.hasEnabledWheelFor(101, listOf(wheel)))
    }

    @Test fun q36StickMotionCanEnableItsBoundModeWithoutGenericGyroSwitch() {
        val gyro = GyroSettings(wheelButtonCode = 101, wheelMenuId = "wheel")
        val wheel = ActionMenu("wheel", "工具", wheel = true)
        val q36X = DeviceIdentity("q36-x", "ShanWan Q36 Pro Xbox360Gamepad", Transport.HID, 0x045e, 0x028e)
        assertTrue(gyro.hasEnabledWheelFor(101, listOf(wheel), enabledOverride = q36X.isQ36ProXMode()))
        assertFalse(gyro.hasEnabledWheelFor(101, listOf(wheel)))
    }

    @Test fun neutralAndDirectionalTiltSelectWheelSectors() {
        val motion = GyroMotion(deadZone = .1f, sensitivity = 1f)
        assertEquals(-1, motion.wheel(0f, 0f, 0f, 1_000_000_000L).slot)
        repeat(20) { motion.wheel(0f, 1f, 0f, 1_000_000_000L + (it + 1) * 50_000_000L) }
        assertEquals(2, motion.wheel(0f, 1f, 0f, 2_100_000_000L).slot)
    }

    @Test fun deadZoneSuppressesNoise() {
        val motion = GyroMotion(deadZone = .12f, sensitivity = 1f)
        repeat(10) { motion.wheel(.05f, -.04f, .01f, 1_000_000_000L + it * 50_000_000L) }
        assertEquals(-1, motion.wheel(.05f, -.04f, .01f, 1_600_000_000L).slot)
    }

    @Test fun sustainedTiltStaysOnTheGyroAxisAndFollowsGripRotation() {
        val motion = GyroMotion(.1f, 1f)
        motion.acceleration(0f, 0f, 1f, 1L)
        motion.wheel(0f, 0f, 0f, 1L)
        repeat(200) {
            val time = (it + 1) * 10_000_000L
            motion.acceleration(-.3f, 0f, .95f, time)
            motion.wheel(0f, if (it < 10) 3f else 0f, 0f, time)
        }
        assertEquals(2, motion.wheel(0f, 0f, 0f, 2_010_000_000L).slot)
        val rotated = motion.wheel(0f, 0f, 0f, 2_020_000_000L) { roll, pitch -> -pitch to roll }
        assertEquals(4, rotated.slot)
    }

    @Test fun returningToNeutralClearsWheelSelection() {
        val motion = GyroMotion(.1f, 1f)
        motion.wheel(0f, 0f, 0f, 1_000_000_000L)
        repeat(4) { motion.wheel(1f, 0f, 0f, 1_050_000_000L + it * 50_000_000L) }
        repeat(4) { motion.wheel(-1f, 0f, 0f, 1_300_000_000L + it * 50_000_000L) }
        assertEquals(-1, motion.wheel(0f, 0f, 0f, 1_500_000_000L).slot)
    }

    @Test fun pointerReportsContinuousAngleAndStableSelectionNearBoundary() {
        val pointer = WheelPointerTracker(.15f, .12f)
        val first = pointer.update(0f, -1f)
        assertEquals(0, first.slot)
        assertEquals(0f, first.angleDegrees ?: -1f, .001f)
        assertEquals(1, pointer.update(.5f, -.8660254f).slot)
        assertEquals(1, pointer.update(.44f, -.9f).slot)
        assertEquals(0, pointer.update(.25f, -.97f).slot)
    }

    @Test fun pointerCenterClearsCandidateAndKeepsTheLastDirectionOnlyAsVisualState() {
        val pointer = WheelPointerTracker(.15f, .12f)
        assertEquals(2, pointer.update(1f, 0f).slot)
        val centered = pointer.update(0f, 0f)
        assertTrue(centered.centered)
        assertEquals(-1, centered.slot)
    }

    @Test fun gyroGroupRotationMovesOneGroupPerSignedBoundary() {
        val motion = GyroMotion(.01f, 1f)
        motion.wheel(0f, 0f, 0f, 1_000_000_000L)
        repeat(30) { motion.wheel(0f, 0f, 1.7f, 1_050_000_000L + it * 50_000_000L) }
        assertEquals(1, motion.wheel(0f, 0f, 0f, 2_550_000_000L).group)
        repeat(30) { motion.wheel(0f, 0f, -1.7f, 2_600_000_000L + it * 50_000_000L) }
        assertEquals(0, motion.wheel(0f, 0f, 0f, 4_100_000_000L).group)
    }

    @Test fun stickDirectionsSelectEightWheelSectors() {
        val motion = GyroMotion(.1f, 1f)
        assertEquals(0, motion.wheelFromStick(0f, -1f).slot)
        assertEquals(1, motion.wheelFromStick(1f, -1f).slot)
        assertEquals(2, motion.wheelFromStick(1f, 0f).slot)
        assertEquals(3, motion.wheelFromStick(1f, 1f).slot)
        assertEquals(4, motion.wheelFromStick(0f, 1f).slot)
        assertEquals(5, motion.wheelFromStick(-1f, 1f).slot)
        assertEquals(6, motion.wheelFromStick(-1f, 0f).slot)
        assertEquals(7, motion.wheelFromStick(-1f, -1f).slot)
    }

}
