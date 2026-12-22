package com.knj.keyweave.touch

import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchPoint
import com.knj.keyweave.model.TouchStep
import com.knj.keyweave.model.TouchVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchGeometryTest {
    @Test
    fun splitWindowCoordinatesRoundTripAndStayInsideLastPixel() {
        val window = TouchArea(60, 430, 460, 830)
        val pixel = TouchPixel(173.25f, 675.5f)
        val projected = window.project(requireNotNull(window.normalize(pixel)))
        assertEquals(pixel.x, projected.x, 0.001f)
        assertEquals(pixel.y, projected.y, 0.001f)
        assertEquals(TouchPixel(459f, 829f), window.project(TouchPoint(1f, 1f)))
        assertEquals(TouchPoint(1f, 1f), window.normalize(TouchPixel(459.75f, 829.75f)))
        assertNull(window.normalize(TouchPixel(460f, 830f)))
        assertNull(window.normalize(TouchPixel(Float.NaN, 500f)))
    }

    @Test
    fun replayGeometryAllowsTranslationAndModestScaleButRejectsResizeAndDistortion() {
        assertTrue(TouchPolicy.matchesGeometry(variant(), TouchArea(300, 60, 800, 460)))
        assertTrue(TouchPolicy.matchesGeometry(variant(), TouchArea(0, 0, 540, 432)))
        assertFalse(TouchPolicy.matchesGeometry(variant(), TouchArea(0, 0, 650, 520)))
        assertFalse(TouchPolicy.matchesGeometry(variant(), TouchArea(0, 0, 580, 400)))
        assertFalse(TouchPolicy.matchesGeometry(variant(), TouchArea(0, 0, 1, 1)))
    }

    @Test
    fun replayRejectsOutOfRangeDelaysAndCoordinates() {
        val tap = TouchStep(listOf(TouchPoint(0.5f, 0.5f)), 50L)
        assertTrue(TouchPolicy.isValid(variant(tap, tap.copy(delayBeforeMs = 5_000))))
        assertFalse(TouchPolicy.isValid(variant(tap, tap.copy(delayBeforeMs = 5_001))))
        assertFalse(TouchPolicy.isValid(variant(tap, tap.copy(delayBeforeMs = -1))))
        assertFalse(TouchPolicy.isValid(variant(tap.copy(points = listOf(TouchPoint(1.1f, 0.5f))))))
    }

    @Test
    fun nearStationaryTapUsesDownPositionAndLongPressIsRejected() {
        val stroke = TouchStroke(TouchArea(0, 0, 101, 101), slop = 8f)
        stroke.add(20f, 30f)
        stroke.add(22f, 31f)
        assertEquals(TouchStep(listOf(TouchPoint(0.2f, 0.3f)), 50), stroke.finish(150, 500))
        assertNull(stroke.finish(500, 500))
    }

    @Test
    fun swipePreviewRetainsItsCurveAndEndpointsWithinPointLimit() {
        val stroke = TouchStroke(TouchArea(0, 0, 1001, 1001), slop = 8f)
        for (x in 0..1000) stroke.add(x.toFloat(), (x % 400).toFloat())
        assertFalse(stroke.add(1001f, 0f))
        val step = requireNotNull(stroke.finish(620, 500))
        assertEquals(256, step.points.size)
        assertEquals(TouchPoint(0f, 0f), step.points.first())
        assertEquals(TouchPoint(1f, 0.2f), step.points.last())
        assertTrue(step.points.any { it.y > 0.3f })
        assertEquals(620L, step.durationMs)
    }

    @Test
    fun swipeThatReturnsToItsOriginRemainsASwipe() {
        val stroke = TouchStroke(TouchArea(0, 0, 101, 101), slop = 8f)
        stroke.add(20f, 20f)
        stroke.add(50f, 50f)
        stroke.add(20f, 20f)
        val step = requireNotNull(stroke.finish(700, 500))
        assertEquals(3, step.points.size)
        assertNull(stroke.finish(5_001, 500))
    }

    private fun variant(vararg steps: TouchStep) = TouchVariant(
        packageName = "com.example.target",
        layout = TouchLayout.SPLIT_PORTRAIT,
        steps = steps.toList(),
        referenceWidthPx = 500,
        referenceHeightPx = 400,
    )
}
