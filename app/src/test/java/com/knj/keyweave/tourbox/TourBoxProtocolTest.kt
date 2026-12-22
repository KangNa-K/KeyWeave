package com.knj.keyweave.tourbox

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TourBoxProtocolTest {
    @Test
    fun wheelHapticsChangeOnlyTheirProtocolBytes() {
        val defaults = TourBoxProtocol.configurationCommand()
        val configured = TourBoxProtocol.configurationCommand(
            mapOf(
                TourBoxWheel.KNOB to TourBoxHapticSetting(TourBoxHapticStrength.WEAK, TourBoxHapticSpeed.MEDIUM),
                TourBoxWheel.DIAL to TourBoxHapticSetting(TourBoxHapticStrength.STRONG, TourBoxHapticSpeed.SLOW),
            ),
        )

        assertEquals(0x05, configured[4].toInt() and 0xFF)
        assertEquals(0x0A, configured[24].toInt() and 0xFF)
        assertEquals(0x00, configured[14].toInt() and 0xFF)
        assertNotEquals(defaults[4], configured[4])
        assertEquals(defaults[14], configured[14])
    }

    @Test
    fun bleHapticPacketsReassembleIntoTheUsbConfigurationFrame() {
        val settings = mapOf(
            TourBoxWheel.SCROLL to TourBoxHapticSetting(TourBoxHapticStrength.STRONG, TourBoxHapticSpeed.MEDIUM),
        )
        val packets = TourBoxProtocol.hapticPackets(settings)
        val frame = packets.fold(byteArrayOf()) { result, packet -> result + packet }

        assertArrayEquals(TourBoxProtocol.configurationCommand(settings), frame)
        assertEquals(true, packets.all { it.size <= 20 })
        assertArrayEquals(TourBoxProtocol.unlockCommand(), TourBoxProtocol.initializationPackets(settings).first())
    }
}
