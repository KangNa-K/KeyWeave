package com.knj.keyweave.runtime

import com.knj.keyweave.tourbox.TourBoxControl.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RotaryQueueTest {
    private val queue = RotaryQueue()

    @Test fun blockedBurstOnlyDispatchesLastDirection() = runBlocking {
        val output = mutableListOf<Int>()
        val serial = Mutex(locked = true)
        val jobs = List(100) { index ->
            val code = if (index == 99) KNOB_CCW.code else KNOB_CW.code
            queue.supersede("usb", code)
            val job = launch(start = CoroutineStart.LAZY) {
                serial.withLock { output.add(code) }
            }
            queue.enqueue("usb", code, job)
            job.invokeOnCompletion { queue.remove(job) }
            job.start()
            kotlinx.coroutines.yield()
            job
        }
        serial.unlock()
        jobs.forEach { it.join() }
        assertEquals(listOf(KNOB_CCW.code), output)
    }

    @Test fun unboundReverseOnlyCancelsItsOwnWheelAndDevice() {
        val knob = Job()
        val dial = Job()
        val scroll = Job()
        val other = Job()
        queue.enqueue("usb", KNOB_CW.code, knob)
        queue.enqueue("usb", DIAL_CCW.code, dial)
        queue.enqueue("usb", SCROLL_DOWN.code, scroll)
        queue.enqueue("ble", SCROLL_DOWN.code, other)
        queue.supersede("usb", SCROLL_UP.code)
        assertTrue(scroll.isCancelled)
        assertTrue(knob.isActive && dial.isActive && other.isActive)
        queue.supersede("usb", DIAL_CW.code)
        assertTrue(dial.isCancelled)
        assertTrue(knob.isActive)
    }

    @Test fun startedStepsCanFinishAndReleaseKeys() {
        val started = Job()
        queue.enqueue("usb", KNOB_CW.code, started)
        queue.remove(started)
        queue.supersede("usb", KNOB_CCW.code)
        assertTrue(started.isActive)
    }

    @Test fun expiryIncludesTimeWaitingForMainThread() {
        assertFalse(RotaryQueue.expired(1000, 1047))
        assertTrue(RotaryQueue.expired(1000, 1048))
    }
}
