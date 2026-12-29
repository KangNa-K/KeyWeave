package com.knj.keyweave.bridge.service

import com.knj.keyweave.bridge.MOUSE_DRAG_BUTTON_PRIMARY
import com.knj.keyweave.bridge.PlannedMotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MouseDragExecutorTest {
    @Test
    fun sendsButtonDownMoveAndReleaseToTheSameTarget() {
        var time = 100L
        val sent = mutableListOf<SentEvent>()
        val executor = MouseDragExecutor({ time++ }) { event, buttons, actionButton, targetUid ->
            sent += SentEvent(event, buttons, actionButton, targetUid)
            MouseDragExecutor.Injection.DELIVERED
        }

        assertTrue(executor.begin(80f, 120f, MOUSE_DRAG_BUTTON_PRIMARY, targetUid = 10234))
        assertTrue(executor.move(96f, 120f))
        assertTrue(executor.end(cancel = false))
        assertFalse(executor.isDragging)

        assertEquals(listOf(ACTION_DOWN, ACTION_BUTTON_PRESS, ACTION_MOVE, ACTION_BUTTON_RELEASE, ACTION_UP),
            sent.map { it.event.action })
        assertEquals(listOf(1, 1, 1, 0, 0), sent.map { it.buttons })
        assertEquals(listOf(0, BUTTON_PRIMARY, 0, BUTTON_PRIMARY, 0), sent.map { it.actionButton })
        assertEquals(setOf(10234), sent.map { it.targetUid }.toSet())
        assertEquals(80f, sent.first().event.x, 0.001f)
        assertEquals(96f, sent[2].event.x, 0.001f)
    }

    @Test
    fun failedReleaseKeepsSessionUntilCancelIsDelivered() {
        var cancelDelivered = false
        val executor = MouseDragExecutor({ 100L }) { event, _, _, _ ->
            when {
                event.action == ACTION_BUTTON_RELEASE -> MouseDragExecutor.Injection.UNKNOWN
                event.action == ACTION_CANCEL && cancelDelivered -> MouseDragExecutor.Injection.DELIVERED
                event.action == ACTION_CANCEL -> {
                    cancelDelivered = true
                    MouseDragExecutor.Injection.DELIVERED
                }
                else -> MouseDragExecutor.Injection.DELIVERED
            }
        }

        assertTrue(executor.begin(10f, 10f, MOUSE_DRAG_BUTTON_PRIMARY, targetUid = 1000))
        assertTrue(executor.end(cancel = false))
        assertFalse(executor.isDragging)
    }

    private data class SentEvent(
        val event: PlannedMotionEvent,
        val buttons: Int,
        val actionButton: Int,
        val targetUid: Int,
    )

    private companion object {
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val ACTION_MOVE = 2
        const val ACTION_CANCEL = 3
        const val ACTION_BUTTON_PRESS = 11
        const val ACTION_BUTTON_RELEASE = 12
        const val BUTTON_PRIMARY = 1
    }
}
