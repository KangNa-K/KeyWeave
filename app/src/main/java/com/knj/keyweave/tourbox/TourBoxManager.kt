package com.knj.keyweave.tourbox

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.DeviceBattery
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.Transport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class TourBoxStatus(
    val text: String,
    val connected: Boolean,
    val usbCandidates: List<String> = emptyList(),
    val device: DeviceIdentity? = null,
    val bleCandidates: List<String> = emptyList(),
    val hapticWriteFailed: Boolean = false,
    val connecting: Boolean = false,
    val bleDiagnostics: TourBoxBleDiagnostics? = null,
)

data class TourBoxPress(
    val deviceId: String,
    val control: InputControl.TourBox,
    val prefix: InputControl.TourBox?,
    val sequence: Long,
)

/** Owns one TourBox connection. Status changes and input callbacks run on the main thread. */
class TourBoxManager(
    context: Context,
    private val onInput: (DeviceIdentity, InputControl.TourBox, Boolean, Long) -> Unit,
    private val onDisconnect: (String) -> Unit,
    haptics: () -> Map<TourBoxWheel, TourBoxHapticSetting>,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val idleStatus = TourBoxStatus("未连接 TourBox", connected = false)
    private val mutableStatus = MutableStateFlow(idleStatus)
    val status: StateFlow<TourBoxStatus> = mutableStatus.asStateFlow()
    private val mutablePressedControls = MutableStateFlow<Set<InputControl.TourBox>>(emptySet())
    val pressedControls: StateFlow<Set<InputControl.TourBox>> = mutablePressedControls.asStateFlow()
    private val mutableLatestPress = MutableStateFlow<TourBoxPress?>(null)
    val latestPress: StateFlow<TourBoxPress?> = mutableLatestPress.asStateFlow()
    private var pressSequence = 0L

    private var activeTransport: Transport? = null
    private var deliveringCallbacks = false
    private var closed = false
    private var batteryListener: ((String, DeviceBattery?) -> Unit)? = null

    private val usb = TourBoxUsbController(
        context,
        haptics = haptics,
        onStatus = { publish(Transport.TOURBOX_USB, it) },
        onInput = { events, time -> receive(Transport.TOURBOX_USB, events, time) },
    )
    private val ble = TourBoxBleController(
        context,
        haptics = haptics,
        onStatus = { publish(Transport.TOURBOX_BLE, it) },
        onInput = { events, time -> receive(Transport.TOURBOX_BLE, events, time) },
        onBattery = { device, battery -> batteryListener?.invoke(device.id, battery) },
    )

    fun connectUsb() = command {
        selectTransport(Transport.TOURBOX_USB)
        usb.connect()
    }

    /** Pass an entry from [TourBoxStatus.usbCandidates] verbatim. This may ask for USB access. */
    fun confirmUsb(name: String) = command {
        if (activeTransport == Transport.TOURBOX_USB) usb.confirm(name)
    }

    fun connectBle() = command {
        selectTransport(Transport.TOURBOX_BLE)
        ble.connect()
    }

    /** Pass an entry from [TourBoxStatus.bleCandidates] verbatim to connect to that device. */
    fun confirmBle(name: String) = command {
        if (activeTransport == Transport.TOURBOX_BLE) ble.confirm(name)
    }

    fun cancelConnection() = command {
        if (!mutableStatus.value.connected) stopCurrent()
    }

    fun disconnect() = command { stopCurrent() }

    fun onHapticsChanged() = command { ble.applyHaptics() }

    fun setBatteryListener(listener: (String, DeviceBattery?) -> Unit) {
        batteryListener = listener
    }

    fun refreshBattery() = command { ble.readBattery() }

    fun startLearning(deviceId: String?) = command {
        val device = mutableStatus.value.device ?: return@command
        if (device.transport == Transport.TOURBOX_BLE &&
            (deviceId == null || deviceId == device.id || deviceId == TourBoxDeviceIdentity.BLE_ID)) {
            ble.startLearning()
        }
    }

    fun finishLearning(result: String) = command { ble.finishLearning(result) }

    /** Forget edges that may have been left behind when a transport lost its release event. */
    fun resetPressedControls() = command {
        mutablePressedControls.value = emptySet()
        mutableLatestPress.value = null
    }

    /** Permanently releases receivers, connection attempts and any live connection. */
    fun close() = command {
        closed = true
        activeTransport = null
        usb.close()
        ble.close()
        updateStatus(idleStatus)
    }

    private fun selectTransport(transport: Transport) {
        if (activeTransport == transport) return
        stopCurrent()
        activeTransport = transport
    }

    private fun stopCurrent() {
        val previousTransport = activeTransport
        activeTransport = null
        when (previousTransport) {
            Transport.TOURBOX_USB -> usb.disconnect()
            Transport.TOURBOX_BLE -> ble.disconnect()
            else -> Unit
        }
        updateStatus(idleStatus)
    }

    private fun publish(transport: Transport, status: TourBoxStatus) {
        if (activeTransport == transport) updateStatus(status)
    }

    private fun updateStatus(status: TourBoxStatus) = deliver {
        val previous = mutableStatus.value.device
        mutableStatus.value = status
        if (previous?.id != status.device?.id || !status.connected) {
            mutablePressedControls.value = emptySet()
            mutableLatestPress.value = null
        }
        if (previous != null && previous.id != status.device?.id) onDisconnect(previous.id)
    }

    private fun receive(transport: Transport, events: List<TourBoxControlEvent>, receivedAt: Long) {
        val device = mutableStatus.value.device?.takeIf { it.transport == transport } ?: return
        deliver {
            for ((control, pressed) in events) {
                // The code is the raw binding byte, also used by legacy migration.
                val input = InputControl.TourBox(control.code, control.rotary)
                val held = mutablePressedControls.value
                if (pressed && input !in held) {
                    val prefix = held.lastOrNull { !it.rotary }
                    mutableLatestPress.value = TourBoxPress(device.id, input, prefix, ++pressSequence)
                }
                mutablePressedControls.value = if (pressed) held + input else held - input
                onInput(device, input, pressed, receivedAt)
            }
        }
    }

    private inline fun deliver(action: () -> Unit) {
        deliveringCallbacks = true
        try {
            action()
        } finally {
            deliveringCallbacks = false
        }
    }

    private fun command(action: () -> Unit) {
        if (Looper.myLooper() == mainHandler.looper && !deliveringCallbacks) {
            if (!closed) action()
        } else {
            // A callback may request disconnection. Deliver the complete packet, including
            // both edges of any rotary step, before processing that request.
            mainHandler.post { if (!closed) action() }
        }
    }
}
