package com.knj.keyweave.ui

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toSize
import kotlin.math.roundToInt

internal fun nestedCornerRadius(outer: Float, base: Float, inset: Float, shortSide: Float): Float {
    val half = outer * .5f
    val radius = when {
        inset <= half -> outer - inset
        inset <= outer * 1.25f -> half
        inset >= outer * 2f -> base
        else -> {
            val fraction = (inset - outer * 1.25f) / (outer * .75f)
            half + (base - half) * fraction
        }
    }
    return radius.coerceAtMost(shortSide / 2f)
}

@Composable
internal fun rememberNestedCorners(outerShape: Shape): NestedCorners =
    remember(outerShape) { NestedCorners(outerShape) }

internal class NestedCorners(private val outerShape: Shape) {
    private var outer: LayoutCoordinates? = null
    val modifier = Modifier.onPlaced { outer = it }

    @Composable
    fun child(base: Shape, centeredInTouchTarget: Boolean = false): Child =
        remember(this, base, centeredInTouchTarget) { Child(base, centeredInTouchTarget) }

    private data class Bounds(val outerSize: Size, val position: Offset, val childSize: Size)

    inner class Child(base: Shape, private val centeredInTouchTarget: Boolean) {
        private var bounds by mutableStateOf<Bounds?>(null)

        val modifier = Modifier.onPlaced { coordinates ->
            val parent = outer?.takeIf { it.isAttached }
            bounds = parent?.let {
                Bounds(it.size.toSize(), it.localPositionOf(coordinates, Offset.Zero), coordinates.size.toSize())
            }
        }

        // Placement gives the total inset from the outer edge, including any inside border.
        val shape: Shape = object : Shape {
            override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
                nestedOutline(base, size, layoutDirection, density) ?: base.createOutline(size, layoutDirection, density)
        }

        private fun nestedOutline(base: Shape, size: Size, direction: LayoutDirection, density: Density): Outline? {
            val (parentSize, position, childSize) = bounds ?: return null
            val roundedBase = base as? RoundedCornerShape ?: return null
            val parent = outerShape.createOutline(parentSize, direction, density) as? Outline.Rounded ?: return null
            val corners = parent.roundRect
            // Material buttons may draw inside a larger, centered minimum touch target.
            val left = position.x + if (centeredInTouchTarget) ((childSize.width - size.width) / 2f).roundToInt() else 0
            val top = position.y + if (centeredInTouchTarget) ((childSize.height - size.height) / 2f).roundToInt() else 0
            val right = parentSize.width - size.width - left
            val bottom = parentSize.height - size.height - top
            val ltr = direction == LayoutDirection.Ltr

            fun corner(horizontal: Float, vertical: Float, outerRadius: Float, baseCorner: CornerSize): CornerSize {
                if (horizontal < 0f || horizontal != vertical || horizontal >= 2f * outerRadius) return baseCorner
                return CornerSize(nestedCornerRadius(outerRadius, baseCorner.toPx(size, density), horizontal, size.minDimension))
            }

            return RoundedCornerShape(
                topStart = if (ltr) corner(left, top, corners.topLeftCornerRadius.x, roundedBase.topStart)
                    else corner(right, top, corners.topRightCornerRadius.x, roundedBase.topStart),
                topEnd = if (ltr) corner(right, top, corners.topRightCornerRadius.x, roundedBase.topEnd)
                    else corner(left, top, corners.topLeftCornerRadius.x, roundedBase.topEnd),
                bottomEnd = if (ltr) corner(right, bottom, corners.bottomRightCornerRadius.x, roundedBase.bottomEnd)
                    else corner(left, bottom, corners.bottomLeftCornerRadius.x, roundedBase.bottomEnd),
                bottomStart = if (ltr) corner(left, bottom, corners.bottomLeftCornerRadius.x, roundedBase.bottomStart)
                    else corner(right, bottom, corners.bottomRightCornerRadius.x, roundedBase.bottomStart),
            ).createOutline(size, direction, density)
        }
    }
}
