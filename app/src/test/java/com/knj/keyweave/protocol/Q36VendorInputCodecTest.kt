package com.knj.keyweave.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Q36VendorInputCodecTest {
    @Test fun decodesCapturedVendorPhysicalKeyIds() {
        for (key in listOf(0x96, 0xA2, 0xA6, 0xA4)) {
            assertEquals(setOf(key), Q36VendorInputCodec.decodeKeys(keyFrame(key)))
        }
    }

    @Test fun decodesCapturedL3AndXWithL3InSecondSlot() {
        val frame = keyFrame(0xA2, 0x96, 0, 0, 0, 0)

        assertEquals(20, frame[1].toInt() and 0xFF)
        assertEquals(21, frame.size)
        assertEquals(setOf(0xA2, 0x96), Q36VendorInputCodec.decodeKeys(frame))
    }

    @Test fun decodesCapturedCompactKeyboardReportsWithoutTreatingThemAsMotion() {
        val frame = keyFrame(0xA2, 0x96).copyOf(20)
        frame[1] = 0x20

        assertEquals(setOf(0xA2, 0x96), Q36VendorInputCodec.decodeKeys(frame))
        assertNull(Q36VendorInputCodec.decodeStick(frame))
        frame.fill(0, fromIndex = 9, toIndex = 15)
        assertEquals(emptySet<Int>(), Q36VendorInputCodec.decodeKeys(frame))
    }

    @Test fun decodesKeyInEachOfTheSixSlotsIncludingAfterEmptySlots() {
        for (slot in 0 until 6) {
            val frame = keyFrame()
            frame[9 + slot] = 0x96.toByte()

            assertEquals(setOf(0x96), Q36VendorInputCodec.decodeKeys(frame))
        }
    }

    @Test fun decodesAllSixSlotsAsUnsignedPhysicalIds() {
        val keys = intArrayOf(0x04, 0x7F, 0x80, 0x96, 0xFE, 0xFF)

        assertEquals(keys.toSet(), Q36VendorInputCodec.decodeKeys(keyFrame(*keys)))
    }

    @Test fun deduplicatesPressedKeys() {
        val frame = keyFrame(0xA2, 0x96, 0xA2, 0, 0x96, 0xA2)

        assertEquals(setOf(0xA2, 0x96), Q36VendorInputCodec.decodeKeys(frame))
    }

    @Test fun decodesNormalKeyReleaseAsEmptySet() {
        val frame = keyFrame(0xA2, 0x96)

        assertEquals(setOf(0xA2, 0x96), Q36VendorInputCodec.decodeKeys(frame))
        frame.fill(0, fromIndex = 9, toIndex = 15)

        assertEquals(emptySet<Int>(), Q36VendorInputCodec.decodeKeys(frame))
    }

    @Test fun ignoresStickAndOtherFieldsOutsideKeySlots() {
        for (value in listOf(0x01, 0x02, 0x03, 0x96, 0xA2, 0xFF)) {
            val frame = keyFrame()
            frame.fill(value.toByte(), fromIndex = 3, toIndex = 9)
            frame.fill(value.toByte(), fromIndex = 15)

            assertEquals(emptySet<Int>(), Q36VendorInputCodec.decodeKeys(frame))
            frame[10] = 0x96.toByte()
            assertEquals(setOf(0x96), Q36VendorInputCodec.decodeKeys(frame))
        }
    }

    @Test fun rejectsKeyboardErrorCodesInAnyKeySlot() {
        for (error in 1..3) {
            for (slot in 0 until 6) {
                val frame = keyFrame(0xA2, 0x96, 0xA6, 0xA4, 0xFE, 0xFF)
                frame[9 + slot] = error.toByte()

                assertNull(Q36VendorInputCodec.decodeKeys(frame))
            }
        }
    }

    @Test fun rejectsKeyFramesWithOtherHeadersOrCommands() {
        for (header in listOf(0x00, 0x02, 0x10, 0x12, 0xFF)) {
            val frame = keyFrame(0x96)
            frame[0] = header.toByte()

            assertNull(Q36VendorInputCodec.decodeKeys(frame))
        }
        for (command in listOf(0x00, 0x0E, 0x10, 0x49, 0xFF)) {
            val frame = keyFrame(0x96)
            frame[2] = command.toByte()

            assertNull(Q36VendorInputCodec.decodeKeys(frame))
        }
    }

    @Test fun rejectsKeyFramesShorterThanTwentyBytes() {
        val frame = keyFrame(0x96)
        for (size in 0 until 20) {
            assertNull(Q36VendorInputCodec.decodeKeys(frame.copyOf(size)))
        }
    }

    @Test fun rejectsKeyFramesDeclaringLessThanTwentyBytesDespitePadding() {
        for (length in 0 until 20) {
            val frame = keyFrame(0x96)
            frame[1] = length.toByte()

            assertNull(Q36VendorInputCodec.decodeKeys(frame))
        }
    }

    @Test fun rejectsKeyFramesDeclaringMoreBytesThanAvailable() {
        for (length in listOf(21, 22, 0x80, 0xFF)) {
            val frame = keyFrame(0x96).copyOf(20)
            frame[1] = length.toByte()

            assertNull(Q36VendorInputCodec.decodeKeys(frame))
        }
    }

    @Test fun acceptsTwentyByteKeyFramesAndIgnoresTrailingPadding() {
        for (size in listOf(20, 21, 32)) {
            val frame = keyFrame(0xA2, 0x96).copyOf(size)
            frame.fill(0x03, fromIndex = 20)

            assertEquals(setOf(0xA2, 0x96), Q36VendorInputCodec.decodeKeys(frame))
        }
    }

    @Test fun acceptsLongerKeyFramesWithUnsignedDeclaredLengths() {
        for (length in listOf(21, 0x80, 0xFF)) {
            val frame = keyFrame(0xA2, 0x96).copyOf(length)
            frame[1] = length.toByte()
            frame.fill(0x03, fromIndex = 20)

            assertEquals(setOf(0xA2, 0x96), Q36VendorInputCodec.decodeKeys(frame))
            assertNull(Q36VendorInputCodec.decodeKeys(frame.copyOf(length - 1)))
        }
    }

    @Test fun decodesNeutralAxesFromMinimumLengthFrame() {
        val frame = stickFrame()

        assertEquals(0f to 0f, Q36VendorInputCodec.decodeStick(frame))
        assertEquals(0f to 0f, Q36VendorInputCodec.decodeStick(frame, rightStick = true))
    }

    @Test fun decodesProvidedInputWithTwentyAndTwentyOneByteFrames() {
        for (size in listOf(20, 21)) {
            val frame = stickFrame(leftX = 0x6B, leftY = 0x97, declaredLength = 20).copyOf(size)

            assertEquals(-21f / 128f to 23f / 127f, Q36VendorInputCodec.decodeStick(frame))
            assertEquals(0f to 0f, Q36VendorInputCodec.decodeStick(frame, rightStick = true))
        }
    }

    @Test fun decodesLeftAndRightStickIndependently() {
        val frame = stickFrame(leftX = 0, leftY = 255, rightX = 255, rightY = 0)

        assertEquals(-1f to 1f, Q36VendorInputCodec.decodeStick(frame))
        assertEquals(1f to -1f, Q36VendorInputCodec.decodeStick(frame, rightStick = true))
    }

    @Test fun normalizesEachHalfAroundUnsignedCenter() {
        val cases = listOf(
            0 to -1f,
            64 to -.5f,
            127 to -1f / 128f,
            128 to 0f,
            129 to 1f / 127f,
            192 to 64f / 127f,
            255 to 1f,
        )
        for ((value, expected) in cases) {
            val frame = stickFrame(leftX = value, leftY = value, rightX = value, rightY = value)

            assertEquals(expected to expected, Q36VendorInputCodec.decodeStick(frame))
            assertEquals(expected to expected, Q36VendorInputCodec.decodeStick(frame, rightStick = true))
        }
    }

    @Test fun rejectsOtherHeaders() {
        for (header in listOf(0x00, 0x02, 0x10, 0x12, 0xFF)) {
            val frame = stickFrame()
            frame[0] = header.toByte()

            assertNull(Q36VendorInputCodec.decodeStick(frame))
            assertNull(Q36VendorInputCodec.decodeStick(frame, rightStick = true))
        }
    }

    @Test fun rejectsOtherCommands() {
        for (command in listOf(0x00, 0x0E, 0x10, 0x49, 0xFF)) {
            val frame = stickFrame()
            frame[2] = command.toByte()

            assertNull(Q36VendorInputCodec.decodeStick(frame))
            assertNull(Q36VendorInputCodec.decodeStick(frame, rightStick = true))
        }
    }

    @Test fun rejectsTruncatedFrames() {
        val frame = stickFrame(declaredLength = 20).copyOf(20)
        for (size in 0 until frame.size) {
            val truncated = frame.copyOf(size)

            assertNull(Q36VendorInputCodec.decodeStick(truncated))
            assertNull(Q36VendorInputCodec.decodeStick(truncated, rightStick = true))
        }
    }

    @Test fun rejectsDeclaredLengthsBelowFieldsOrBeyondAvailableBytes() {
        for (length in listOf(0, 1, 6, 8, 20, 0x80, 0xFF)) {
            val frame = stickFrame(declaredLength = length)

            assertNull(Q36VendorInputCodec.decodeStick(frame))
            assertNull(Q36VendorInputCodec.decodeStick(frame, rightStick = true))
        }
    }

    @Test fun allowsPaddingAfterDeclaredFrame() {
        val frame = stickFrame(leftX = 64, leftY = 192, rightX = 129, rightY = 127).copyOf(21)
        frame.fill(0xA5.toByte(), fromIndex = 7)

        assertEquals(-.5f to 64f / 127f, Q36VendorInputCodec.decodeStick(frame))
        assertEquals(1f / 127f to -1f / 128f, Q36VendorInputCodec.decodeStick(frame, rightStick = true))
    }

    @Test fun interpretsLengthAsUnsigned() {
        for (length in listOf(0x80, 0xFF)) {
            val frame = stickFrame(declaredLength = length).copyOf(length)

            assertEquals(0f to 0f, Q36VendorInputCodec.decodeStick(frame))
            assertEquals(0f to 0f, Q36VendorInputCodec.decodeStick(frame, rightStick = true))
            assertNull(Q36VendorInputCodec.decodeStick(frame.copyOf(length - 1)))
        }
    }

    private fun keyFrame(vararg keys: Int): ByteArray {
        val frame = stickFrame(declaredLength = 20).copyOf(21)
        for ((index, key) in keys.withIndex()) {
            frame[9 + index] = key.toByte()
        }
        return frame
    }

    private fun stickFrame(
        leftX: Int = 128,
        leftY: Int = 128,
        rightX: Int = 128,
        rightY: Int = 128,
        declaredLength: Int = 7,
    ): ByteArray = byteArrayOf(
        0x11, declaredLength.toByte(), 0x0F,
        leftX.toByte(), leftY.toByte(), rightX.toByte(), rightY.toByte(),
    )
}
