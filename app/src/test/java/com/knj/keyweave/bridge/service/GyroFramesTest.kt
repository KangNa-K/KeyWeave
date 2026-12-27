package com.knj.keyweave.bridge.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GyroFramesTest {
    private val playStationAxes = List(3) { GyroAxisInfo(0, 1024) }
    private val capabilities = """
          events:
            ABS (0003): 0000  : value 0, min -32767000, max 32767000, fuzz 0, flat 0, resolution 4096
                        0003  : value 0, min -32767000, max 32767000, fuzz 0, flat 0, resolution 14247
                        0004  : value 0, min -32767000, max 32767000, fuzz 0, flat 0, resolution 2048
                        0005  : value 0, min -32767000, max 32767000, fuzz 0, flat 0, resolution 512
            MSC (0004): 0005
          input props:
            INPUT_PROP_ACCELEROMETER
    """.trimIndent()

    @Test fun readsActualPerAxisResolutionsAndLeavesEventsForTheStreamParser() {
        for (property in listOf("INPUT_PROP_ACCELEROMETER", "0006")) {
            val reader = (capabilities.replace("INPUT_PROP_ACCELEROMETER", property) + "\n0003 0003 000037a7")
                .byteInputStream().bufferedReader()
            assertEquals(listOf(GyroAxisInfo(0, 14247), GyroAxisInfo(0, 2048), GyroAxisInfo(0, 512)), readGyroAxes(reader))
            assertEquals("0003 0003 000037a7", reader.readLine())
        }
    }

    @Test fun symbolicRotationalAxesRequireTheSameSensorPropertyAndPositiveUnits() {
        val named = capabilities.replace("0000  : value", "ABS_X  : value")
            .replace("0003  : value 0", "ABS_RX : value -5")
            .replace("0004  : value 0", "ABS_RY: value 8")
            .replace("0005  : value", "ABS_RZ  : value")
        val reader = (named + "\n0003 0004 00000001").reader().buffered()
        assertEquals(listOf(GyroAxisInfo(-5, 14247), GyroAxisInfo(8, 2048), GyroAxisInfo(0, 512)), readGyroAxes(reader))
        assertEquals("0003 0004 00000001", reader.readLine())

        val x = named.lineSequence().single { "ABS_RX" in it }
        for (invalid in listOf(
            named.replace("INPUT_PROP_ACCELEROMETER", "INPUT_PROP_POINTER"),
            named.replace("ABS (0003):", "REL (0002):"),
            named.replace("resolution 2048", "resolution 0"),
            named.replace(", resolution 512", ""),
            named.replace("ABS_RZ", "ABS_Z"),
            named.replace(x, x + "\n" + x.replace("ABS_RX", "0003")),
        )) assertNull(invalid, readGyroAxes(invalid.reader().buffered()))
    }

    @Test fun rejectsMissingInvalidOrNonSensorResolutionMetadata() {
        val x = capabilities.lineSequence().single { it.contains("0003  : value") }
        for (invalid in listOf(
            capabilities.replace("INPUT_PROP_ACCELEROMETER", "<none>"),
            capabilities.replace("INPUT_PROP_ACCELEROMETER", "INPUT_PROP_POINTER"),
            capabilities.replace("ABS (0003):", "REL (0002):"),
            capabilities.replace("resolution 14247", "resolution 0"),
            capabilities.replace("resolution 14247", "resolution -1"),
            capabilities.replace("resolution 14247", "resolution 2147483648"),
            capabilities.replace(x, x.replace("value 0", "value 2147483648")),
            capabilities.replace(", resolution 14247", ""),
            capabilities.replace(x + "\n", ""),
            capabilities.replace(x, x + "\n" + x),
            capabilities.substringBefore("input props:"),
        )) assertNull(invalid, readGyroAxes(invalid.byteInputStream().bufferedReader()))
    }

    @Test fun convertsJoyConAndDifferentAxisResolutionsToRadiansPerSecond() {
        val frames = mutableListOf<String>()
        val axesInfo = readGyroAxes(capabilities.byteInputStream().bufferedReader())!!
        val parser = GyroFrames(axesInfo, frames::add)
        listOf("0003 0003 000037a7", "0003 0004 fffff000", "0003 0005 00000600", "0000 0000 00000000")
            .forEach(parser::accept)
        val axes = frames.single().split(':').drop(1).take(3).map(String::toFloat)
        assertEquals((Math.PI / 180).toFloat(), axes[0], 0.000001f)
        assertEquals((-Math.PI / 90).toFloat(), axes[1], 0.000001f)
        assertEquals((Math.PI / 60).toFloat(), axes[2], 0.000001f)
    }

    @Test fun parsesThreeMotionAxesAtSynReport() {
        val frames = mutableListOf<String>()
        val parser = GyroFrames(playStationAxes, frames::add)

        parser.accept("0003 0003 00000400")
        parser.accept("0003 0004 fffffc00")
        parser.accept("0003 0005 00000800")
        parser.accept("0000 0000 00000000")

        assertEquals(1, frames.size)
        assertTrue(frames.single().startsWith("GYRO:0.017453292:-0.017453292:0.034906585:"))
    }

    @Test fun dropsFramesWithInvalidatedAxesAfterSynDropped() {
        val frames = mutableListOf<String>()
        val parser = GyroFrames(playStationAxes, frames::add)

        parser.accept("0003 0003 00000400")
        parser.accept("0000 0003 00000000")
        parser.accept("0003 0004 00000400")
        parser.accept("0003 0005 00000400")
        parser.accept("0000 0000 00000000")

        assertTrue(frames.isEmpty())
    }

    @Test fun retainsUnchangedAxesAcrossReportsAndEmitsConstantRates() {
        val frames = mutableListOf<String>()
        val parser = GyroFrames(playStationAxes, frames::add)
        listOf(
            "0003 0003 00000400", "0003 0004 fffffc00", "0003 0005 00000800", "0000 0000 00000000",
            "0003 0003 00000c00", "0000 0000 00000000",
            "0003 0000 00000010", "0004 0005 00000042", "0000 0000 00000000",
            "0003 0004 00000000", "0000 0000 00000000",
        ).forEach(parser::accept)

        assertEquals(listOf(
            "GYRO:0.017453292:-0.017453292:0.034906585",
            "GYRO:0.05235988:-0.017453292:0.034906585",
            "GYRO:0.05235988:-0.017453292:0.034906585",
            "GYRO:0.05235988:0.0:0.034906585",
        ), frames.map { it.substringBeforeLast(':') })
    }

    @Test fun startsWithOneChangedAxisAndVerifiedInitialValuesForTheOthers() {
        val frames = mutableListOf<String>()
        val parser = GyroFrames(playStationAxes, frames::add)
        listOf("0000 0000 00000000", "0003 0000 00000010", "0000 0000 00000000")
            .forEach(parser::accept)
        assertTrue(frames.isEmpty())

        parser.accept("0003 0003 00000400")
        assertTrue(frames.isEmpty())
        parser.accept("0000 0000 00000000")
        assertEquals("GYRO:0.017453292:0.0:0.0", frames.single().substringBeforeLast(':'))
    }

    @Test fun preservesNonzeroSignedInitialValuesFromMetadata() {
        val metadata = capabilities.replace("0004  : value 0", "0004  : value -4096")
            .replace("0005  : value 0", "0005  : value 1536")
        val frames = mutableListOf<String>()
        val parser = GyroFrames(readGyroAxes(metadata.byteInputStream().bufferedReader())!!, frames::add)
        parser.accept("0003 0003 000037a7")
        parser.accept("0000 0000 00000000")
        val axes = frames.single().split(':').drop(1).take(3).map(String::toFloat)
        assertEquals((Math.PI / 180).toFloat(), axes[0], 0.000001f)
        assertEquals((-Math.PI / 90).toFloat(), axes[1], 0.000001f)
        assertEquals((Math.PI / 60).toFloat(), axes[2], 0.000001f)
    }

    @Test fun droppedReportsInvalidateEveryCachedAxisUntilObservedAgain() {
        val frames = mutableListOf<String>()
        val parser = GyroFrames(playStationAxes, frames::add)
        listOf(
            "0003 0003 00000400", "0003 0004 00000400", "0003 0005 00000400", "0000 0000 00000000",
            "0000 0003 00000000", "0003 0004 00000800", "0003 0005 00000800", "0000 0000 00000000",
            "0003 0003 00000000", "0000 0000 00000000",
            "0003 0004 00000000", "0000 0000 00000000",
        ).forEach(parser::accept)
        assertEquals(1, frames.size)

        parser.accept("0003 0005 00000000")
        parser.accept("0000 0000 00000000")
        assertEquals(2, frames.size)
        assertEquals("GYRO:0.0:0.0:0.0", frames.last().substringBeforeLast(':'))
    }
}
