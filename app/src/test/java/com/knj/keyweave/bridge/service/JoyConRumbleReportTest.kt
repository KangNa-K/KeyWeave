package com.knj.keyweave.bridge.service

import com.knj.keyweave.model.JoyConRumbleIntensity
import com.knj.keyweave.model.JoyConRumbleMode
import com.knj.keyweave.model.JoyConRumbleSettings
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class JoyConRumbleReportTest {
    @Test
    fun encodesBothSidesAndAllLevelsAt160And320Hz() {
        val neutral = bytes(0x00, 0x01, 0x40, 0x40)
        val motors = listOf(
            bytes(0x00, 0x41, 0x40, 0x50),
            bytes(0x00, 0x81, 0x40, 0x60),
            bytes(0x00, 0xc9, 0x40, 0x72),
        )
        for ((level, motor) in JoyConRumbleIntensity.entries.zip(motors)) {
            val custom = JoyConRumbleSettings(intensity = level, mode = JoyConRumbleMode.CUSTOM).pulse(first = true)
            assertArrayEquals(neutral + motor, joyConRumbleData(true, custom.lowAmplitudeCode, custom.highAmplitudeCode))
            assertArrayEquals(motor + neutral, joyConRumbleData(false, custom.lowAmplitudeCode, custom.highAmplitudeCode))
        }
    }

    @Test
    fun crispPulseEncodesIndependentBandsAndKeepsTheOtherMotorNeutral() {
        val neutral = bytes(0x00, 0x01, 0x40, 0x40)
        val settings = JoyConRumbleSettings()
        val first = settings.pulse(first = true)
        val tick = settings.pulse(first = false)
        // The first low-band code is odd, so its amplitude uses bit 7 in byte 2.
        assertArrayEquals(bytes(0x00, 0x33, 0xc0, 0x58) + neutral,
            joyConRumbleData(false, first.lowAmplitudeCode, first.highAmplitudeCode))
        assertArrayEquals(neutral + bytes(0x00, 0x21, 0x40, 0x50),
            joyConRumbleData(true, tick.lowAmplitudeCode, tick.highAmplitudeCode))
    }

    @Test
    fun imuCommandCarriesSameMotorDataAsPulseAndCounterWraps() {
        val motors = joyConRumbleData(true, 49, 25)
        val pulse = joyConOutputReport(15, motors, null, 0)
        val imuCommand = joyConOutputReport(16, motors, 0x40, 1)
        assertEquals(49, pulse.size)
        assertEquals(49, imuCommand.size)
        assertArrayEquals(bytes(0x10, 0x0f) + motors, pulse.copyOf(10))
        assertArrayEquals(bytes(0x01, 0x00) + motors + bytes(0x40, 0x01), imuCommand.copyOf(12))
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}
