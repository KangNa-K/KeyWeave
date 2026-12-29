package com.knj.keyweave.bridge.service

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.JoyConDirections
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.isQ37Pro
import org.junit.Assert.*
import org.junit.Test

class StickFramesTest {

    @Test
    fun q36RelativeMotionNodeMayExposePointerProperty() {
        val capability = readStickInputCapability(
            """
            EV_REL (0002): REL_X REL_Y
            input props:
            INPUT_PROP_POINTER
            """.trimIndent().byteInputStream().bufferedReader(),
        )

        assertEquals(StickInputCapability(relativeAxes = true), capability)
    }

    @Test
    fun q36RelativeMotionNodeMayExposeNumericAxisCodes() {
        val capability = readStickInputCapability(
            """
            EV_REL (0002): 0000 0001 0008 000b
            input props:
            <none>
            """.trimIndent().byteInputStream().bufferedReader(),
        )

        assertEquals(StickInputCapability(relativeAxes = true), capability)
    }

    @Test
    fun keepsBothStickPairsAvailableForFirmwareMappedMotion() {
        val metadata = """
            events:
              ABS (0003): 0000  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
                          0001  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
                          0003  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
                          0004  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
            input props:
              <none>
        """.trimIndent()
        val capability = readStickInputCapability(metadata.reader().buffered())!!
        assertEquals(listOf(0, 1), capability.absoluteAxisCodes)
        assertEquals(listOf(3, 4), capability.additionalAbsolutePairs.single().codes)

        val samples = mutableListOf<String>()
        val frames = StickFrames(
            capability.absoluteAxes!!,
            samples::add,
            capability.absoluteAxisCodes,
            capability.additionalAbsolutePairs,
        )
        frames.accept(sync)
        frames.accept("0003 0003 00000064")
        frames.accept(sync)
        assertEquals("STICK:1.0:0.0", samples.last())
        frames.accept("0003 0000 00000064")
        frames.accept("0003 0001 ffffff9c")
        frames.accept(sync)
        assertEquals("STICK:1.0:-1.0", samples.last())
    }

    @Test
    fun q37ProPairsMapToIndependentSingleDirectionSlots() {
        assertTrue(DeviceIdentity("q37", "ShanWan Q37 Pro", Transport.HID).isQ37Pro)
        val metadata = """
            events:
              ABS (0003): 0000  : value 0, min -100, max 100, fuzz 0, flat 0, resolution 0
                          0001  : value 0, min -100, max 100, fuzz 0, flat 0, resolution 0
                          0003  : value 0, min -100, max 100, fuzz 0, flat 0, resolution 0
                          0004  : value 0, min -100, max 100, fuzz 0, flat 0, resolution 0
            input props:
              <none>
        """.trimIndent()
        val capability = readStickInputCapability(metadata.reader().buffered())!!
        val directions = JoyConDirections(singleDirection = true)
        val edges = mutableListOf<Int>()
        val frames = StickFrames(
            capability.absoluteAxes!!,
            emit = {},
            axisCodes = capability.absoluteAxisCodes,
            additionalPairs = capability.additionalAbsolutePairs,
        ) { right, x, y ->
            directions.update(right, x, y) { slot, down -> edges += if (down) slot else -slot }
        }

        frames.accept(sync)
        frames.accept("0003 0003 00000064")
        frames.accept("0003 0004 ffffff9c")
        frames.accept(sync)
        frames.accept("0003 0000 00000064")
        frames.accept("0003 0001 ffffff9c")
        frames.accept(sync)

        assertEquals(listOf(21, 17), edges)
    }

    @Test
    fun acceptsSymbolicLeftStickAxisNamesAndFallsBackToRightStickWhenNeeded() {
        val symbolic = """
            events:
              ABS (0003): ABS_X  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
                          ABS_Y  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
                          ABS_RX : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
                          ABS_RY : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
            input props:
              <none>
        """.trimIndent()
        val left = readStickInputCapability(symbolic.reader().buffered())!!
        assertEquals(listOf(0, 1), left.absoluteAxisCodes)

        val rightOnly = symbolic.replace("ABS_X  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0\n", "")
            .replace("ABS_Y  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0\n", "")
        val right = readStickInputCapability(rightOnly.reader().buffered())!!
        assertEquals(listOf(3, 4), right.absoluteAxisCodes)
    }

