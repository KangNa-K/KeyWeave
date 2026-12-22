package com.knj.keyweave.overlay

import com.knj.keyweave.model.PlanBarPosition
import com.knj.keyweave.model.PlanBarSize
import org.junit.Assert.assertEquals
import org.junit.Test

class PlanBarGeometryTest {
    private val area = PlanBarArea(100, 200, 1100, 1800)

    @Test fun horizontalPositionUsesBottomEdgeAndRoundTrips() {
        val bar = PlanBarSizePx(300, 60)
        val position = PlanBarPosition(end = true, fraction = .25f)
        val origin = PlanBarGeometry.origin(area, bar, true, position)
        assertEquals(275, origin.first)
        assertEquals(1740, origin.second)
        assertEquals(position, PlanBarGeometry.position(area, bar, true, origin.first, origin.second))
    }

    @Test fun verticalPositionUsesRightEdgeAndClampsInvalidFraction() {
        val bar = PlanBarSizePx(60, 300)
        val origin = PlanBarGeometry.origin(area, bar, false, PlanBarPosition(end = true, fraction = 2f))
        assertEquals(1040, origin.first)
        assertEquals(1500, origin.second)
        assertEquals(PlanBarPosition(end = true, fraction = 1f),
            PlanBarGeometry.position(area, bar, false, origin.first, origin.second))
    }

    @Test fun sizeScalesAlongTheConfiguredAxis() {
        fun size(horizontal: Boolean, collapsed: Boolean = false, count: Int = 2) =
            PlanBarGeometry.size(PlanBarSize.MEDIUM, horizontal, 1f, count, collapsed, 28, area)
        assertEquals(PlanBarSizePx(128, 52), size(true))
        assertEquals(PlanBarSizePx(64, 104), size(false))
        assertEquals(PlanBarSizePx(64, 52), size(false, collapsed = true))
        assertEquals(PlanBarSizePx(1000, 52), size(true, count = 20))
    }
}
