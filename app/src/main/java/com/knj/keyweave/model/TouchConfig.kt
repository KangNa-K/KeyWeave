package com.knj.keyweave.model

import kotlinx.serialization.Serializable

@Serializable
enum class TouchLayout { PORTRAIT, LANDSCAPE, SPLIT_PORTRAIT, SPLIT_LANDSCAPE }

@Serializable
data class TouchPoint(val x: Float, val y: Float)

@Serializable
data class TouchStep(val points: List<TouchPoint>, val durationMs: Long, val delayBeforeMs: Long = 0)

@Serializable
data class TouchVariant(
    val packageName: String,
    val layout: TouchLayout,
    val steps: List<TouchStep>,
    val referenceWidthPx: Int,
    val referenceHeightPx: Int,
    val enabled: Boolean = true,
)

internal fun validateTouchVariant(variant: TouchVariant) {
    require(variant.referenceWidthPx >= 2 && variant.referenceHeightPx >= 2 && variant.steps.size in 1..20) {
        "触屏录制的窗口或步骤数无效"
    }
    require(variant.steps.all { step ->
        step.durationMs in 1..5_000 && step.delayBeforeMs in 0..5_000 &&
            step.points.size in 1..256 && step.points.all { it.x in 0f..1f && it.y in 0f..1f } &&
            (step.points.size == 1 || step.points.any { it != step.points.first() })
    }) { "触屏录制包含无效轨迹、时长或等待" }
}
