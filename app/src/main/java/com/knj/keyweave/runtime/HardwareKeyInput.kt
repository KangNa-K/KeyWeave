package com.knj.keyweave.runtime

import com.knj.keyweave.model.hidAxis
import com.knj.keyweave.model.hidSlot
import com.knj.keyweave.model.hidStickSlot
import com.knj.keyweave.model.hidScan
import android.view.InputDevice
import android.view.KeyEvent

internal fun isGamepadKeySource(source: Int): Boolean =
    (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
        (source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD ||
        (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

internal fun isHardwareKeySource(source: Int): Boolean =
    (source and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD || isGamepadKeySource(source) ||
        (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

internal fun isHidDeviceSource(source: Int): Boolean = isHardwareKeySource(source) ||
    source and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE ||
    source and InputDevice.SOURCE_ROTARY_ENCODER == InputDevice.SOURCE_ROTARY_ENCODER

// Linux EV_KEY codes occupy 0..KEY_MAX. Reserve a separate range from Android and TourBox key codes.
private const val GAMEPAD_SCAN_CODE_BASE = 0x2000
private const val MAX_LINUX_KEY_CODE = 0x2ff

internal fun hardwareKeyCode(keyCode: Int, scanCode: Int, deviceSources: Int): Int =
    if (keyCode == KeyEvent.KEYCODE_UNKNOWN && scanCode in 1..MAX_LINUX_KEY_CODE &&
        isGamepadKeySource(deviceSources)
    ) GAMEPAD_SCAN_CODE_BASE + scanCode else keyCode

internal fun gamepadScanCode(keyCode: Int): Int? =
    (keyCode - GAMEPAD_SCAN_CODE_BASE).takeIf { it in 1..MAX_LINUX_KEY_CODE }

internal fun isPhysicalKeyCode(keyCode: Int): Boolean = keyCode in 1..1024 || gamepadScanCode(keyCode) != null ||
    keyCode.hidAxis() != null || keyCode.hidStickSlot() != null || keyCode.hidSlot() != null || keyCode.hidScan() != null
