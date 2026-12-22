package com.knj.keyweave.tourbox

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Intent
import android.os.Build
import android.util.Log

internal object TourBoxBleLink {
    fun pairingError(detail: String) =
        "TourBox 蓝牙认证未完成（$detail），已暂停自动重连。请让设备进入配对模式后重新搜索。若仍提示 PIN 错误，请先在系统蓝牙中取消此设备的配对。"

    // Connection callbacks carry HCI reasons. ATT status 6 means request not supported.
    fun authenticationFailed(status: Int, connection: Boolean): Boolean =
        if (connection) status == 0x05 || status == 0x06
        else status == BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION ||
            status == BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION

    @Suppress("DEPRECATION")
    fun bondDevice(intent: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    // HID can already own the BLE link, in which case there may be no advertisements.
    @SuppressLint("MissingPermission")
    fun knownDevices(manager: BluetoothManager, selectedAddress: String? = null): List<BluetoothDevice> {
        val connected = try {
            manager.getConnectedDevices(BluetoothProfile.GATT)
        } catch (error: IllegalStateException) {
            Log.w("TourBoxBle", "Cannot list connected devices", error)
            emptyList()
        }
        val bonded = manager.adapter?.bondedDevices.orEmpty()
        return (connected + bonded).distinctBy { it.address }.filter { device ->
            device.address == selectedAddress || TourBoxDeviceIdentity.isTourBox(device.name)
        }
    }
}
