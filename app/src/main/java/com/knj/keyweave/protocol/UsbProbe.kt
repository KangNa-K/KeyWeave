package com.knj.keyweave.protocol

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.UUID

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Main-thread registry. Closing a probe may leave requestWait running until its timeout.
private val readers = mutableMapOf<String, Mutex>()

private suspend fun withUsbReader(path: String, read: suspend () -> Unit) {
    val lock = readers.getOrPut(path) { Mutex() }
    try {
        lock.withLock { withContext(Dispatchers.IO) { read() } }
    } finally {
        if (!lock.isLocked) readers.remove(path, lock)
    }
}

/** Android exposes no USB path on DeviceIdentity,
 * so even a unique VID/PID match cannot prove physical identity across Bluetooth and USB.
 * The system can hide boot HID interfaces entirely. Never switch configurations or alternate settings.
 */
internal fun probeUsb(
    context: Context, device: DeviceIdentity, report: (String) -> Unit,
    onButton: ((Int, Boolean) -> Unit)? = null,
    onEnd: () -> Unit = {},
    requestAccess: Boolean = true,
): Closeable {
    val app = context.applicationContext
    val scope = CoroutineScope(Dispatchers.Main)
    scope.launch {
        try {
            check(app.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)) { "系统不支持 USB 主机模式" }
            val manager = checkNotNull(app.getSystemService(UsbManager::class.java)) { "USB 服务不可用" }
            val selected = selectedUsb(app, manager, device)
            val interfaces = selected.hidInterfaces()
            check(interfaces.isNotEmpty()) { "系统未公开默认设置下的 HID 接口，键鼠接口可能受保护" }
            report("USB · %04X:%04X · %d 个 HID 接口".format(device.vendorId, device.productId, interfaces.size))
            ensureActive()
            val action = "${app.packageName}.USB_PROBE.${UUID.randomUUID()}"
            val permission = CompletableDeferred<Unit>()
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    when (intent.action) {
                        action -> permission.complete(Unit)
                        UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                            @Suppress("DEPRECATION")
                            val removed = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                            if (removed?.deviceName == selected.deviceName && scope.isActive) {
                                scope.cancel()
                                report("USB · 设备已拔出")
                            }
                        }
                    }
                }
            }
            val filter = IntentFilter(action).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            try {
                if (!manager.hasPermission(selected)) {
                    check(requestAccess) { "请在校准面板重新授权 USB" }
                    // Immutable broadcast is only a wake-up signal. Recheck the actual grant below.
                    val pending = PendingIntent.getBroadcast(
                        app, 0, Intent(action).setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE,
                    )
                    try {
                        report("USB · 等待系统授权")
                        ensureActive()
                        manager.requestPermission(selected, pending)
                        permission.await()
                    } finally {
                        pending.cancel()
                    }
                }
                check(selectedUsb(app, manager, device).deviceName == selected.deviceName) { "设备已变化，请重新检测" }
                check(manager.hasPermission(selected)) { "未获得 USB 授权" }
                withUsbReader(selected.deviceName) {
                    val connection = checkNotNull(manager.openDevice(selected)) { "无法打开 USB 设备" }
                    try {
                        readUsbInterfaces(connection, interfaces, onButton) { line ->
                            withContext(Dispatchers.Main) { report("USB · $line") }
                        }
                    } finally {
                        connection.close()
                    }
                }
            } finally {
                app.unregisterReceiver(receiver)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ensureActive()
            val prefix = if (onButton == null) "" else "直读已停止 · "
            report("USB · $prefix${failure.message ?: failure.javaClass.simpleName}")
        } finally {
            onEnd()
        }
    }
    return Closeable { scope.cancel() }
}

internal fun usbMatches(device: DeviceIdentity, vendor: Int, product: Int): Boolean =
    device.transport == Transport.HID && device.id.isNotBlank() && vendor in 1..65535 &&
        product in 0..65535 && device.vendorId == vendor && device.productId == product

private fun selectedUsb(context: Context, manager: UsbManager, device: DeviceIdentity): UsbDevice {
    check(usbMatches(device, device.vendorId, device.productId)) { "请选择具有有效 VID/PID 的外接 HID" }
    val inputs = checkNotNull(context.getSystemService(InputManager::class.java)) { "输入服务不可用" }
    val online = inputs.inputDeviceIds.asSequence().mapNotNull { inputs.getInputDevice(it) }.count {
        it.isExternal && !it.isVirtual && it.descriptor == device.id && usbMatches(device, it.vendorId, it.productId)
    }
    check(online == 1) { "所选外接 HID 已离线或存在重复标识" }
    val matches = manager.deviceList.values.filter { usbMatches(device, it.vendorId, it.productId) }
    check(matches.isNotEmpty()) { "未发现匹配的 USB 设备，可能为蓝牙连接或系统隐藏的 HID" }
    return checkNotNull(matches.singleOrNull()) { "多个 USB 设备具有相同 VID/PID，无法确认所选设备" }
}

private fun UsbDevice.hidInterfaces(): List<UsbInterface> {
    check(configurationCount == 1) { "多配置 USB 设备无法确定活动配置" }
    return List(interfaceCount) { getInterface(it) }.filter {
        it.interfaceClass == UsbConstants.USB_CLASS_HID && it.alternateSetting == 0
    }
}
