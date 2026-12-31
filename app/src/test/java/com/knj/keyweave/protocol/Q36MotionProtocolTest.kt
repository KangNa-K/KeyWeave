package com.knj.keyweave.protocol

import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.DeviceBattery
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.Q36MotionSettings
import com.knj.keyweave.model.Transport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class Q36MotionProtocolTest {
    @Test fun matchesAndroidInputNameToBluetoothPeerRoleSuffix() {
        assertTrue(q36BluetoothNameMatches("Q36 Pro for KM Keyboard", "Q36 Pro for KM"))
        assertTrue(q36BluetoothNameMatches(" ShanWan Q36 Pro ", "ShanWan  Q36 Pro"))
        assertTrue(!q36BluetoothNameMatches("Q36 Pro for KM Keyboard", "ShanWan Q36 Pro"))
    }

    @Test fun decodesCapturedGamepadSpaceResponse() {
        val settings = Q36MotionSettings.fromPayload(
            byteArrayOf(0x05, 0x21, 0x17, 0x07, 0x0A, 0x00),
        )

        assertEquals(5, settings.deadZone)
        assertEquals(0x21, settings.flags)
        assertEquals(0x17, settings.mappingTarget)
        assertEquals(7, settings.sensitivity)
        assertEquals(10, settings.ratio)
        assertTrue(settings.leftJoystick)
        assertFalse(settings.gyroscopeMapping)
        assertTrue(settings.mapsMotionToStick)
    }

    @Test fun decodesCapturedQ36BatteryPercent() {
        assertArrayEquals(byteArrayOf(0x10, 0x03, 0x32), Q36BatteryProtocol.request)
        assertEquals(DeviceBattery(percent = 75, approximate = true), Q36BatteryProtocol.parse(byteArrayOf(0x10, 5, 0x32, 75, 0)))
        assertEquals(DeviceBattery(percent = 100, approximate = true), Q36BatteryProtocol.parse(byteArrayOf(0x10, 5, 0x32, 100, 0)))
        assertNull(Q36BatteryProtocol.parse(byteArrayOf(0x10, 5, 0x32, 5, 1)))
        assertNull(Q36BatteryProtocol.parse(byteArrayOf(0x10, 5, 0x32, 0)))
        assertNull(Q36BatteryProtocol.parse(byteArrayOf(0x10, 4, 0x32, 5, 1)))
        assertNull(Q36BatteryProtocol.parse(byteArrayOf(0x10, 5, 0x07, 5, 1)))
        assertNull(Q36BatteryProtocol.parse(byteArrayOf(0x10, 5, 0x32, 0xFF.toByte(), 0)))
    }

    @Test fun alreadyIsolatedInputReadsFreshConfigurationAndSkipsTheWrite() {
        val session = ConfigurationSession()
        val payload = byteArrayOf(5, 0x22, 0x17, 7, 10, 0)
        session.reply(payload)
        session.configuration.start()
        assertArrayEquals(Q36MotionProtocolCodec.request, session.commands.single())

        val completeFrame = byteArrayOf(2, 9, 0x49, *payload)
        session.configuration.accept(completeFrame.copyOf(8))
        session.completeWrite()
        assertTrue(session.verified.isEmpty())
        assertEquals(1, session.commands.size)

        session.configuration.accept(completeFrame)
        assertArrayEquals(payload, session.verified.single().payload())
        assertEquals(1, session.commands.size)
    }

    @Test fun inputChangesOnlyRoutingAndBoardGateThenWaitsForExactReadback() {
        val session = ConfigurationSession()
        val original = byteArrayOf(5, 0xFF.toByte(), 0x17, 7, 10, 0, 0xA5.toByte())
        val isolated = byteArrayOf(5, 0xF6.toByte(), 0x17, 7, 10, 0, 0xA5.toByte())
        session.configuration.start()
        session.reply(original)
        assertEquals(1, session.commands.size)

        session.completeWrite()
        assertArrayEquals(byteArrayOf(0x20, 10, 0x3F, *isolated), session.commands.last())
        session.reply(isolated)
        assertTrue(session.verified.isEmpty())

        session.completeWrite()
        assertArrayEquals(Q36MotionProtocolCodec.request, session.commands.last())
        session.reply(isolated)
        assertTrue(session.verified.isEmpty())
        session.completeWrite()

        assertArrayEquals(isolated, session.verified.single().payload())
        assertEquals(3, session.commands.size)
    }

    @Test fun rightStickFlagsAloneCannotVerifyAChangedPayload() {
        val session = ConfigurationSession()
        val original = byteArrayOf(5, 0x29, 0x17, 7, 10, 0)
        val isolated = byteArrayOf(5, 0x22, 0x17, 7, 10, 0)
        val changedTail = isolated.copyOf().apply { this[lastIndex] = 1 }
        session.configuration.start()
        session.completeWrite()
        session.reply(original)

        session.completeWrite()
        session.completeWrite()
        session.reply(changedTail)
        assertArrayEquals(byteArrayOf(0x10, 9, 0x3F, *isolated), session.commands.last())
        assertTrue(session.verified.isEmpty())

        session.completeWrite()
        session.completeWrite()
        val error = assertThrows(IllegalStateException::class.java) { session.reply(changedTail) }
        assertTrue(error.message.orEmpty().contains("回读不一致"))
        assertTrue(session.verified.isEmpty())
        assertEquals(5, session.commands.size)
    }

    @Test fun manualReadAndWritePreserveTheRequestedFlagsAndFormatOrder() {
        val original = byteArrayOf(5, 0x29, 0x17, 7, 10, 0)
        val requested = byteArrayOf(5, 0x21, 0x17, 7, 10, 0)
        val reader = ConfigurationSession(isolateRightStick = false)
        reader.configuration.start()
        reader.completeWrite()
        reader.reply(original)
        assertArrayEquals(original, reader.verified.single().payload())
        assertArrayEquals(Q36MotionProtocolCodec.request, reader.commands.single())

        val writer = ConfigurationSession(isolateRightStick = false, writePayload = requested)
        writer.configuration.start()
        assertArrayEquals(byteArrayOf(0x10, 9, 0x3F, *requested), writer.commands.single())
        writer.completeWrite()
        writer.completeWrite()
        writer.reply(original)
        assertArrayEquals(byteArrayOf(0x20, 9, 0x3F, *requested), writer.commands.last())
        writer.completeWrite()
        writer.completeWrite()
        writer.reply(requested)
        assertArrayEquals(requested, writer.verified.single().payload())
    }

    @Test fun incompatibleSavedFlagsAreRejectedBeforeWritingWhenInputIsReserved() {
        val saved = byteArrayOf(5, 0x29, 0x17, 7, 10, 0)
        val writer = ConfigurationSession(isolateRightStick = false, writePayload = saved) {
            Q36MotionProtocolCodec.requireCompatibleInputFlags(0x29, inputReserved = true)
        }

        val error = assertThrows(IllegalStateException::class.java, writer.configuration::start)
        assertTrue(error.message.orEmpty().contains("关闭并保存「接管 Q36 按键」"))
        assertTrue(writer.commands.isEmpty())
        assertTrue(writer.verified.isEmpty())
    }

    @Test fun compatibleSavedFlagsStillWriteAndRequireExactReadbackDuringInputReservation() {
        val saved = byteArrayOf(5, 0x22, 0x17, 7, 10, 0)
        val writer = ConfigurationSession(isolateRightStick = false, writePayload = saved) {
            Q36MotionProtocolCodec.requireCompatibleInputFlags(0x22, inputReserved = true)
        }
        writer.configuration.start()
        assertArrayEquals(byteArrayOf(0x10, 9, 0x3F, *saved), writer.commands.single())
        writer.completeWrite()
        writer.reply(saved)
        assertTrue(writer.verified.isEmpty())

        writer.completeWrite()
        assertArrayEquals(saved, writer.verified.single().payload())
    }

    @Test fun responseAndWriteFramesKeepPayloadBytes() {
        val payload = byteArrayOf(5, 0, 0x17, 7, 10, 0)
        val response = byteArrayOf(2, 9, 0x49, *payload)

        assertArrayEquals(payload, Q36MotionProtocolCodec.responsePayload(response))
        assertArrayEquals(
            byteArrayOf(0x10, 9, 0x3F.toByte(), *payload),
            Q36MotionProtocolCodec.encodeSensorWrite(payload),
        )
        assertArrayEquals(
            byteArrayOf(0x20, 9, 0x3F.toByte(), *payload),
            Q36MotionProtocolCodec.encodeSensorWrite(payload, largeFormat = true),
        )
    }

    @Test fun unknownTailSurvivesEditingAndConfigRoundTrip() {
        val original = Q36MotionSettings.fromPayload(byteArrayOf(5, 0x2D, 0x17, 7, 10, 0, 0xA5.toByte())).copy(
            manufacturerName = "ShanWan BM-769",
            firmwareRevision = "1.00.00:1.00.00",
        )
        val updated = original.withSensitivity(8).withRatio(9)

        assertEquals(listOf(5, 0x2D, 0x17, 8, 9, 0, 0xA5), updated.rawPayload)
        assertTrue(updated.configured)
        val device = DeviceIdentity("q36", "Q36 Pro for KM Keyboard", Transport.HID)
        val config = MappingConfig(hidSettings = mapOf(device.id to HidSettings(q36Motion = updated)))
        assertEquals(updated, ConfigStore.decode(ConfigStore.encode(config)).hidSettings.getValue(device.id).q36Motion)
    }

    private class ConfigurationSession(
        isolateRightStick: Boolean = true,
        writePayload: ByteArray? = null,
        validateWrite: () -> Unit = {},
    ) {
        val commands = mutableListOf<ByteArray>()
        val verified = mutableListOf<Q36MotionSettings>()
        private val completions = ArrayDeque<() -> Unit>()
        val configuration = Q36MotionConfiguration(
            writePayload = writePayload,
            isolateRightStick = isolateRightStick,
            read = { send(Q36MotionProtocolCodec.request, it) },
            write = ::send,
            onVerified = { verified.add(it) },
            validateWrite = validateWrite,
        )

        fun completeWrite() = completions.removeFirst().invoke()

        fun reply(payload: ByteArray) {
            configuration.accept(byteArrayOf(2, (payload.size + 3).toByte(), 0x49, *payload))
        }

        private fun send(frame: ByteArray, completion: () -> Unit) {
            commands.add(frame)
            completions.addLast(completion)
        }
    }
}
