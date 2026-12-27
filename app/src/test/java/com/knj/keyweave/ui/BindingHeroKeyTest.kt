package com.knj.keyweave.ui

import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.tourbox.TourBoxControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BindingHeroKeyTest {
    @Test
    fun controlKeysAreUniqueAcrossAllTourBoxControls() {
        val keys = TourBoxControl.entries.map(::tourBoxControlHeroKey)

        assertEquals(TourBoxControl.entries.size, keys.toSet().size)
    }

    @Test
    fun rotaryDirectionsDoNotShareAControlKey() {
        assertNotEquals(
            tourBoxControlHeroKey(TourBoxControl.KNOB_CW),
            tourBoxControlHeroKey(TourBoxControl.KNOB_CCW),
        )
        assertNotEquals(
            tourBoxControlHeroKey(TourBoxControl.DIAL_CW),
            tourBoxControlHeroKey(TourBoxControl.DIAL_CCW),
        )
    }

    @Test
    fun actionKeysIncludeControlPrefixGestureAndRuleIdentity() {
        val base = tourBoxActionHeroKey(
            control = TourBoxControl.KNOB_CW,
            prefix = TourBoxControl.SIDE,
            gesture = TriggerGesture.PRESS,
            ruleId = "rule-1",
        )

        assertTrue(base.contains(TourBoxControl.KNOB_CW.id))
        assertTrue(base.contains(TourBoxControl.SIDE.id))
        assertTrue(base.contains(TriggerGesture.PRESS.name))
        assertTrue(base.contains("rule-1"))
        assertNotEquals(
            base,
            tourBoxActionHeroKey(
                TourBoxControl.KNOB_CW,
                TourBoxControl.SIDE,
                TriggerGesture.DOUBLE,
                "rule-1",
            ),
        )
        assertNotEquals(
            base,
            tourBoxActionHeroKey(
                TourBoxControl.KNOB_CW,
                TourBoxControl.SIDE,
                TriggerGesture.PRESS,
                "rule-2",
            ),
        )
    }

    @Test
    fun newActionKeyIsDistinctFromExistingRuleKey() {
        val newAction = tourBoxActionHeroKey(
            TourBoxControl.TOP,
            null,
            TriggerGesture.PRESS,
            null,
        )
        val savedAction = tourBoxActionHeroKey(
            TourBoxControl.TOP,
            null,
            TriggerGesture.PRESS,
            "new",
        )

        assertTrue(newAction.endsWith(":new"))
        assertNotEquals(newAction, savedAction)
    }
}
