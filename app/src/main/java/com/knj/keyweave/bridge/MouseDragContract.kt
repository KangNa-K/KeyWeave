package com.knj.keyweave.bridge

internal const val MOUSE_DRAG_BUTTON_PRIMARY = 1
internal const val MOUSE_DRAG_BUTTON_MIDDLE = 2

data class PlannedMotionEvent(
    val downTime: Long,
    val eventTime: Long,
    val action: Int,
    val x: Float,
    val y: Float,
)
