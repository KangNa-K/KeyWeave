package com.knj.keyweave.ui

import com.knj.keyweave.model.CustomDeviceControl
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val ControlGap = .012f
private const val MinimumSize = .04f

// Stored dimensions use the board axes before rotation. Rotate in pixels, then
// normalize each projection by its own board dimension.
internal class ControlGeometry(val control: CustomDeviceControl, aspectRatio: Float) {
    private val angle = Math.toRadians(control.rotation.toDouble())
    private val cosine = abs(cos(angle)).toFloat()
    private val sine = abs(sin(angle)).toFloat()
    private val crossX = sine / aspectRatio
    private val crossY = sine * aspectRatio
    val width = cosine * control.width + crossX * control.height
    val height = cosine * control.height + crossY * control.width
    val insetX = (control.width - width) / 2
    val insetY = (control.height - height) / 2
    val bounds = control.copy(x = control.x + insetX, y = control.y + insetY, width = width, height = height)

    fun side(horizontal: Boolean) = if (horizontal) width else height

    // Both the stored rectangle and its rotated outline must fit on the board.
    fun positioned(left: Float, top: Float): CustomDeviceControl {
        fun clamp(position: Float, size: Float, inset: Float): Float {
            val min = maxOf(0f, -inset)
            val max = 1f - size - min
            return if (min > max) (1f - size) / 2 else position.coerceIn(min, max)
        }
        return control.copy(
            x = clamp(left, control.width, insetX),
            y = clamp(top, control.height, insetY),
        )
    }

    // On a diagonal both projections change. Adjust the local axis most closely
    // aligned with the requested screen axis, including at 45 degrees.
    fun dimension(horizontal: Boolean, proportional: Boolean): ResizeDimension {
        val localWidth = horizontal == (cosine >= sine)
        val size = if (localWidth) control.width else control.height
        val other = if (localWidth) control.height else control.width
        val minimum = if (proportional) maxOf(MinimumSize, MinimumSize * size / other) else MinimumSize
        val dx = if (localWidth) cosine else crossX
        val dy = if (localWidth) crossY else cosine
        val maximum = if (proportional) {
            size / maxOf(size, other, width, height)
        } else {
            val maxX = if (dx > 0f) size + (1f - width) / dx else 1f
            val maxY = if (dy > 0f) size + (1f - height) / dy else 1f
            minOf(1f, maxX, maxY)
        }
        val slope = if (proportional) side(horizontal) / size else if (horizontal) dx else dy
        val lower = minOf(size, minimum)
        val upper = maxOf(size, maximum)
        val start = if (proportional) lower * slope else side(horizontal) + (lower - size) * slope
        val end = if (proportional) upper * slope else side(horizontal) + (upper - size) * slope
        return ResizeDimension(localWidth, size, slope, start..end)
    }
}

internal data class ResizeDimension(
    val localWidth: Boolean,
    val size: Float,
    val slope: Float,
    val range: ClosedFloatingPointRange<Float>,
)

internal fun CustomDeviceControl.resized(
    value: Float,
    horizontal: Boolean,
    proportional: Boolean,
    keepCenter: Boolean = proportional,
    aspectRatio: Float = 1f,
): CustomDeviceControl {
    val geometry = ControlGeometry(this, aspectRatio)
    val axis = geometry.dimension(horizontal, proportional)
    val delta = value.coerceIn(axis.range) - geometry.side(horizontal)
    val size = (axis.size + delta / axis.slope).coerceIn(minOf(axis.size, MinimumSize), 1f)
    val scale = if (proportional) size / axis.size else 1f
    val newWidth = if (axis.localWidth) size else minOf(1f, width * scale)
    val newHeight = if (axis.localWidth) minOf(1f, height * scale) else size
    val centered = keepCenter || rotation != 0f
    val left = if (centered) x + (width - newWidth) / 2 else x
    val top = if (centered) y + (height - newHeight) / 2 else y
    return ControlGeometry(copy(width = newWidth, height = newHeight), aspectRatio).positioned(left, top)
}

internal fun List<CustomDeviceControl>.resizeSelection(
    selectedIds: Set<String>,
    value: Float,
    horizontal: Boolean,
    proportional: Boolean,
    aspectRatio: Float = 1f,
): List<CustomDeviceControl> {
    val first = firstOrNull { it.id in selectedIds } ?: return this
    val scale = value / ControlGeometry(first, aspectRatio).side(horizontal)
    return map { control ->
        if (control.id !in selectedIds) return@map control
        val side = ControlGeometry(control, aspectRatio).side(horizontal)
        control.resized(side * scale, horizontal, proportional, keepCenter = true, aspectRatio = aspectRatio)
    }
}

internal fun nextControlLabel(base: String, controls: List<CustomDeviceControl>): String {
    val used = controls.mapTo(mutableSetOf()) { it.label }
    return generateSequence(1) { it + 1 }.map { "$base $it" }.first { it !in used }
}

internal fun CustomDeviceControl.duplicate(controls: List<CustomDeviceControl>, aspectRatio: Float = 1f): CustomDeviceControl? {
    val base = label.trim().replace(Regex(" +[0-9]+$"), "").ifBlank { "控件" }
    return copy(
        id = newId(), label = nextControlLabel(base, controls),
        press = null, positive = null, negative = null,
    ).placedIn(controls, aspectRatio, besideSource = true)
}

