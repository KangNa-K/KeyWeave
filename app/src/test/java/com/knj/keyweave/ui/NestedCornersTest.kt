package com.knj.keyweave.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class NestedCornersTest {
    @Test
    fun closeCornersShareTheParentCenter() {
        val outerRadius = 16f
        val totalInset = 1f + 5f
        val childRadius = nestedCornerRadius(outerRadius, 12f, totalInset, 40f)
        assertEquals(outerRadius, totalInset + childRadius, 0f)
    }

    @Test
    fun opticalCorrectionJoinsThePlateauAndIndependentRadiusContinuously() {
        assertEquals(8f, nestedCornerRadius(16f, 12f, 8f, 40f), 0f)
        assertEquals(8f, nestedCornerRadius(16f, 12f, 20f, 40f), 0f)
        assertEquals(10f, nestedCornerRadius(16f, 12f, 26f, 40f), 0f)
        assertEquals(12f, nestedCornerRadius(16f, 12f, 32f, 40f), 0f)
        assertEquals(12f, nestedCornerRadius(16f, 12f, 40f, 40f), 0f)
        assertEquals(9f, nestedCornerRadius(20f, 8f, 32.5f, 40f), 0f)
    }

    @Test
    fun shortSideCapsTheResult() {
        assertEquals(5f, nestedCornerRadius(16f, 12f, 2f, 10f), 0f)
        assertEquals(5f, nestedCornerRadius(16f, 12f, 40f, 10f), 0f)
    }
}
