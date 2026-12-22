package com.knj.keyweave.ui

import com.knj.keyweave.model.CustomControlKind
import com.knj.keyweave.model.CustomDeviceControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomControlLayoutTest {
    private val key = CustomDeviceControl("a", CustomControlKind.KEY, "按键 1", .05f, .05f, .4f, .2f)

    @Test
    fun groupDragStopsAtRotatedMembersEdgeAndReversesImmediately() {
        val first = key.copy(width = .1f, y = .15f)
        val rotated = key.copy(id = "b", x = .65f, y = .25f, width = .1f, height = .4f, rotation = 90f)
        val other = key.copy(id = "c")
        val controls = listOf(first, rotated, other)
        val drag = ControlDrag(controls, first, setOf("a", "b"), 1f)
        assertEquals(listOf(other), drag.targets)
        drag.advance(1f, 0f)
        val edge = drag.moved(controls, .02f, .01f)
        assertEquals(.15f, edge.first().x, .00001f)
        assertEquals(.75f, edge[1].x, .00001f)
        assertEquals(.16f, edge.first().y, .00001f)
        assertEquals(.26f, edge[1].y, .00001f)
        assertEquals(other, edge.last())
        drag.advance(-.03f, 0f)
        val reversed = drag.moved(edge, 0f, 0f)
        assertEquals(.12f, reversed.first().x, .00001f)
        assertEquals(.72f, reversed[1].x, .00001f)
    }

    @Test
    fun quarterTurnUsesBoardAspectForBothSlidersAndClampsTheVisibleEdges() {
        for (angle in listOf(-90f, 90f)) {
            val rotated = key.copy(rotation = angle)
            val geometry = ControlGeometry(rotated, 2f)
            assertEquals(.1f, geometry.width, .0001f)
            assertEquals(.8f, geometry.height, .0001f)
            val wider = rotated.resized(.25f, true, false, aspectRatio = 2f)
            assertEquals(.4f, wider.width, .0001f)
            assertEquals(.5f, wider.height, .0001f)
            val taller = wider.resized(1f, false, false, aspectRatio = 2f)
            val bounds = ControlGeometry(taller, 2f).bounds
            assertEquals(.25f, bounds.width, .0001f)
            assertEquals(1f, bounds.height, .0001f)
            assertEquals(0f, bounds.y, .0001f)
        }
    }

    @Test
    fun mixedSelectionResizesEachKeysHorizontalProjection() {
        val rotated = key.copy(id = "b", rotation = 90f)
        val result = listOf(key, rotated).resizeSelection(setOf("a", "b"), .2f, true, false, 2f)
        assertEquals(.2f, result.first().width, .0001f)
        assertEquals(.05f, ControlGeometry(result.last(), 2f).width, .0001f)
        assertEquals(rotated.width, result.last().width, .0001f)
    }

    @Test
    fun diagonalProjectionUsesBothSides() {
        val geometry = ControlGeometry(key.copy(rotation = 45f), 2f)
        assertEquals(.3535534f, geometry.width, .0001f)
        assertEquals(.7071068f, geometry.height, .0001f)
    }

    @Test
    fun batchHeightWithoutAspectLockOnlyScalesSelectedHeightsAroundTheirCenters() {
        val first = key.copy(y = .2f, height = .1f)
        val second = key.copy(id = "b", y = .8f)
        val untouched = key.copy(id = "c")
        val result = listOf(untouched, first, second)
            .resizeSelection(setOf("a", "b"), .2f, horizontal = false, proportional = false)
        assertEquals(untouched, result[0])
        assertEquals(first.width, result[1].width, 0f)
        assertEquals(first.x, result[1].x, 0f)
        assertEquals(.2f, result[1].height, .0001f)
        assertEquals(.15f, result[1].y, .0001f)
        assertEquals(second.width, result[2].width, 0f)
        assertEquals(.4f, result[2].height, .0001f)
        assertEquals(.6f, result[2].y, .0001f)
    }

    @Test
    fun batchWidthWithoutAspectLockLeavesHeightsIntact() {
        val result = listOf(key, key.copy(id = "b", width = .2f))
            .resizeSelection(setOf("a", "b"), .2f, horizontal = true, proportional = false)
        assertEquals(.2f, result[0].width, .0001f)
        assertEquals(.1f, result[1].width, .0001f)
        result.forEach {
            assertEquals(key.height, it.height, 0f)
            assertEquals(key.y, it.y, 0f)
        }
    }

    @Test
    fun batchHeightWithAspectLockClampsEachControlProportionally() {
        val result = listOf(key.copy(width = .2f), key.copy(id = "b"))
            .resizeSelection(setOf("a", "b"), .8f, horizontal = false, proportional = true)
        assertEquals(.8f, result[0].width, .0001f)
        assertEquals(.8f, result[0].height, .0001f)
        assertEquals(1f, result[1].width, .0001f)
        assertEquals(.5f, result[1].height, .0001f)
    }

    @Test
    fun proportionalResizeClampsBothDimensionsAndKeepsTheControlOnTheBoard() {
        val corner = key.copy(x = .6f, y = .8f)
        val large = corner.resized(1f, horizontal = false, proportional = true)
        assertEquals(1f, large.width, .0001f)
        assertEquals(.5f, large.height, .0001f)
        assertEquals(0f, large.x, .0001f)
        assertEquals(.5f, large.y, .0001f)
        val small = large.resized(0f, horizontal = true, proportional = true)
        assertEquals(.08f, small.width, .0001f)
        assertEquals(.04f, small.height, .0001f)
        assertEquals(.5f, small.x + small.width / 2, .0001f)
        assertEquals(.75f, small.y + small.height / 2, .0001f)
    }

    @Test
    fun copiesWrapToTheStartOfTheNextRowAndStopWhenFull() {
        val second = requireNotNull(key.duplicate(listOf(key)))
        val third = requireNotNull(second.duplicate(listOf(key, second)))
        assertEquals(key.x, third.x, .0001f)
        assertEquals(key.y + key.height + .012f, third.y, .0001f)
        val full = key.copy(x = 0f, y = 0f, width = 1f, height = 1f)
        assertNull(full.duplicate(listOf(full)))
    }

    @Test
    fun snapUsesNearestEdgeOrCenterAndSkipsDistantControls() {
        val moving = key.copy(id = "b", x = .455f, y = .104f, width = .2f, height = .1f)
        val distant = key.copy(id = "c", y = .7f)
        val near = moving.neighbors(listOf(moving, distant, key), .08f, .08f)
        assertEquals(listOf(key), near)
        val horizontal = snapControlAxis(moving, near, horizontal = true, threshold = .01f)
        assertEquals(.462f, horizontal.position, .0001f)
        val vertical = snapControlAxis(moving, near, horizontal = false, threshold = .01f)
        assertEquals(.1f, vertical.position, .0001f)
        assertEquals(.15f, requireNotNull(vertical.guide), .0001f)
        assertNull(snapControlAxis(moving, near, horizontal = true, threshold = .002f).guide)
    }
}
