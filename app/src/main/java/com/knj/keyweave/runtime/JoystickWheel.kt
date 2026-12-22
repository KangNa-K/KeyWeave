package com.knj.keyweave.runtime

import com.knj.keyweave.model.HidMode
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.hidSlot

/** A fresh gesture starts at rest. Hysteresis keeps drift and sector boundaries stable. */
internal class JoystickWheel(
    private val activationThreshold: Float = .4f,
    private val centerThreshold: Float = .22f,
) {
    private val pointer = WheelPointerTracker(activationThreshold, centerThreshold)
    var selection: WheelSelection = WheelSelection(0, centered = true)
        private set
    var slot: Int? = null
        private set
    var centered = true
        private set

    fun move(x: Float, y: Float, group: Int = selection.group): WheelSelection {
        if (!x.isFinite() || !y.isFinite()) return selection
        selection = pointer.update(x, y, group)
        slot = selection.slot.takeIf { it in 0..7 }
        centered = selection.centered
        return selection
    }

    fun clearSelection() {
        pointer.reset(selection.group)
        selection = WheelSelection(selection.group, centered = true)
        slot = null
        centered = true
    }
}

internal enum class JoystickWheelKey(val x: Float, val y: Float) {
    UP(0f, -1f), DOWN(0f, 1f), LEFT(-1f, 0f), RIGHT(1f, 0f),
    UP_LEFT(-1f, -1f), UP_RIGHT(1f, -1f), DOWN_LEFT(-1f, 1f), DOWN_RIGHT(1f, 1f),
    PREVIOUS_GROUP(0f, 0f), NEXT_GROUP(0f, 0f), CONFIRM(0f, 0f), CANCEL(0f, 0f);

    val isDirection: Boolean get() = x != 0f || y != 0f
}

private fun joystickWheelSlot(slot: Int): JoystickWheelKey? = when (slot) {
    1 -> JoystickWheelKey.UP
    2 -> JoystickWheelKey.DOWN
    3 -> JoystickWheelKey.LEFT
    4 -> JoystickWheelKey.RIGHT
    5, 15 -> JoystickWheelKey.CONFIRM
    6 -> JoystickWheelKey.CANCEL
    9 -> JoystickWheelKey.PREVIOUS_GROUP
    10 -> JoystickWheelKey.NEXT_GROUP
    else -> null
}

private enum class NumericJoystickFamily(private val zeroKeyCode: Int, private val scanDigits: Map<Int, Int>) {
    TOP_ROW(7, mapOf(2 to 1, 3 to 2, 4 to 3, 5 to 4, 7 to 6, 8 to 7, 9 to 8, 10 to 9)),
    KEYPAD(144, mapOf(79 to 1, 80 to 2, 81 to 3, 75 to 4, 77 to 6, 71 to 7, 72 to 8, 73 to 9));

    fun direction(signal: InputControl.Key): JoystickWheelKey? {
        // Physical keypad scans remain stable when NumLock changes Android navigation keycodes.
        val digit = if (signal.scanCode > 0) scanDigits[signal.scanCode] else signal.keyCode - zeroKeyCode
        return when (digit) {
            8 -> JoystickWheelKey.UP
            2 -> JoystickWheelKey.DOWN
            4 -> JoystickWheelKey.LEFT
            6 -> JoystickWheelKey.RIGHT
            7 -> JoystickWheelKey.UP_LEFT
            9 -> JoystickWheelKey.UP_RIGHT
            1 -> JoystickWheelKey.DOWN_LEFT
            3 -> JoystickWheelKey.DOWN_RIGHT
            else -> null
        }
    }
}

internal fun joystickWheelKey(signal: InputControl.Key, settings: HidSettings, gamepad: Boolean): JoystickWheelKey? {
    val binding = settings.bindings.firstOrNull {
        if (it.signal.scanCode > 0) it.signal.scanCode == signal.scanCode else it.signal.keyCode == signal.keyCode
    }
    if (binding != null) return joystickWheelSlot(binding.slot)
    if (settings.mode == HidMode.USB_BUTTONS) {
        val slot = signal.keyCode.hidSlot()
        if (slot != null) return joystickWheelSlot(slot)
    }
    val family = NumericJoystickFamily.entries.firstOrNull { family ->
        (1..4).all { slot ->
            val cardinal = settings.bindings.singleOrNull { it.slot == slot }
            cardinal != null && family.direction(cardinal.signal) == joystickWheelSlot(slot)
        }
    }
    family?.direction(signal)?.let { return it }
    if (!gamepad) return null
    // Android DPAD_*, BUTTON_A/B, BUTTON_L1/R1 and BUTTON_THUMBL.
    return when (signal.keyCode) {
        19 -> JoystickWheelKey.UP
        20 -> JoystickWheelKey.DOWN
        21 -> JoystickWheelKey.LEFT
        22 -> JoystickWheelKey.RIGHT
        96, 106 -> JoystickWheelKey.CONFIRM
        97 -> JoystickWheelKey.CANCEL
        102 -> JoystickWheelKey.PREVIOUS_GROUP
        103 -> JoystickWheelKey.NEXT_GROUP
        else -> null
    }
}
