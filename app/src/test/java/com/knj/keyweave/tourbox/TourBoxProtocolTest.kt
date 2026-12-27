package com.knj.keyweave.tourbox

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TourBoxProtocolTest {
    @Test
    fun reportedLitePacketsDoNotProduceButtonEvents() {
        val packets = listOf(
            "78 CF 31 67 09 B6 85 CB 1A C2 68 BD F0 00 00 00 14 00".replace(" ", "").hexToByteArray(),
            "21040e0201040000".hexToByteArray(),
        )
        packets.forEach { packet ->
            assertTrue(TourBoxProtocol.decodeNotification(packet).isNotEmpty())
            assertNull(TourBoxProtocol.decodeBleNotification(packet))
        }
    }

    @Test
    fun bleButtonAndRotaryPacketsRetainTheirEdges() {
        val packet = "028244c40484".hexToByteArray()
        assertEquals(
            listOf(
                TourBoxControlEvent(TourBoxControl.TOP, true),
                TourBoxControlEvent(TourBoxControl.TOP, false),
                TourBoxControlEvent(TourBoxControl.KNOB_CW, true),
                TourBoxControlEvent(TourBoxControl.KNOB_CW, false),
                TourBoxControlEvent(TourBoxControl.KNOB_CCW, true),
                TourBoxControlEvent(TourBoxControl.KNOB_CCW, false),
            ),
            TourBoxProtocol.decodeBleNotification(packet),
        )
        assertEquals(emptyList<TourBoxControlEvent>(), TourBoxProtocol.decodeBleNotification("c4".hexToByteArray()))
        assertNull(TourBoxProtocol.decodeBleNotification(byteArrayOf()))
    }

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
