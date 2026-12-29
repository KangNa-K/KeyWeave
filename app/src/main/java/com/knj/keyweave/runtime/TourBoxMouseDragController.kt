package com.knj.keyweave.runtime

import com.knj.keyweave.bridge.MOUSE_DRAG_BUTTON_PRIMARY
import com.knj.keyweave.bridge.MOUSE_DRAG_BUTTON_MIDDLE
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MouseDragAnchor
import com.knj.keyweave.model.MouseDragPointPx
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TourBoxMouseDragBinding
import com.knj.keyweave.model.isPositiveMouseDragRotation
import com.knj.keyweave.model.mouseDragWheel
import com.knj.keyweave.model.project
import com.knj.keyweave.touch.TouchPolicy
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxWheel

internal data class MouseDragWindow(
    val packageName: String,
    val windowId: Int,
    val uid: Int?,
    val layout: TouchLayout,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

internal interface MouseDragPort {
    fun begin(token: Long, targetUid: Int, x: Float, y: Float, button: Int): Boolean
    fun move(token: Long, x: Float, y: Float): Boolean
    fun end(token: Long, cancel: Boolean): Boolean
}

internal enum class MouseDragNotice {
    MISSING_ORIGIN,
    ORIGIN_INVALID,
    UNSUPPORTED,
    TARGET_CHANGED,
    START_FAILED,
    MOVE_FAILED,
    END_FAILED,
}

internal enum class MouseDragPortFailure { START, MOVE, RELEASE }

/**
 * State machine for TourBox simulated mouse drag. Input methods are called on the main thread;
 * all coordinates are in display pixels and every session is bound to the window captured at start.
 */
internal class TourBoxMouseDragController(
    private val density: Float,
    private val port: MouseDragPort,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val onNotice: (MouseDragNotice) -> Unit = {},
) {
    private data class ActiveDrag(
        val connection: String,
        val binding: TourBoxMouseDragBinding,
        val anchor: MouseDragAnchor,
        val wheel: TourBoxWheel,
        val token: Long,
        var window: MouseDragWindow,
        var offsetX: Float = 0f,
        var offsetY: Float = 0f,
    )

    private sealed interface Resolution {
        data class Ready(val anchor: MouseDragAnchor) : Resolution
        data object Missing : Resolution
        data object Invalid : Resolution
    }

    private data class Step(
        val offsetX: Float,
        val offsetY: Float,
        val position: MouseDragPointPx,
        val changed: Boolean,
    )

    private var active: ActiveDrag? = null
    private var nextToken = 0L
    private var lastNoticeKey: String? = null
    private var lastNoticeAt = Long.MIN_VALUE

    fun handleWheelDetent(
        input: RuleRouter.Input,
        control: InputControl.TourBox,
        window: MouseDragWindow?,
        bindings: List<TourBoxMouseDragBinding>,
        heldModifiers: Set<InputControl.TourBox>,
        capabilityReady: Boolean,
    ): Boolean {
        val knownControl = TourBoxControl.entries.firstOrNull {
            it.code == control.code && it.rotary == control.rotary
        } ?: return false
        val wheel = knownControl.mouseDragWheel() ?: return false
        val candidates = bindings.filter { it.wheel == wheel && it.modifier in heldModifiers }
        if (candidates.isEmpty()) return false
        val resolved = candidates.map { it to if (window == null) Resolution.Missing else resolve(it, window) }
        val chosen = resolved.firstOrNull { it.second is Resolution.Ready }
            ?: resolved.firstOrNull { (binding, _) ->
                window != null && binding.anchors.any { it.packageName == window.packageName }
            }
            ?: resolved.first()
        val binding = chosen.first
        val resolution = chosen.second

        val previous = active
        if (previous != null &&
            (previous.connection != input.connection || previous.binding.id != binding.id || previous.wheel != wheel)
        ) {
            finishActive(cancel = false)
        }
        if (!capabilityReady || window == null || window.uid == null) {
            finishActive(cancel = true)
            notice(MouseDragNotice.UNSUPPORTED, window, binding)
            return true
        }
        val anchor = when (resolution) {
            is Resolution.Ready -> resolution.anchor
            Resolution.Missing -> {
                finishActive(cancel = true)
                notice(MouseDragNotice.MISSING_ORIGIN, window, binding)
                return true
            }
            Resolution.Invalid -> {
                finishActive(cancel = true)
                notice(MouseDragNotice.ORIGIN_INVALID, window, binding)
                return true
            }
        }

        val current = active
        if (current != null) {
            val sameTarget = sameWindowIdentity(current.window, window)
            if (!sameTarget) {
                finishActive(cancel = true)
                notice(MouseDragNotice.TARGET_CHANGED, window, binding)
                return true
            }
            if (current.anchor.layout != anchor.layout || !matchesGeometry(anchor, window) ||
                current.binding.id != binding.id || current.connection != input.connection
            ) {
                finishActive(cancel = true)
                notice(MouseDragNotice.ORIGIN_INVALID, window, binding)
                return true
            }
            current.window = window
        }

        val positive = knownControl.isPositiveMouseDragRotation() != binding.reverseDirection
        val distance = 6f * density * binding.stepsPerDetent * if (positive) 1f else -1f
        val drag = current ?: ActiveDrag(
            connection = input.connection,
            binding = binding,
            anchor = anchor,
            wheel = wheel,
            token = nextToken + 1,
            window = window,
        )
        val stepped = applyStep(drag, window, distance)
        if (!stepped.changed) return true
        if (current == null) {
            nextToken++
            val button = if (binding.target.isCanvas) MOUSE_DRAG_BUTTON_MIDDLE else MOUSE_DRAG_BUTTON_PRIMARY
            val origin = anchor.project(window.left, window.top, window.width, window.height)
            if (!port.begin(drag.token, requireNotNull(window.uid), origin.x, origin.y, button)) {
                notice(MouseDragNotice.START_FAILED, window, binding)
                return true
            }
            if (!port.move(drag.token, stepped.position.x, stepped.position.y)) {
                port.end(drag.token, true)
                notice(MouseDragNotice.MOVE_FAILED, window, binding)
                return true
            }
            active = drag.copy(
                offsetX = stepped.offsetX,
                offsetY = stepped.offsetY,
            )
            return true
        }
        if (!port.move(current.token, stepped.position.x, stepped.position.y)) {
            port.end(current.token, true)
            active = null
            notice(MouseDragNotice.MOVE_FAILED, window, binding)
            return true
        }
        current.offsetX = stepped.offsetX
        current.offsetY = stepped.offsetY
        return true
    }

    fun onModifierUp(input: RuleRouter.Input, control: InputControl.TourBox, cancelled: Boolean) {
        val drag = active ?: return
        if (control.rotary || drag.connection != input.connection || drag.binding.modifier != control) return
        finishActive(cancel = cancelled)
    }

    fun onFocusChanged(next: MouseDragWindow?) {
        val drag = active ?: return
        if (next == null) {
            finishActive(cancel = true)
            return
        }
        if (!sameWindowIdentity(drag.window, next)) {
            finishActive(cancel = true)
            if (next.packageName == drag.window.packageName &&
                (next.layout != drag.anchor.layout || !matchesGeometry(drag.anchor, next))
            ) {
                notice(MouseDragNotice.ORIGIN_INVALID, next, drag.binding)
            } else {
                notice(MouseDragNotice.TARGET_CHANGED, next, drag.binding)
            }
            return
        }
        if (next.layout != drag.anchor.layout || !matchesGeometry(drag.anchor, next)) {
            finishActive(cancel = true)
            notice(MouseDragNotice.ORIGIN_INVALID, next, drag.binding)
            return
        }
        drag.window = next
    }

    fun onPortFailure(token: Long, stage: MouseDragPortFailure) {
        if (stage == MouseDragPortFailure.RELEASE) {
            onNotice(MouseDragNotice.END_FAILED)
            return
        }
        val drag = active?.takeIf { it.token == token } ?: return
        active = null
        port.end(token, cancel = true)
        onNotice(if (stage == MouseDragPortFailure.START) MouseDragNotice.START_FAILED else MouseDragNotice.MOVE_FAILED)
    }

    fun cancelAll() {
        finishActive(cancel = true)
    }

    fun onConnectionLost(connection: String) {
        if (active?.connection == connection) finishActive(cancel = true)
    }

    private fun finishActive(cancel: Boolean) {
        val drag = active ?: return
        active = null
        if (!port.end(drag.token, cancel)) onNotice(MouseDragNotice.END_FAILED)
    }

    private fun applyStep(drag: ActiveDrag, window: MouseDragWindow, distance: Float): Step {
        val base = drag.anchor.project(window.left, window.top, window.width, window.height)
        val minOffsetX = window.left - base.x
        val maxOffsetX = window.left + window.width - 1f - base.x
        val minOffsetY = window.top - base.y
        val maxOffsetY = window.top + window.height - 1f - base.y
        val nextOffsetX = if (drag.binding.target.isVertical) drag.offsetX
            else (drag.offsetX + distance).coerceIn(minOffsetX, maxOffsetX)
        val nextOffsetY = if (drag.binding.target.isVertical) (drag.offsetY + distance).coerceIn(minOffsetY, maxOffsetY)
            else drag.offsetY
        return Step(
            offsetX = nextOffsetX,
            offsetY = nextOffsetY,
            position = MouseDragPointPx(base.x + nextOffsetX, base.y + nextOffsetY),
            changed = nextOffsetX != drag.offsetX || nextOffsetY != drag.offsetY,
        )
    }

    private fun resolve(binding: TourBoxMouseDragBinding, window: MouseDragWindow): Resolution {
        val packageAnchors = binding.anchors.filter { it.packageName == window.packageName }
        if (packageAnchors.isEmpty()) return Resolution.Missing
        val anchor = packageAnchors.firstOrNull { it.layout == window.layout } ?: return Resolution.Missing
        return if (matchesGeometry(anchor, window)) Resolution.Ready(anchor) else Resolution.Invalid
    }

    private fun matchesGeometry(anchor: MouseDragAnchor, window: MouseDragWindow): Boolean =
        anchor.layout == window.layout &&
            TouchPolicy.matchesGeometry(anchor.referenceWidthPx, anchor.referenceHeightPx, window.width, window.height)

    private fun sameWindowIdentity(first: MouseDragWindow, second: MouseDragWindow): Boolean =
        first.packageName == second.packageName && first.windowId == second.windowId && first.uid == second.uid

    private fun notice(notice: MouseDragNotice, window: MouseDragWindow?, binding: TourBoxMouseDragBinding) {
        val key = "${notice.name}:${window?.packageName}:${window?.windowId}:${binding.id}"
        val now = nowMillis()
        if (key == lastNoticeKey && now - lastNoticeAt < NOTICE_INTERVAL_MS) return
        lastNoticeKey = key
        lastNoticeAt = now
        onNotice(notice)
    }

    private companion object {
        const val NOTICE_INTERVAL_MS = 1_200L
    }
}
