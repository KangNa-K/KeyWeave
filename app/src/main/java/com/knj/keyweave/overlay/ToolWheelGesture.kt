package com.knj.keyweave.overlay

import kotlin.math.atan2
import kotlin.math.hypot

internal class CustomMenuRadialLayout(val center: CustomMenuPointPx, val radius: Float) {
    val neutralRadius = radius * .25f
    val outerBandStart = radius * .57f
    val groupDegrees = 120f
    val sectorDegrees = 45f
    fun slotAt(x: Float, y: Float) = angularIndex(x, y, sectorDegrees)
    fun groupAt(x: Float, y: Float) = angularIndex(x, y, groupDegrees)

    private fun angularIndex(x: Float, y: Float, sweep: Float): Int {
        val dx = x - center.x
        val dy = y - center.y
        val clockwise = Math.toDegrees(atan2(dx, -dy).toDouble())
        return ((clockwise + 360.0 + sweep / 2) % 360.0 / sweep).toInt()
    }
}

internal sealed interface ToolWheelTarget {
    data object Center : ToolWheelTarget
    data object Outside : ToolWheelTarget
    data class Group(val index: Int) : ToolWheelTarget
    data class Sector(val slot: Int) : ToolWheelTarget
}

internal fun CustomMenuRadialLayout.toolWheelTarget(x: Float, y: Float): ToolWheelTarget {
    val dx = x - center.x
    val dy = y - center.y
    val distance = hypot(dx, dy)
    return when {
        !distance.isFinite() || distance > radius -> ToolWheelTarget.Outside
        distance <= neutralRadius -> ToolWheelTarget.Center
        distance >= outerBandStart -> ToolWheelTarget.Sector(slotAt(x, y))
        else -> ToolWheelTarget.Group(groupAt(x, y))
    }
}

internal class ToolWheelGesture(private val tapSlop: Float) {
    private var start: ToolWheelTarget? = null
    private var x = 0f
    private var y = 0f
    private var moved = false
    private var leftCenter = false
    private var leftGroup = false
    var candidate: Int? = null
        private set
    val active get() = start != null
    val pressedGroup get() = (start as? ToolWheelTarget.Group)?.index?.takeUnless { moved || leftGroup }

    fun begin(target: ToolWheelTarget, x: Float, y: Float) {
        start = target
        this.x = x
        this.y = y
        moved = false
        leftCenter = false
        leftGroup = false
        candidate = (target as? ToolWheelTarget.Sector)?.slot
    }

    fun move(target: ToolWheelTarget, x: Float, y: Float) {
        if (!active) return
        if (hypot(x - this.x, y - this.y) > tapSlop) moved = true
        if (start == ToolWheelTarget.Center && target != ToolWheelTarget.Center) leftCenter = true
        if (start is ToolWheelTarget.Group && target != start) leftGroup = true
        candidate = (target as? ToolWheelTarget.Sector)?.slot?.takeIf { start == ToolWheelTarget.Center || start == target }
    }

    val heldSlot get() = (start as? ToolWheelTarget.Sector)?.slot?.takeIf { !moved && candidate == it }

    fun release(target: ToolWheelTarget, x: Float, y: Float): ToolWheelTarget? {
        val origin = start ?: return null
        move(target, x, y)
        val result = when {
            target == ToolWheelTarget.Outside -> ToolWheelTarget.Outside
            origin == ToolWheelTarget.Center && target is ToolWheelTarget.Sector -> target
            origin == ToolWheelTarget.Center && target == ToolWheelTarget.Center && (moved || leftCenter) -> ToolWheelTarget.Outside
            origin == target && !moved && !leftCenter && !leftGroup -> target
            else -> null
        }
        cancel()
        return result
    }

    fun cancel() {
        start = null
        candidate = null
    }
}
