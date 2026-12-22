package com.knj.keyweave.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Q36InputShutdownTest {
    @Test fun streamingCloseSubmitsVerifiedExitThenWaitsBeforeReleasing() {
        val session = Session()
        session.shutdown.close(restoreInput = true, waitForWrite = false)

        assertArrayEquals(byteArrayOf(0x10, 0x04, 0x07, 0x00), session.requests.single().second)
        assertEquals(0L, session.requests.single().first)
        session.advanceBy(119L)
        assertTrue(session.releases.isEmpty())
        session.advanceBy(1L)
        assertEquals(listOf(120L), session.releases)
        session.advanceBy(1_000L)
        assertEquals(1, session.releases.size)
    }

    @Test fun pendingNoResponseWriteDrainsBeforeExitAndDisconnect() {
        val session = Session()
        session.shutdown.close(restoreInput = true, waitForWrite = true)
        session.advanceBy(119L)

        assertTrue(session.requests.isEmpty())
        assertTrue(session.releases.isEmpty())
        session.advanceBy(1L)
        assertEquals(120L, session.requests.single().first)
        session.advanceBy(119L)
        assertTrue(session.releases.isEmpty())
        session.advanceBy(1L)
        assertEquals(listOf(240L), session.releases)
    }

    @Test fun configurationCloseReleasesImmediately() {
        val session = Session()
        session.shutdown.close(restoreInput = false, waitForWrite = false)
        session.advanceBy(2_000L)

        assertTrue(session.requests.isEmpty())
        assertEquals(listOf(0L), session.releases)
    }

    @Test fun preStreamingHandshakeDrainsWithoutChangingInputMode() {
        val session = Session()
        session.shutdown.close(restoreInput = false, waitForWrite = true)
        session.advanceBy(119L)
        assertTrue(session.releases.isEmpty())
        session.advanceBy(1L)

        assertTrue(session.requests.isEmpty())
        assertEquals(listOf(120L), session.releases)
    }

    @Test fun repeatedCloseSchedulesOneExitAndOneRelease() {
        val session = Session()
        repeat(3) { session.shutdown.close(restoreInput = true, waitForWrite = true) }
        session.advanceBy(2_000L)
        session.shutdown.close(restoreInput = true, waitForWrite = true)

        assertEquals(1, session.requests.size)
        assertEquals(listOf(240L), session.releases)
    }

    @Test fun busyExitWriteRetriesWithinDeadlineThenWaitsAfterAcceptance() {
        var attempts = 0
        val session = Session(request = { ++attempts == 3 })
        session.shutdown.close(restoreInput = true, waitForWrite = true)
        session.advanceBy(479L)

        assertEquals(listOf(120L, 240L, 360L), session.requests.map { it.first })
        assertTrue(session.releases.isEmpty())
        session.advanceBy(1L)
        assertEquals(listOf(480L), session.releases)
    }

    @Test fun permanentlyBusyGattClosesAtDeadlineAndIgnoresLateRetry() {
        val session = Session(request = { false })
        session.shutdown.close(restoreInput = true, waitForWrite = true)
        session.advanceBy(999L)
        assertTrue(session.releases.isEmpty())
        session.advanceBy(1L)

        assertEquals(listOf(1_000L), session.releases)
        val attempts = session.requests.size
        session.advanceBy(2_000L)
        assertEquals(attempts, session.requests.size)
        assertEquals(1, session.releases.size)
    }

    @Test fun acceptedExitNearDeadlineGetsFullSubmissionWindow() {
        var attempts = 0
        val session = Session(request = { ++attempts == 8 })
        session.shutdown.close(restoreInput = true, waitForWrite = true)
        session.advanceBy(1_079L)

        assertEquals(960L, session.requests.last().first)
        assertTrue(session.releases.isEmpty())
        session.advanceBy(1L)
        assertEquals(listOf(1_080L), session.releases)
        session.advanceBy(1_000L)
        assertEquals(1, session.releases.size)
    }

    @Test fun delayedHandlerStillWaitsAfterExitSubmission() {
        val session = Session()
        session.shutdown.close(restoreInput = true, waitForWrite = true)
        session.stallFor(950L)
        session.advanceBy(0L)

        assertEquals(950L, session.requests.single().first)
        session.advanceBy(119L)
        assertTrue(session.releases.isEmpty())
        session.advanceBy(1L)
        assertEquals(listOf(1_070L), session.releases)
    }

    @Test fun revokedPermissionDuringExitStillReleasesOnce() {
        val session = Session(request = { throw SecurityException("permission revoked") })
        session.shutdown.close(restoreInput = true, waitForWrite = true)
        session.advanceBy(2_000L)

        assertEquals(1, session.requests.size)
        assertEquals(listOf(120L), session.releases)
    }

    private class Session(request: () -> Boolean = { true }) {
        private val callbacks = mutableListOf<Pair<Long, () -> Unit>>()
        private var now = 0L
        val requests = mutableListOf<Pair<Long, ByteArray>>()
        val releases = mutableListOf<Long>()
        val shutdown = Q36InputShutdown(
            schedule = { delay, action -> callbacks.add(now + delay to action) },
            request = { frame ->
                requests.add(now to frame.copyOf())
                request()
            },
            release = { releases.add(now) },
        )

        fun stallFor(duration: Long) {
            now += duration
        }

        fun advanceBy(duration: Long) {
            val end = now + duration
            while (true) {
                val next = callbacks.minByOrNull { it.first } ?: break
                if (next.first > end) break
                callbacks.remove(next)
                now = maxOf(now, next.first)
                next.second()
            }
            now = end
        }
    }
}
