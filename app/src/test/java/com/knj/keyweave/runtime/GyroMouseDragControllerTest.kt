package com.knj.keyweave.runtime

import com.knj.keyweave.bridge.MOUSE_DRAG_BUTTON_PRIMARY
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MouseDragAnchor
import com.knj.keyweave.model.MouseDragTarget
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GyroMouseDragControllerTest {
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
    private val input = RuleRouter.Input("hid-1", InputControl.Key(keyCode = 96, scanCode = 1))
    private val action = OutputAction.GyroMouseDrag(
        target = MouseDragTarget.SLIDER_HORIZONTAL,
        speed = 260,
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

    @Test
    fun heldButtonStartsMouseDragAndButtonUpReleasesIt() {
        val port = RecordingPort()
        val controller = GyroMouseDragController(density = 1f, port = port)

        assertTrue(controller.start(input, action, window, capabilityReady = true))
        controller.onFrame(
            input,
            GyroMotion(deadZone = 0f, sensitivity = 1f),
            MotionInputFrame(0.5f, 0f, 0f, 1L, MotionInputSource.STICK),
            window,
        )

        assertEquals(MOUSE_DRAG_BUTTON_PRIMARY, port.beginButton)
        assertEquals(1, port.moves)
        controller.onButtonUp(input, cancelled = false)
        assertEquals(listOf(false), port.ends)
    }

    @Test
    fun buttonUpBeforeTiltDoesNotLeaveMouseButtonHeld() {
        val port = RecordingPort()
        val controller = GyroMouseDragController(density = 1f, port = port)

        assertTrue(controller.start(input, action, window, capabilityReady = true))
        controller.onButtonUp(input, cancelled = false)

        assertEquals(null, port.beginButton)
        assertTrue(port.ends.isEmpty())
    }

    private class RecordingPort : MouseDragPort {
        var beginButton: Int? = null
        var moves = 0
        val ends = mutableListOf<Boolean>()

        override fun begin(token: Long, targetUid: Int, x: Float, y: Float, button: Int): Boolean {
            beginButton = button
            return true
        }

        override fun move(token: Long, x: Float, y: Float): Boolean {
            moves++
            return true
        }

        override fun end(token: Long, cancel: Boolean): Boolean {
            ends += cancel
            return true
        }
    }
}
