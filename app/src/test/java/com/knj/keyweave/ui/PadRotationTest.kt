package com.knj.keyweave.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PadRotationTest {
    @Test fun clockwiseRotationTurnsRightIntoDown() {
        assertEquals(2, PadRotation.Right.displaySlot(4))
        val rotated = PadRotation.Right.rotateVector(1f, 0f)
        assertEquals(0f, rotated.first, 0.001f)
        assertEquals(1f, rotated.second, 0.001f)
    }

    @Test fun rotationsCoverAllFourCardinalDirections() {
        val physical = listOf(1, 4, 2, 3)
        assertEquals(listOf(1, 4, 2, 3), physical.map(PadRotation.Normal::displaySlot))
        assertEquals(listOf(4, 2, 3, 1), physical.map(PadRotation.Right::displaySlot))
        assertEquals(listOf(2, 3, 1, 4), physical.map(PadRotation.Inverted::displaySlot))
        assertEquals(listOf(3, 1, 4, 2), physical.map(PadRotation.Left::displaySlot))
    }
}
