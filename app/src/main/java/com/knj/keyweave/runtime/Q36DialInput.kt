package com.knj.keyweave.runtime

import com.knj.keyweave.model.Q36MotionAxis
import com.knj.keyweave.ui.PadRotation
import kotlin.math.abs

/** Interprets Q36 samples or integrated Joy-Con tilt for the duration of one button hold. */
internal class Q36DialInput(
    deadZone: Float,
    sensitivity: Float,
    private val rotation: PadRotation,
    private val axis: Q36MotionAxis = Q36MotionAxis.HORIZONTAL,
) {
    enum class Direction { LEFT, RIGHT, UP, DOWN }

    private val motion = Q36MotionInput(deadZone, sensitivity)
    private val activation = Q36MotionInput.activationThreshold(deadZone)
    @Volatile var direction: Direction? = null
        private set
    private var nextStepAt = 0L

    fun sample(x: Float, y: Float) {
        val sample = motion.sample(x, y)
        if (sample == null) return
        val (dx, dy) = sample
        val (horizontal, vertical) = Q36MotionInput.screenVector(rotation, dx, dy)
        sampleTilt(horizontal, vertical)
    }

    fun sampleTilt(horizontal: Float, vertical: Float) {
        val primary = if (axis == Q36MotionAxis.HORIZONTAL) horizontal else vertical
        val secondary = if (axis == Q36MotionAxis.HORIZONTAL) vertical else horizontal
        val negative = if (axis == Q36MotionAxis.HORIZONTAL) Direction.LEFT else Direction.UP
        val positive = if (axis == Q36MotionAxis.HORIZONTAL) Direction.RIGHT else Direction.DOWN
        val candidate = if (primary < 0) negative else positive
        val threshold = if (direction == candidate) activation * .8f else activation
        val next = candidate.takeIf { abs(primary) >= threshold && abs(primary) >= abs(secondary) }
        if (next != direction) nextStepAt = 0L
        direction = next
    }

    fun step(now: Long): Direction? {
        val active = direction ?: return null
        if (now < nextStepAt) return null
        nextStepAt = now + STEP_INTERVAL_MS
        return active
    }

    fun canSend(step: Direction, sampledAt: Long, now: Long): Boolean =
        direction == step && now - sampledAt < STEP_INTERVAL_MS

    private companion object {
        const val STEP_INTERVAL_MS = 110L
    }
}
