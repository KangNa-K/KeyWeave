package com.knj.keyweave.runtime

import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.TriggerGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GestureOutputTest {
    private val output = GestureOutput()
    private val a = OutputAction.KeyStroke(listOf(29))
    private val b = OutputAction.KeyStroke(listOf(30))
    private val c = OutputAction.KeyStroke(listOf(31))
    private val rule = Rule("key", "device", Trigger(InputControl.Key(33)), action = a)

    @Test fun releaseDefersTheActionAndAbSplitsTheActions() {
        val release = rule.copy(sendMode = SendMode.RELEASE)
        val ab = rule.copy(sendMode = SendMode.AB, extraActions = listOf(b))
        assertNull(output.onPress("one", release))
        assertEquals(a, output.onGesture("one", release))
        assertEquals(a, output.onPress("one", ab))
        assertEquals(b, output.onGesture("one", ab))
    }

    @Test fun continuousKeyOutputStartsOnPress() {
        val hold = rule.copy(action = a.copy(mode = KeyMode.HOLD))

        assertEquals(hold.action, output.onPress("one", hold))
    }

    @Test fun delayedAbTapIncludesBothPressAndReleaseActions() {
        val ab = rule.copy(sendMode = SendMode.AB, extraActions = listOf(b))

        assertEquals(listOf(a, b), output.onTap("one", ab))
    }

    @Test fun motionDialStartsOnPressAndDoesNotRestartOnReleaseOrTapTimeout() {
        val dial = rule.copy(action = OutputAction.Q36MotionDial(listOf(29), listOf(30)))
        assertEquals(dial.action, output.onPress("one", dial))
        assertNull(output.onGesture("one", dial))
        assertNull(output.onGesture("one", dial))
    }

    @Test fun secondTapCandidateLeavesMotionDialStopped() {
        val dial = rule.copy(action = OutputAction.Q36MotionDial(listOf(29), listOf(30)))
        assertNull(output.onPress("one", dial, doubleCandidate = true))
        assertEquals(dial.action, output.onPress("one", dial, doubleCandidate = false))
    }

    @Test fun motionDialKeepsMergedDoubleAndLongPressActionsAvailable() {
        val device = DeviceIdentity("q36", "Q36 Pro for KM Keyboard",
            Transport.HID)
        val dial = rule.copy(id = "dial", deviceId = device.id,
            action = OutputAction.Q36MotionDial(listOf(29), listOf(30)))
        val double = dial.copy(id = "double", packageName = "com.paint", action = b,
            trigger = dial.trigger.copy(gesture = TriggerGesture.DOUBLE))
        val long = double.copy(id = "long", action = c,
            trigger = dial.trigger.copy(gesture = TriggerGesture.LONG_PRESS))
        val profile = Profile("default", "Test", devices = listOf(device), rules = listOf(dial, double, long))
        val config = ConfigStore.decode(ConfigStore.encode(MappingConfig(profiles = listOf(profile))))
        val router = RuleRouter().apply { updateProfile(config.activeProfile) }
        val input = RuleRouter.Input("hid:42", dial.trigger.control)
        val match = router.down(input, 10, false, device.id, "com.paint").match
        assertEquals(dial, match.rule)
        assertEquals(3, match.gestureRules.size)
        assertEquals(dial.action, output.onPress(input.connection, requireNotNull(match.rule)))
        assertEquals(b, output.onGesture(input.connection,
            match.gestureRules.getValue(TriggerGesture.DOUBLE)))
        assertEquals(c, output.onGesture(input.connection,
            match.gestureRules.getValue(TriggerGesture.LONG_PRESS)))
    }

    @Test fun rotationWrapsIndependentlyByConnectionAndRule() {
        val cycle = rule.copy(sendMode = SendMode.ROTATION, extraActions = listOf(b, c))
        assertEquals(listOf(a, b, c, a), List(4) { output.onGesture("one", cycle) })
        assertEquals(a, output.onGesture("one", cycle.copy(id = "other")))
        assertEquals(a, output.onGesture("two", cycle))
        output.disconnect("one")
        assertEquals(a, output.onGesture("one", cycle))
        assertEquals(b, output.onGesture("two", cycle))
        output.clear()
        assertEquals(a, output.onGesture("two", cycle))
    }

    @Test fun continuousRotationAdvancesWhenItStartsOnPress() {
        val cycle = rule.copy(sendMode = SendMode.ROTATION,
            action = a.copy(mode = KeyMode.HOLD),
            extraActions = listOf(b.copy(mode = KeyMode.HOLD), c.copy(mode = KeyMode.HOLD)))

        assertEquals(listOf(cycle.action, cycle.extraActions[0], cycle.extraActions[1], cycle.action),
            List(4) { output.onPress("one", cycle) })
    }
}
