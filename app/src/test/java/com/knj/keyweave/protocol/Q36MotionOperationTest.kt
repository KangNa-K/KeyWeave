package com.knj.keyweave.protocol

import com.knj.keyweave.model.DeviceBattery
import com.knj.keyweave.model.Q36MotionSettings
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Q36MotionOperationTest {
    private val settings = Q36MotionSettings.fromPayload(byteArrayOf(5, 0, 0x17, 7, 10, 0))

    @Test
    fun startupSecurityExceptionReachesSuspendedCallerAndReleasesResources() = runBlocking {
        val session = Session()
        val denied = SecurityException("BLUETOOTH_CONNECT denied")
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { session.operation.run { throw denied } }
        }

        session.drain()

        val error = result.await().exceptionOrNull()
        assertEquals(SecurityException::class.java, error?.javaClass)
        assertEquals(denied.message, error?.message)
        assertEquals(1, session.releases)
        assertTrue(session.callbacks.isEmpty())
    }

    @Test
    fun permissionRevokedDuringCallbackReachesSuspendedCaller() = runBlocking {
        val session = Session()
        val revoked = SecurityException("BLUETOOTH_CONNECT revoked")
        var staleCallbackRan = false
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching {
                session.operation.run {
                    session.operation.post { throw revoked }
                    session.operation.post { staleCallbackRan = true }
                    session.operation.post(15_000L) { error("stale timeout") }
                }
            }
        }

        session.drain()

        val error = result.await().exceptionOrNull()
        assertEquals(SecurityException::class.java, error?.javaClass)
        assertEquals(revoked.message, error?.message)
        assertFalse(staleCallbackRan)
        assertEquals(1, session.releases)
    }

    @Test
    fun delayedWriteExceptionReachesSuspendedCaller() = runBlocking {
        val session = Session()
        val revoked = SecurityException("write permission revoked")
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching {
                session.operation.run { session.operation.post(120L) { throw revoked } }
            }
        }

        session.drain()

        val error = result.await().exceptionOrNull()
        assertEquals(SecurityException::class.java, error?.javaClass)
        assertEquals(revoked.message, error?.message)
        assertEquals(1, session.releases)
    }

    @Test
    fun cancellationBeforeStartupSkipsConnectionAndCleansOnce() = runBlocking {
        val session = Session()
        var started = false
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            session.operation.run { started = true }
        }

        result.cancel()
        session.drain()
        result.join()

        assertFalse(started)
        assertTrue(result.isCancelled)
        assertEquals(1, session.releases)
        assertTrue(session.callbacks.isEmpty())
    }

    @Test
    fun cancellationSkipsQueuedGattCallbacksAndRemovesTimeout() = runBlocking {
        val session = Session()
        var callbackRan = false
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            session.operation.run {
                session.operation.post { callbackRan = true }
                session.operation.post(15_000L) { error("stale timeout") }
            }
        }
        session.next()

        result.cancel()
        session.drain()
        result.join()

        assertFalse(callbackRan)
        assertTrue(result.isCancelled)
        assertEquals(1, session.releases)
        assertTrue(session.callbacks.isEmpty())
    }

    @Test
    fun callbackCancellationPropagatesAsCoroutineCancellation() = runBlocking {
        val session = Session()
        val cancellation = CancellationException("Q36 caller cancelled")
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            session.operation.run { session.operation.post { throw cancellation } }
        }

        session.drain()

        val error = runCatching { result.await() }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(cancellation.message, error?.message)
        assertTrue(result.isCancelled)
        assertEquals(1, session.releases)
    }

    @Test
    fun successReleasesBeforeResumingAndLateCallbacksDoNothing() = runBlocking {
        val session = Session()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            session.operation.run { session.operation.finish(settings) }
                .also { assertEquals(1, session.releases) }
        }

        session.drain()
        assertEquals(settings, result.await())
        session.operation.post { error("late GATT callback") }
        session.operation.close()
        session.drain()

        assertEquals(1, session.releases)
        assertTrue(session.operation.finished)
    }

    @Test
    fun cancellationRacingSuccessfulReplyStillReleasesOnce() = runBlocking {
        val session = Session()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            session.operation.run { session.operation.post { session.operation.finish(settings) } }
        }
        session.next()

        result.cancel()
        session.drain()
        result.join()

        assertTrue(result.isCancelled)
        assertEquals(1, session.releases)
    }

    @Test fun explicitCloseCancelsSuspendedCallerAndReleasesOnce() = runBlocking {
        val session = Session()
        val result = async(start = CoroutineStart.UNDISPATCHED) { session.operation.run {} }
        session.next()

        session.operation.close()
        session.operation.close()
        session.drain()
        result.join()

        assertTrue(result.isCancelled)
        assertEquals(1, session.releases)
        assertTrue(session.callbacks.isEmpty())
    }

    @Test fun validInputKeepsOperationSuspendedPastInitialTimeout() = runBlocking {
        val session = Session()
        var frames = 0
        var writes = 0
        val polling = Q36InputPolling(
            schedule = { delay, callback -> session.operation.post(delay, callback) },
            request = { _, callback ->
                writes++
                session.operation.post(120L, callback)
                true
            },
            onFrame = { frames++ },
            onFailure = { session.operation.fail(IllegalStateException(it)) },
        )
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            session.operation.run {
                session.operation.post(15_000L) { polling.checkInitialTimeout() }
                polling.start()
            }
        }
        try {
            session.next()
            polling.accept(inputFrame())
            session.advanceBy(16_000L)

            assertFalse(result.isCompleted)
            assertFalse(session.operation.finished)
            assertEquals(1, frames)
            assertEquals(33, writes)
        } finally {
            polling.close()
            result.cancel()
            session.drain()
            result.join()
        }
        assertEquals(1, session.releases)
    }

    @Test fun batteryReadCanPausePollingAfterCurrentWriteAndResumeIt() {
        val session = InputSession(autoComplete = false)
        var idle = false
        session.polling.start()
        session.polling.pauseUntilIdle { idle = true }

        assertFalse(idle)
        session.completions.single().invoke()
        assertTrue(idle)
        assertEquals(1, session.requests.size)

        session.polling.resume()

        assertEquals(2, session.requests.size)
        session.polling.close()
    }

    @Test fun batteryTimeoutKeepsPollingPausedUntilLateGattCallback() = runBlocking {
        val session = BatterySession()
        val stream = async(start = CoroutineStart.UNDISPATCHED) { session.run() }
        session.operation.advanceBy(0L)
        session.battery.read(session.results::add)
        session.battery.read(session.results::add)
        session.operation.advanceBy(5_000L)

        assertEquals(listOf<DeviceBattery?>(null, null), session.results)
        assertEquals(1, session.gattReads)
        assertEquals(1, session.writes)

        val reading = DeviceBattery(percent = 70)
        session.battery.read(session.results::add)
        session.complete(reading)
        assertEquals(listOf(null, null, reading), session.results)
        assertEquals(2, session.writes)
        session.operation.advanceBy(6_000L)
        assertFalse(session.operation.operation.finished)
        assertEquals(1, session.gattReads)
        stream.cancel()
        session.operation.drain()
        stream.join()
    }

    @Test fun stalledGattReadClosesOnceWithoutTryingToResumePolling() = runBlocking {
        val session = BatterySession()
        val stream = async(start = CoroutineStart.UNDISPATCHED) { runCatching { session.run() } }
        session.operation.advanceBy(0L)
        session.battery.read(session.results::add)
        session.operation.advanceBy(10_119L)
        assertFalse(session.operation.operation.finished)

        session.operation.advanceBy(1L)
        assertEquals("stalled battery read", stream.await().exceptionOrNull()?.message)
        assertEquals(listOf<DeviceBattery?>(null), session.results)
        assertEquals(1, session.writes)
        assertEquals(1, session.operation.releases)
    }

    @Test fun vendorBatteryReplyBeforeWritePacingDoesNotInterruptPolling() = runBlocking {
        val session = BatterySession(hasStandardBattery = false)
        val stream = async(start = CoroutineStart.UNDISPATCHED) { session.run() }
        try {
            session.operation.advanceBy(0L)
            session.battery.read(session.results::add)
            session.operation.advanceBy(120L)

            val reading = DeviceBattery(percent = 75, approximate = true)
            session.battery.completeRead(DeviceBattery(percent = 50))
            session.battery.acceptVendorReply(reading)
            assertTrue(session.results.isEmpty())
            assertEquals(1, session.writes)

            session.operation.advanceBy(120L)
            assertEquals(listOf(reading), session.results)
            assertEquals(2, session.writes)
        } finally {
            stream.cancel()
            session.operation.drain()
            stream.join()
        }
    }

    @Test fun missingVendorBatteryReplyLeavesPollingRunningAndCanBeRetried() = runBlocking {
        val session = BatterySession(hasStandardBattery = false)
        val stream = async(start = CoroutineStart.UNDISPATCHED) { session.run() }
        try {
            session.operation.advanceBy(0L)
            session.battery.read(session.results::add)
            session.operation.advanceBy(5_000L)
            assertEquals(listOf<DeviceBattery?>(null), session.results)
            assertTrue(session.writes > 2)

            val reading = DeviceBattery(percent = 100, approximate = true)
            session.battery.acceptVendorReply(reading)
            assertEquals(1, session.results.size)
            session.battery.read(session.results::add)
            session.operation.advanceBy(240L)
            session.battery.acceptVendorReply(reading)
            assertEquals(listOf(null, reading), session.results)
            assertEquals(2, session.vendorReads)
            assertFalse(session.operation.operation.finished)
        } finally {
            stream.cancel()
            session.operation.drain()
            stream.join()
        }
    }

    @Test fun failedStandardBatteryCallbackFallsBackBeforeResumingPolling() = runBlocking {
        val session = BatterySession()
        val stream = async(start = CoroutineStart.UNDISPATCHED) { session.run() }
        try {
            session.operation.advanceBy(0L)
            session.battery.read(session.results::add)
            session.battery.read(session.results::add)
            session.operation.advanceBy(120L)
            assertEquals(1, session.gattReads)
            assertEquals(0, session.vendorReads)

            session.complete(null)
            assertEquals(1, session.vendorReads)
            val reading = DeviceBattery(percent = 75, approximate = true)
            session.battery.acceptVendorReply(reading)
            assertTrue(session.results.isEmpty())
            assertEquals(1, session.writes)

            session.operation.advanceBy(120L)
            assertEquals(listOf(reading, reading), session.results)
            assertEquals(2, session.writes)
            session.operation.advanceBy(10_000L)
            assertFalse(session.operation.operation.finished)
        } finally {
            stream.cancel()
            session.operation.drain()
            stream.join()
        }
    }

    @Test fun rejectedVendorFallbackResumesPollingAndCompletesTheRead() = runBlocking {
        val session = BatterySession(vendorWriteAccepted = false)
        val stream = async(start = CoroutineStart.UNDISPATCHED) { session.run() }
        try {
            session.operation.advanceBy(0L)
            session.battery.read(session.results::add)
            session.operation.advanceBy(120L)

            session.complete(null)

            assertEquals(1, session.vendorReads)
            assertEquals(listOf<DeviceBattery?>(null), session.results)
            assertEquals(2, session.writes)
        } finally {
            stream.cancel()
            session.operation.drain()
            stream.join()
        }
    }

    @Test fun failedStandardBatteryCallbackAfterTimeoutReleasesPollingWithoutAQuery() = runBlocking {
        val session = BatterySession()
        val stream = async(start = CoroutineStart.UNDISPATCHED) { session.run() }
        try {
            session.operation.advanceBy(0L)
            session.battery.read(session.results::add)
            session.operation.advanceBy(5_000L)
            assertEquals(listOf<DeviceBattery?>(null), session.results)
            assertEquals(1, session.writes)

            session.complete(null)

            assertEquals(0, session.vendorReads)
            assertEquals(listOf<DeviceBattery?>(null), session.results)
            assertEquals(2, session.writes)
        } finally {
            stream.cancel()
            session.operation.drain()
            stream.join()
        }
    }

    @Test fun disconnectCompletesBatteryRequestBeforeItsQueuedSubmissionRuns() = runBlocking {
        val session = BatterySession()
        val stream = async(start = CoroutineStart.UNDISPATCHED) { runCatching { session.run() } }
        session.operation.advanceBy(120L)
        session.operation.operation.post { session.operation.operation.fail(IllegalStateException("disconnected")) }
        session.battery.read(session.results::add)

        session.operation.drain()

        assertEquals("disconnected", stream.await().exceptionOrNull()?.message)
        assertEquals(listOf<DeviceBattery?>(null), session.results)
        assertEquals(0, session.gattReads)
        assertEquals(0, session.vendorReads)
        assertEquals(1, session.operation.releases)
    }

    @Test fun cancellingAnExclusiveOperationWaitsForGattRelease() = runBlocking {
        val session = Session(releaseDelay = 240L)
        val result = async(start = CoroutineStart.UNDISPATCHED) { session.operation.runExclusive {} }
        session.next()
        result.cancel()
        yield()
        session.advanceBy(239L)
        assertFalse(result.isCompleted)

        session.advanceBy(1L)
        result.join()
        assertTrue(result.isCancelled)
        assertEquals(1, session.releases)
    }

    @Test fun closeWaitsForReleaseAndPreservesQueuedCloseListeners() = runBlocking {
        val session = Session(releaseDelay = 240L)
        val result = async(start = CoroutineStart.UNDISPATCHED) { session.operation.run {} }
        session.next()
        var closed = 0

        session.operation.close()
        session.operation.close { closed++ }
        session.operation.close { closed++ }
        session.advanceBy(239L)

        assertTrue(session.operation.finished)
        assertEquals(1, session.releases)
        assertEquals(0, closed)
        session.operation.post { error("old poll must stay stopped") }
        session.advanceBy(1L)
        result.join()

        assertEquals(2, closed)
        assertTrue(session.callbacks.isEmpty())
        session.operation.close { closed++ }
        session.drain()
        assertEquals(3, closed)
        assertEquals(1, session.releases)
    }

    @Test fun cancellationDuringReleaseKeepsCleanupScheduledAndClosesOnce() = runBlocking {
        val session = Session(releaseDelay = 240L)
        val result = async(start = CoroutineStart.UNDISPATCHED) { session.operation.run {} }
        session.next()
        var closed = 0

        session.operation.close { closed++ }
        session.advanceBy(120L)
        result.cancel()
        session.operation.close()
        session.operation.close { closed++ }
        session.drain()
        result.join()

        assertEquals(240L, session.now)
        assertEquals(1, session.releases)
        assertEquals(2, closed)
    }

    @Test fun failureKeepsReleaseCallbacksAliveAndDiscardsLateInputWork() = runBlocking {
        val session = Session(releaseDelay = 240L)
        var lateCallbackRan = false
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching {
                session.operation.run {
                    session.operation.post { error("write failed") }
                    session.operation.post(120L) { lateCallbackRan = true }
                }
            }
        }
        session.drain()

        assertEquals("write failed", result.await().exceptionOrNull()?.message)
        assertEquals(240L, session.now)
        assertEquals(1, session.releases)
        assertFalse(lateCallbackRan)
        var lateReleaseRan = false
        session.operation.postRelease(0L) { lateReleaseRan = true }
        session.drain()
        assertFalse(lateReleaseRan)
    }

    @Test fun pollsConfirmedCommandEveryFiveHundredMilliseconds() {
        val session = InputSession()
        session.polling.start()
        session.clock.advanceBy(1_500L)

        assertEquals(listOf(0L, 500L, 1_000L, 1_500L), session.requests.map { it.first })
        session.requests.forEach { assertArrayEquals(byteArrayOf(0x10, 0x04, 0x07, 0x03), it.second) }
        session.polling.close()
        session.clock.advanceBy(20_000L)
        assertEquals(4, session.requests.size)
        assertTrue(session.failures.isEmpty())
    }

    @Test fun initializationUsesConfirmedSequenceBeforePolling() {
        val session = InputSession()
        session.polling.initialize()
        session.polling.initialize()
        session.clock.advanceBy(119L)
        assertEquals(1, session.requests.size)
        session.clock.advanceBy(1L)
        assertEquals(2, session.requests.size)
        session.clock.advanceBy(119L)
        assertEquals(2, session.requests.size)
        session.clock.advanceBy(1L)

        assertEquals(listOf(0L, 120L, 240L), session.requests.map { it.first })
        assertArrayEquals(byteArrayOf(0x10, 0x14, 0x54), session.requests[0].second)
        assertArrayEquals(byteArrayOf(0x10, 0x03, 0x02), session.requests[1].second)
        assertArrayEquals(byteArrayOf(0x10, 0x04, 0x07, 0x03), session.requests[2].second)
        session.clock.advanceBy(500L)
        assertEquals(740L, session.requests.last().first)
        assertArrayEquals(byteArrayOf(0x10, 0x04, 0x07, 0x03), session.requests.last().second)
        session.polling.close()
        session.clock.advanceBy(20_000L)
        assertEquals(4, session.requests.size)
        assertTrue(session.failures.isEmpty())
    }

    @Test fun closingDuringInitializationSuppressesRemainingCommands() {
        val session = InputSession(autoComplete = false)
        session.polling.initialize()
        session.polling.close()
        session.completions[0]()
        session.clock.advanceBy(20_000L)

        assertEquals(1, session.requests.size)
        assertTrue(session.failures.isEmpty())
    }

    @Test fun missingInitializationCompletionFailsOnce() {
        val session = InputSession(autoComplete = false)
        session.polling.initialize()
        session.clock.advanceBy(3_000L)
        session.completions[0]()
        session.clock.advanceBy(20_000L)

        assertEquals(listOf("Q36 实时输入请求写入超时"), session.failures)
        assertEquals(1, session.requests.size)
    }

    @Test fun pollWaitsForOutstandingWriteAndIgnoresStaleCompletion() {
        val session = InputSession(autoComplete = false)
        session.polling.start()
        session.clock.advanceBy(2_500L)
        assertEquals(1, session.requests.size)

        session.completions[0]()
        assertEquals(listOf(0L, 2_500L), session.requests.map { it.first })
        session.completions[0]()
        session.clock.advanceBy(499L)
        assertEquals(2, session.requests.size)
        session.completions[1]()
        session.clock.advanceBy(1L)
        assertEquals(listOf(0L, 2_500L, 3_000L), session.requests.map { it.first })
        session.polling.close()
    }

    @Test fun missingWriteCompletionFailsOnceEvenAfterReceivingInput() {
        val session = InputSession(autoComplete = false)
        session.polling.start()
        session.polling.accept(inputFrame())
        session.clock.advanceBy(3_000L)
        session.clock.advanceBy(20_000L)

        assertEquals(listOf("Q36 实时输入请求写入超时"), session.failures)
        assertEquals(1, session.requests.size)
        session.completions[0]()
        assertEquals(1, session.requests.size)
    }

    @Test fun truncatedInputAndConfigRepliesDoNotSatisfyInitialTimeout() {
        val session = InputSession()
        session.polling.start()
        session.polling.accept(inputFrame().copyOf(19))
        session.polling.accept(byteArrayOf(0x02, 0x09, 0x49, 5, 0, 0x17, 7, 10, 0))
        session.clock.advanceBy(15_000L)
        session.clock.advanceBy(10_000L)

        assertFalse(session.polling.receivedFrame)
        assertTrue(session.frames.isEmpty())
        assertEquals(1, session.failures.size)
        assertTrue(session.failures.single().contains("完整实时输入帧"))
    }

    @Test fun completeRawInputIsCopiedAndPreservesTrailingBytes() {
        val session = InputSession()
        val frame = inputFrame().copyOf(33)
        frame[32] = 0xA5.toByte()
        val expected = frame.copyOf()
        session.polling.start()
        session.polling.accept(frame)
        frame.fill(0)
        session.clock.advanceBy(16_000L)

        assertTrue(session.polling.receivedFrame)
        assertArrayEquals(expected, session.frames.single())
        assertTrue(session.failures.isEmpty())
        session.polling.close()
    }

    @Test fun compactKeyboardPressAndReleaseReachInputCallbackAndSatisfyInitialTimeout() {
        val session = InputSession()
        val keys = intArrayOf(0x04, 0x7F, 0x96, 0xA2, 0xFE, 0xFF)
        val pressed = compactKeyFrame(*keys)
        val expected = pressed.copyOf()
        session.polling.start()
        session.polling.accept(pressed)
        pressed.fill(0)
        session.polling.accept(compactKeyFrame())
        session.clock.advanceBy(16_000L)

        assertTrue(session.polling.receivedFrame)
        assertEquals(2, session.frames.size)
        assertArrayEquals(expected, session.frames[0])
        assertEquals(keys.toSet(), Q36VendorInputCodec.decodeKeys(session.frames[0]))
        assertEquals(emptySet<Int>(), Q36VendorInputCodec.decodeKeys(session.frames[1]))
        assertTrue(session.failures.isEmpty())
        session.polling.close()
    }

    @Test fun malformedCompactReportsNeverReachInputCallbackOrSatisfyInitialTimeout() {
        val session = InputSession()
        session.polling.start()
        for (size in 0 until 20) {
            session.polling.accept(compactKeyFrame(0x96).copyOf(size))
        }
        for (size in listOf(21, 31)) {
            session.polling.accept(compactKeyFrame(0x96).copyOf(size))
        }
        for (length in listOf(0, 6, 21, 31, 33, 0xFF)) {
            session.polling.accept(compactKeyFrame(0x96).also { it[1] = length.toByte() })
        }
        session.polling.accept(compactKeyFrame(0x96).also { it[0] = 0x10 })
        session.polling.accept(compactKeyFrame(0x96).also { it[2] = 0x49 })
        for (error in 1..3) {
            for (slot in 9..14) {
                session.polling.accept(compactKeyFrame(0x96).also { it[slot] = error.toByte() })
            }
        }
        session.clock.advanceBy(15_000L)

        assertFalse(session.polling.receivedFrame)
        assertTrue(session.frames.isEmpty())
        assertEquals(1, session.failures.size)
    }

    @Test fun minimumStickFrameStillReachesInputCallback() {
        val session = InputSession()
        val frame = byteArrayOf(0x11, 7, 0x0F, 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte())
        session.polling.start()
        session.polling.accept(frame)

        assertTrue(session.polling.receivedFrame)
        assertArrayEquals(frame, session.frames.single())
        assertTrue(session.failures.isEmpty())
        session.polling.close()
    }

    @Test fun closeStopsPollingAndSuppressesLateCompletionAndFrames() {
        val session = InputSession(autoComplete = false)
        session.polling.start()
        session.polling.close()
        session.polling.close()
        session.completions[0]()
        session.polling.accept(inputFrame())
        session.clock.advanceBy(20_000L)

        assertEquals(1, session.requests.size)
        assertTrue(session.frames.isEmpty())
        assertTrue(session.failures.isEmpty())
    }

    @Test fun rejectedWriteFailsOnceAndStopsPolling() {
        val session = InputSession(acceptWrite = false)
        session.polling.start()
        session.clock.advanceBy(20_000L)

        assertEquals(listOf("无法发送 Q36 实时输入请求"), session.failures)
        assertEquals(1, session.requests.size)
    }

    @Test fun initialTimeoutAlsoCoversSetupBeforePollingStarts() {
        val session = InputSession()
        session.clock.advanceBy(15_000L)
        session.polling.start()

        assertEquals(1, session.failures.size)
        assertTrue(session.requests.isEmpty())
    }

    @Test fun sameDescriptorSharesReaderAndLastCloseReleasesOnceOnDispatcher() {
        val session = SubscriptionSession()
        val firstFrames = mutableListOf<ByteArray>()
        val secondFrames = mutableListOf<ByteArray>()
        val first = session.observe(onFrame = { assertTrue(session.dispatching); firstFrames.add(it) })
        val second = session.observe(onFrame = { assertTrue(session.dispatching); secondFrames.add(it) })
        session.drain()
        assertEquals(1, session.sources.size)
        val source = session.sources.single()
        source.frame(inputFrame())
        session.drain()
        first.close()
        first.close()
        session.drain()
        assertEquals(0, source.closes)
        source.frame(inputFrame())
        session.drain()
        assertEquals(1, firstFrames.size)
        assertEquals(2, secondFrames.size)

        second.close()
        second.close()
        session.drain()
        assertEquals(1, source.closes)
        assertTrue(session.failures.isEmpty())
    }

    @Test fun differentDescriptorsUseIndependentReaders() {
        val session = SubscriptionSession()
        val first = session.observe(descriptor = "first")
        val second = session.observe(descriptor = "second")
        session.drain()
        assertEquals(2, session.sources.size)
        first.close()
        session.drain()
        assertEquals(listOf(1, 0), session.sources.map { it.closes })
        second.close()
        session.drain()
        assertEquals(listOf(1, 1), session.sources.map { it.closes })
    }

    @Test fun closingBeforeDispatchSkipsOpeningAndFailure() {
        val session = SubscriptionSession()
        val subscription = session.observe()
        subscription.close()
        session.drain()

        assertTrue(session.sources.isEmpty())
        assertTrue(session.failures.isEmpty())
    }

    @Test fun sharedFailureNotifiesOnceAndOldReaderCannotAffectReplacement() {
        val session = SubscriptionSession()
        session.observe(onFailure = { assertTrue(session.dispatching); error("callback failed") })
        session.observe()
        session.drain()
        val source = session.sources.single()
        source.failure("disconnected")
        source.failure("duplicate")
        session.drain()
        assertEquals(listOf("disconnected"), session.failures)
        assertEquals(1, source.closes)

        val replacement = session.observe()
        session.drain()
        source.failure("stale")
        source.frame(inputFrame())
        session.drain()
        assertEquals(2, session.sources.size)
        assertEquals(0, session.sources.last().closes)
        assertEquals(listOf("disconnected"), session.failures)
        replacement.close()
        session.drain()
    }

    @Test fun subscriberFrameExceptionDoesNotStopOtherSubscribers() {
        val session = SubscriptionSession()
        session.observe(onFrame = { error("frame failed") })
        var received = 0
        val survivor = session.observe(onFrame = { received++ })
        session.drain()
        val source = session.sources.single()
        source.frame(inputFrame())
        session.drain()
        source.frame(inputFrame())
        session.drain()

        assertEquals(2, received)
        assertEquals(listOf("frame failed"), session.failures)
        assertEquals(0, source.closes)
        survivor.close()
        session.drain()
        assertEquals(1, source.closes)
    }

    @Test fun frameCopiesIsolateSourceAndSubscribers() {
        val session = SubscriptionSession()
        val first = session.observe(onFrame = { it.fill(0) })
        val frames = mutableListOf<ByteArray>()
        val second = session.observe(onFrame = frames::add)
        session.drain()
        val frame = inputFrame()
        val expected = frame.copyOf()
        session.sources.single().frame(frame)
        frame.fill(0)
        session.drain()

        assertArrayEquals(expected, frames.single())
        first.close()
        second.close()
        session.drain()
    }

    @Test fun synchronousStartupFailureStillClosesReturnedReaderOnce() {
        val session = SubscriptionSession()
        var closes = 0
        val subscription = session.subscriptions.observe("q36", { _, failure ->
            failure("startup failed")
            Closeable { assertTrue(session.dispatching); closes++ }
        }, {}, { assertTrue(session.dispatching); session.failures.add(it) })
        session.drain()
        subscription.close()
        session.drain()

        assertEquals(listOf("startup failed"), session.failures)
        assertEquals(1, closes)
    }

    @Test fun newSubscriberReplaysFreshFrameOnlyToItselfAtAgeLimit() {
        val session = SubscriptionSession()
        val firstFrames = mutableListOf<ByteArray>()
        val first = session.observe(onFrame = firstFrames::add)
        session.drain()
        val source = session.sources.single()
        val frame = inputFrame()
        source.frame(frame)
        session.drain()
        session.clock.advanceBy(100L)

        val secondFrames = mutableListOf<ByteArray>()
        val second = session.observe(onFrame = {
            assertTrue(session.dispatching)
            secondFrames.add(it)
        })
        session.drain()

        assertEquals(1, session.sources.size)
        assertEquals(1, firstFrames.size)
        assertArrayEquals(frame, secondFrames.single())
        second.close()
        first.close()
        session.drain()
        assertEquals(1, source.closes)
        assertTrue(session.failures.isEmpty())
    }

    @Test fun newSubscriberSkipsExpiredFrameAndReceivesNextLiveFrame() {
        val session = SubscriptionSession()
        val first = session.observe()
        session.drain()
        val source = session.sources.single()
        source.frame(inputFrame())
        session.drain()
        session.clock.advanceBy(101L)

        val frames = mutableListOf<ByteArray>()
        val second = session.observe(onFrame = frames::add)
        session.drain()
        assertTrue(frames.isEmpty())
        assertEquals(1, session.sources.size)

        val nextFrame = inputFrame().also { it[31] = 0x5A }
        source.frame(nextFrame)
        session.drain()
        assertArrayEquals(nextFrame, frames.single())
        first.close()
        second.close()
        session.drain()
        assertEquals(1, source.closes)
    }

    @Test fun delayedDispatchDoesNotRefreshFrameReceiveTime() {
        val session = SubscriptionSession()
        var firstFrames = 0
        val first = session.observe(onFrame = { firstFrames++ })
        session.drain()
        session.sources.single().frame(inputFrame())
        session.clock.advanceBy(101L)
        val frames = mutableListOf<ByteArray>()
        val second = session.observe(onFrame = frames::add)

        session.drain()

        assertEquals(1, firstFrames)
        assertTrue(frames.isEmpty())
        first.close()
        second.close()
        session.drain()
    }

    @Test fun onlyLatestValidFrameIsCachedAndInvalidFramesDoNotRefreshIt() {
        val session = SubscriptionSession()
        val first = session.observe()
        session.drain()
        val source = session.sources.single()
        source.frame(inputFrame())
        session.drain()
        session.clock.advanceBy(80L)
        val latestFrame = inputFrame().also { it[31] = 0x5A }
        source.frame(latestFrame)
        session.drain()
        session.clock.advanceBy(80L)
        source.frame(inputFrame().copyOf(20))
        session.drain()
        session.clock.advanceBy(19L)
        source.frame(byteArrayOf(0x02, 0x09, 0x49, 5, 0, 0x17, 7, 10, 0))
        session.drain()
        session.clock.advanceBy(1L)

        val freshFrames = mutableListOf<ByteArray>()
        val second = session.observe(onFrame = freshFrames::add)
        session.drain()
        assertArrayEquals(latestFrame, freshFrames.single())

        session.clock.advanceBy(1L)
        val expiredFrames = mutableListOf<ByteArray>()
        val third = session.observe(onFrame = expiredFrames::add)
        session.drain()
        assertTrue(expiredFrames.isEmpty())
        first.close()
        second.close()
        third.close()
        session.drain()
        assertEquals(1, source.closes)
    }

    @Test fun cachedReplayCopiesIsolateSourceAndSubscribersAndPreserveTrailingBytes() {
        val session = SubscriptionSession()
        val first = session.observe(onFrame = { it.fill(0) })
        session.drain()
        val frame = inputFrame().copyOf(33).also { it[32] = 0xA5.toByte() }
        val expected = frame.copyOf()
        session.sources.single().frame(frame)
        frame.fill(0)
        session.drain()

        var secondFrames = 0
        val second = session.observe(onFrame = {
            assertArrayEquals(expected, it)
            secondFrames++
            it.fill(0)
        })
        session.drain()
        val thirdFrames = mutableListOf<ByteArray>()
        val third = session.observe(onFrame = thirdFrames::add)
        session.drain()

        assertEquals(1, secondFrames)
        assertArrayEquals(expected, thirdFrames.single())
        first.close()
        second.close()
        third.close()
        session.drain()
    }

    @Test fun compactReportsReachSubscribersAndPreserveStickCacheAndItsOriginalExpiry() {
        val session = SubscriptionSession()
        val frames = mutableListOf<ByteArray>()
        val first = session.observe(onFrame = frames::add)
        session.drain()
        val source = session.sources.single()
        val stick = inputFrame()
        source.frame(stick)
        session.drain()
        session.clock.advanceBy(50L)
        val pressed = compactKeyFrame(0xA2, 0x96, 0x7F, 0x80, 0xFE, 0xFF)
        val released = compactKeyFrame()
        source.frame(pressed)
        source.frame(released)
        session.drain()

        assertEquals(3, frames.size)
        assertArrayEquals(pressed, frames[1])
        assertArrayEquals(released, frames[2])
        val replay = mutableListOf<ByteArray>()
        val second = session.observe(onFrame = replay::add)
        session.drain()
        assertArrayEquals(stick, replay.single())

        session.clock.advanceBy(51L)
        val expiredReplay = mutableListOf<ByteArray>()
        val third = session.observe(onFrame = expiredReplay::add)
        session.drain()
        assertTrue(expiredReplay.isEmpty())
        first.close()
        second.close()
        third.close()
        session.drain()
        assertEquals(1, source.closes)
    }

    @Test fun compactOnlyStreamHasLiveKeysAndNoCachedStickFrame() {
        val session = SubscriptionSession()
        val frames = mutableListOf<ByteArray>()
        val first = session.observe(onFrame = frames::add)
        session.drain()
        val pressed = compactKeyFrame(0x96)
        session.sources.single().frame(pressed)
        session.drain()
        val replay = mutableListOf<ByteArray>()
        val second = session.observe(onFrame = replay::add)
        session.drain()

        assertArrayEquals(pressed, frames.single())
        assertTrue(replay.isEmpty())
        first.close()
        second.close()
        session.drain()
    }

    @Test fun malformedReportsAreDiscardedBeforeSubscribersAndCache() {
        val session = SubscriptionSession()
        val frames = mutableListOf<ByteArray>()
        val first = session.observe(onFrame = frames::add)
        session.drain()
        val source = session.sources.single()
        val stick = inputFrame()
        source.frame(stick)
        session.drain()
        session.clock.advanceBy(80L)
        source.frame(compactKeyFrame(0x96).copyOf(19))
        source.frame(compactKeyFrame(0x96).also { it[10] = 1 })
        source.frame(compactKeyFrame(0x96).also { it[0] = 0x10 })
        source.frame(byteArrayOf(0x02, 0x09, 0x49, 5, 0, 0x17, 7, 10, 0))
        session.drain()

        assertArrayEquals(stick, frames.single())
        session.clock.advanceBy(21L)
        val replay = mutableListOf<ByteArray>()
        val second = session.observe(onFrame = replay::add)
        session.drain()
        assertTrue(replay.isEmpty())
        first.close()
        second.close()
        session.drain()
    }

    @Test fun closingBeforeReplayDispatchSuppressesCachedFrameAndKeepsSharedReader() {
        val session = SubscriptionSession()
        var firstFrames = 0
        val first = session.observe(onFrame = { firstFrames++ })
        session.drain()
        val source = session.sources.single()
        source.frame(inputFrame())
        session.drain()

        val frames = mutableListOf<ByteArray>()
        val second = session.observe(onFrame = frames::add)
        second.close()
        second.close()
        session.drain()
        source.frame(inputFrame())
        session.drain()

        assertTrue(frames.isEmpty())
        assertEquals(2, firstFrames)
        assertEquals(0, source.closes)
        assertTrue(session.failures.isEmpty())
        first.close()
        session.drain()
        assertEquals(1, source.closes)
    }

    @Test fun closingInsideReplayOnlyRemovesJoiningSubscriber() {
        val session = SubscriptionSession()
        var firstFrames = 0
        val first = session.observe(onFrame = { firstFrames++ })
        session.drain()
        val source = session.sources.single()
        source.frame(inputFrame())
        session.drain()

        var secondFrames = 0
        lateinit var second: Closeable
        second = session.observe(onFrame = {
            secondFrames++
            second.close()
            second.close()
        })
        session.drain()
        source.frame(inputFrame())
        session.drain()

        assertEquals(1, secondFrames)
        assertEquals(2, firstFrames)
        assertEquals(0, source.closes)
        first.close()
        session.drain()
        assertEquals(1, source.closes)
        assertTrue(session.failures.isEmpty())
    }

    @Test fun lastCloseDiscardsCacheAndLateFramesCannotReachReplacement() {
        val session = SubscriptionSession()
        val first = session.observe()
        session.drain()
        val source = session.sources.single()
        source.frame(inputFrame())
        session.drain()

        first.close()
        first.close()
        source.frame(inputFrame())
        val frames = mutableListOf<ByteArray>()
        val replacement = session.observe(onFrame = frames::add)
        session.drain()
        source.frame(inputFrame())
        source.failure("late failure")
        session.drain()

        assertEquals(2, session.sources.size)
        assertEquals(listOf(1, 0), session.sources.map { it.closes })
        assertTrue(frames.isEmpty())
        assertTrue(session.failures.isEmpty())
        replacement.close()
        session.drain()
        assertEquals(listOf(1, 1), session.sources.map { it.closes })
    }

    @Test fun streamFailureDiscardsCacheBeforeReplacementSubscribes() {
        val session = SubscriptionSession()
        val first = session.observe()
        session.drain()
        val source = session.sources.single()
        source.frame(inputFrame())
        session.drain()

        source.failure("disconnected")
        source.failure("duplicate")
        val frames = mutableListOf<ByteArray>()
        val replacement = session.observe(onFrame = frames::add)
        session.drain()

        assertTrue(frames.isEmpty())
        assertEquals(listOf("disconnected"), session.failures)
        assertEquals(listOf(1, 0), session.sources.map { it.closes })
        first.close()
        replacement.close()
        session.drain()
        assertEquals(listOf(1, 1), session.sources.map { it.closes })
    }

    @Test fun replayCallbackExceptionNotifiesOnceAndKeepsOtherSubscribers() {
        val session = SubscriptionSession()
        var firstFrames = 0
        val first = session.observe(onFrame = { firstFrames++ })
        session.drain()
        val source = session.sources.single()
        source.frame(inputFrame())
        session.drain()

        val second = session.observe(
            onFrame = { error("replay failed") },
            onFailure = {
                assertTrue(session.dispatching)
                session.failures.add(it)
                error("failure callback failed")
            },
        )
        session.drain()
        second.close()
        second.close()
        source.frame(inputFrame())
        session.drain()

        assertEquals(2, firstFrames)
        assertEquals(listOf("replay failed"), session.failures)
        assertEquals(0, source.closes)
        first.close()
        session.drain()
        assertEquals(1, source.closes)
    }

    @Test fun replayCancellationRemovesOnlyJoiningSubscriberWithoutFailure() {
        val session = SubscriptionSession()
        var firstFrames = 0
        val first = session.observe(onFrame = { firstFrames++ })
        session.drain()
        val source = session.sources.single()
        source.frame(inputFrame())
        session.drain()

        val second = session.observe(onFrame = { throw CancellationException("replay cancelled") })
        session.drain()
        second.close()
        second.close()
        source.frame(inputFrame())
        session.drain()

        assertEquals(2, firstFrames)
        assertTrue(session.failures.isEmpty())
        assertEquals(0, source.closes)
        first.close()
        session.drain()
        assertEquals(1, source.closes)
    }

    @Test fun replayFailureAfterClosingOtherSubscriberClosesReaderExactlyOnce() {
        val session = SubscriptionSession()
        val first = session.observe()
        session.drain()
        val source = session.sources.single()
        source.frame(inputFrame())
        session.drain()

        val second = session.observe(onFrame = {
            first.close()
            error("last replay failed")
        })
        session.drain()
        second.close()
        second.close()
        source.failure("late failure")
        source.frame(inputFrame())
        val frames = mutableListOf<ByteArray>()
        val replacement = session.observe(onFrame = frames::add)
        session.drain()

        assertEquals(listOf("last replay failed"), session.failures)
        assertEquals(listOf(1, 0), session.sources.map { it.closes })
        assertTrue(frames.isEmpty())
        replacement.close()
        session.drain()
        assertEquals(listOf(1, 1), session.sources.map { it.closes })
    }

    @Test fun startupExceptionNotifiesOnceAndAllowsReplacementReader() {
        val session = SubscriptionSession()
        var opens = 0
        val subscription = session.subscriptions.observe("q36", { _, _ ->
            opens++
            throw SecurityException("startup denied")
        }, {}, session.failures::add)
        session.drain()
        subscription.close()
        subscription.close()
        val replacement = session.observe()
        session.drain()

        assertEquals(1, opens)
        assertEquals(listOf("startup denied"), session.failures)
        assertEquals(1, session.sources.size)
        replacement.close()
        session.drain()
        assertEquals(1, session.sources.single().closes)
    }

    @Test fun replacementSubscribersWaitForOldReaderAndShareOneNewConnection() {
        val session = SubscriptionSession(autoClose = false)
        val first = session.observe()
        session.drain()
        val old = session.sources.single()
        first.close()
        first.close()
        val frames = mutableListOf<ByteArray>()
        val second = session.observe(onFrame = frames::add)
        val third = session.observe()
        session.drain()

        assertEquals(1, old.closes)
        assertEquals(1, session.sources.size)
        old.frame(inputFrame())
        old.completeClose()
        old.completeClose()
        session.drain()

        assertTrue(frames.isEmpty())
        assertEquals(2, session.sources.size)
        val replacement = session.sources.last()
        second.close()
        session.drain()
        assertEquals(0, replacement.closes)
        third.close()
        session.drain()
        assertEquals(1, replacement.closes)
        replacement.completeClose()
        session.drain()
    }

    @Test fun exclusiveActionWaitsForLastSubscriptionToFinishClosing() = runBlocking {
        val session = SubscriptionSession(autoClose = false)
        val first = session.observe()
        session.drain()
        first.close()
        session.drain()
        var entered = false
        val exclusive = async(start = CoroutineStart.UNDISPATCHED) {
            session.subscriptions.withSuspended("q36") { entered = true }
        }
        session.drain()
        yield()
        assertFalse(entered)

        session.sources.single().completeClose()
        session.drain()
        exclusive.await()
        assertTrue(entered)
        assertEquals(1, session.sources.single().closes)
    }

    @Test fun replacementExclusiveActionWaitsForCloseAfterEarlierWaitIsCancelled() = runBlocking {
        val session = SubscriptionSession(autoClose = false)
        val subscription = session.observe()
        session.drain()
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            session.subscriptions.withSuspended("q36") { error("entered before close") }
        }
        session.drain()
        first.cancelAndJoin()
        session.drain()
        var entered = false
        val replacement = async(start = CoroutineStart.UNDISPATCHED) {
            session.subscriptions.withSuspended("q36") { entered = true }
        }
        session.drain()
        yield()
        assertFalse(entered)
        assertTrue(session.subscriptions.hasInputReservation("q36"))
        assertEquals(1, session.sources.single().closes)

        session.sources.single().completeClose()
        session.drain()
        replacement.await()
        session.drain()
        assertTrue(entered)
        assertEquals(2, session.sources.size)
        subscription.close()
        session.drain()
        session.sources.last().completeClose()
        session.drain()
    }

    @Test fun replacementSubscriberReservesInputWhileOldConnectionCloses() {
        val session = SubscriptionSession(autoClose = false)
        val first = session.observe()
        session.drain()
        first.close()
        session.drain()
        assertFalse(session.subscriptions.hasInputReservation("q36"))

        val waiting = session.observe()
        session.drain()
        assertTrue(session.subscriptions.hasInputReservation("q36"))
        waiting.close()
        session.drain()
        assertFalse(session.subscriptions.hasInputReservation("q36"))

        session.sources.single().completeClose()
        session.drain()
    }

    @Test fun cancellingWaitingSubscriptionSkipsReplacementConnection() {
        val session = SubscriptionSession(autoClose = false)
        val first = session.observe()
        session.drain()
        first.close()
        val waiting = session.observe()
        session.drain()
        waiting.close()
        session.drain()
        session.sources.single().completeClose()
        session.drain()

        assertEquals(1, session.sources.size)
        assertEquals(1, session.sources.single().closes)
    }

    @Test fun failedReaderFinishesCleanupBeforeFailureCallbackCanReopen() {
        val session = SubscriptionSession(autoClose = false)
        var replacement: Closeable? = null
        session.observe(onFailure = {
            session.failures.add(it)
            replacement = session.observe()
        })
        session.drain()
        val old = session.sources.single()
        old.failure("disconnected")
        session.drain()

        assertEquals(listOf("disconnected"), session.failures)
        assertEquals(1, session.sources.size)
        old.completeClose()
        session.drain()
        assertEquals(2, session.sources.size)
        old.failure("stale")
        old.completeClose()
        session.drain()
        assertEquals(2, session.sources.size)
        replacement!!.close()
        session.drain()
        session.sources.last().completeClose()
        session.drain()
    }

    @Test fun oldExitIsSubmittedAndDrainedBeforeReplacementStartsModeThree() {
        val clock = Clock()
        val subscriptions = Q36InputSubscriptions(nowMillis = { clock.now }) { it() }
        val writes = mutableListOf<Triple<Long, Int, Int>>()
        var opens = 0
        var connections = 0
        fun observe(): Closeable = subscriptions.observe("q36", { frame, failure ->
            val generation = ++opens
            assertEquals(1, ++connections)
            var writing = false
            val polling = Q36InputPolling(
                schedule = clock::schedule,
                request = { value, complete ->
                    writes.add(Triple(clock.now, generation, value.last().toInt()))
                    writing = true
                    clock.schedule(120L) {
                        writing = false
                        complete()
                    }
                    true
                },
                onFrame = frame,
                onFailure = failure,
            )
            polling.start()
            object : Q36InputConnection {
                override fun close() = close {}

                override fun close(onClosed: () -> Unit) {
                    polling.close()
                    Q36InputShutdown(
                        schedule = clock::schedule,
                        request = { value ->
                            writes.add(Triple(clock.now, generation, value.last().toInt()))
                            true
                        },
                        release = {
                            connections--
                            onClosed()
                        },
                    ).close(restoreInput = true, waitForWrite = writing)
                }
            }
        }, {}, { error(it) })

        val first = observe()
        first.close()
        first.close()
        val second = observe()
        val third = observe()
        clock.advanceBy(239L)
        assertEquals(1, opens)
        assertEquals(listOf(Triple(0L, 1, 3), Triple(120L, 1, 0)), writes)
        clock.advanceBy(1L)

        assertEquals(2, opens)
        assertEquals(Triple(240L, 2, 3), writes.last())
        clock.advanceBy(2_000L)
        assertEquals(1, writes.count { it.second == 1 && it.third == 0 })
        assertTrue(writes.drop(2).all { it.second == 2 })
        second.close()
        third.close()
        clock.advanceBy(5_000L)
        assertEquals(0, connections)
        assertEquals(2, writes.count { it.third == 0 })
    }

    private fun compactKeyFrame(vararg keys: Int): ByteArray = ByteArray(20).also { frame ->
        frame[0] = 0x11
        frame[1] = 0x20
        frame[2] = 0x0F
        keys.forEachIndexed { index, key -> frame[9 + index] = key.toByte() }
    }

    private fun inputFrame(): ByteArray = ByteArray(32) { it.toByte() }.also {
        it[0] = 0x11
        it[1] = 0x20
        it[2] = 0x0F
    }

    private class InputSession(autoComplete: Boolean = true, acceptWrite: Boolean = true) {
        val clock = Clock()
        val requests = mutableListOf<Pair<Long, ByteArray>>()
        val completions = mutableListOf<() -> Unit>()
        val frames = mutableListOf<ByteArray>()
        val failures = mutableListOf<String>()
        val polling = Q36InputPolling(
            schedule = clock::schedule,
            request = { frame, complete ->
                requests.add(clock.now to frame.copyOf())
                completions.add(complete)
                if (autoComplete && acceptWrite) clock.schedule(120L, complete)
                acceptWrite
            },
            onFrame = frames::add,
            onFailure = failures::add,
        )

        init {
            clock.schedule(15_000L, polling::checkInitialTimeout)
        }
    }

    private class Clock {
        private val callbacks = mutableListOf<Pair<Long, () -> Unit>>()
        var now = 0L
            private set

        fun schedule(delay: Long, callback: () -> Unit) { callbacks.add(now + delay to callback) }

        fun advanceBy(duration: Long) {
            val end = now + duration
            while (true) {
                val next = callbacks.minByOrNull { it.first } ?: break
                if (next.first > end) break
                callbacks.remove(next)
                now = next.first
                next.second()
            }
            now = end
        }
    }

    private class SubscriptionSession(private val autoClose: Boolean = true) {
        private val callbacks = ArrayDeque<() -> Unit>()
        val clock = Clock()
        var dispatching = false
            private set
        val subscriptions = Q36InputSubscriptions(nowMillis = { clock.now }) { callback ->
            if (dispatching) callback() else callbacks.addLast(callback)
        }
        val sources = mutableListOf<Source>()
        val failures = mutableListOf<String>()

        fun observe(
            descriptor: String = "q36",
            onFrame: (ByteArray) -> Unit = {},
            onFailure: (String) -> Unit = failures::add,
        ): Closeable = subscriptions.observe(descriptor, { frame, failure ->
            assertTrue(dispatching)
            Source(frame, failure, autoClose) { assertTrue(dispatching) }.also(sources::add)
        }, onFrame, onFailure)

        fun drain() {
            dispatching = true
            try {
                while (callbacks.isNotEmpty()) callbacks.removeFirst()()
            } finally {
                dispatching = false
            }
        }

        class Source(
            val frame: (ByteArray) -> Unit,
            val failure: (String) -> Unit,
            private val autoClose: Boolean,
            val checkClose: () -> Unit,
        ) : Q36InputConnection {
            var closes = 0
            private var onClosed: (() -> Unit)? = null

            override fun close() = close {}

            override fun close(onClosed: () -> Unit) {
                checkClose()
                closes++
                this.onClosed = onClosed
                if (autoClose) completeClose()
            }

            fun completeClose() {
                onClosed?.invoke()
            }
        }
    }

    private class BatterySession(
        private val hasStandardBattery: Boolean = true,
        private val vendorWriteAccepted: Boolean = true,
    ) {
        var gattReads = 0
        var vendorReads = 0
        var writes = 0
        var gattBusy = false
        val results = mutableListOf<DeviceBattery?>()
        val operation = Session(onRelease = ::close)
        private val polling = Q36InputPolling(
            schedule = { delay, action -> operation.operation.post(delay, action) },
            request = { _, complete ->
                assertFalse("poll write while GATT is reading or writing battery data", gattBusy)
                writes++
                operation.operation.post(120L, complete)
                true
            },
            onFrame = {},
            onFailure = { error(it) },
        )
        val battery = Q36InputBatteryRead(
            polling = polling,
            schedule = { delay, action -> operation.operation.post(delay, action) },
            requestGattRead = {
                if (hasStandardBattery) {
                    gattReads++
                    gattBusy = true
                }
                hasStandardBattery
            },
            requestVendorBattery = { onVendorWriteComplete ->
                assertFalse("vendor query while the GATT battery read is pending", gattBusy)
                vendorReads++
                if (vendorWriteAccepted) {
                    gattBusy = true
                    operation.operation.post(120L) {
                        gattBusy = false
                        onVendorWriteComplete()
                    }
                }
                vendorWriteAccepted
            },
            onStalled = { operation.operation.fail(IllegalStateException("stalled battery read")) },
        )

        suspend fun run() = operation.operation.run {
            polling.start()
            battery.onPollingStarted()
        }

        fun complete(reading: DeviceBattery?) {
            gattBusy = false
            battery.completeRead(reading)
        }

        private fun close() {
            polling.close()
            battery.close()
        }
    }

    private class Session(releaseDelay: Long = 0L, onRelease: () -> Unit = {}) {
        val callbacks = mutableListOf<Pair<Long, Runnable>>()
        var now = 0L
            private set
        var releases = 0
        val operation: Q36MotionOperation = Q36MotionOperation(
            schedule = { callback, delay -> callbacks.add(now + delay to callback) },
            clearCallbacks = callbacks::clear,
            release = { complete ->
                releases++
                onRelease()
                if (releaseDelay == 0L) complete()
                else operation.postRelease(releaseDelay, complete)
            },
        )

        fun next() {
            val next = callbacks.minBy { it.first }
            callbacks.remove(next)
            now = next.first
            next.second.run()
        }

        fun advanceBy(duration: Long) {
            val end = now + duration
            while (callbacks.any { it.first <= end }) next()
            now = end
        }

        fun drain() {
            while (callbacks.isNotEmpty()) next()
        }
    }
}
