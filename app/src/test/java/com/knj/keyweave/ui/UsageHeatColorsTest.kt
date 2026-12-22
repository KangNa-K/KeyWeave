package com.knj.keyweave.ui

import androidx.compose.ui.graphics.Color
import com.knj.keyweave.model.HidMode
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.usageControlId
import com.knj.keyweave.tourbox.TourBoxControl.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageHeatColorsTest {
    @Test
    fun rotaryDirectionsAlsoColorTheirPhysicalWheelFaces() {
        for ((face, directions) in mapOf(
            SCROLL_CLICK to listOf(SCROLL_UP, SCROLL_DOWN),
            KNOB_CLICK to listOf(KNOB_CW, KNOB_CCW),
            DIAL_CLICK to listOf(DIAL_CW, DIAL_CCW),
        )) {
            for (direction in directions) {
                val counts = tourBoxHeatCounts(mapOf(direction to 26L))
                assertEquals(26L, counts[face])
                assertEquals(26L, counts[direction])
                assertEquals(1f, usageHeatLevels(counts).getValue(face), 0f)
            }
            val pressOnly = tourBoxHeatCounts(mapOf(face to 4L))
            assertEquals(4L, pressOnly[face])
            val combined = tourBoxHeatCounts(mapOf(face to 3L, directions[0] to 7L, directions[1] to 16L))
            assertEquals(26L, combined[face])
            assertEquals(7L, combined[directions[0]])
            assertEquals(16L, combined[directions[1]])
            assertEquals(1f, usageHeatLevels(combined).getValue(face), 0f)
            assertEquals(usageHeatLevel(7L, 26L), usageHeatLevels(combined).getValue(directions[0]), 0f)
        }
    }

    @Test
    fun wheelTotalsShareTheLegendScaleAndSaturateOnOverflow() {
        val counts = tourBoxHeatCounts(mapOf(SCROLL_UP to 1L, KNOB_CW to 4L, DIAL_CCW to 16L, TOP to 9L))
        val levels = usageHeatLevels(counts)
        assertEquals(.25f, levels.getValue(SCROLL_CLICK), .001f)
        assertEquals(.5f, levels.getValue(KNOB_CLICK), .001f)
        assertEquals(1f, levels.getValue(DIAL_CLICK), .001f)
        assertEquals(.75f, levels.getValue(TOP), .001f)
        assertEquals(Long.MAX_VALUE, tourBoxHeatCounts(mapOf(KNOB_CLICK to Long.MAX_VALUE, KNOB_CW to 1L))[KNOB_CLICK])
        assertTrue(usageHeatLevels(tourBoxHeatCounts(emptyMap())).isEmpty())
        assertTrue(usageHeatLevels(tourBoxHeatCounts(mapOf(SCROLL_CLICK to 0L, SCROLL_UP to 0L))).isEmpty())
    }

    @Test
    fun usageCountsAccumulateBeforeHeatLevelsAreNormalized() {
        val counts = usageHeatCounts(
            listOf(
                "A" to 1L,
                "B" to 16L,
                "A" to 3L,
            ),
        )

        assertEquals(mapOf("A" to 4L, "B" to 16L), counts)
        val levels = usageHeatLevels(counts)
        assertEquals(.5f, levels.getValue("A"), .001f)
        assertEquals(1f, levels.getValue("B"), .001f)
    }

    @Test
    fun emptyAndNonPositiveCountsDoNotCreateHeat() {
        assertTrue(usageHeatLevels(emptyMap<String, Long>()).isEmpty())
        assertTrue(usageHeatCounts(listOf("A" to 0L, "B" to -1L)).isEmpty())
        assertEquals(0f, usageHeatLevel(0L, 10L), 0f)
    }

    @Test
    fun zeroUseKeepsTheKeyColorWhilePositiveLevelsGetDifferentTints() {
        val base = Color(0xfff0f2f5)
        val accent = Color(0xff2563eb)
        assertEquals(base, usageHeatFill(base, accent, 0f))
        val low = usageHeatFill(base, accent, usageHeatLevel(1L, 16L))
        val medium = usageHeatFill(base, accent, usageHeatLevel(4L, 16L))
        val high = usageHeatFill(base, accent, usageHeatLevel(16L, 16L))
        assertNotEquals(base, low)
        assertNotEquals(accent, low)
        assertNotEquals(low, medium)
        assertNotEquals(medium, high)
        assertEquals(accent, high)
    }

    @Test
    fun usageIdsPreserveHistoricalHidNormalizationAndDistinguishScanModeKeys() {
        val first = InputControl.Key(keyCode = 29, scanCode = 30)
        val second = first.copy(scanCode = 31)
        val legacy = "device/Trigger(control=Key(keyCode=29, scanCode=0), prefix=null, tourBoxPrefix=null, gesture=PRESS)"
        assertEquals(legacy, usageControlId("device", first))
        assertEquals(legacy, usageControlId("device", second))

        val scanMode = HidSettings(mode = HidMode.SCAN_CODE)
        assertNotEquals(
            usageControlId("device", requireNotNull(scanMode.resolve(first))),
            usageControlId("device", requireNotNull(scanMode.resolve(second))),
        )
    }
}
