package com.knj.keyweave.runtime

import com.knj.keyweave.ui.PadRotation
import kotlin.math.hypot

internal class Q36MotionInput(
    private val deadZone: Float,
    private val sensitivity: Float,
) {
    private var origin: Pair<Float, Float>? = null

    fun sample(x: Float, y: Float): Pair<Float, Float>? {
        if (!x.isFinite() || !y.isFinite()) return null
        val neutral = origin
        if (neutral == null) {
            origin = x to y
            return null
        }
        val horizontal = (x - neutral.first) * sensitivity
        val vertical = (y - neutral.second) * sensitivity
        val radius = hypot(horizontal, vertical)
        if (radius <= deadZone) return 0f to 0f
        // Limit magnitude together so saturation preserves the tilt direction.
        val divisor = radius.coerceAtLeast(1f)
        return horizontal / divisor to vertical / divisor
    }

    companion object {
        fun activationThreshold(deadZone: Float): Float = (deadZone + .03f).coerceAtMost(1f)

        fun screenVector(rotation: PadRotation, x: Float, y: Float): Pair<Float, Float> {
            val (horizontal, vertical) = rotation.rotateVector(x, y)
            // Correct K-mode horizontal tilt after applying diagram rotation.
            return -horizontal to vertical
        }
    }
}
