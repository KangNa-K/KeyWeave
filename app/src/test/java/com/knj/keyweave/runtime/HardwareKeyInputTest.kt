package com.knj.keyweave.runtime

import android.view.InputDevice
import android.view.KeyEvent
import com.knj.keyweave.model.ConfigValidation
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.normalized
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareKeyInputTest {
    @Test
    fun unmappedGamepadButtonsUseSeparatePhysicalKeyCodes() {
        val first = hardwareKeyCode(KeyEvent.KEYCODE_UNKNOWN, 0x130, InputDevice.SOURCE_GAMEPAD)
        val second = hardwareKeyCode(KeyEvent.KEYCODE_UNKNOWN, 0x131, InputDevice.SOURCE_GAMEPAD)
        assertEquals(0x130, gamepadScanCode(first))
        assertEquals(0x131, gamepadScanCode(second))
        assertNotEquals(InputControl.Key(first).normalized(), InputControl.Key(second).normalized())
        assertEquals(KeyEvent.KEYCODE_BUTTON_A, hardwareKeyCode(KeyEvent.KEYCODE_BUTTON_A, 0x130, InputDevice.SOURCE_GAMEPAD))
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, hardwareKeyCode(KeyEvent.KEYCODE_UNKNOWN, 0x130, InputDevice.SOURCE_KEYBOARD))
    }

    @Test
    fun unknownJoyConKeyEventsUseTheirScanCodeAsTheGyroButtonCode() {
        val scanCode = 547
        assertTrue(isHardwareKeySource(InputDevice.SOURCE_JOYSTICK))
        val keyCode = hardwareKeyCode(KeyEvent.KEYCODE_UNKNOWN, scanCode, InputDevice.SOURCE_JOYSTICK)

        assertEquals(scanCode, gamepadScanCode(keyCode))
        assertTrue(com.knj.keyweave.model.isGyroButtonKeyCode(keyCode))
    }

    @Test
    fun gamepadScanCodeIsAcceptedOnlyAsPhysicalInput() {
        val physical = hardwareKeyCode(KeyEvent.KEYCODE_UNKNOWN, 0x130, InputDevice.SOURCE_GAMEPAD)
        val device = DeviceIdentity("pad", "Gamepad", Transport.HID)
        val trigger = Trigger(InputControl.Key(physical))
        fun config(output: Int) = MappingConfig(profiles = listOf(
            Profile("default", "Default", listOf(device), listOf(
                Rule("rule", device.id, trigger, action = OutputAction.KeyStroke(listOf(output))),
            )),
        ))
        ConfigValidation.validate(config(KeyEvent.KEYCODE_BUTTON_A))
        assertThrows(IllegalArgumentException::class.java) { ConfigValidation.validate(config(physical)) }
    }
}
