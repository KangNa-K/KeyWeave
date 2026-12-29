package com.knj.keyweave.bridge

import android.view.KeyEvent
import com.knj.keyweave.bridge.IKeyInjection.KEY_OUTPUT_FAILED
import com.knj.keyweave.bridge.IKeyInjection.KEY_OUTPUT_SENT
import com.knj.keyweave.bridge.IKeyInjection.KEY_OUTPUT_SHARED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardKeyStateTest {
    private var now = 1_000L
    private val events = mutableListOf<Pair<PlannedKeyEvent, Int>>()
    private var failInjectionAt: Int? = null
    private var injections = 0

    private val state = KeyboardKeyState(
        uptimeMillis = { now },
        inject = { event, uid ->
            injections += 1
            val failed = failInjectionAt == injections
            if (!failed) events += event to uid
            !failed
        },
    )

    @Test
    fun keyboardHoldSendsOneDownRepeatedDownsWithIncreasingCountAndOneUp() {
        assertEquals(KEY_OUTPUT_SENT, state.press(7, intArrayOf(KeyEvent.KEYCODE_A), 42))
        now = 1_500L
        assertEquals(KEY_OUTPUT_SENT, state.repeat(7, 1, KeyEvent.FLAG_LONG_PRESS))
        now = 1_550L
        assertEquals(KEY_OUTPUT_SENT, state.repeat(7, 2, 0))
        now = 1_600L
        assertEquals(KEY_OUTPUT_SENT, state.repeat(7, 3, 0))
        now = 1_650L
        assertTrue(state.release(7, sendKeyUps = true))

        assertEquals(
            listOf(
                Triple(KeyEvent.ACTION_DOWN, 0, 0),
                Triple(KeyEvent.ACTION_DOWN, 1, KeyEvent.FLAG_LONG_PRESS),
                Triple(KeyEvent.ACTION_DOWN, 2, 0),
                Triple(KeyEvent.ACTION_DOWN, 3, 0),
                Triple(KeyEvent.ACTION_UP, 0, 0),
            ),
            events.map { (event, _) -> Triple(event.action, event.repeatCount, event.flags) },
        )
        val downs = events.map { it.first }.filter { it.action == KeyEvent.ACTION_DOWN }
        assertEquals(1_000L, downs.first().downTime)
        assertTrue(downs.all { it.downTime == 1_000L && it.keyCode == KeyEvent.KEYCODE_A })
        assertEquals(1_000L, events.last().first.downTime)
        assertTrue(events.all { it.second == 42 })
        assertFalse(state.isHeld(KeyEvent.KEYCODE_A))
    }

    @Test
    fun chordKeepsModifiersDownAndRepeatsOnlyLastOrdinaryKey() {
        assertEquals(KEY_OUTPUT_SENT, state.press(1, intArrayOf(KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_CTRL_LEFT), 9))
        now = 1_600L
        assertEquals(KEY_OUTPUT_SENT, state.repeat(1, 1, KeyEvent.FLAG_LONG_PRESS))
        assertEquals(KEY_OUTPUT_SENT, state.repeat(1, 2, 0))
        now = 1_700L
        assertTrue(state.release(1, sendKeyUps = true))

        val downs = events.map { it.first }.filter { it.action == KeyEvent.ACTION_DOWN }
        assertEquals(listOf(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_Z),
            downs.map { it.keyCode })
        assertTrue(downs.filter { it.keyCode == KeyEvent.KEYCODE_Z }.all {
            it.metaState and KeyEvent.META_CTRL_ON != 0
        })
        assertEquals(listOf(KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_CTRL_LEFT),
            events.map { it.first }.filter { it.action == KeyEvent.ACTION_UP }.map { it.keyCode })
        assertEquals(1, events.map { it.first }.count {
            it.action == KeyEvent.ACTION_DOWN && it.keyCode == KeyEvent.KEYCODE_CTRL_LEFT
        })
    }

    @Test
    fun modifierOnlyKeyStaysHeldWithoutRepeatEvents() {
        val modifiers = listOf(
            KeyEvent.KEYCODE_CTRL_LEFT,
            KeyEvent.KEYCODE_SHIFT_LEFT,
            KeyEvent.KEYCODE_ALT_LEFT,
            KeyEvent.KEYCODE_META_LEFT,
            KeyEvent.KEYCODE_FUNCTION,
        )
        modifiers.forEachIndexed { index, modifier ->
            events.clear()
            val owner = index.toLong() + 1
            assertEquals(KEY_OUTPUT_SENT, state.press(owner, intArrayOf(modifier), 3))
            assertEquals(KEY_OUTPUT_FAILED, state.repeat(owner, 1, KeyEvent.FLAG_LONG_PRESS))
            assertEquals(1, events.size)
            assertTrue(state.release(owner, sendKeyUps = true))
            assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), events.map { it.first.action })
        }
    }

    @Test
    fun repeatedTapCyclesPreserveEveryDownAndUp() {
        repeat(10) { index ->
            val owner = index.toLong() + 100
            assertEquals(KEY_OUTPUT_SENT, state.press(owner, intArrayOf(KeyEvent.KEYCODE_BACK), 5))
            assertTrue(state.release(owner, sendKeyUps = true))
        }
        assertEquals(20, events.size)
        assertEquals(List(10) { KeyEvent.ACTION_DOWN }, events.mapIndexedNotNull { index, (event, _) ->
            event.action.takeIf { index % 2 == 0 }
        })
        assertEquals(List(10) { KeyEvent.ACTION_UP }, events.mapIndexedNotNull { index, (event, _) ->
            event.action.takeIf { index % 2 == 1 }
        })
        assertTrue(events.all { it.first.repeatCount == 0 })
    }

    @Test
    fun bridgeTapCompletesAChordEvenIfTheHoldIsInterrupted() {
        val ctrl = KeyEvent.KEYCODE_CTRL_LEFT
        val brushKey = KeyEvent.KEYCODE_RIGHT_BRACKET
        assertThrows(InterruptedException::class.java) {
            state.tap(1, intArrayOf(brushKey, ctrl), 42) {
                assertTrue(state.isHeld(ctrl))
                assertTrue(state.isHeld(brushKey))
                throw InterruptedException()
            }
        }
        assertEquals(listOf(ctrl, brushKey, brushKey, ctrl), events.map { it.first.keyCode })
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP, KeyEvent.ACTION_UP),
            events.map { it.first.action })
        assertTrue(events.all { it.second == 42 })
        assertFalse(state.isHeld(brushKey))
        assertFalse(state.isHeld(ctrl))
    }

    @Test
    fun overlappingHoldsShareTheKeyUntilTheLastOwnerReleases() {
        assertEquals(KEY_OUTPUT_SENT, state.press(1, intArrayOf(KeyEvent.KEYCODE_ALT_LEFT), 8))
        assertEquals(KEY_OUTPUT_SHARED, state.press(2, intArrayOf(KeyEvent.KEYCODE_ALT_LEFT), 8))
        assertEquals(1, events.size)
        assertTrue(state.release(1, sendKeyUps = true))
        assertEquals(1, events.size)
        assertTrue(state.isHeld(KeyEvent.KEYCODE_ALT_LEFT))
        assertTrue(state.release(2, sendKeyUps = true))
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), events.map { it.first.action })
        assertFalse(state.isHeld(KeyEvent.KEYCODE_ALT_LEFT))
    }

    @Test
    fun sharedKeyHasOneRepeatStreamAndContinuesAfterRepeatOwnerReleases() {
        assertEquals(KEY_OUTPUT_SENT, state.press(1, intArrayOf(KeyEvent.KEYCODE_Z), 8))
        assertEquals(KEY_OUTPUT_SHARED, state.press(2, intArrayOf(KeyEvent.KEYCODE_Z), 8))

        now = 1_500L
        assertEquals(KEY_OUTPUT_SENT, state.repeat(1, 1, KeyEvent.FLAG_LONG_PRESS))
        assertEquals(KEY_OUTPUT_SHARED, state.repeat(2, 1, KeyEvent.FLAG_LONG_PRESS))
        assertEquals(2, events.size)
        assertTrue(state.release(1, sendKeyUps = true))

        now = 1_600L
        assertEquals(KEY_OUTPUT_SENT, state.repeat(2, 1, KeyEvent.FLAG_LONG_PRESS))
        assertTrue(state.release(2, sendKeyUps = true))

        val downs = events.map { it.first }.filter { it.action == KeyEvent.ACTION_DOWN }
        assertEquals(listOf(0, 1, 2), downs.map { it.repeatCount })
        assertEquals(listOf(KeyEvent.FLAG_LONG_PRESS, 0), downs.drop(1).map { it.flags })
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_DOWN, KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP),
            events.map { it.first.action })
    }

    @Test
    fun sharedTapReportsNoOutputAndLeavesTheOriginalOwnerHoldingTheKey() {
        val key = KeyEvent.KEYCODE_Z
        assertEquals(KEY_OUTPUT_SENT, state.press(1, intArrayOf(key), 8))
        assertEquals(KEY_OUTPUT_SHARED, state.tap(2, intArrayOf(key), 8) {})
        assertEquals(listOf(KeyEvent.ACTION_DOWN), events.map { it.first.action })
        assertTrue(state.isHeld(key))
        assertTrue(state.release(1, sendKeyUps = true))
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), events.map { it.first.action })
    }

    @Test
    fun failedPressReleasesAlreadyAppliedKeysAndCanBeRetried() {
        failInjectionAt = 2
        assertEquals(KEY_OUTPUT_FAILED, state.press(1, intArrayOf(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_Z), 4))
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), events.map { it.first.action })
        assertFalse(state.isHeld(KeyEvent.KEYCODE_CTRL_LEFT))
        assertEquals(KEY_OUTPUT_FAILED, state.repeat(1, 1, 0))

        failInjectionAt = null
        events.clear()
        assertEquals(KEY_OUTPUT_SENT, state.press(1, intArrayOf(KeyEvent.KEYCODE_Z), 4))
        assertTrue(state.release(1, sendKeyUps = true))
        assertEquals(2, events.size)
    }

    @Test
    fun releaseWithoutKeyUpsStillClearsHeldAndOwnerState() {
        assertEquals(KEY_OUTPUT_SENT, state.press(1, intArrayOf(KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_A), 6))
        assertTrue(state.release(1, sendKeyUps = false))
        assertEquals(2, events.size)
        assertFalse(state.isHeld(KeyEvent.KEYCODE_SHIFT_LEFT))
        assertFalse(state.isHeld(KeyEvent.KEYCODE_A))
        assertEquals(KEY_OUTPUT_FAILED, state.repeat(1, 1, 0))
        assertTrue(state.release(1, sendKeyUps = true))
    }
}