    private val sync = "0000 0000 00000000"
    private val signed = StickAxisInfo(0, -32768, 32767, 0)
    private val capabilities = """
        events:
          KEY (0001): 0130 0131 0133 0134
          ABS (0003): 0000  : value -100, min -1000, max 1000, fuzz 2, flat 10, resolution 0
                      0001  : value 200, min 0, max 400, fuzz 0, flat 5, resolution 0
                      0005  : value 0, min 0, max 255, fuzz 0, flat 0, resolution 0
                      0010  : value 0, min -1, max 1, fuzz 0, flat 0, resolution 0
        input props:
          <none>
    """.trimIndent()

    @Test fun normalizesSignedAxesWithZeroCenterAndAsymmetricEndpoints() {
        assertEquals(-1f, signed.normalize(-32768), 0f)
        assertEquals(0f, signed.normalize(0), 0f)
        assertEquals(1f, signed.normalize(32767), 0f)
        assertEquals(-0.5f, signed.normalize(-16384), 0f)
        assertEquals(16384f / 32767, signed.normalize(16384), 0.000001f)
    }

    @Test fun normalizesUnsignedAxesAroundTheirReportedMidpoint() {
        val axis = StickAxisInfo(128, 0, 255, 0)
        assertEquals(-1f, axis.normalize(0), 0f)
        assertEquals(1f, axis.normalize(255), 0f)
        assertEquals(-1f / 255, axis.normalize(127), 0.000001f)
        assertEquals(1f / 255, axis.normalize(128), 0.000001f)
        assertEquals(0f, axis.copy(flat = 1).normalize(128), 0f)
    }

    @Test fun usesFlatAsDeadZoneAndPreservesFullTravelOutsideIt() {
        val axis = StickAxisInfo(0, -100, 100, 10)
        for (raw in -10..10) assertEquals(0f, axis.normalize(raw), 0f)
        assertEquals(-0.5f, axis.normalize(-55), 0f)
        assertEquals(0.5f, axis.normalize(55), 0f)
        assertEquals(-1f, axis.normalize(-100), 0f)
        assertEquals(1f, axis.normalize(100), 0f)
    }

    @Test fun handlesFullIntRangesWithoutOverflowAndClampsSamples() {
        val axis = StickAxisInfo(0, Int.MIN_VALUE, Int.MAX_VALUE, 0)
        assertTrue(axis.valid)
        assertEquals(-1f, axis.normalize(Int.MIN_VALUE), 0f)
        assertEquals(1f, axis.normalize(Int.MAX_VALUE), 0f)
        assertEquals(-1f, signed.normalize(Int.MIN_VALUE), 0f)
        assertEquals(1f, signed.normalize(Int.MAX_VALUE), 0f)
    }

    @Test fun readsInitialValuesAndFlatAndLeavesFirstEventUnread() {
        val reader = (capabilities + "\n" + sync).reader().buffered()
        assertEquals(listOf(StickAxisInfo(-100, -1000, 1000, 10), StickAxisInfo(200, 0, 400, 5)), readStickAxes(reader))
        assertEquals(sync, reader.readLine())
    }

    @Test fun acceptsMetadataWithoutOptionalResolution() {
        assertNotNull(read(capabilities.replace(", resolution 0", "")))
    }

    @Test fun rejectsMissingDuplicatedMalformedAndInvalidAxisMetadata() {
        val x = capabilities.lineSequence().single { it.contains("0000  :") }
        for (invalid in listOf(
            capabilities.replace(x + "\n", ""),
            capabilities.replace(x, x + "\n" + x),
            capabilities.replace("0001  :", "0004  :"),
            capabilities.replace("ABS (0003):", "REL (0002):"),
            capabilities.replace("value -100", "value -1001"),
            capabilities.replace("value -100", "value 2147483648"),
            capabilities.replace("min -1000", "min 1000"),
            capabilities.replace("min -1000", "min 1001"),
            capabilities.replace("flat 10", "flat -1"),
            capabilities.replace("flat 10", "flat 1000"),
            capabilities.replace("fuzz 2", "fuzz -1"),
            capabilities.replace("resolution 0", "resolution -1"),
            capabilities.replace("max 1000", "max 2147483648"),
            capabilities.replace(", flat 10", ""),
            capabilities.substringBefore("input props:"),
        )) assertNull(invalid, read(invalid))
    }

    @Test fun rejectsHatSizedXYRangesAndDeadZonesThatConsumeAnAxis() {
        for (axis in listOf(
            StickAxisInfo(0, -1, 1, 0), StickAxisInfo(0, 0, 2, 0),
            StickAxisInfo(0, -10, 10, 10), StickAxisInfo(50, 0, 100, 50),
            StickAxisInfo(101, 0, 100, 0), StickAxisInfo(0, 1, 0, 0),
        )) assertFalse(axis.toString(), axis.valid)
    }

