package com.knj.keyweave.runtime

import android.content.Context
import android.hardware.BatteryState
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.DeviceBattery
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.isMicro
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

internal class HidDevices(context: Context, private val onLost: (String) -> Unit) {
    data class Entry(val runtimeId: Int, val identity: DeviceIdentity)
    private val manager = context.getSystemService(InputManager::class.java)
    private val mutableEntries = MutableStateFlow<List<Entry>>(emptyList())
    val entries = mutableEntries.asStateFlow()
    private val mutableBatteryRefreshSignal = MutableStateFlow(0L)
    val batteryRefreshSignal = mutableBatteryRefreshSignal.asStateFlow()
    private var externalEntries: List<Entry> = emptyList()
    private val confirmations = MutableStateFlow<Map<String, Int>>(emptyMap())
    val confirmedDevices = confirmations.asStateFlow()
    private val listener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = refreshAndSignalBatteryChange()
        override fun onInputDeviceRemoved(deviceId: Int) = refreshAndSignalBatteryChange()
        override fun onInputDeviceChanged(deviceId: Int) = refreshAndSignalBatteryChange()
    }

    init {
        manager.registerInputDeviceListener(listener, Handler(Looper.getMainLooper()))
        refresh()
    }

    fun connectedFor(device: InputDevice): Entry? = entries.value.firstOrNull { it.runtimeId == device.id }
        ?: asEntry(device)

    fun setExternalEntries(next: List<Entry>) {
        externalEntries = next.distinctBy { it.identity.id }
        refreshAndSignalBatteryChange()
    }

    fun setExternalDevices(devices: List<DeviceIdentity>) {
        val connectedIds = devices.mapTo(mutableSetOf()) { it.id }
        externalRuntimeIds.keys.retainAll(connectedIds)
        setExternalEntries(devices.map { identity ->
            Entry(externalRuntimeId(identity.id), identity)
        })
    }

    fun confirm(entry: Entry) {
        if (entry in entries.value && needsConfirmation(entry.identity.id)) {
            val previous = confirmations.value[entry.identity.id]
            confirmations.value += entry.identity.id to entry.runtimeId
            if (previous != null && previous != entry.runtimeId) onLost(connection(previous))
        }
    }

    fun permitted(entry: Entry): Boolean = !isAmbiguous(entry.identity.id) ||
        confirmations.value[entry.identity.id] == entry.runtimeId

    fun deviceBattery(entry: Entry): DeviceBattery? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || entry.runtimeId < 0 || !permitted(entry)) return null
        return runCatching {
            val device = manager.getInputDevice(entry.runtimeId)?.takeIf { asEntry(it) == entry } ?: return null
            device.batteryState.toDeviceBattery()
        }.getOrNull()
    }

    fun needsConfirmation(id: String): Boolean = isAmbiguous(id) && id !in confirmations.value

    private fun isAmbiguous(id: String): Boolean {
        return isAmbiguousHidIdentity(entries.value, id)
    }

    private fun refresh() {
        val physical = manager.inputDeviceIds.asSequence()
            .mapNotNull { id -> manager.getInputDevice(id)?.let(::asEntry) }
            .filter { candidate -> externalEntries.none { it.identity.id == candidate.identity.id } }
            .toList()
        val current = physical + externalEntries
        val previous = entries.value
        mutableEntries.value = current
        confirmations.value = confirmations.value.filter { (id, runtimeId) -> current.any { it.runtimeId == runtimeId && it.identity.id == id } }
        previous.forEach { old ->
            val left = current.none { it == old }
            val becameAmbiguous = previous.count { it.identity.id == old.identity.id } == 1 && isAmbiguous(old.identity.id)
            if (left || becameAmbiguous) onLost(connection(old.runtimeId))
        }
    }

    private fun refreshAndSignalBatteryChange() {
        refresh()
        mutableBatteryRefreshSignal.value++
    }

    private fun asEntry(device: InputDevice): Entry? {
        if (device.isVirtual || !device.isExternal || device.descriptor.isBlank() ||
            !isHidDeviceSource(device.sources)) return null
        return Entry(device.id, DeviceIdentity(device.descriptor, device.name, Transport.HID, device.vendorId, device.productId))
    }

    private fun externalRuntimeId(id: String): Int = externalRuntimeIds.getOrPut(id) {
        nextExternalRuntimeId--
    }

    companion object {
        fun connection(id: Int) = "hid:$id"
    }

    private val externalRuntimeIds = mutableMapOf<String, Int>()
    private var nextExternalRuntimeId = -1

}

@androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
internal fun BatteryState.toDeviceBattery(): DeviceBattery? {
    // Android can expose a synthesized HID battery with isPresent=true while
    // capacity is -0.01 when the device has no readable Battery Strength field.
    if (!isPresent) return null
    val capacity = capacity
    if (!capacity.isFinite() || capacity !in 0f..1f) return null
    val chargeState = when (status) {
        BatteryState.STATUS_CHARGING -> DeviceBattery.ChargeState.CHARGING
        BatteryState.STATUS_DISCHARGING -> DeviceBattery.ChargeState.DISCHARGING
        BatteryState.STATUS_NOT_CHARGING -> DeviceBattery.ChargeState.NOT_CHARGING
        BatteryState.STATUS_FULL -> DeviceBattery.ChargeState.FULL
        else -> null
    }
    return DeviceBattery((capacity * 100).roundToInt(), chargeState)
}

internal fun isAmbiguousHidIdentity(entries: List<HidDevices.Entry>, id: String): Boolean {
    val matches = entries.filter { it.identity.id == id }
    // 8BitDo Micro exposes D and K as two HID products while retaining the
    // same Bluetooth descriptor. They are alternate modes of one device,
    // so asking the user to confirm one of them blocks battery reads and
    // makes both entries look unavailable.
    return matches.size > 1 && matches.any { !it.identity.isMicro }
}
