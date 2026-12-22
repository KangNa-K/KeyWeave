package com.knj.keyweave.protocol

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic as Characteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import com.knj.keyweave.runtime.isHardwareKeySource
import java.io.Closeable
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Pass a resumed Activity for passive notification detection, applicationContext for reads only. */
internal fun probeBle(context: Context, device: DeviceIdentity, report: (String) -> Unit): Closeable =
    BleProbe(context.applicationContext, context as? LifecycleOwner, report).apply { start(device) }

// Custom 128-bit services and the 16-bit vendor-specific service range. Exclude adopted HID/GAP/GATT.
private fun UUID.isVendorCandidate(): Boolean {
    val text = toString()
    if (!text.endsWith("-0000-1000-8000-00805f9b34fb")) return true
    return text.take(8).toLong(16) in 0xff00L..0xfffeL
}

@SuppressLint("MissingPermission") // Permission acquisition belongs to MainActivity. Handle revocation below.
private class BleProbe(
    private val app: Context,
    private var owner: LifecycleOwner?,
    private var reporter: ((String) -> Unit)?,
) : BluetoothGattCallback(), Closeable, DefaultLifecycleObserver {
    private val main = Handler(Looper.getMainLooper())
    private val closed = AtomicBoolean()
    private var client: BluetoothGatt? = null
    private val reads = ArrayDeque<Characteristic>()
    private var pending: Characteristic? = null
    private val listening = mutableSetOf<Characteristic>()
    private val observed = mutableSetOf<Characteristic>()
    private var successfulReads = 0
    private var discovering = false
    private val readTimeout = Runnable { finish("BLE 检测超时，成功读取 $successfulReads 项") }

    fun start(device: DeviceIdentity) = dispatch {
        val lifecycle = owner?.lifecycle
        if (lifecycle != null && !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            return@dispatch finish("请在前台启动 BLE 检测")
        }
        lifecycle?.addObserver(this)
        val inputs = app.getSystemService(InputManager::class.java)
            ?: return@dispatch finish("无法获取系统输入设备列表")
        val selected = inputs.inputDeviceIds.asSequence().mapNotNull { inputs.getInputDevice(it) }.singleOrNull {
            it.isExternal && !it.isVirtual && isHardwareKeySource(it.sources) && it.name == device.name
        }
        if (device.transport != Transport.HID || device.id.isBlank() || device.name.isBlank() ||
            selected == null || selected.descriptor != device.id || selected.vendorId != device.vendorId ||
            selected.productId != device.productId
        ) return@dispatch finish("无法唯一确认所选外接 HID，请检查连接及同名设备")

        val manager = app.getSystemService(BluetoothManager::class.java)
            ?: return@dispatch finish("系统未提供蓝牙服务")
        val adapter = manager.adapter ?: return@dispatch finish("系统未提供蓝牙适配器")
        if (!adapter.isEnabled) return@dispatch finish("蓝牙未开启")
        // InputDevice.descriptor is opaque. Never fall back to the first paired device.
        val peer = adapter.bondedDevices.singleOrNull { it.name == device.name }
            ?: return@dispatch finish("无法按名称唯一匹配已配对的蓝牙设备")
        if (peer !in manager.getConnectedDevices(BluetoothProfile.GATT)) {
            return@dispatch finish("系统未列出同名设备的 GATT 连接，无法检测 BLE 能力")
        }
        client = peer.connectGatt(app, false, this, BluetoothDevice.TRANSPORT_LE)
        if (client == null) return@dispatch finish("无法创建 GATT 连接")
        main.postDelayed(readTimeout, 25_000L)
        report("已按名称匹配 ${device.name}，正在检测 BLE 服务")
    }

    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) = dispatch(gatt) {
        if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
            finish("GATT 连接结束，状态码 $status")
        } else if (newState == BluetoothProfile.STATE_CONNECTED && !discovering) {
            discovering = true
            if (!gatt.discoverServices()) finish("无法启动 GATT 服务发现")
        }
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = dispatch(gatt) {
        if (status != BluetoothGatt.GATT_SUCCESS) return@dispatch finish("服务发现失败，状态码 $status")
        val services = gatt.services.filter { it.uuid.isVendorCandidate() }
        if (services.isEmpty()) return@dispatch finish("系统未公开可识别的厂商 GATT 服务")
        for (service in services) {
            report("疑似厂商服务 ${service.uuid}")
            for (item in service.characteristics) {
                if (closed.get()) return@dispatch
                val capabilities = mutableListOf<String>()
                if (item.properties and Characteristic.PROPERTY_READ != 0) {
                    reads.addLast(item)
                    capabilities.add("可读")
                }
                val notify = item.properties and Characteristic.PROPERTY_NOTIFY != 0
                val indicate = item.properties and Characteristic.PROPERTY_INDICATE != 0
                if (notify) capabilities.add("通知")
                if (indicate) capabilities.add("指示")
                if (capabilities.isEmpty()) continue
                // Only register locally. Writing the remote CCCD would change peripheral state.
                if (owner != null && (notify || indicate) && gatt.setCharacteristicNotification(item, true)) {
                    listening.add(item)
                }
                report("${item.uuid} 声明支持${capabilities.joinToString("、")}")
            }
        }
        readNext(gatt)
    }

    private fun readNext(gatt: BluetoothGatt) {
        while (!closed.get() && reads.isNotEmpty()) {
            val item = reads.removeFirst()
            pending = item
            if (gatt.readCharacteristic(item)) return
            pending = null
            report("${item.uuid} 无法启动读取")
        }
        if (closed.get()) return
        if (listening.isEmpty()) return finish("BLE 检测结束，成功读取 $successfulReads 项，未开启本地监听")
        main.removeCallbacks(readTimeout)
        main.postDelayed({ finish("检测结束，成功读取 $successfulReads 项，收到 ${observed.size} 项推送") }, 8_000L)
        report("正在被动监听 ${listening.size} 项，请在 8 秒内操作设备。仅能接收设备已开启的推送")
    }

    override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: Characteristic, value: ByteArray, status: Int) =
        readResult(gatt, characteristic, value.size, status)

    @Deprecated("Android 12 and earlier")
    @Suppress("DEPRECATION")
    override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: Characteristic, status: Int) {
        if (Build.VERSION.SDK_INT < 33) readResult(gatt, characteristic, characteristic.value?.size ?: 0, status)
    }

    private fun readResult(gatt: BluetoothGatt, item: Characteristic, size: Int, status: Int) = dispatch(gatt) {
        if (pending !== item) return@dispatch
        pending = null
        if (status == BluetoothGatt.GATT_SUCCESS) {
            successfulReads++
            report("${item.uuid} 读取成功，$size 字节")
        } else report("${item.uuid} 读取失败，状态码 $status")
        readNext(gatt)
    }

    override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: Characteristic, value: ByteArray) =
        notification(gatt, characteristic, value.size)

    @Deprecated("Android 12 and earlier")
    @Suppress("DEPRECATION")
    override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: Characteristic) {
        if (Build.VERSION.SDK_INT < 33) notification(gatt, characteristic, characteristic.value?.size ?: 0)
    }

    private fun notification(gatt: BluetoothGatt, item: Characteristic, size: Int) = dispatch(gatt) {
        if (item in listening && observed.add(item)) report("${item.uuid} 收到推送，$size 字节")
    }

    private fun dispatch(source: BluetoothGatt? = null, action: () -> Unit) {
        main.post {
            if (closed.get() || source != null && source !== client) return@post
            try {
                action()
            } catch (_: SecurityException) {
                finish("缺少蓝牙连接权限或系统限制了 GATT 访问")
            } catch (error: RuntimeException) {
                finish("BLE 检测失败，${error.javaClass.simpleName}")
            }
        }
    }

    private fun report(message: String) {
        if (!closed.get()) reporter?.invoke(message)
    }

    private fun finish(message: String) {
        val callback = reporter
        if (closed.compareAndSet(false, true)) {
            release()
            callback?.invoke(message)
        }
    }

    override fun onPause(owner: LifecycleOwner) = close()

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        if (Looper.myLooper() == Looper.getMainLooper()) release() else main.post { release() }
    }

    private fun release() {
        main.removeCallbacksAndMessages(null)
        owner?.lifecycle?.removeObserver(this)
        owner = null
        reporter = null
        pending = null
        reads.clear()
        client?.let { gatt ->
            listening.forEach { runCatching { gatt.setCharacteristicNotification(it, false) } }
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
        client = null
        listening.clear()
        observed.clear()
    }
}