    @Test fun rejectsPointerTouchAndAccelerometerProperties() {
        for (property in listOf("INPUT_PROP_DIRECT", "INPUT_PROP_POINTER", "INPUT_PROP_ACCELEROMETER",
            "INPUT_PROP_BUTTONPAD", "0000", "0001", "0006")) {
            assertNull(property, read(capabilities.replace("<none>", property)))
        }
    }

    @Test fun rejectsMouseButtonsTouchButtonsAndMultitouchAxes() {
        for (invalid in listOf(
            capabilities.replace("0130 0131", "0110 0131"),
            capabilities.replace("0130 0131", "014a 0145"),
            capabilities.replace("0005  :", "0035  :"),
        )) assertNull(invalid, read(invalid))
    }

    @Test fun publishesInitialStateOnlyOnFirstSynReportEvenWithoutAxisChanges() {
        val samples = mutableListOf<String>()
        val frames = StickFrames(listOf(signed.copy(value = -32768), signed.copy(value = 32767)), samples::add)
        frames.accept("0001 0130 00000001")
        assertTrue(samples.isEmpty())
        frames.accept(sync)
        assertEquals(listOf("STICK:-1.0:1.0"), samples)
        frames.accept(sync)
        assertEquals(1, samples.size)
    }

    @Test fun combinesAxisChangesWithinAFrameAndKeepsUnchangedInitialAxis() {
        val samples = mutableListOf<String>()
        val frames = StickFrames(listOf(signed, signed.copy(value = -32768)), samples::add)
        frames.accept("0003 0000 00004000")
        frames.accept("0003 0000 00007fff")
        assertTrue(samples.isEmpty())
        frames.accept(sync)
        assertEquals(listOf("STICK:1.0:-1.0"), samples)
        frames.accept("0003 0001 00007fff")
        frames.accept(sync)
        assertEquals("STICK:1.0:1.0", samples.last())
    }

    @Test fun preservesAndroidAxisDirectionsAndSignedHexValues() {
        val samples = mutableListOf<String>()
        val frames = StickFrames(List(2) { signed }, samples::add)
        listOf("0003 0000 ffff8000", "0003 0001 00007fff", sync,
            "0003 0000 00007fff", "0003 0001 ffff8000", sync).forEach { frames.accept(it) }
        assertEquals(listOf("STICK:-1.0:1.0", "STICK:1.0:-1.0"), samples)
    }

    @Test fun ignoresHatRightStickTriggersKeysMalformedEventsAndNonReportSyncs() {
        val samples = mutableListOf<String>()
        val frames = StickFrames(List(2) { signed }, samples::add)
        frames.accept(sync)
        for (line in listOf("0003 0010 ffffffff", "0003 0011 00000001", "0003 0003 00007fff",
            "0003 0004 00007fff", "0003 0005 000000ff", "0003 0002 000000ff", "0001 0130 00000001",
            "0003 0000 xxxxxxxx", "/dev/input/event1: 0003 0000 00007fff", "0000 0002 00000000", sync)) {
            frames.accept(line)
        }
        assertEquals(listOf("STICK:0.0:0.0"), samples)
        frames.accept("0003 0000 00007fff")
        frames.accept("0000 0002 00000000")
        assertEquals(1, samples.size)
        frames.accept(sync)
        assertEquals("STICK:1.0:0.0", samples.last())
    }

    @Test fun neverPublishesAnIncompleteFrameAtEof() {
        val samples = mutableListOf<String>()
        val frames = StickFrames(List(2) { signed }, samples::add)
        frames.accept("0003 0000 00007fff")
        frames.accept("0003 0001 ffff8000")
        assertTrue(samples.isEmpty())
    }

    @Test fun synDroppedPermanentlyInvalidatesInitialAndPreviouslyPublishedState() {
        for (published in listOf(false, true)) {
            val samples = mutableListOf<String>()
            val frames = StickFrames(List(2) { signed }, samples::add)
            if (published) frames.accept(sync)
            frames.accept("0003 0000 00007fff")
            assertFalse(frames.accept("0000 0003 00000000"))
            for (line in listOf(sync, "0003 0000 00000000", "0003 0001 00000000", sync)) {
                assertFalse(frames.accept(line))
            }
            assertEquals(if (published) 1 else 0, samples.size)
        }
    }

    private fun read(text: String) = readStickAxes(text.reader().buffered())
}
