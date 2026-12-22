package com.knj.keyweave.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionInputFrameTest {
    @Test fun invalidAndStaleFramesAreRejected() {
        val now = 1_000_000_000L
        val source = MotionInputSource.SENSOR
        assertTrue(MotionInputFrame(1f, 0f, 0f, now - 50_000_000L, source).isFresh(now))
        assertFalse(MotionInputFrame(1f, 0f, 0f, now - 50_000_001L, source).isFresh(now))
        assertFalse(MotionInputFrame(1f, 0f, 0f, now + 100_000_001L, source).isFresh(now))
        assertFalse(MotionInputFrame(Float.NaN, 0f, 0f, now, source).isFresh(now))
        assertFalse(MotionInputFrame(1f, 0f, 0f, 0L, source).isFresh(now))
    }

    @Test fun timestampGoingBackwardsIsNotFreshRelativeToTheCurrentFrame() {
        val now = 1_000_000_000L
        assertFalse(MotionInputFrame(1f, 0f, 0f, now - 100_000_001L, MotionInputSource.STICK).isFresh(now))
    }

    @Test fun elapsedRealtimeSensorTimestampsRemainFreshAfterDeviceSleep() {
        val frame = MotionInputFrame(
            1f,
            0f,
            0f,
            timestamp = 10_000_000_000L,
            source = MotionInputSource.SENSOR,
            timestampClock = MotionTimestampClock.ELAPSED_REALTIME,
        )

        assertTrue(frame.isFresh(uptimeNanos = 2_000_000_000L, elapsedRealtimeNanos = 10_010_000_000L))
        assertFalse(frame.isFresh(uptimeNanos = 2_000_000_000L, elapsedRealtimeNanos = 10_050_000_001L))
    }
}
