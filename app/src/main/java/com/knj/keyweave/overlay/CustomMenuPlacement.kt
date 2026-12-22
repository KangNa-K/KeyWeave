package com.knj.keyweave.overlay

import com.knj.keyweave.bridge.StylusSnapshot
import com.knj.keyweave.config.StylusPopupPosition


internal data class CustomMenuPointPx(val x: Float, val y: Float)

internal data class CustomMenuSizePx(val width: Int, val height: Int) {
    init { require(width > 0 && height > 0) }
}

internal data class CustomMenuRectPx(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    init {
        require(listOf(left, top, right, bottom).all { it.isFinite() })
        require(right >= left && bottom >= top)
    }
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    fun contains(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom
}


internal data class CustomMenuNormalizedPosition(val x: Float, val y: Float)

internal object CustomMenuPlacement {

    fun stylusPointPx(
        snapshot: StylusSnapshot?,
        displayRotation: Int,
        logicalWidthPx: Int,
        logicalHeightPx: Int,
        nowUptimeMillis: Long? = null,
        maxAgeMillis: Long = 1_500L,
    ): CustomMenuPointPx? {
        if (snapshot == null || !snapshot.inRange || displayRotation !in 0..3 ||
            logicalWidthPx <= 0 || logicalHeightPx <= 0 || maxAgeMillis < 0L
        ) return null
        if (nowUptimeMillis != null && (snapshot.uptimeMillis < 0L ||
                snapshot.uptimeMillis > nowUptimeMillis ||
                nowUptimeMillis - snapshot.uptimeMillis > maxAgeMillis)
        ) return null
        val minX = snapshot.minX.toDouble()
        val minY = snapshot.minY.toDouble()
        val maxX = snapshot.maxX.toDouble()
        val maxY = snapshot.maxY.toDouble()
        val rawX = snapshot.rawX.toDouble()
        val rawY = snapshot.rawY.toDouble()
        if (!listOf(minX, minY, maxX, maxY, rawX, rawY).all { it.isFinite() } ||
            maxX <= minX || maxY <= minY
        ) return null
        val u = ((rawX - minX) / (maxX - minX)).coerceIn(0.0, 1.0)
        val v = ((rawY - minY) / (maxY - minY)).coerceIn(0.0, 1.0)
        val (x, y) = when (displayRotation) {
            0 -> u to v
            1 -> v to 1.0 - u
            2 -> 1.0 - u to 1.0 - v
            else -> 1.0 - v to u
        }
        // The sensor maximum is inclusive, while Android Rect excludes right and bottom.
        return CustomMenuPointPx(
            (x * logicalWidthPx).toFloat().coerceAtMost(logicalWidthPx - 1f),
            (y * logicalHeightPx).toFloat().coerceAtMost(logicalHeightPx - 1f),
        )
    }


    fun place(
        menuSize: CustomMenuSizePx,
        safeRect: CustomMenuRectPx,
        density: Float,
        stylusPoint: CustomMenuPointPx? = null,
        rememberedPosition: CustomMenuNormalizedPosition? = null,
        popupPosition: StylusPopupPosition = StylusPopupPosition.BOTTOM_RIGHT,
        radialCenter: CustomMenuPointPx? = null,
    ): CustomMenuPointPx {
        require(density.isFinite() && density > 0f)
        val pen = stylusPoint?.takeIf { it.x.isFinite() && it.y.isFinite() }
        val remembered = rememberedPosition?.takeIf { it.x.isFinite() && it.y.isFinite() }
        val point = when {
            pen != null && radialCenter != null -> CustomMenuPointPx(pen.x - radialCenter.x, pen.y - radialCenter.y)
            pen != null -> {
                val gap = 16f * density
                fun axis(anchor: Float, length: Int, start: Float, end: Float, direction: Int): Float {
                    if (direction == 0) return anchor - length / 2f
                    val before = anchor - gap - length
                    val after = anchor + gap
                    val preferred = if (direction < 0) before else after
                    val opposite = if (direction < 0) after else before
                    return if (preferred >= start && preferred + length <= end) preferred else opposite
                }
                CustomMenuPointPx(
                    axis(pen.x, menuSize.width, safeRect.left, safeRect.right, popupPosition.horizontal),
                    axis(pen.y, menuSize.height, safeRect.top, safeRect.bottom, popupPosition.vertical),
                )
            }
            remembered != null -> CustomMenuPointPx(
                safeRect.left + (safeRect.width - menuSize.width).coerceAtLeast(0f) * remembered.x.coerceIn(0f, 1f),
                safeRect.top + (safeRect.height - menuSize.height).coerceAtLeast(0f) * remembered.y.coerceIn(0f, 1f),
            )
            else -> CustomMenuPointPx(
                safeRect.left + (safeRect.width - menuSize.width) / 2f,
                safeRect.top + (safeRect.height - menuSize.height) / 2f,
            )
        }
        return clamp(point, menuSize, safeRect)
    }


    fun clamp(point: CustomMenuPointPx, menuSize: CustomMenuSizePx, safeRect: CustomMenuRectPx): CustomMenuPointPx =
        CustomMenuPointPx(
            (point.x.takeIf { it.isFinite() } ?: safeRect.left)
                .coerceIn(safeRect.left, (safeRect.right - menuSize.width).coerceAtLeast(safeRect.left)),
            (point.y.takeIf { it.isFinite() } ?: safeRect.top)
                .coerceIn(safeRect.top, (safeRect.bottom - menuSize.height).coerceAtLeast(safeRect.top)),
        )

    fun normalize(
        point: CustomMenuPointPx,
        menuSize: CustomMenuSizePx,
        safeRect: CustomMenuRectPx,
    ): CustomMenuNormalizedPosition {
        val clamped = clamp(point, menuSize, safeRect)
        fun fraction(value: Float, travel: Float): Float = if (travel > 0f) value / travel else 0f
        return CustomMenuNormalizedPosition(
            fraction(clamped.x - safeRect.left, safeRect.width - menuSize.width),
            fraction(clamped.y - safeRect.top, safeRect.height - menuSize.height),
        )
    }
}
