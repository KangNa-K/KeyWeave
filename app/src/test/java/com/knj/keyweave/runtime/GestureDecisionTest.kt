package com.knj.keyweave.runtime

import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureDecisionTest {
    private val trigger = Trigger(InputControl.Key(33))
    private val tap = OutputAction.KeyStroke(listOf(29), KeyMode.TAP)
    private val hold = OutputAction.KeyStroke(listOf(29), KeyMode.HOLD)

    private fun rule(action: OutputAction) = Rule("rule", "device", trigger, action = action)

    @Test
    fun continuousSingleStartsImmediatelyWhenDoubleRuleExists() {
        val decision = gesturePressDecision(rule(hold), rule(tap), hasLongPress = false, doubleCandidate = false)

        assertEquals(GestureStart.SINGLE, decision.start)
        assertTrue(decision.singleStartedOnDown)
        assertFalse(decision.doubleStartedOnDown)
    }

    @Test
    fun tapSingleWaitsForDoubleWindow() {
        val decision = gesturePressDecision(rule(tap), rule(tap), hasLongPress = false, doubleCandidate = false)

        assertEquals(null, decision.start)
        assertFalse(decision.singleStartedOnDown)
    }

    @Test
    fun secondTapStartsDoubleImmediatelyWhenThereIsNoLongPress() {
        val decision = gesturePressDecision(rule(tap), rule(tap), hasLongPress = false, doubleCandidate = true)

        assertEquals(GestureStart.DOUBLE, decision.start)
        assertTrue(decision.doubleStartedOnDown)
    }

    @Test
    fun secondTapWaitsForLongPressWhenDoubleActionIsShort() {
        val decision = gesturePressDecision(rule(tap), rule(tap), hasLongPress = true, doubleCandidate = true)

        assertEquals(null, decision.start)
    }

    @Test
    fun secondTapStartsContinuousDoubleActionBeforeLongPress() {
        val decision = gesturePressDecision(rule(tap), rule(hold), hasLongPress = true, doubleCandidate = true)

        assertEquals(GestureStart.DOUBLE, decision.start)
        assertTrue(decision.doubleStartedOnDown)
    }
}
