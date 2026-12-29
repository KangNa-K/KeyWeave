package com.knj.keyweave.model

import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxWheel
import kotlinx.serialization.Serializable

@Serializable
enum class MouseDragTarget(val label: String) {
    CANVAS_HORIZONTAL("画布横移"),
    CANVAS_VERTICAL("画布纵移"),
    SLIDER_HORIZONTAL("滑块横拖"),
    SLIDER_VERTICAL("滑块纵拖");

    val isCanvas: Boolean get() = this == CANVAS_HORIZONTAL || this == CANVAS_VERTICAL
    val isVertical: Boolean get() = this == CANVAS_VERTICAL || this == SLIDER_VERTICAL
}

@Serializable
data class MouseDragAnchor(
    val packageName: String,
    val layout: TouchLayout,
    val point: TouchPoint,
    val referenceWidthPx: Int,
    val referenceHeightPx: Int,
)

@Serializable
data class TourBoxMouseDragBinding(
    val id: String,
    val modifier: InputControl.TourBox,
    val wheel: TourBoxWheel = TourBoxWheel.KNOB,
    val target: MouseDragTarget = MouseDragTarget.SLIDER_HORIZONTAL,
    val reverseDirection: Boolean = false,
    val stepsPerDetent: Int = 1,
    val anchors: List<MouseDragAnchor> = emptyList(),
)

internal data class MouseDragPointPx(val x: Float, val y: Float)

internal fun MouseDragAnchor.project(windowLeft: Int, windowTop: Int, width: Int, height: Int): MouseDragPointPx {
    val x = (windowLeft + point.x * (width - 1)).coerceIn(windowLeft.toFloat(), (windowLeft + width - 1).toFloat())
    val y = (windowTop + point.y * (height - 1)).coerceIn(windowTop.toFloat(), (windowTop + height - 1).toFloat())
    return MouseDragPointPx(x, y)
}

internal fun TourBoxControl.mouseDragWheel(): TourBoxWheel? = when (this) {
    TourBoxControl.SCROLL_UP, TourBoxControl.SCROLL_DOWN -> TourBoxWheel.SCROLL
    TourBoxControl.KNOB_CW, TourBoxControl.KNOB_CCW -> TourBoxWheel.KNOB
    TourBoxControl.DIAL_CW, TourBoxControl.DIAL_CCW -> TourBoxWheel.DIAL
    else -> null
}

internal fun TourBoxControl.isPositiveMouseDragRotation(): Boolean = when (this) {
    TourBoxControl.SCROLL_UP, TourBoxControl.KNOB_CW, TourBoxControl.DIAL_CW -> true
    else -> false
}

internal fun TourBoxWheel.rotationControls(): List<TourBoxControl> = when (this) {
    TourBoxWheel.SCROLL -> listOf(TourBoxControl.SCROLL_UP, TourBoxControl.SCROLL_DOWN)
    TourBoxWheel.KNOB -> listOf(TourBoxControl.KNOB_CW, TourBoxControl.KNOB_CCW)
    TourBoxWheel.DIAL -> listOf(TourBoxControl.DIAL_CW, TourBoxControl.DIAL_CCW)
}

internal fun TourBoxMouseDragBinding.conflictsWith(other: TourBoxMouseDragBinding): Boolean =
    id != other.id && modifier == other.modifier && wheel == other.wheel &&
        anchors.any { anchor -> other.anchors.any { it.packageName == anchor.packageName } }

internal fun TourBoxMouseDragBinding.conflictMessage(others: List<TourBoxMouseDragBinding>): String? =
    others.firstOrNull(::conflictsWith)?.let {
        "同一应用中，${modifierLabel()} + ${wheel.label()} 已配置其他鼠标拖拽绑定，请更换按住键或旋钮。"
    }

internal fun TourBoxMouseDragBinding.modifierLabel(): String =
    TourBoxControl.entries.firstOrNull { it.code == modifier.code && !it.rotary }?.label()
        ?: "按钮 ${modifier.code.toString(16).uppercase()}"

internal fun TourBoxWheel.label(): String = when (this) {
    TourBoxWheel.SCROLL -> "Scroll"
    TourBoxWheel.KNOB -> "Knob"
    TourBoxWheel.DIAL -> "Dial"
}

internal fun TourBoxControl.label(): String = when (this) {
    TourBoxControl.SIDE -> "Side 侧键"
    TourBoxControl.TOP -> "Top 顶键"
    TourBoxControl.SHORT -> "Short 短键"
    TourBoxControl.TALL -> "Tall 长键"
    TourBoxControl.C1 -> "C1"
    TourBoxControl.C2 -> "C2"
    TourBoxControl.DPAD_UP -> "方向键 ↑"
    TourBoxControl.DPAD_DOWN -> "方向键 ↓"
    TourBoxControl.DPAD_LEFT -> "方向键 ←"
    TourBoxControl.DPAD_RIGHT -> "方向键 →"
    TourBoxControl.SCROLL_CLICK -> "滚轮按下"
    TourBoxControl.KNOB_CLICK -> "旋钮按下"
    TourBoxControl.DIAL_CLICK -> "转盘按下"
    TourBoxControl.TOUR -> "Tour"
    TourBoxControl.SCROLL_UP -> "滚轮向上"
    TourBoxControl.SCROLL_DOWN -> "滚轮向下"
    TourBoxControl.KNOB_CW -> "旋钮顺时针"
    TourBoxControl.KNOB_CCW -> "旋钮逆时针"
    TourBoxControl.DIAL_CW -> "转盘顺时针"
    TourBoxControl.DIAL_CCW -> "转盘逆时针"
}
