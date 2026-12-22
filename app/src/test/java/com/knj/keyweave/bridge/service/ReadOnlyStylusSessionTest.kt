package com.knj.keyweave.bridge.service

import com.knj.keyweave.bridge.StylusSnapshot
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class ReadOnlyStylusSessionTest {
    @Test fun sameFdHeaderSeedsAnExistingStrokeAndPreservesTheFollowingRealLift() {
        val active = FakeProcess().apply {


            emit(stylusCapabilities(key = "BTN_DIGI*").replace("BTN_TOUCH", "BTN_TOUCH*") + "\n")
            emit("EV_KEY BTN_TOUCH UP\nEV_SYN SYN_REPORT 00000000\n")
        }
        val frames = LinkedBlockingQueue<StylusSnapshot>()
        val commands = mutableListOf<List<String>>()
        val session = ReadOnlyStylusSession({ 100L }, { frames.offer(it) }, {}, launch = { args ->
            commands += args
            if (args == listOf("/system/bin/getevent", "-pl")) FakeProcess(stylusCapabilities()) else active
        }, startupCheckMillis = 0L)
        try {
            assertTrue(session.start())
            assertEquals(listOf(
                listOf("/system/bin/getevent", "-pl"),
                listOf("/system/bin/getevent", "-plt", "-c", "0", "/dev/input/event37"),
            ), commands)
            val initial = requireNotNull(frames.poll(1, TimeUnit.SECONDS))
            assertTrue(initial.inRange)
            assertTrue(initial.touching)
            val lifted = requireNotNull(frames.poll(1, TimeUnit.SECONDS))
            assertTrue(lifted.inRange)
            assertFalse(lifted.touching)
            assertEquals(-4f, lifted.rawX)
            assertEquals(lifted, session.snapshot())
            assertTrue(frames.isEmpty())

            active.emit("EV_KEY BTN_TOUCH DOWN\nEV_SYN SYN_REPORT 00000000\n")
            assertTrue(requireNotNull(frames.poll(1, TimeUnit.SECONDS)).touching)
            active.emit("EV_KEY BTN_TOUCH UP\nEV_SYN SYN_REPORT 00000000\n")
            assertFalse(requireNotNull(frames.poll(1, TimeUnit.SECONDS)).touching)
        } finally { session.close() }
    }

    @Test fun stableSamsungHoverPublishesImmediatelyThenKeepsDistanceOnlyFrames() {
        val active = FakeProcess().apply { emit(samsungHoverCapabilities() + "\n") }
        val frames = LinkedBlockingQueue<StylusSnapshot>()
        val session = ReadOnlyStylusSession({ 100L }, { frames.offer(it) }, {}, launch = { args ->
            if (args[1] == "-pl") FakeProcess(samsungHoverCapabilities()) else active
        }, startupCheckMillis = 0L)
        try {
            assertTrue(session.start())

            val initial = requireNotNull(frames.poll(1, TimeUnit.SECONDS))
            assertEquals(10287f, initial.rawX)
            assertEquals(22018f, initial.rawY)
            assertTrue(initial.inRange)
            assertFalse(initial.touching)
            active.emit("[  361811.095636] EV_ABS ABS_DISTANCE 00000052\n" +
                "[  361811.095636] EV_SYN SYN_REPORT 00000000\n")
            val distanceOnly = requireNotNull(frames.poll(1, TimeUnit.SECONDS))
            assertEquals(initial, distanceOnly)
            assertEquals(distanceOnly, session.snapshot())
        } finally { session.close() }
    }

    @Test fun discoveryStateCannotOvertakeTheStreamsOwnKeySnapshot() {
        val active = FakeProcess().apply {
            emit(stylusCapabilities(key = "BTN_DIGI*") + "\n")
            emit("EV_KEY BTN_TOUCH UP\nEV_SYN SYN_REPORT 00000000\n")
        }
        val frames = LinkedBlockingQueue<StylusSnapshot>()
        val commands = mutableListOf<List<String>>()
        val session = ReadOnlyStylusSession({ 100L }, { frames.offer(it) }, {}, launch = { args ->
            commands += args
            if (args[1] == "-pl") FakeProcess(
                stylusCapabilities(key = "BTN_DIGI*").replace("BTN_TOUCH", "BTN_TOUCH*"),
            ) else active
        }, startupCheckMillis = 0L)
        try {
            assertTrue(session.start())
            val first = requireNotNull(frames.poll(1, TimeUnit.SECONDS))
            val next = requireNotNull(frames.poll(1, TimeUnit.SECONDS))
            assertTrue(first.inRange)
            assertFalse("Discovery's DOWN must never be delivered before the stream's UP", first.touching)
            assertFalse(next.touching)
            assertEquals(2, commands.size)
        } finally { session.close() }
    }

    @Test fun anUnpressedOrFailedKeyQueryCannotPublishDistanceAsAKnownPenLift() {
        val active = FakeProcess()
        val frames = LinkedBlockingQueue<StylusSnapshot>()
        val session = session(active) { frames.offer(it) }
        try {
            assertTrue(session.start())
            active.emit("EV_ABS ABS_DISTANCE 00000053\nEV_SYN SYN_REPORT 00000000\n")
            assertNull(frames.poll(50, TimeUnit.MILLISECONDS))
            assertNull(session.snapshot())
            active.emit("EV_KEY BTN_TOUCH DOWN\nEV_SYN SYN_REPORT 00000000\n")
            val down = requireNotNull(frames.poll(1, TimeUnit.SECONDS))
            assertTrue(down.inRange)
            assertTrue(down.touching)
        } finally { session.close() }
    }

    @Test fun triesAllCandidatesAndCloseDestroysEveryChildAndBothWorkers() {
        val discovery = FakeProcess(stylusCapabilities("/dev/input/event6") + "\n" + stylusCapabilities("/dev/input/event42"))
        val denied = FakeProcess("could not open device: Permission denied")
        val active = FakeProcess().apply { emit(stylusCapabilities("/dev/input/event42") + "\n") }
        val children = ArrayDeque(listOf(discovery, denied, active))
        val commands = mutableListOf<List<String>>()
        val stops = AtomicInteger()
        val session = ReadOnlyStylusSession({ 1L }, {}, { stops.incrementAndGet() }, launch = {
            commands += it
            children.removeFirst()
        }, startupCheckMillis = 0L)
        assertTrue(session.start())
        assertEquals(listOf(
            listOf("/system/bin/getevent", "-pl"),
            listOf("/system/bin/getevent", "-plt", "-c", "0", "/dev/input/event6"),
            listOf("/system/bin/getevent", "-plt", "-c", "0", "/dev/input/event42"),
        ), commands)
        session.close()
        session.close()
        assertNull(session.snapshot())
        assertEquals(1, stops.get())
        assertTrue(listOf(discovery, denied, active).all { it.destroyed && it.stdoutClosed })
        eventually { session.workersTerminatedForTest() }
    }

    @Test fun emptyOrFailedDiscoveryReturnsFalseAndCleansUp() {
        for (device in listOf(FakeProcess(""), FakeProcess("getevent: Permission denied", exitCode = 1))) {
            val session = ReadOnlyStylusSession({ 0L }, {}, {}, launch = { device })
            assertFalse(session.start())
            assertTrue(device.destroyed)
            assertNull(session.snapshot())
            eventually { session.workersTerminatedForTest() }
        }
    }

    @Test fun trailingPositionIsDeliveredWithoutAnotherInputEvent() {
        val active = FakeProcess()
        val frames = LinkedBlockingQueue<StylusSnapshot>()
        val session = session(active) { frames.offer(it) }
        try {
            assertTrue(session.start())


            assertNull(session.snapshot())
            assertTrue(frames.isEmpty())
            active.emit("EV_KEY BTN_DIGI DOWN\nEV_SYN SYN_REPORT 00000000\n")
            val entered = requireNotNull(frames.poll(1, TimeUnit.SECONDS))
            assertEquals(-4f, entered.rawX)
            assertTrue(entered.inRange)
            assertFalse(entered.touching)
            active.emit("EV_ABS ABS_X 00000042\nEV_SYN SYN_REPORT 00000000\n")
            val trailing = requireNotNull(frames.poll(1, TimeUnit.SECONDS))
            assertEquals(66f, trailing.rawX)
            assertTrue(trailing.inRange)
            assertFalse(trailing.touching)
            assertEquals(66f, session.snapshot()?.rawX)
        } finally { session.close() }
    }

    @Test fun motionIsCoalescedButLiftAndRangeExitAreImmediatelyQueuedAtSyn() {
        val active = FakeProcess()
        val frames = Collections.synchronizedList(mutableListOf<StylusSnapshot>())
        val session = session(active, frames::add)
        try {
            assertTrue(session.start())
            active.emit("EV_KEY BTN_DIGI DOWN\nEV_KEY BTN_TOUCH DOWN\nEV_SYN SYN_REPORT 00000000\n")
            eventually { synchronized(frames) { frames.any { it.touching } } }

            active.emit((1..200).joinToString("") { "EV_ABS ABS_X ${it.toString(16)}\nEV_SYN SYN_REPORT 00000000\n" })
            eventually { session.snapshot()?.rawX == 200f }
            active.emit("EV_KEY BTN_TOUCH UP\nEV_SYN SYN_REPORT 00000000\nEV_KEY BTN_DIGI UP\nEV_SYN SYN_REPORT 00000000\n")
            eventually { synchronized(frames) { frames.any { !it.inRange && it.rawX == 200f } } }
            val copy = synchronized(frames) { frames.toList() }
            assertTrue(copy.any { it.inRange && !it.touching && it.rawX == 200f })
            assertTrue(copy.size < 30)
            assertEquals(200f, copy.last().rawX)
            assertFalse(copy.last().touching)
        } finally { session.close() }
    }

    @Test fun eofReadFailureOrSynDroppedClearsCachedStateAndStopsAllWorkers() {
        for (failure in listOf("eof", "read", "dropped")) {
            val active = FakeProcess()
            val session = session(active)
            assertTrue(session.start())
            active.emit("EV_KEY BTN_DIGI DOWN\nEV_SYN SYN_REPORT 00000000\n")
            eventually { session.snapshot() != null }
            when (failure) {
                "dropped" -> active.emit("EV_SYN SYN_DROPPED 00000000\n")
                "read" -> active.failRead()
                else -> active.finish()
            }
            eventually { !session.isRunning && session.workersTerminatedForTest() }
            assertNull(session.snapshot())
            assertTrue(active.destroyed)
        }
    }

    @Test fun closeDuringDiscoveryUnblocksRegistrationAndTerminatesTheReader() {
        val blocked = FakeProcess()
        val spawned = CountDownLatch(1)
        val session = ReadOnlyStylusSession({ 1L }, {}, {}, launch = { spawned.countDown(); blocked })
        var started = true
        val registration = thread { started = session.start() }
        assertTrue(spawned.await(1, TimeUnit.SECONDS))
        session.close()
        registration.join(2_000)
        assertFalse(registration.isAlive)
        assertFalse(started)
        assertTrue(blocked.destroyed)
        eventually { session.workersTerminatedForTest() }
    }

    @Test fun closeDuringStreamHeaderReadTerminatesTheChildAndBothWorkers() {
        val active = FakeProcess()
        val session = ReadOnlyStylusSession({ 100L }, {}, {}, launch = { args ->
            if (args[1] == "-pl") FakeProcess(stylusCapabilities()) else active
        }, startupCheckMillis = 0L)
        var started = true
        val registration = thread { started = session.start() }
        assertTrue(active.readStarted.await(1, TimeUnit.SECONDS))
        session.close()
        registration.join(2_000)
        assertFalse(registration.isAlive)
        assertFalse(started)
        assertNull(session.snapshot())
        assertTrue(active.destroyed && active.stdoutClosed)
        eventually { session.workersTerminatedForTest() }
    }

    @Test fun aStreamThatNeverFinishesItsHeaderTimesOutAndCleansUp() {
        val active = FakeProcess().apply { emit("add device 1: /dev/input/event37\n") }
        val frames = LinkedBlockingQueue<StylusSnapshot>()
        val session = ReadOnlyStylusSession({ 100L }, { frames.offer(it) }, {}, launch = { args ->
            if (args[1] == "-pl") FakeProcess(stylusCapabilities(key = "BTN_DIGI*")) else active
        }, startupCheckMillis = 0L)
        try {
            assertFalse(session.start())
            assertTrue(frames.isEmpty())
            assertNull(session.snapshot())
            assertTrue(active.destroyed && active.stdoutClosed)
            eventually { session.workersTerminatedForTest() }
        } finally { session.close() }
    }

    @Test fun anInitialHoverCallbackCanCloseItsOwnSessionWithoutLeavingAWorker() {
        val active = FakeProcess().apply { emit(samsungHoverCapabilities() + "\n") }
        val stops = AtomicInteger()
        lateinit var session: ReadOnlyStylusSession
        session = ReadOnlyStylusSession({ 100L }, { session.close() }, { stops.incrementAndGet() }, launch = { args ->
            if (args[1] == "-pl") FakeProcess(samsungHoverCapabilities()) else active
        }, startupCheckMillis = 0L)
        try {
            session.start()
            eventually { session.workersTerminatedForTest() }
            assertEquals(1, stops.get())
            assertNull(session.snapshot())
            assertTrue(active.destroyed && active.stdoutClosed)
        } finally { session.close() }
    }

    @Test fun incompleteStreamMetadataCannotPublishASnapshot() {
        val active = FakeProcess().apply { emit("add device 1: /dev/input/event37\n  input props:\n") }
        val frames = LinkedBlockingQueue<StylusSnapshot>()
        val session = ReadOnlyStylusSession({ 100L }, { frames.offer(it) }, {}, launch = { args ->
            if (args[1] == "-pl") FakeProcess(stylusCapabilities(key = "BTN_DIGI*")) else active
        }, startupCheckMillis = 0L)
        assertFalse(session.start())
        assertNull(session.snapshot())
        assertTrue(frames.isEmpty())
        assertTrue(active.destroyed && active.stdoutClosed)
        eventually { session.workersTerminatedForTest() }
    }

    private fun session(active: FakeProcess, onChanged: (StylusSnapshot) -> Unit = {}): ReadOnlyStylusSession {
        active.emit(stylusCapabilities() + "\n")
        return ReadOnlyStylusSession(
            { 1_000L }, onChanged, {}, launch = { args -> if (args[1] == "-pl") FakeProcess(stylusCapabilities()) else active },
            startupCheckMillis = 0L,
        )
    }

    private fun eventually(condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!condition() && System.nanoTime() < end) Thread.sleep(2)
        assertTrue("Condition did not become true", condition())
    }

    private class FakeProcess(output: String? = null, private val exitCode: Int = 0) : Process() {
        private val bytes = LinkedBlockingQueue<Int>()
        private val exited = CountDownLatch(if (output != null) 0 else 1)
        val readStarted = CountDownLatch(1)
        @Volatile var destroyed = false
        @Volatile var stdoutClosed = false
        private val stdout = object : InputStream() {
            override fun read(): Int {
                readStarted.countDown()
                return bytes.take().also {
                    if (it == -1) bytes.offer(-1)
                    if (it == -2) throw IOException("Disconnected input device")
                }
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (length == 0) return 0
                val first = read()
                if (first == -1) return -1
                buffer[offset] = first.toByte()
                var count = 1
                while (count < length) {
                    val value = bytes.poll() ?: break
                    if (value == -1) { bytes.offer(-1); break }
                    if (value == -2) throw IOException("Disconnected input device")
                    buffer[offset + count++] = value.toByte()
                }
                return count
            }
            override fun close() { stdoutClosed = true; bytes.offer(-1) }
        }
        init { if (output != null) { emit(output); bytes.offer(-1) } }
        fun emit(value: String) { value.toByteArray().forEach { bytes.offer(it.toInt() and 0xff) } }
        fun finish() { exited.countDown(); bytes.offer(-1) }
        fun failRead() { bytes.offer(-2) }
        override fun getInputStream(): InputStream = stdout
        override fun getErrorStream(): InputStream = ByteArrayInputStream(byteArrayOf())
        override fun getOutputStream() = ByteArrayOutputStream()
        override fun waitFor(): Int { exited.await(); return exitCode }
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = exited.await(timeout, unit)
        override fun exitValue(): Int { check(exited.count == 0L); return exitCode }
        override fun destroy() { destroyed = true; finish() }
        override fun destroyForcibly(): Process { destroy(); return this }
    }
}
