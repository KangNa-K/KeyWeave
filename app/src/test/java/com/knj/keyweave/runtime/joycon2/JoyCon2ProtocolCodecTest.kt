package com.knj.keyweave.runtime.joycon2

import com.knj.keyweave.model.InputControl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class JoyCon2ProtocolCodecTest {
    @Test
    fun extractsLittleEndianProductIdsAndClassifiesBothJoyConSides() {
        val leftAdvertisingData = advertisingData(0x67, 0x20)
        val rightAdvertisingData = advertisingData(0x66, 0x20)

        assertEquals(0x2067, JoyCon2ProtocolCodec.extractProductId(NINTENDO_COMPANY_ID, leftAdvertisingData))
        assertEquals(0x2066, JoyCon2ProtocolCodec.extractProductId(NINTENDO_COMPANY_ID, rightAdvertisingData))
        assertEquals(JoyCon2Side.LEFT, JoyCon2ProtocolCodec.classifySide(NINTENDO_COMPANY_ID, leftAdvertisingData))
        assertEquals(JoyCon2Side.RIGHT, JoyCon2ProtocolCodec.classifySide(NINTENDO_COMPANY_ID, rightAdvertisingData))
    }

    @Test
    fun rejectsOtherCompanyIdsShortDataAndUnknownProducts() {
        assertNull(JoyCon2ProtocolCodec.extractProductId(0x057e, advertisingData(0x67, 0x20)))
        assertNull(JoyCon2ProtocolCodec.extractProductId(NINTENDO_COMPANY_ID, ByteArray(6)))
        assertNull(JoyCon2ProtocolCodec.classifySide(NINTENDO_COMPANY_ID, advertisingData(0x69, 0x20)))
        assertNull(JoyCon2ProtocolCodec.classifySide(NINTENDO_COMPANY_ID, advertisingData(0x67, 0x20, vendorId = 0x1234)))
    }

    @Test
    fun recognizesOnlyTheZeroHostAddressAdvertisementAsSyncReconnect() {
        val sync = ByteArray(16).also {
            it[5] = 0x67
            it[6] = 0x20
        }
        val paired = sync.copyOf().also { it[10] = 0x21 }

        assertEquals(true, JoyCon2ProtocolCodec.isSyncAdvertisement(sync))
        assertEquals(false, JoyCon2ProtocolCodec.isSyncAdvertisement(paired))
        assertEquals(false, JoyCon2ProtocolCodec.isSyncAdvertisement(ByteArray(15)))
    }

    @Test
    fun parsesCommonBleReportsAndReadsButtonsAfterTheTimestamp() {
        val report = ByteArray(63)
        report[3] = 0x89.toByte()
        report[4] = 0x89.toByte()
        report[5] = 0x67
        report[6] = 0x45
        report[7] = 0x03
        putStick(report, 0x0a, x = 0xabc, y = 0x123)
        putStick(report, 0x0d, x = 0x456, y = 0xdef)

        val parsed = requireNotNull(JoyCon2ProtocolCodec.parseInputReport(report))
        assertEquals(0x03456789L, parsed.buttons)
        assertEquals(JoyCon2Stick(x = 0xabc, y = 0x123), parsed.leftStick)
        assertEquals(JoyCon2Stick(x = 0x456, y = 0xdef), parsed.rightStick)
    }

    @Test
    fun acceptsTheOptionalTrailingByteAndRejectsTruncatedOrOversizedReports() {
        assertEquals(0L, JoyCon2ProtocolCodec.parseInputReport(ByteArray(62))?.buttons)
        assertEquals(0L, JoyCon2ProtocolCodec.parseInputReport(ByteArray(63))?.buttons)
        assertEquals(0L, JoyCon2ProtocolCodec.parseInputReport(ByteArray(64))?.buttons)
        assertNull(JoyCon2ProtocolCodec.parseInputReport(ByteArray(61)))
        assertNull(JoyCon2ProtocolCodec.parseInputReport(ByteArray(65)))
    }

    @Test
    fun mapsJoyCon2ReportBitsToTheirSideSpecificPhysicalControls() {
        val leftSignals = listOf(
            0x00010000L to InputControl.Key(20, 545),
            0x00020000L to InputControl.Key(19, 544),
            0x00040000L to InputControl.Key(22, 547),
            0x00080000L to InputControl.Key(21, 546),
            0x00100000L to InputControl.Key(105, 313),
            0x00200000L to InputControl.Key(103, 311),
            0x00400000L to InputControl.Key(102, 310),
            0x00800000L to InputControl.Key(104, 312),
            0x00000100L to InputControl.Key(109, 314),
            0x00000800L to InputControl.Key(106, 317),
            0x00002000L to InputControl.Key(188),
            0x02000000L to InputControl.Key(191),
        )
        val rightSignals = listOf(
            0x00000001L to InputControl.Key(100, 308),
            0x00000002L to InputControl.Key(99, 307),
            0x00000004L to InputControl.Key(97, 305),
            0x00000008L to InputControl.Key(96, 304),
            0x00000010L to InputControl.Key(104, 312),
            0x00000020L to InputControl.Key(102, 310),
            0x00000040L to InputControl.Key(103, 311),
            0x00000080L to InputControl.Key(105, 313),
            0x00000200L to InputControl.Key(108, 315),
            0x00000400L to InputControl.Key(107, 318),
            0x00001000L to InputControl.Key(110, 316),
            0x00004000L to InputControl.Key(189),
            0x01000000L to InputControl.Key(190),
        )

        assertEquals(leftSignals, JoyCon2ProtocolCodec.buttonSignals(JoyCon2Side.LEFT))
        assertEquals(rightSignals, JoyCon2ProtocolCodec.buttonSignals(JoyCon2Side.RIGHT))

        for ((mask, _) in leftSignals) {
            assertEquals(mask, JoyCon2ProtocolCodec.buttonsForSide(JoyCon2Side.LEFT, mask))
            assertEquals(0L, JoyCon2ProtocolCodec.buttonsForSide(JoyCon2Side.RIGHT, mask))
        }
        for ((mask, _) in rightSignals) {
            assertEquals(mask, JoyCon2ProtocolCodec.buttonsForSide(JoyCon2Side.RIGHT, mask))
            assertEquals(0L, JoyCon2ProtocolCodec.buttonsForSide(JoyCon2Side.LEFT, mask))
        }
    }

    @Test
    fun buildsInputAndHapticInitializationCommandsInWireOrder() {
        val commands = JoyCon2ProtocolCodec.initializationCommands()

        assertEquals(4, commands.size)
        assertArrayEquals(
            bytes(0x0c, 0x91, 0x01, 0x02, 0, 4, 0, 0, 0xb7, 0, 0, 0),
            commands[0],
        )
        assertArrayEquals(
            bytes(0x0c, 0x91, 0x01, 0x04, 0, 4, 0, 0, 0xb7, 0, 0, 0),
            commands[1],
        )
        assertArrayEquals(
            bytes(0x07, 0x91, 0x01, 0x01, 0, 0, 0, 0),
            commands[2],
        )
        assertArrayEquals(
            bytes(0x0a, 0x91, 0x01, 0x08, 0, 20, 0, 0, 0x01) +
                bytes(0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0x35, 0x00, 0x46, 0x00) +
                ByteArray(8),
            commands[3],
        )
    }

    @Test
    fun buildsTheJoyCon2ShutdownCommandWithTheFullZeroPayload() {
        assertArrayEquals(
            bytes(0x06, 0x91, 0x01, 0x02, 0, 12, 0, 0) + ByteArray(12),
            JoyCon2ProtocolCodec.sleepCommand(),
        )
    }

    @Test
    fun encodesOuterReportCounterAndThreeCopiesOfThePackedSample() {
        val sample = bytes(0x87, 0x55, 0x25, 0x91, 0xaa)

        assertArrayEquals(
            bytes(0x00, 0x5a) + sample + sample + sample + ByteArray(25),
            JoyCon2ProtocolCodec.encodeHdRumble(counter = 10, highAmplitude = 0x155, lowAmplitude = 0x2aa),
        )
    }

    @Test
    fun zeroAmplitudeBuildsAStopPacketAndCounterWrapBoundaryIsAccepted() {
        assertArrayEquals(
            bytes(0x00, 0x1f) + ByteArray(40),
            JoyCon2ProtocolCodec.encodeHdRumble(counter = 15, highAmplitude = 0, lowAmplitude = 0),
        )
    }

    @Test
    fun acceptsMaximumTenBitAmplitudes() {
        val sample = bytes(0x87, 0xfd, 0x2f, 0xd1, 0xff)

        assertArrayEquals(
            bytes(0x00, 0x50) + sample + sample + sample + ByteArray(25),
            JoyCon2ProtocolCodec.encodeHdRumble(counter = 0, highAmplitude = 1023, lowAmplitude = 1023),
        )
    }

    @Test
    fun rejectsRumbleCounterAndAmplitudeValuesOutsideWireRanges() {
        assertThrows(IllegalArgumentException::class.java) {
            JoyCon2ProtocolCodec.encodeHdRumble(counter = 16, highAmplitude = 0, lowAmplitude = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            JoyCon2ProtocolCodec.encodeHdRumble(counter = 0, highAmplitude = -1, lowAmplitude = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            JoyCon2ProtocolCodec.encodeHdRumble(counter = 0, highAmplitude = 0, lowAmplitude = 1024)
        }
    }

    private fun advertisingData(
        productIdLowByte: Int,
        productIdHighByte: Int,
        vendorId: Int = JoyCon2ProtocolCodec.NINTENDO_VENDOR_ID,
    ): ByteArray =
        ByteArray(7).also {
            it[3] = vendorId.toByte()
            it[4] = (vendorId ushr 8).toByte()
            it[5] = productIdLowByte.toByte()
            it[6] = productIdHighByte.toByte()
        }

    private fun putStick(report: ByteArray, offset: Int, x: Int, y: Int) {
        val packed = x or (y shl 12)
        repeat(3) { index -> report[offset + index] = (packed ushr (index * 8)).toByte() }
    }

    private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }


    private companion object {
        const val NINTENDO_COMPANY_ID = 0x0553
    }
}
