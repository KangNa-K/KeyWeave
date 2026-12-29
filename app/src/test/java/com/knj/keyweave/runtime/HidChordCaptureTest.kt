package com.knj.keyweave.runtime

import android.view.KeyEvent
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.axisKey
import com.knj.keyweave.ui.UiLearnedInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidChordCaptureTest {
    private val keyboard = DeviceIdentity("keyboard", "Keyboard", Transport.HID)
    private val other = DeviceIdentity("other", "Other keyboard", Transport.HID)
    private val ctrl = InputControl.Key(KeyEvent.KEYCODE_CTRL_LEFT, 29)
    private val z = InputControl.Key(KeyEvent.KEYCODE_Z, 44)
    private val prefix = UiLearnedInput(keyboard, ctrl)
    private val trigger = UiLearnedInput(keyboard, z)
    private val firstPress = RuleRouter.Input("hid:1", ctrl)
    private val secondPress = RuleRouter.Input("hid:1", z)

    @Test fun completesOnlyWithTwoDistinctKeysFromOneConnection() {
        val progress = mutableListOf<UiLearnedInput?>()
        val capture = HidChordCapture(progress::add)
        val tourBox = DeviceIdentity("tourbox", "TourBox", Transport.TOURBOX_USB)

        assertTrue(capture.accepts(keyboard, ctrl))
        assertFalse(capture.accepts(keyboard, axisKey(8, true)))
        assertFalse(capture.accepts(tourBox, InputControl.TourBox(1)))
        assertNull(capture.down(firstPress, 1, prefix))
        assertFalse(capture.accepts(other, z))
        assertNull(capture.down(secondPress.copy(connection = "hid:2"), 2, trigger))
        assertNull(capture.down(firstPress.copy(control = ctrl.copy(scanCode = 0)), 3, prefix))
        capture.up(firstPress, 1)
        assertEquals(trigger.copy(prefix = ctrl), capture.down(secondPress, 4, trigger))
        assertEquals(listOf(prefix, prefix), progress)
    }

    @Test fun releasedOrDisconnectedPrefixCannotArmTheNextKey() {
        val progress = mutableListOf<UiLearnedInput?>()
        val capture = HidChordCapture(progress::add)

        capture.down(firstPress, 1, prefix)
        capture.up(firstPress, 1)
        assertNull(capture.down(secondPress, 2, trigger))
        capture.disconnect("hid:1")
        assertNull(capture.down(firstPress, 3, prefix))
        assertEquals(listOf(prefix, null, trigger, null, prefix), progress)
    }
}
