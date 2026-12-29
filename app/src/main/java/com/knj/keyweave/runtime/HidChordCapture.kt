package com.knj.keyweave.runtime

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.isRotation
import com.knj.keyweave.ui.UiLearnedInput

internal class HidChordCapture(private val onPrefix: (UiLearnedInput?) -> Unit) {
    private data class Prefix(val input: RuleRouter.Input, val stamp: Long, val learned: UiLearnedInput)

    private var prefix: Prefix? = null

    fun accepts(device: DeviceIdentity, control: InputControl): Boolean =
        device.transport == Transport.HID && control is InputControl.Key &&
            control.isChordKey() && (prefix == null || prefix?.learned?.device?.id == device.id)

    fun down(input: RuleRouter.Input, stamp: Long, learned: UiLearnedInput): UiLearnedInput? {
        val key = input.normalized()
        val first = prefix
        if (first == null || first.input == key) {
            prefix = Prefix(key, stamp, learned)
            onPrefix(learned)
            return null
        }
        if (first.input.connection != key.connection || first.learned.device.id != learned.device.id) return null
        return learned.copy(prefix = first.learned.control as InputControl.Key)
    }

    fun up(input: RuleRouter.Input, stamp: Long) {
        val first = prefix ?: return
        if (first.input == input.normalized() && first.stamp == stamp) clear()
    }

    fun disconnect(connection: String) {
        if (prefix?.input?.connection == connection) clear()
    }

    private fun clear() {
        prefix = null
        onPrefix(null)
    }
}

internal fun InputControl.Key.isChordKey(): Boolean = isPhysicalKeyCode(keyCode) && !isRotation && scanCode >= 0
