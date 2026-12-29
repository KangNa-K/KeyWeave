package com.knj.keyweave.runtime

import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MouseDragAnchor
import com.knj.keyweave.model.MouseDragTarget
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchPoint
import com.knj.keyweave.model.TourBoxMouseDragBinding
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxWheel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TourBoxMouseDragControllerTest {
    private val window = MouseDragWindow(
        packageName = "com.clipstudio.paint",
        windowId = 7,
        uid = 10_007,
        layout = TouchLayout.PORTRAIT,
        left = 10,
        top = 20,
        width = 200,
        height = 300,
    )
    private val modifier = InputControl.TourBox(TourBoxControl.SIDE.code)
    private val knobClockwise = InputControl.TourBox(TourBoxControl.KNOB_CW.code, rotary = true)
    private val heldModifiers = setOf(modifier)

    @Test
    fun eachTargetMovesOnlyItsConfiguredAxisAndReleasesWhenModifierComesUp() {
        MouseDragTarget.entries.forEach { target ->
            val port = RecordingPort()
            val controller = TourBoxMouseDragController(density = 2f, port = port)
            val binding = binding(target)
            val input = RuleRouter.Input("tourbox-1", knobClockwise)

            assertTrue(controller.handleWheelDetent(
                input, knobClockwise, window, listOf(binding), heldModifiers, capabilityReady = true,
            ))
            assertEquals(1, port.begins.size)
            assertEquals(
                if (target.isCanvas) com.knj.keyweave.bridge.MOUSE_DRAG_BUTTON_MIDDLE
                else com.knj.keyweave.bridge.MOUSE_DRAG_BUTTON_PRIMARY,
                port.begins.single().button,
            )
            assertEquals(1, port.moves.size)
            val move = port.moves.single()
            val origin = port.begins.single().let { it.x to it.y }
            if (target.isVertical) {
                assertEquals(origin.first, move.x, 0.001f)
                assertEquals(origin.second + 24f, move.y, 0.001f)
            } else {
                assertEquals(origin.first + 24f, move.x, 0.001f)
                assertEquals(origin.second, move.y, 0.001f)
            }

            controller.onModifierUp(RuleRouter.Input("tourbox-1", modifier), modifier, cancelled = false)
            assertEquals(listOf(false), port.ends)
        }
    }

    @Test
    fun windowChangeCancelsSessionAndFurtherDetentsDoNotUseOldAnchor() {
        val port = RecordingPort()
        val notices = mutableListOf<MouseDragNotice>()
        val controller = TourBoxMouseDragController(1f, port, onNotice = notices::add)
        val input = RuleRouter.Input("tourbox-1", knobClockwise)
        val binding = binding(MouseDragTarget.CANVAS_HORIZONTAL)

        controller.handleWheelDetent(input, knobClockwise, window, listOf(binding), heldModifiers, true)
        controller.onFocusChanged(window.copy(windowId = 8))
        assertEquals(listOf(true), port.ends)
        assertEquals(MouseDragNotice.TARGET_CHANGED, notices.single())

        controller.handleWheelDetent(input, knobClockwise, window.copy(windowId = 8), listOf(binding), heldModifiers, true)
        assertEquals(2, port.begins.size)
    }

    @Test
    fun reversingRotaryDirectionKeepsTheSameMouseButtonSession() {
        val port = RecordingPort()
        val controller = TourBoxMouseDragController(1f, port)
        val binding = binding(MouseDragTarget.CANVAS_HORIZONTAL).copy(stepsPerDetent = 1)

        controller.handleWheelDetent(
            RuleRouter.Input("tourbox-1", knobClockwise), knobClockwise, window,
            listOf(binding), heldModifiers, capabilityReady = true,
        )
        val counterClockwise = InputControl.TourBox(TourBoxControl.KNOB_CCW.code, rotary = true)
        controller.handleWheelDetent(
            RuleRouter.Input("tourbox-1", counterClockwise), counterClockwise, window,
            listOf(binding), heldModifiers, capabilityReady = true,
        )

        assertEquals(1, port.begins.size)
        assertEquals(2, port.moves.size)
        assertEquals(port.begins.single().x, port.moves.last().x, 0.001f)
        assertTrue(port.ends.isEmpty())
    }

    @Test
    fun failedStartDoesNotLeaveAnActiveSession() {
        val port = RecordingPort(failBegin = true)
        val notices = mutableListOf<MouseDragNotice>()
        val controller = TourBoxMouseDragController(1f, port, onNotice = notices::add)
        val binding = binding(MouseDragTarget.SLIDER_VERTICAL)

        controller.handleWheelDetent(
            RuleRouter.Input("tourbox-1", knobClockwise), knobClockwise, window,
            listOf(binding), heldModifiers, capabilityReady = true,
        )
        assertEquals(MouseDragNotice.START_FAILED, notices.single())
        controller.handleWheelDetent(
            RuleRouter.Input("tourbox-1", knobClockwise), knobClockwise, window,
            listOf(binding), heldModifiers, capabilityReady = true,
        )
        assertEquals(2, port.begins.size)
    }

    private fun binding(target: MouseDragTarget) = TourBoxMouseDragBinding(
        id = "drag-${target.name}",
        modifier = modifier,
        wheel = TourBoxWheel.KNOB,
        target = target,
        stepsPerDetent = 2,
        anchors = listOf(
            MouseDragAnchor(
                packageName = window.packageName,
                layout = window.layout,
                point = TouchPoint(0.25f, 0.75f),
                referenceWidthPx = window.width,
                referenceHeightPx = window.height,
            ),
        ),
    )

    private data class Begin(val uid: Int, val x: Float, val y: Float, val button: Int)
    private data class Move(val x: Float, val y: Float)

    private class RecordingPort(private val failBegin: Boolean = false) : MouseDragPort {
        val begins = mutableListOf<Begin>()
        val moves = mutableListOf<Move>()
        val ends = mutableListOf<Boolean>()

        override fun begin(token: Long, targetUid: Int, x: Float, y: Float, button: Int): Boolean {
            begins += Begin(targetUid, x, y, button)
            return !failBegin
        }

        override fun move(token: Long, x: Float, y: Float): Boolean {
            moves += Move(x, y)
            return true
        }

        override fun end(token: Long, cancel: Boolean): Boolean {
            ends += cancel
            return true
        }
    }
}
