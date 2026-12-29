package com.knj.keyweave.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class JoyConPulseTest {
    private val pulses = mutableListOf<Pair<Boolean, Long?>>()
    private val feedback = JoyConPulse { first, intervalMs -> pulses += first to intervalMs }

    @Test
    fun successfulPressTriggersImmediatelyAndOnlyOnceForTheSameAction() {
        feedback.start()
        assertEquals(listOf(true to null), pulses)

        feedback.start()
        feedback.step(50)
        assertEquals(listOf(true to null, false to 50L), pulses)
    }

    @Test
    fun firstEmittedRepeatGetsTheAccentWhenTheInitialPressHadNoOutput() {
        feedback.step(50)
        feedback.step(50)
        assertEquals(listOf(true to 50L, false to 50L), pulses)
    }
}
