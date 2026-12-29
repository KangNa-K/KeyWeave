package com.knj.keyweave.bridge

import android.view.InputDevice
import android.view.KeyEvent
import com.knj.keyweave.bridge.IKeyInjection.KEY_OUTPUT_SENT
import com.knj.keyweave.bridge.service.toAndroidKeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardEventInjectionTest {
    @Test
    fun repeatPlannedEventBecomesRealLongPressDownWithOriginalDownTime() {
        val event = PlannedKeyEvent(
            downTime = 1_000L,
            eventTime = 1_600L,
            action = KeyEvent.ACTION_DOWN,
            keyCode = KeyEvent.KEYCODE_A,
            metaState = KeyEvent.META_CTRL_ON,
            repeatCount = 2,
            flags = KeyEvent.FLAG_LONG_PRESS,
        ).toAndroidKeyEvent()

        assertEquals(1_000L, event.downTime)
        assertEquals(1_600L, event.eventTime)
        assertEquals(KeyEvent.ACTION_DOWN, event.action)
        assertEquals(KeyEvent.KEYCODE_A, event.keyCode)
        assertEquals(2, event.repeatCount)
        assertEquals(KeyEvent.META_CTRL_ON, event.metaState and KeyEvent.META_CTRL_ON)
        assertTrue(event.flags and KeyEvent.FLAG_LONG_PRESS != 0)
        assertTrue(event.flags and KeyEvent.FLAG_FROM_SYSTEM != 0)
        assertEquals(InputDevice.SOURCE_KEYBOARD, event.source)
    }

    @Test
    fun heldKeyStateEmitsRealAndroidDownRepeatUpSequence() {
        var now = 2_000L
        val events = mutableListOf<KeyEvent>()
        val state = KeyboardKeyState(
            uptimeMillis = { now },
            inject = { planned, _ ->
                events += planned.toAndroidKeyEvent()
                true
            },
        )
        assertEquals(KEY_OUTPUT_SENT, state.press(1, intArrayOf(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_BACK), 12))
        now = 2_550L
        assertEquals(KEY_OUTPUT_SENT, state.repeat(1, 1, KeyEvent.FLAG_LONG_PRESS))
        now = 2_600L
        assertEquals(KEY_OUTPUT_SENT, state.repeat(1, 2, 0))
        now = 2_650L
        assertTrue(state.release(1, sendKeyUps = true))

        assertEquals(
            listOf(
                KeyEvent.KEYCODE_CTRL_LEFT to 0,
                KeyEvent.KEYCODE_BACK to 0,
                KeyEvent.KEYCODE_BACK to 1,
                KeyEvent.KEYCODE_BACK to 2,
                KeyEvent.KEYCODE_BACK to 0,
                KeyEvent.KEYCODE_CTRL_LEFT to 0,
            ),
            events.map { it.keyCode to it.repeatCount },
        )
        assertEquals(
            listOf(
                KeyEvent.ACTION_DOWN,
                KeyEvent.ACTION_DOWN,
                KeyEvent.ACTION_DOWN,
                KeyEvent.ACTION_DOWN,
                KeyEvent.ACTION_UP,
                KeyEvent.ACTION_UP,
            ),
            events.map { it.action },
        )
        val backDowns = events.filter { it.keyCode == KeyEvent.KEYCODE_BACK && it.action == KeyEvent.ACTION_DOWN }
        assertTrue(backDowns.all { it.downTime == 2_000L })
        assertTrue(backDowns.all { it.metaState and KeyEvent.META_CTRL_ON != 0 })
        assertTrue(events[2].flags and KeyEvent.FLAG_LONG_PRESS != 0)
        assertEquals(0, events[3].flags and KeyEvent.FLAG_LONG_PRESS)
        assertEquals(1, events.count { it.action == KeyEvent.ACTION_UP && it.keyCode == KeyEvent.KEYCODE_CTRL_LEFT })
    }
}