internal fun CustomDeviceControl.placedIn(
    controls: List<CustomDeviceControl>,
    aspectRatio: Float,
    besideSource: Boolean = false,
): CustomDeviceControl? {
    val geometry = ControlGeometry(this, aspectRatio)
    val others = controls.map { ControlGeometry(it, aspectRatio).bounds }
    val placed = geometry.bounds.findPlacement(others, besideSource, maxOf(0f, geometry.insetX), maxOf(0f, geometry.insetY)) ?: return null
    return copy(x = placed.x - geometry.insetX, y = placed.y - geometry.insetY)
}

private fun CustomDeviceControl.findPlacement(
    controls: List<CustomDeviceControl>,
    besideSource: Boolean,
    minX: Float,
    minY: Float,
): CustomDeviceControl? {
    fun fits(left: Float, top: Float): Boolean {
        if (left !in minX..(1f - width - minX) || top !in minY..(1f - height - minY)) return false
        return controls.none {
            left < it.x + it.width + ControlGap && left + width + ControlGap > it.x &&
                top < it.y + it.height + ControlGap && top + height + ControlGap > it.y
        }
    }
    // Follow the source row first. Start the next row at its leftmost key.
    if (besideSource) {
        val right = x + width + ControlGap
        if (fits(right, y)) return copy(x = right)
        val nextRow = y + height + ControlGap
        val start = controls.filter { abs(it.y - y) < .001f }.minOfOrNull { it.x } ?: x
        if (fits(start, nextRow)) return copy(x = start, y = nextRow)
    }
    val columns = (listOf(.05f) + controls.map { it.x + it.width + ControlGap }).distinct().sorted() + minX
    val rows = (listOf(.05f) + controls.map { it.y + it.height + ControlGap }).distinct().sorted() + minY
    for (top in rows) for (left in columns) {
        if (fits(left, top)) return copy(x = left, y = top)
    }
    return null
}

// Keep the same origins throughout a drag so snapping and edge clamping cannot
// change the spacing between selected controls.
internal class ControlDrag(
    controls: List<CustomDeviceControl>,
    anchor: CustomDeviceControl,
    selectedIds: Set<String>,
    aspectRatio: Float,
) {
    private val ids = if (anchor.id in selectedIds) selectedIds else setOf(anchor.id)
    private val members = controls.filter { it.id in ids }.map { ControlGeometry(it, aspectRatio) }
    private val origins = members.associate { it.control.id to it.control }
    private val outline = members.first { it.control.id == anchor.id }.bounds
    val targets = controls.filterNot { it.id in ids }.map { ControlGeometry(it, aspectRatio).bounds }
    private val minX = members.maxOf { minOf(0f, it.positioned(0f, 0f).x - it.control.x) }
    private val minY = members.maxOf { minOf(0f, it.positioned(0f, 0f).y - it.control.y) }
    private val maxX = members.minOf { maxOf(0f, it.positioned(1f, 1f).x - it.control.x) }
    private val maxY = members.minOf { maxOf(0f, it.positioned(1f, 1f).y - it.control.y) }
    private var dx = 0f
    private var dy = 0f

    fun advance(x: Float, y: Float): CustomDeviceControl {
        dx = (dx + x).coerceIn(minX, maxX)
        dy = (dy + y).coerceIn(minY, maxY)
        return outline.copy(x = outline.x + dx, y = outline.y + dy)
    }

    fun canSnapX(offset: Float) = dx + offset in minX..maxX
    fun canSnapY(offset: Float) = dy + offset in minY..maxY

    fun moved(controls: List<CustomDeviceControl>, snapX: Float, snapY: Float): List<CustomDeviceControl> {
        val offsetX = (dx + snapX).coerceIn(minX, maxX)
        val offsetY = (dy + snapY).coerceIn(minY, maxY)
        return controls.map { control ->
            val origin = origins[control.id] ?: return@map control
            control.copy(
                x = (origin.x + offsetX).coerceIn(0f, 1f - control.width),
                y = (origin.y + offsetY).coerceIn(0f, 1f - control.height),
            )
        }
    }
}

internal data class ControlSnap(val position: Float, val guide: Float?)

internal fun CustomDeviceControl.neighbors(
    controls: List<CustomDeviceControl>,
    marginX: Float,
    marginY: Float,
) = controls.filter {
    it.id != id && x <= it.x + it.width + marginX && it.x <= x + width + marginX &&
        y <= it.y + it.height + marginY && it.y <= y + height + marginY
}

internal fun snapControlAxis(
    control: CustomDeviceControl,
    controls: List<CustomDeviceControl>,
    horizontal: Boolean,
    threshold: Float,
): ControlSnap {
    val position = if (horizontal) control.x else control.y
    val size = if (horizontal) control.width else control.height
    var best = position
    var guide: Float? = null
    var distance = threshold
    fun match(candidate: Float, line: Float) {
        val delta = abs(candidate - position)
        if (delta < distance && candidate in 0f..(1f - size)) {
            best = candidate
            guide = line
            distance = delta
        }
    }
    for (other in controls) {
        val start = if (horizontal) other.x else other.y
        val length = if (horizontal) other.width else other.height
        val center = start + length / 2
        val end = start + length
        // Align across a row or column, without pulling a key on top of its neighbor.
        val across = if (horizontal) {
            control.y >= other.y + other.height || other.y >= control.y + control.height
        } else {
            control.x >= other.x + other.width || other.x >= control.x + control.width
        }
        if (across) {
            match(center - size / 2, center)
            match(start, start)
            match(end - size, end)
        }
        match(end + ControlGap, end + ControlGap)
        match(start - ControlGap - size, start - ControlGap)
    }
    return ControlSnap(best, guide)
}
