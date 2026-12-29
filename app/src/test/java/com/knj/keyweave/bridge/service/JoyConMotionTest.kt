package com.knj.keyweave.bridge.service

import org.junit.Assert.*
import org.junit.Test

class JoyConMotionTest {
    @Test fun simpleModeReportCanArriveBeforeGyroSubscribes() {
        val reports = JoyConGyroReports()
        val simple = ByteArray(12).also { it[0] = 0x3f }
        reports.offer(simple, simple.size, 1L)
        val subscription = checkNotNull(reports.subscribe())

        assertTrue(subscription.mayBeInSimpleMode)
        assertTrue(subscription.frames.isEmpty())
        assertNull(reports.subscribe())

        val full = ByteArray(49).also { it[0] = 0x30 }
        reports.offer(full, full.size, 2L)
        val frame = checkNotNull(subscription.frames.poll())
        assertArrayEquals(full, frame.bytes)
        assertEquals(2L, frame.timestamp)
        reports.unsubscribe(restoringSimpleMode = false)
        assertFalse(checkNotNull(reports.subscribe()).mayBeInSimpleMode)
    }

    @Test fun gyroReopenRemembersModeRestoreWhileRumbleKeepsTransportAlive() {
        val reports = JoyConGyroReports()
        assertFalse(checkNotNull(reports.subscribe()).mayBeInSimpleMode)
        reports.unsubscribe(restoringSimpleMode = true)
        val full = ByteArray(49).also { it[0] = 0x30 }
        reports.offer(full, full.size, 1L) // In flight before the restore took effect.

        val subscription = checkNotNull(reports.subscribe())
        assertTrue(subscription.mayBeInSimpleMode)
        assertTrue(subscription.frames.isEmpty())
    }

    @Test fun railEdgesUseTheCorrectSideWithoutImuOrDuplicatePresses() {
        for (right in listOf(false, true)) {
            val rails = JoyConRails(right, emptySet())
            val out = mutableListOf<String>()
            val frame = ByteArray(49)
            frame[0] = 0x30
            frame[if (right) 5 else 3] = 0x30
            val offset = if (right) 3 else 5
            for (buttons in listOf(0xc0, 0x20, 0x20, 0x30, 0x10, 0)) {
                frame[offset] = buttons.toByte()
                assertTrue(rails.accept(frame, 49, out::add))
            }
            val sl = if (right) 29 else 27
            val sr = sl + 1
            assertEquals(listOf("JOY:$sl:1", "JOY:$sr:1", "JOY:$sl:0", "JOY:$sr:0"), out)
        }
    }

    @Test fun onlyMissingButtonsAreReadFromCompleteStandardReports() {
        val rails = JoyConRails(false, setOf(311))
        assertEquals("SR", rails.missing)
        assertEquals("", JoyConRails(true, setOf(310, 312)).missing)
        val out = mutableListOf<String>()
        val frame = ByteArray(49)
        frame[5] = 0x30
        frame[0] = 0x21
        assertFalse(rails.accept(frame, 49, out::add))
        frame[0] = 0x30
        assertFalse(rails.accept(frame, 48, out::add))
        assertTrue(rails.accept(frame, 49, out::add))
        assertEquals(listOf("JOY:28:1"), out)
    }

    @Test fun simpleReportsReadRailButtonsFromByteOneForEitherSide() {
        for (right in listOf(false, true)) {
            val rails = JoyConRails(right, emptySet())
            val out = mutableListOf<String>()
            val simple = byteArrayOf(0x3f, 0x10, 0, 8, 0, 0x80.toByte(), 0, 0x80.toByte(), 0, 0x80.toByte(), 0, 0x80.toByte())
            assertFalse(rails.accept(simple, 11, out::add))
            assertTrue(rails.accept(simple, simple.size, out::add))
            val full = ByteArray(49)
            full[0] = 0x30
            full[if (right) 3 else 5] = 0x20
            assertTrue(rails.accept(full, full.size, out::add))
            simple[1] = 0x30
            assertTrue(rails.accept(simple, simple.size, out::add))
            simple[1] = 0
            assertTrue(rails.accept(simple, simple.size, out::add))
            val sl = if (right) 29 else 27
            val sr = sl + 1
            assertEquals(listOf("JOY:$sl:1", "JOY:$sr:1", "JOY:$sl:0", "JOY:$sr:0"), out)
        }
    }

    // Captured from a Bluetooth Joy-Con (R) after enabling its IMU. All three samples differ.
    private val report = ("30da8e0000000000002cf86e09" +
        "8301230010f0faff0600f3ff830129000ef0faff0600f2ff840128000ff0fbff0700f3ff")
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun fullReportAveragesSignedSamplesAndCorrectsTheRightControllerOrientation() {
        val out = mutableListOf<String>()
        assertTrue(joyConMotion(report, 49, true, 123L, out::add))
        assertTrue(out[0].startsWith("ACCEL:"))
        assertTrue(out[1].startsWith("GYRO:"))
        val gravity = out[0].split(':').drop(1).take(3).map(String::toFloat)
        val gyro = out[1].split(':').drop(1).take(3).map(String::toFloat)
        assertEquals(9.77f, gravity[2], .02f)
        val scale = (Math.PI / 180 / 14.247 / 3).toFloat()
        assertEquals(-17 * scale, gyro[0], .000001f)
        assertEquals(-19 * scale, gyro[1], .000001f)
        assertEquals(40 * scale, gyro[2], .000001f)
        assertTrue(out.all { it.endsWith(":123") })
        out.clear()
        assertTrue(joyConMotion(report, 49, false, 123L, out::add))
        assertEquals(-gyro[2], out[1].split(':')[3].toFloat(), .000001f)
    }

    @Test fun buttonsAndStickOrAnInactiveImuCannotPassAsMotion() {
        val empty = report.copyOf().also { it.fill(0, 13) }
        val reply = report.copyOf().also { it[0] = 0x21 }
        for (bad in listOf(empty, reply, report.copyOf(48), report.copyOf(50))) {
            assertFalse(joyConMotion(bad, bad.size, true, 1L) { fail(it) })
        }
        assertFalse(joyConMotion(report, 12, true, 1L) { fail(it) })
    }
}
