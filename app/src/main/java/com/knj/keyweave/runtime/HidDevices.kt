package com.knj.keyweave.runtime

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class HidDevices(context: Context, private val onLost: (String) -> Unit) {
    data class Entry(val runtimeId: Int, val identity: DeviceIdentity)
    private val manager = context.getSystemService(InputManager::class.java)
    private val mutableEntries = MutableStateFlow<List<Entry>>(emptyList())
    val entries = mutableEntries.asStateFlow()
    private val confirmations = MutableStateFlow<Map<String, Int>>(emptyMap())
    val confirmedDevices = confirmations.asStateFlow()
    private val listener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = refresh()
        override fun onInputDeviceRemoved(deviceId: Int) = refresh()
        override fun onInputDeviceChanged(deviceId: Int) = refresh()
    }

    init {
        manager.registerInputDeviceListener(listener, Handler(Looper.getMainLooper()))
        refresh()
    }

    fun connectedFor(device: InputDevice): Entry? = entries.value.firstOrNull { it.runtimeId == device.id }
        ?: asEntry(device)

    fun confirm(entry: Entry) {
        if (needsConfirmation(entry.identity.id)) {
            val previous = confirmations.value[entry.identity.id]
            confirmations.value += entry.identity.id to entry.runtimeId
            if (previous != null && previous != entry.runtimeId) onLost(connection(previous))
        }
    }

    fun permitted(entry: Entry): Boolean = !isAmbiguous(entry.identity.id) ||
        confirmations.value[entry.identity.id] == entry.runtimeId

    fun needsConfirmation(id: String): Boolean = isAmbiguous(id) && id !in confirmations.value

    private fun isAmbiguous(id: String): Boolean = entries.value.count { it.identity.id == id } > 1

    private fun refresh() {
        val current = manager.inputDeviceIds.asSequence().mapNotNull { id -> manager.getInputDevice(id)?.let(::asEntry) }.toList()
        val previous = entries.value
        mutableEntries.value = current
        confirmations.value = confirmations.value.filter { (id, runtimeId) -> current.any { it.runtimeId == runtimeId && it.identity.id == id } }
        previous.forEach { old ->
            val left = current.none { it == old }
            val becameAmbiguous = previous.count { it.identity.id == old.identity.id } == 1 && isAmbiguous(old.identity.id)
            if (left || becameAmbiguous) onLost(connection(old.runtimeId))
        }
    }

    private fun asEntry(device: InputDevice): Entry? {
        if (device.isVirtual || !device.isExternal || device.descriptor.isBlank() ||
            !isHidDeviceSource(device.sources)) return null
        return Entry(device.id, DeviceIdentity(device.descriptor, device.name, Transport.HID, device.vendorId, device.productId))
    }

    companion object {
        fun connection(id: Int) = "hid:$id"
    }
}
