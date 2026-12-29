package com.knj.keyweave.runtime

import com.knj.keyweave.bridge.MOUSE_DRAG_BUTTON_MIDDLE
import com.knj.keyweave.bridge.MOUSE_DRAG_BUTTON_PRIMARY
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MouseDragAnchor
import com.knj.keyweave.model.MouseDragPointPx
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.project
import com.knj.keyweave.touch.TouchPolicy
import kotlin.math.abs

/** Holds one gyro-triggered mouse drag and converts tilt into a bounded window position. */
internal class GyroMouseDragController(
    private val density: Float,
    private val port: MouseDragPort,
    private val onNotice: (MouseDragNotice) -> Unit = {},
) {
    private data class ActiveDrag(
        val input: RuleRouter.Input,
        val action: OutputAction.GyroMouseDrag,
        val anchor: MouseDragAnchor,
        val token: Long,
        var window: MouseDragWindow,
        var offsetX: Float = 0f,
        var offsetY: Float = 0f,
        var started: Boolean = false,
    )

    private var active: ActiveDrag? = null
    private var nextToken = 10_000L

    fun start(
        input: RuleRouter.Input,
        action: OutputAction.GyroMouseDrag,
        window: MouseDragWindow?,
        capabilityReady: Boolean,
    ): Boolean {
        if (active != null) finish(cancel = true)
        if (!capabilityReady || window == null || window.uid == null) {
            onNotice(MouseDragNotice.UNSUPPORTED)
            return false
        }
        val anchor = resolve(action, window) ?: run {
            onNotice(if (action.anchors.any { it.packageName == window.packageName }) {
                MouseDragNotice.ORIGIN_INVALID
            } else MouseDragNotice.MISSING_ORIGIN)
            return false
        }
        nextToken++
        active = ActiveDrag(input, action, anchor, nextToken, window)
        return true
    }

    fun onFrame(
        input: RuleRouter.Input,
        motion: GyroMotion,
        frame: MotionInputFrame,
        window: MouseDragWindow?,
        transform: (Float, Float) -> Pair<Float, Float> = { x, y -> x to y },
    ) {
        val drag = active?.takeIf { it.input == input } ?: return
        val current = window ?: return finish(cancel = true)
        if (!sameWindow(drag.window, current)) {
            finish(cancel = true)
            onNotice(MouseDragNotice.TARGET_CHANGED)
            return
        }
        drag.window = current
        when (frame.source) {
            MotionInputSource.SENSOR -> {
                val angles = motion.tilt(frame.x, frame.y, frame.z, frame.timestamp) ?: return
                val (x, y) = transform(angles.first, angles.second)
                applyTilt(drag, x, y)
            }
            MotionInputSource.STICK -> {
                val (x, y) = transform(frame.x, frame.y)
                applyTilt(drag, x * 0.85f, y * 0.85f)
            }
        }
    }

    fun onButtonUp(input: RuleRouter.Input, cancelled: Boolean) {
        if (active?.input == input) finish(cancelled)
    }

    fun onFocusChanged(next: MouseDragWindow?) {
        val drag = active ?: return
        if (next == null) return finish(cancel = true)
        if (!sameWindow(drag.window, next)) {
            finish(cancel = true)
            onNotice(MouseDragNotice.TARGET_CHANGED)
            return
        }
        if (!matchesGeometry(drag.anchor, next)) {
            finish(cancel = true)
            onNotice(MouseDragNotice.ORIGIN_INVALID)
            return
        }
        drag.window = next
    }

    fun onPortFailure(token: Long, stage: MouseDragPortFailure) {
        if (stage == MouseDragPortFailure.RELEASE) {
            onNotice(MouseDragNotice.END_FAILED)
            return
        }
        if (active?.token != token) return
        active = null
        port.end(token, cancel = true)
        onNotice(if (stage == MouseDragPortFailure.START) MouseDragNotice.START_FAILED else MouseDragNotice.MOVE_FAILED)
    }

    fun cancelAll() = finish(cancel = true)

    fun onConnectionLost(connection: String) {
        if (active?.input?.connection == connection) finish(cancel = true)
    }

    private fun applyTilt(drag: ActiveDrag, horizontal: Float, vertical: Float) {
        if (!horizontal.isFinite() || !vertical.isFinite()) return
        val axisValue = if (drag.action.target.isVertical) vertical else horizontal
        val direction = if (drag.action.reverseDirection) -1f else 1f
        val distance = axisValue * drag.action.speed * density * direction
        val base = drag.anchor.project(drag.window.left, drag.window.top, drag.window.width, drag.window.height)
        val minOffsetX = drag.window.left - base.x
        val maxOffsetX = drag.window.left + drag.window.width - 1f - base.x
        val minOffsetY = drag.window.top - base.y
        val maxOffsetY = drag.window.top + drag.window.height - 1f - base.y
        val nextOffsetX = if (drag.action.target.isVertical) drag.offsetX
            else distance.coerceIn(minOffsetX, maxOffsetX)
        val nextOffsetY = if (drag.action.target.isVertical) distance.coerceIn(minOffsetY, maxOffsetY)
            else drag.offsetY
        if (abs(nextOffsetX - drag.offsetX) < 0.5f && abs(nextOffsetY - drag.offsetY) < 0.5f) return
        val position = MouseDragPointPx(base.x + nextOffsetX, base.y + nextOffsetY)
        if (!drag.started) {
            val button = if (drag.action.target.isCanvas) MOUSE_DRAG_BUTTON_MIDDLE else MOUSE_DRAG_BUTTON_PRIMARY
            if (!port.begin(drag.token, requireNotNull(drag.window.uid), base.x, base.y, button)) {
                onNotice(MouseDragNotice.START_FAILED)
                active = null
                return
            }
            drag.started = true
        }
        if (!port.move(drag.token, position.x, position.y)) {
            port.end(drag.token, cancel = true)
            active = null
            onNotice(MouseDragNotice.MOVE_FAILED)
            return
        }
        drag.offsetX = nextOffsetX
        drag.offsetY = nextOffsetY
    }

    private fun finish(cancel: Boolean) {
        val drag = active ?: return
        active = null
        if (drag.started && !port.end(drag.token, cancel)) onNotice(MouseDragNotice.END_FAILED)
    }

    private fun resolve(action: OutputAction.GyroMouseDrag, window: MouseDragWindow): MouseDragAnchor? {
        val anchor = action.anchors.firstOrNull {
            it.packageName == window.packageName && it.layout == window.layout
        } ?: return null
        return anchor.takeIf { matchesGeometry(it, window) }
    }

    private fun matchesGeometry(anchor: MouseDragAnchor, window: MouseDragWindow): Boolean =
        anchor.layout == window.layout &&
            TouchPolicy.matchesGeometry(anchor.referenceWidthPx, anchor.referenceHeightPx, window.width, window.height)

    private fun sameWindow(first: MouseDragWindow, currentWindow: MouseDragWindow): Boolean =
        first.packageName == currentWindow.packageName && first.windowId == currentWindow.windowId &&
            first.uid == currentWindow.uid
}
