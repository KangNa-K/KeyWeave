package com.knj.keyweave.bridge

import org.junit.Assert.*
import org.junit.Test

class StylusSnapshotWireTest {
    @Test fun roundTripPreservesFractionalCoordinatesAndTheEntireLongTimestamp() {
        val frame = StylusSnapshot(-1.25f, 500.75f, -100f, 16714f, -200f, 26712f, true, true, Long.MAX_VALUE - 10)
        assertEquals(frame, StylusSnapshotWire.decode(StylusSnapshotWire.encode(frame)))
    }

    @Test fun invalidWireDataIsRejected() {
        val frame = StylusSnapshot(1f, 2f, 0f, 100f, 0f, 100f, true, false, 123)
        assertNull(StylusSnapshotWire.decode(null))
        assertNull(StylusSnapshotWire.decode(longArrayOf(1)))
        for ((slot, invalid) in listOf(0 to Float.NaN.toRawBits().toLong(), 6 to 2L, 8 to -1L)) {
            val values = StylusSnapshotWire.encode(frame)
            values[slot] = invalid
            assertNull(StylusSnapshotWire.decode(values))
        }
        assertNull(StylusSnapshotWire.decode(StylusSnapshotWire.encode(frame.copy(maxX = 0f))))
        assertNull(StylusSnapshotWire.decode(StylusSnapshotWire.encode(frame.copy(inRange = false, touching = true))))
    }
}
