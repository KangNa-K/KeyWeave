package com.knj.keyweave.touch

import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.Display
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchPoint
import com.knj.keyweave.model.TouchVariant
import com.knj.keyweave.model.validateTouchVariant
import com.knj.keyweave.runtime.WindowTarget

internal data class TouchPixel(val x: Float, val y: Float)

internal data class TouchArea(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    constructor(rect: Rect) : this(rect.left, rect.top, rect.right, rect.bottom)

    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val isUsable: Boolean get() = width >= 2 && height >= 2

    fun contains(other: TouchArea): Boolean =
        other.left >= left && other.top >= top && other.right <= right && other.bottom <= bottom

    fun normalize(point: TouchPixel): TouchPoint? {
        if (!isUsable || !point.x.isFinite() || !point.y.isFinite() ||
            point.x < left || point.x >= right || point.y < top || point.y >= bottom
        ) return null
        return TouchPoint(
            ((point.x - left) / (width - 1)).coerceAtMost(1f),
            ((point.y - top) / (height - 1)).coerceAtMost(1f),
        )
    }

    fun project(point: TouchPoint): TouchPixel = TouchPixel(
        left + point.x * (width - 1),
        top + point.y * (height - 1),
    )
}

/** A value snapshot so later provider updates cannot mutate an active session's geometry. */
internal data class TouchTarget(
    val packageName: String,
    val windowId: Int,
    val uid: Int?,
    val layout: TouchLayout,
    val bounds: TouchArea,
    val touchBounds: TouchArea,
    val displayBounds: TouchArea,
    val rotation: Int,
) {
    companion object {
        fun read(displayManager: DisplayManager?, provider: () -> WindowTarget?): TouchTarget? = try {
            displayManager?.let { snapshot(it, provider) }
        } catch (error: RuntimeException) {
            Log.w("TouchTarget", "Unable to resolve focused touch window", error)
            null
        }

        @Suppress("DEPRECATION") // The provider's coordinates use the full default display.
        private fun snapshot(displayManager: DisplayManager, provider: () -> WindowTarget?): TouchTarget? {
            val target = provider() ?: return null
            val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
            if (display.state != Display.STATE_ON) return null
            val rotation = display.rotation
            val size = Point().also(display::getRealSize)
            if (rotation != display.rotation) return null
            val screen = TouchArea(0, 0, size.x, size.y)
            val bounds = TouchArea(target.bounds)
            val touchBounds = TouchArea(target.touchBounds)
            if (target.packageName.isBlank() || target.windowId < 0 || !touchBounds.isUsable ||
                !bounds.contains(touchBounds) || !screen.contains(touchBounds)
            ) return null
            return TouchTarget(
                target.packageName, target.windowId, target.uid, target.layout,
                bounds, touchBounds, screen, rotation,
            )
        }
    }
}

internal object TouchPolicy {
    const val MAX_STEPS = 20
    const val MAX_POINTS = 256
    const val MAX_DURATION_MS = 5_000L
    const val MAX_DELAY_MS = 5_000L
    const val TAP_DURATION_MS = 50L
    const val MIN_SWIPE_DURATION_MS = 50L

    fun isValid(variant: TouchVariant): Boolean = try {
        validateTouchVariant(variant)
        true
    } catch (_: IllegalArgumentException) {
        false
    }

    fun matchesGeometry(variant: TouchVariant, area: TouchArea): Boolean {
        return matchesGeometry(variant.referenceWidthPx, variant.referenceHeightPx, area.width, area.height)
    }

    fun matchesGeometry(referenceWidthPx: Int, referenceHeightPx: Int, areaWidth: Int, areaHeight: Int): Boolean {
        if (areaWidth < 2 || areaHeight < 2 || referenceWidthPx < 2 || referenceHeightPx < 2) return false
        val widthRatio = areaWidth.toDouble() / referenceWidthPx
        val heightRatio = areaHeight.toDouble() / referenceHeightPx
        return withinRatio(widthRatio, 1.20) && withinRatio(heightRatio, 1.20) &&
            withinRatio(widthRatio / heightRatio, 1.10)
    }

    private fun withinRatio(ratio: Double, limit: Double): Boolean = ratio in (1 / limit)..limit
}
