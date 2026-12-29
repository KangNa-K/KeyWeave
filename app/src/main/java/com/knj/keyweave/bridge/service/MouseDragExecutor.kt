package com.knj.keyweave.bridge.service

import com.knj.keyweave.bridge.MOUSE_DRAG_BUTTON_PRIMARY
import com.knj.keyweave.bridge.MOUSE_DRAG_BUTTON_MIDDLE
import com.knj.keyweave.bridge.PlannedMotionEvent

/** Called serially under the input bridge's injection lock. */
internal class MouseDragExecutor(
    private val clock: () -> Long,
    private val inject: (PlannedMotionEvent, Int, Int, Int) -> Injection,
) {
    enum class Injection { DELIVERED, REJECTED, UNKNOWN }

    private class Drag(
        val downTime: Long,
        val button: Int,
        val targetUid: Int,
        var x: Float,
        var y: Float,
    ) {
        var ending = false
    }

    private var active: Drag? = null
    val isDragging: Boolean get() = active?.ending == false

    fun begin(x: Float, y: Float, buttonCode: Int, targetUid: Int): Boolean {
        val button = when (buttonCode) {
            MOUSE_DRAG_BUTTON_PRIMARY -> BUTTON_PRIMARY
            MOUSE_DRAG_BUTTON_MIDDLE -> BUTTON_TERTIARY
            else -> return false
        }
        if (!x.isFinite() || !y.isFinite() || targetUid < 0 || active != null) return false
        val drag = Drag(clock(), button, targetUid, x, y)
        when (send(drag, ACTION_DOWN, button, 0)) {
            Injection.REJECTED -> return false
            Injection.UNKNOWN -> {
                // A timed-out DOWN may still reach Android. Retain it until cancellation succeeds.
                active = drag
                end(cancel = true)
                return false
            }
            Injection.DELIVERED -> active = drag
        }
        return send(drag, ACTION_BUTTON_PRESS, button, button) == Injection.DELIVERED
    }

    fun move(x: Float, y: Float): Boolean {
        val drag = active ?: return false
        if (drag.ending || !x.isFinite() || !y.isFinite()) return false
        drag.x = x
        drag.y = y
        return send(drag, ACTION_MOVE, drag.button, 0) == Injection.DELIVERED
    }

    fun end(cancel: Boolean): Boolean {
        val drag = active ?: return true
        val tryNormalRelease = !cancel && !drag.ending
        drag.ending = true
        val released = tryNormalRelease &&
            send(drag, ACTION_BUTTON_RELEASE, 0, drag.button) == Injection.DELIVERED &&
            send(drag, ACTION_UP, 0, 0) == Injection.DELIVERED
        if (!released && send(drag, ACTION_CANCEL, 0, 0) != Injection.DELIVERED) return false
        active = null
        return true
    }

    private fun send(drag: Drag, action: Int, buttons: Int, actionButton: Int): Injection = runCatching {
        val time = if (action == ACTION_DOWN) drag.downTime else clock()
        inject(PlannedMotionEvent(drag.downTime, time, action, drag.x, drag.y), buttons, actionButton, drag.targetUid)
    }.getOrDefault(Injection.UNKNOWN)

    private companion object {
        // Values mirror android.view.MotionEvent and keep this state machine testable on the JVM.
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val ACTION_MOVE = 2
        const val ACTION_CANCEL = 3
        const val ACTION_BUTTON_PRESS = 11
        const val ACTION_BUTTON_RELEASE = 12
        const val BUTTON_PRIMARY = 1
        const val BUTTON_TERTIARY = 4
    }
}
