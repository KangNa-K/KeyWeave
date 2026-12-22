package com.knj.keyweave.overlay

import android.graphics.Rect
import com.knj.keyweave.model.PlanBarPosition
import com.knj.keyweave.model.PlanBarSize
import kotlin.math.roundToInt

internal data class PlanBarSizePx(val width: Int, val height: Int) {
    init { require(width > 0 && height > 0) }
}

internal data class PlanBarArea(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    init { require(right > left && bottom > top) }
}

internal object PlanBarGeometry {
    fun cellHeight(size: PlanBarSize) = when (size) {
        PlanBarSize.SMALL -> 48
        PlanBarSize.MEDIUM -> 52
        PlanBarSize.LARGE -> 60
    }

    fun cellWidth(size: PlanBarSize, labelWidthDp: Int) =
        maxOf(cellHeight(size) + 12, labelWidthDp + 24).coerceAtMost(144)

    fun size(
        size: PlanBarSize, horizontal: Boolean, density: Float, count: Int,
        collapsed: Boolean, labelWidthDp: Int, area: PlanBarArea,
    ): PlanBarSizePx {
        val height = cellHeight(size)
        val width = cellWidth(size, labelWidthDp)
        val w = when {
            collapsed -> width
            horizontal -> width * count
            else -> width
        }
        val h = if (horizontal || collapsed) height else height * count
        return PlanBarSizePx((w * density).roundToInt().coerceAtMost(area.right - area.left),
            (h * density).roundToInt().coerceAtMost(area.bottom - area.top))
    }

    fun origin(
        area: Rect,
        bar: PlanBarSizePx,
        horizontal: Boolean,
        position: PlanBarPosition,
    ): Pair<Int, Int> = origin(PlanBarArea(area.left, area.top, area.right, area.bottom), bar, horizontal, position)

    fun origin(
        area: PlanBarArea,
        bar: PlanBarSizePx,
        horizontal: Boolean,
        position: PlanBarPosition,
    ): Pair<Int, Int> {
        val areaWidth = area.right - area.left
        val areaHeight = area.bottom - area.top
        val travel = if (horizontal) areaWidth - bar.width else areaHeight - bar.height
        val along = (travel.coerceAtLeast(0) * position.fraction.coerceIn(0f, 1f)).roundToInt()
        return if (horizontal) {
            area.left + along to if (position.end) area.bottom - bar.height else area.top
        } else {
            (if (position.end) area.right - bar.width else area.left) to area.top + along
        }
    }

    fun position(
        area: Rect,
        bar: PlanBarSizePx,
        horizontal: Boolean,
        x: Int,
        y: Int,
    ): PlanBarPosition = position(PlanBarArea(area.left, area.top, area.right, area.bottom), bar, horizontal, x, y)

    fun position(
        area: PlanBarArea,
        bar: PlanBarSizePx,
        horizontal: Boolean,
        x: Int,
        y: Int,
    ): PlanBarPosition {
        val areaWidth = area.right - area.left
        val areaHeight = area.bottom - area.top
        val travel = if (horizontal) areaWidth - bar.width else areaHeight - bar.height
        val along = if (horizontal) x - area.left else y - area.top
        val end = if (horizontal) (y - area.top) * 2 > areaHeight - bar.height
            else (x - area.left) * 2 > areaWidth - bar.width
        val fraction = if (travel > 0) (along.toFloat() / travel).coerceIn(0f, 1f) else .5f
        return PlanBarPosition(end, fraction)
    }
}
