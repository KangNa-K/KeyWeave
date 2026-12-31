package com.knj.keyweave.tourbox

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.BluetoothBatteryLevel
import com.knj.keyweave.model.DeviceBattery
import java.util.UUID

/** BLE discovery, GATT initialization and reconnection. State is confined to the main thread. */
@SuppressLint("MissingPermission") // Checked before scanning or connecting, and handled at the API calls.
internal class TourBoxBleController(
    context: Context,
    private val haptics: () -> Map<TourBoxWheel, TourBoxHapticSetting>,
    private val onStatus: (TourBoxStatus) -> Unit,
    private val onInput: (List<TourBoxControlEvent>, Long) -> Unit,
    private val onBattery: (DeviceIdentity, DeviceBattery?) -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bluetoothManager = appContext.getSystemService(BluetoothManager::class.java)
    private val adapter get() = bluetoothManager?.adapter
    private val powerManager = appContext.getSystemService(PowerManager::class.java)
    private val keyguard = appContext.getSystemService(KeyguardManager::class.java)
    private var diagnostics = TourBoxBleDiagnostics()
    private var reconnectDevice: BleDevice? = null
    private var activeSession: Session? = null
    private var closingGatt: BluetoothGatt? = null
    private var enabled = false
    private var closed = false
    private var reconnectAttempts = 0
    private var screenOn = screenUnlocked()
    private var bluetoothOn = isBluetoothOn()
    private val reconnect = Runnable {
        val device = reconnectDevice ?: return@Runnable
        if (canAutoReconnect()) {
            reconnectAttempts++
            val session = Session(automatic = true)
            activeSession = session
            session.reconnectTo(device)
        }
    }
    private val environmentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (closed) return
            when (intent.action) {
                BluetoothDevice.ACTION_BOND_STATE_CHANGED, ACTION_KEY_MISSING -> {
                    val peer = TourBoxBleLink.bondDevice(intent) ?: return
                    val address = activeSession?.peerAddress ?: reconnectDevice?.address
                    if (peer.address != address) return
                    val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    val keyMissing = intent.action == ACTION_KEY_MISSING
                    diagnostics = diagnostics.copy(bond = if (keyMissing) BluetoothDevice.ERROR else state)
                    if (keyMissing || state == BluetoothDevice.BOND_NONE) {
                        pairingFailed(if (keyMissing) "系统缺少配对密钥" else "系统配对已中断")
                    } else if (state == BluetoothDevice.BOND_BONDED) {
                        activeSession?.resumeAfterBond()
                    }
                }
                else -> refreshEnvironment()
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= 36) addAction(ACTION_KEY_MISSING)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Bluetooth state can be broadcast by the privileged Bluetooth process.
            appContext.registerReceiver(environmentReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            appContext.registerReceiver(environmentReceiver, filter)
        }
    }

    /** Discover candidates for explicit selection. A ready session remembers its device for retries. */
    fun connect() {
        if (closed || activeSession?.isChoosing == false) return
        cancelReconnect()
        endSession()
        enabled = true
        reconnectDevice = null
        diagnostics = TourBoxBleDiagnostics(stage = "搜索设备")
        reconnectAttempts = 0
        val session = Session(automatic = false)
        activeSession = session
        session.startScan()
    }

    fun confirm(name: String) {
        activeSession?.confirm(name)
    }

    fun applyHaptics() {
        activeSession?.applyHaptics()
    }

    fun readBattery() {
        activeSession?.readBattery()
    }

    fun startLearning() {
        activeSession?.startLearning()
    }

    fun finishLearning(result: String) {
        activeSession?.finishLearning(result)
    }

    fun disconnect() {
        enabled = false
        reconnectDevice = null
        cancelReconnect()
        endSession()
    }

    fun close() {
        if (closed) return
        closed = true
        disconnect()
        appContext.unregisterReceiver(environmentReceiver)
    }

    private fun isBluetoothOn(): Boolean = try {
        adapter?.isEnabled == true
    } catch (_: SecurityException) {
        false
    }

    private fun refreshEnvironment() {
        val interactive = screenUnlocked()
        val bluetoothEnabled = isBluetoothOn()
        val becameAvailable = (interactive && !screenOn) || (bluetoothEnabled && !bluetoothOn)
        screenOn = interactive
        bluetoothOn = bluetoothEnabled
        if (!enabled) return
        if (!bluetoothEnabled) {
            cancelReconnect()
            endSession(missingConnectPermissionMessage() ?: "蓝牙已关闭。")
        } else if (!interactive) {
            pauseReconnect()
        } else if (becameAvailable) {
            reconnectAttempts = 0
            scheduleReconnect()
        }
    }

    private fun screenUnlocked(): Boolean = powerManager?.isInteractive == true && keyguard?.isKeyguardLocked == false

    private fun canAutoReconnect(): Boolean = !closed && enabled && activeSession == null && reconnectDevice != null &&
        TourBoxReconnect.delayMillis(reconnectAttempts) != null && screenUnlocked() && missingConnectPermissionMessage() == null &&
        isBluetoothOn() && appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)

    private fun scheduleReconnect() {
        cancelReconnect()
        if (!canAutoReconnect()) return
        val delay = TourBoxReconnect.delayMillis(reconnectAttempts) ?: return
        diagnostics = diagnostics.copy(retrySeconds = delay / 1000)
        mainHandler.postDelayed(reconnect, delay)
        report("将在 ${delay / 1000} 秒后重连 TourBox。")
    }

    private fun cancelReconnect() {
        mainHandler.removeCallbacks(reconnect)
        diagnostics = diagnostics.copy(retrySeconds = null)
    }

    private fun pairingFailed(detail: String) {
        cancelReconnect()
        reconnectDevice = null
        endSession(TourBoxBleLink.pairingError(detail))
    }

    private fun pauseReconnect() {
        cancelReconnect()
        val session = activeSession
        if (reconnectDevice != null && (session == null || session.automatic && !session.isReady)) {
            endSession("解锁屏幕后继续重连 TourBox。")
        }
    }

    private fun endSession(message: String? = null) {
        val session = activeSession
        diagnostics = diagnostics.finishLearning("连接已中断")
        activeSession = null
        session?.dispose()
        if (message != null) {
            diagnostics = diagnostics.copy(
                error = message,
                retrySeconds = null,
                retrying = false,
                retryPaused = reconnectDevice == null || TourBoxReconnect.delayMillis(reconnectAttempts) == null,
            )
            report(message)
        }
    }

    private fun report(
        text: String,
        device: DeviceIdentity? = null,
        hapticWriteFailed: Boolean = false,
        connecting: Boolean = false,
    ) = onStatus(TourBoxStatus(
        text, connected = device != null, device = device, hapticWriteFailed = hapticWriteFailed, connecting = connecting,
        bleDiagnostics = diagnostics,
    ))

    private fun missingConnectPermissionMessage(): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            "请允许应用访问附近的设备，再连接 TourBox。"
        } else null

    private fun missingScanPermissionMessage(): String? {
        missingConnectPermissionMessage()?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (!hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
                return "请允许应用访问附近的设备，再搜索 TourBox。"
            }
        } else if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            return "请授予定位权限，再搜索 TourBox。"
        }
        return null
    }

    private fun hasPermission(permission: String): Boolean =
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private data class BleDevice(val address: String, val name: String) {
        val label get() = "$name · $address"
    }

    private enum class Step { SCANNING, CHOOSING, LINK, SERVICES, WRITING, WRITE_DELAY, SUBSCRIBING, READY, HAPTICS_WRITING }

    private inner class Session(val automatic: Boolean) {
        private var step = Step.SCANNING
        val isReady get() = step == Step.READY
        private val acceptsInput get() = step == Step.READY || step == Step.HAPTICS_WRITING
        val isChoosing get() = step == Step.CHOOSING
        private var device: BleDevice? = null
        private val candidates = linkedMapOf<String, Pair<BleDevice, BluetoothDevice>>()
        private var scanner: BluetoothLeScanner? = null
        private var gatt: BluetoothGatt? = null
        private var pendingBond: (() -> Unit)? = null
        private var waitingForClose: BluetoothDevice? = null
        private var disconnected = false
        private var readySince: Long? = null
        var peerAddress: String? = null
            private set

        private fun progress(stage: String) {
            diagnostics = diagnostics.copy(stage = stage)
            report("$stage…", connecting = true)
        }

        // The system keyboard may start pairing at any point during GATT setup.
        private fun afterBond(peer: BluetoothDevice, action: () -> Unit) {
            val bond = peer.bondState
            diagnostics = diagnostics.copy(bond = bond)
            if (bond == BluetoothDevice.BOND_BONDING) {
                pendingBond = action
                progress("等待系统配对")
                schedule(45_000L) { pairingFailed("等待系统配对超时") }
            } else {
                action()
            }
        }

        fun resumeAfterBond() {
            val action = pendingBond ?: return
            pendingBond = null
            bluetoothCall(action)
        }

        private lateinit var notifyCharacteristic: BluetoothGattCharacteristic
        private lateinit var commandCharacteristic: BluetoothGattCharacteristic
        private lateinit var cccd: BluetoothGattDescriptor
        private lateinit var initializationPackets: List<ByteArray>
        private var initialHaptics = emptyMap<TourBoxWheel, TourBoxHapticSetting>()
        private var appliedHaptics = emptyMap<TourBoxWheel, TourBoxHapticSetting>()
        private var hapticPackets: List<ByteArray> = emptyList()
        private var hapticPacketIndex = 0
        private var requestedHaptics = emptyMap<TourBoxWheel, TourBoxHapticSetting>()
        private var hapticWriteFailed = false
        private var packetIndex = 0
        private var batteryCharacteristic: BluetoothGattCharacteristic? = null
        private val batteryReadings = TourBoxBatteryReadings()
        private var batteryReadOutstanding = false
        private var batteryReadPending = false
        private var hapticsPending = false
        private val stalledBatteryRead = Runnable {
            hapticsPending = false
            if (activeSession === this && batteryReadOutstanding && haptics() != appliedHaptics) {
                fail("TourBox 电量读取未完成，正在恢复蓝牙连接。")
            }
        }

        private val scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = handleScanResult(result)

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach(::handleScanResult)
            }

            override fun onScanFailed(errorCode: Int) = post {
                if (step == Step.SCANNING) finishScan("蓝牙扫描失败（$errorCode）。请稍候重试，或重新开关蓝牙。")
            }
        }

        private val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                mainHandler.post {
                    if (newState == BluetoothProfile.STATE_DISCONNECTED) finishClose(gatt)
                    if (activeSession !== this@Session || this@Session.gatt !== gatt) return@post
                    disconnected = newState == BluetoothProfile.STATE_DISCONNECTED
                    bluetoothCall { handleConnectionState(gatt, status, newState) }
                }
            }

            private fun handleConnectionState(gatt: BluetoothGatt, status: Int, newState: Int) {
                when {
                    TourBoxBleLink.authenticationFailed(status, connection = true) ->
                        pairingFailed("建立连接，状态 $status")
                    status != BluetoothGatt.GATT_SUCCESS ->
                        fail("TourBox 蓝牙连接异常（$status）。请检查设备电源后重试。")
                    newState == BluetoothProfile.STATE_DISCONNECTED ->
                        fail("TourBox 已断开。请确认设备已开机，再重新连接。")
                    newState == BluetoothProfile.STATE_CONNECTED && step == Step.LINK ->
                        afterBond(gatt.device) { discoverServices(gatt) }
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = postGatt(gatt) {
                if (step != Step.SERVICES) return@postGatt
                if (TourBoxBleLink.authenticationFailed(status, connection = false)) {
                    pairingFailed("读取蓝牙服务，状态 $status")
                    return@postGatt
                }
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    fail("读取 TourBox 蓝牙服务失败（$status）。请重启设备后重试。")
                } else {
                    afterBond(gatt.device) { prepareInitialization(gatt) }
                }
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) = postGatt(gatt) {
                if (characteristic.uuid != COMMAND_UUID) return@postGatt
                if (TourBoxBleLink.authenticationFailed(status, connection = false)) {
                    pairingFailed("写入设备命令，状态 $status")
                    return@postGatt
                }
                if (step == Step.HAPTICS_WRITING) {
                    onHapticWriteCompleted(status)
                    return@postGatt
                }
                if (step != Step.WRITING) return@postGatt
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    fail("${initializationAction()}失败（$status）。请重启设备后重试。")
                    return@postGatt
                }
                // WRITE_TYPE_NO_RESPONSE completion only confirms Android queued the write.
                // Give the device time to process its unlock command before configuration.
                val delayMs = if (packetIndex == 0) UNLOCK_TO_CONFIGURATION_DELAY_MS else CONFIGURATION_PACKET_DELAY_MS
                packetIndex++
                step = Step.WRITE_DELAY
                schedule(delayMs) {
                    afterBond(gatt.device) {
                        if (packetIndex < initializationPackets.size) writeNextPacket(gatt)
                        else {
                            appliedHaptics = initialHaptics
                            diagnostics = diagnostics.copy(commands = "已发送")
                            finishInitialization()
                        }
                    }
                }
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) = postGatt(gatt) {
                if (characteristic !== batteryCharacteristic || !batteryReadOutstanding) return@postGatt
                mainHandler.removeCallbacks(stalledBatteryRead)
                batteryReadOutstanding = false
                val battery = if (status == BluetoothGatt.GATT_SUCCESS) BluetoothBatteryLevel.parse(value) else null
                val reading = batteryReadings.completeStandardRead(battery)
                connectedIdentity()?.let { onBattery(it, reading) }
                if (hapticsPending) {
                    hapticsPending = false
                    applyHaptics()
                }
                if (batteryReadPending) {
                    batteryReadPending = false
                    readBattery()
                }
            }

            @Deprecated("Android delivers this callback on API 30–32")
            @Suppress("DEPRECATION")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    onCharacteristicRead(gatt, characteristic, characteristic.value?.copyOf() ?: byteArrayOf(), status)
                }
            }

            override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
                postGatt(gatt) {
                    if (step != Step.SUBSCRIBING || descriptor.uuid != CCCD_UUID ||
                        descriptor.characteristic.uuid != NOTIFY_UUID
                    ) return@postGatt
                    if (TourBoxBleLink.authenticationFailed(status, connection = false)) {
                        pairingFailed("订阅输入通知，状态 $status")
                        return@postGatt
                    }
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        fail("订阅 TourBox 输入通知失败（$status）。请重新连接。")
                        return@postGatt
                    }
                    mainHandler.removeCallbacksAndMessages(this@Session)
                    diagnostics = diagnostics.copy(notifications = "已订阅")
                    step = Step.WRITE_DELAY
                    schedule(SUBSCRIPTION_TO_UNLOCK_DELAY_MS) {
                        afterBond(gatt.device) { writeNextPacket(gatt) }
                    }
                }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) = handleNotification(gatt, characteristic.uuid, value.copyOf())

            @Deprecated("Android delivers this callback on API 30–32")
            @Suppress("DEPRECATION")
            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                // The old callback carries mutable shared state. Snapshot it before posting.
                val value = characteristic.value?.copyOf() ?: return
                handleNotification(gatt, characteristic.uuid, value)
            }
        }

        fun reconnectTo(device: BleDevice) = bluetoothCall {
            val bluetoothAdapter = adapter
            if (bluetoothAdapter?.isEnabled != true) {
                fail("蓝牙已关闭。")
                return@bluetoothCall
            }
            val peer = bluetoothManager?.let { TourBoxBleLink.knownDevices(it, device.address) }
                ?.firstOrNull { it.address == device.address }
            openGatt(device, peer ?: bluetoothAdapter.getRemoteDevice(device.address))
        }

        fun startScan() = bluetoothCall {
            missingScanPermissionMessage()?.let {
                fail(it)
                return@bluetoothCall
            }
            val bluetoothAdapter = adapter
            if (bluetoothAdapter == null ||
                !appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
            ) {
                fail("此设备不支持低功耗蓝牙，无法连接 TourBox。")
                return@bluetoothCall
            }
            if (!bluetoothAdapter.isEnabled) {
                fail("请开启手机蓝牙，再连接 TourBox。")
                return@bluetoothCall
            }
            for (peer in bluetoothManager?.let { TourBoxBleLink.knownDevices(it) }.orEmpty()) {
                val name = peer.name ?: continue
                candidates[peer.address] = BleDevice(peer.address, name) to peer
            }
            if (candidates.isEmpty()) report("正在搜索 TourBox…", connecting = true)
            else reportCandidates()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
                appContext.getSystemService(LocationManager::class.java)?.isLocationEnabled != true
            ) {
                finishScan("请开启手机定位服务，再搜索 TourBox。")
                return@bluetoothCall
            }
            val leScanner = bluetoothAdapter.bluetoothLeScanner
            if (leScanner == null) {
                finishScan("蓝牙扫描暂不可用。请重新开关蓝牙后重试。")
                return@bluetoothCall
            }
            scanner = leScanner
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            leScanner.startScan(emptyList(), settings, scanCallback)
            schedule(SCAN_TIMEOUT_MS) {
                finishScan("未找到 TourBox。请开机并进入蓝牙配对模式后重试。")
            }
        }

        private fun finishScan(error: String) {
            mainHandler.removeCallbacksAndMessages(this)
            if (candidates.isEmpty()) {
                fail(error)
                return
            }
            stopScan()
            step = Step.CHOOSING
            reportCandidates()
        }

        private fun handleScanResult(result: ScanResult) = post {
            if (step != Step.SCANNING) return@post
            bluetoothCall {
                val address = result.device.address
                val advertisedName = result.scanRecord?.deviceName
                val cachedName = result.device.name
                val hasTourBoxService = result.scanRecord?.serviceUuids.orEmpty().any {
                    it.uuid == SERVICE_UUID
                }
                if (!TourBoxDeviceIdentity.isBleCandidate(advertisedName, cachedName, hasTourBoxService)) {
                    return@bluetoothCall
                }
                val name = TourBoxDeviceIdentity.bleName(advertisedName, cachedName)?.trim() ?: "TourBox"
                val candidate = BleDevice(address, name)
                if (candidates[address]?.first == candidate) return@bluetoothCall
                candidates[address] = candidate to result.device
                reportCandidates()
            }
        }

        fun confirm(name: String) = bluetoothCall {
            if (automatic || (step != Step.SCANNING && !isChoosing)) return@bluetoothCall
            val (candidate, bluetoothDevice) = candidates.values.firstOrNull { it.first.label == name }
                ?: return@bluetoothCall
            openGatt(candidate, bluetoothDevice)
        }

        private fun reportCandidates() {
            val status = TourBoxStatus(
                text = "请选择要连接的 TourBox 蓝牙设备。",
                connected = false,
                bleCandidates = candidates.values.map { it.first.label },
                bleDiagnostics = diagnostics,
            )
            onStatus(status)
        }

        private fun openGatt(candidate: BleDevice, bluetoothDevice: BluetoothDevice) {
            val name = TourBoxDeviceIdentity.bleName(candidate.name, bluetoothDevice.name)?.trim() ?: candidate.name
            device = candidate.copy(name = name)
            val identity = TourBoxDeviceIdentity.ble(candidate.address, name)
            initialHaptics = if (TourBoxDeviceIdentity.supportsHaptics(identity)) haptics() else emptyMap()
            appliedHaptics = initialHaptics
            initializationPackets = TourBoxProtocol.initializationPackets(initialHaptics)
            stopScan()
            mainHandler.removeCallbacksAndMessages(this)
            step = Step.LINK
            peerAddress = bluetoothDevice.address
            diagnostics = TourBoxBleDiagnostics(
                model = TourBoxDeviceIdentity.modelName(name) ?: "TourBox",
                error = if (automatic) diagnostics.error else null,
                retrying = automatic,
            )
            waitingForClose = bluetoothDevice
            if (closingGatt == null) resumeAfterClose() else progress("等待上次蓝牙连接释放")
        }

        fun resumeAfterClose() {
            val peer = waitingForClose ?: return
            waitingForClose = null
            bluetoothCall { afterBond(peer) { connectGatt(peer) } }
        }

        private fun connectGatt(peer: BluetoothDevice) {
            progress(if (automatic) "正在重连 TourBox" else "正在连接 TourBox")
            gatt = peer.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) {
                fail("无法发起 TourBox 蓝牙连接。请重新开关蓝牙后重试。")
            } else {
                waitForGatt("建立蓝牙连接", timeoutMs = 15_000L)
            }
        }

        private fun discoverServices(gatt: BluetoothGatt) {
            step = Step.SERVICES
            progress("读取蓝牙服务")
            if (gatt.discoverServices()) waitForGatt("读取蓝牙服务", timeoutMs = 10_000L)
            else fail("无法读取 TourBox 蓝牙服务。请重新连接。")
        }

        private fun missingService(missing: String) {
            reconnectDevice = null
            val reason = if (missing.startsWith("FFF0")) {
                diagnostics = diagnostics.copy(service = "未发现")
                "设备未提供 FFF0 专用服务。系统键盘连接无法接收专用旋钮事件，请切换蓝牙通道后重新搜索。"
            } else "设备缺少 $missing。请确认已选择正确的 TourBox 设备和蓝牙通道。"
            endSession(reason)
        }

        private fun prepareInitialization(gatt: BluetoothGatt) {
            val service = gatt.getService(SERVICE_UUID) ?: return missingService("FFF0 专用服务")
            diagnostics = diagnostics.copy(service = "已发现")
            notifyCharacteristic = service.getCharacteristic(NOTIFY_UUID)
                ?.takeIf { (it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 }
                ?: return missingService("FFF1 输入通知")
            cccd = notifyCharacteristic.getDescriptor(CCCD_UUID) ?: return missingService("FFF1 通知配置")
            commandCharacteristic = service.getCharacteristic(COMMAND_UUID)
                ?.takeIf { (it.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0 }
                ?: return missingService("FFF2 免响应写入")
            batteryCharacteristic = gatt.services.asSequence().flatMap { it.characteristics.asSequence() }
                .firstOrNull { characteristic ->
                    characteristic.uuid == UUID.fromString(BluetoothBatteryLevel.LEVEL_UUID) &&
                        characteristic.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0
                }
            subscribe(gatt)
        }

        private fun writeNextPacket(gatt: BluetoothGatt) {
            step = Step.WRITING
            diagnostics = diagnostics.copy(commands = "正在发送 ${packetIndex + 1}/${initializationPackets.size}")
            progress(initializationAction())
            if (writeCommand(gatt, initializationPackets[packetIndex])) waitForGatt(initializationAction())
            else fail("无法${initializationAction()}。请重新连接 TourBox。")
        }

        fun applyHaptics() = bluetoothCall {
            if (!isReady || hapticWriteFailed || !deviceHapticsSupported() || step == Step.HAPTICS_WRITING) return@bluetoothCall
            val desired = haptics()
            if (desired == appliedHaptics) {
                hapticsPending = false
                mainHandler.removeCallbacks(stalledBatteryRead)
                return@bluetoothCall
            }
            if (batteryReadOutstanding) {
                if (!hapticsPending) {
                    hapticsPending = true
                    mainHandler.postDelayed(stalledBatteryRead, BATTERY_GATT_RECOVERY_MS)
                }
                return@bluetoothCall
            }
            requestedHaptics = desired
            hapticPackets = TourBoxProtocol.hapticPackets(desired)
            hapticPacketIndex = 0
            writeNextHapticPacket()
        }

        fun readBattery() = bluetoothCall {
            val characteristic = batteryCharacteristic ?: return@bluetoothCall
            if (!isReady || batteryReadOutstanding) {
                if (acceptsInput) batteryReadPending = true
                return@bluetoothCall
            }
            val identity = connectedIdentity()
            val connection = gatt
            if (identity == null || connection == null) return@bluetoothCall
            batteryReadOutstanding = runCatching { connection.readCharacteristic(characteristic) }.getOrDefault(false)
            if (!batteryReadOutstanding) {
                onBattery(identity, batteryReadings.completeStandardRead(null))
            }
        }

        private fun deviceHapticsSupported(): Boolean {
            val connected = device ?: return false
            return TourBoxDeviceIdentity.supportsHaptics(TourBoxDeviceIdentity.ble(connected.address, connected.name))
        }

        private fun writeNextHapticPacket() {
            step = Step.HAPTICS_WRITING
            val connection = gatt ?: return failHapticWrite("GATT connection unavailable")
            if (writeCommand(connection, hapticPackets[hapticPacketIndex])) {
                schedule(6_000L) { failHapticWrite("write timed out") }
            } else {
                failHapticWrite("write rejected")
            }
        }

        private fun onHapticWriteCompleted(status: Int) {
            mainHandler.removeCallbacksAndMessages(this)
            if (status != BluetoothGatt.GATT_SUCCESS) {
                failHapticWrite("GATT status $status")
                return
            }
            hapticPacketIndex++
            if (hapticPacketIndex < hapticPackets.size) {
                schedule(10L) { writeNextHapticPacket() }
                return
            }
            appliedHaptics = requestedHaptics
            hapticPackets = emptyList()
            step = Step.READY
            report("${device?.name ?: "TourBox"} 已通过蓝牙连接", connectedIdentity())
            applyHaptics()
            if (batteryReadPending) {
                batteryReadPending = false
                readBattery()
            }
        }

        private fun failHapticWrite(reason: String) {
            Log.w(TAG, "TourBox BLE haptics write failed: $reason")
            mainHandler.removeCallbacksAndMessages(this)
            hapticWriteFailed = true
            hapticPackets = emptyList()
            step = Step.READY
            report("${device?.name ?: "TourBox"} 已通过蓝牙连接", connectedIdentity(), hapticWriteFailed = true)
        }

        private fun connectedIdentity(): DeviceIdentity? = device?.let {
            TourBoxDeviceIdentity.ble(it.address, it.name)
        }

        @Suppress("DEPRECATION")
        private fun writeCommand(gatt: BluetoothGatt, packet: ByteArray): Boolean {
            val writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(commandCharacteristic, packet, writeType) == BluetoothStatusCodes.SUCCESS
            } else {
                commandCharacteristic.writeType = writeType
                commandCharacteristic.setValue(packet) && gatt.writeCharacteristic(commandCharacteristic)
            }
        }

        private fun initializationAction() = if (packetIndex == 0) {
            "写入解锁命令"
        } else {
            "写入配置（$packetIndex/${initializationPackets.lastIndex}）"
        }

        private fun finishInitialization() {
            appliedHaptics = initialHaptics
            step = Step.READY
            readySince = SystemClock.elapsedRealtime()
            diagnostics = diagnostics.copy(
                stage = "初始化完成", commands = "已发送", notifications = "已订阅", error = null, retrying = false,
            )
            val connected = checkNotNull(device)
            reconnectDevice = connected
            val identity = TourBoxDeviceIdentity.ble(connected.address, connected.name)
            report("${identity.name} 已通过蓝牙连接", identity)
            batteryReadings.current?.let { onBattery(identity, it) }
            applyHaptics()
            readBattery()
        }

        @Suppress("DEPRECATION")
        private fun subscribe(gatt: BluetoothGatt) {
            step = Step.SUBSCRIBING
            progress("订阅输入通知")
            if (!gatt.setCharacteristicNotification(notifyCharacteristic, true)) {
                fail("无法启用 TourBox 输入通知。请重新连接。")
                return
            }
            val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            val accepted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
            } else {
                cccd.setValue(value) && gatt.writeDescriptor(cccd)
            }
            if (accepted) waitForGatt("订阅输入通知")
            else fail("无法订阅 TourBox 输入通知。请重新连接。")
        }

        private fun handleNotification(gatt: BluetoothGatt, uuid: UUID, value: ByteArray) {
            val receivedAt = SystemClock.uptimeMillis()
            val receivedAtMillis = System.currentTimeMillis()
            post {
                if (this.gatt !== gatt ||
                    step !in setOf(Step.SUBSCRIBING, Step.WRITING, Step.WRITE_DELAY, Step.READY, Step.HAPTICS_WRITING) ||
                    uuid != NOTIFY_UUID
                ) return@post
                val battery = TourBoxProtocol.decodeBleBattery(value)
                val events = if (battery == null) TourBoxProtocol.decodeBleNotification(value) else null
                diagnostics = diagnostics.recordNotification(value, events, receivedAtMillis, hasBattery = battery != null)
                reportDiagnostics()
                if (battery != null) {
                    val reading = batteryReadings.acceptNotification(battery)
                    if (acceptsInput && reading != null) connectedIdentity()?.let { onBattery(it, reading) }
                }
                if (acceptsInput && !events.isNullOrEmpty()) {
                    onInput(events, receivedAt)
                }
            }
        }

        fun startLearning() {
            if (!acceptsInput) return
            diagnostics = diagnostics.startLearning()
            reportDiagnostics()
        }

        fun finishLearning(result: String) {
            if (!diagnostics.learningActive) return
            diagnostics = diagnostics.finishLearning(result)
            reportDiagnostics()
        }

        private fun reportDiagnostics() {
            val ready = acceptsInput
            val name = device?.name ?: "TourBox"
            report(
                if (ready) "$name 已通过蓝牙连接" else "$name 正在初始化蓝牙连接",
                connectedIdentity().takeIf { ready },
                hapticWriteFailed = hapticWriteFailed,
                connecting = !ready,
            )
        }

        private fun post(action: () -> Unit) {
            mainHandler.post { if (activeSession === this) action() }
        }

        private fun postGatt(callbackGatt: BluetoothGatt, action: () -> Unit) = post {
            if (gatt === callbackGatt) bluetoothCall(action)
        }

        private fun waitForGatt(action: String, timeoutMs: Long = 6_000L) = schedule(timeoutMs) {
            if (gatt?.device?.bondState == BluetoothDevice.BOND_BONDING) {
                diagnostics = diagnostics.copy(bond = BluetoothDevice.BOND_BONDING)
                progress("等待系统配对（$action）")
                // Keep the outstanding GATT operation alive. Its callback replaces this deadline.
                schedule(45_000L) { pairingFailed("$action 超时，系统配对期间未收到响应") }
            } else {
                fail("${action}超时。请检查 TourBox 是否在附近，再重新连接。")
            }
        }

        // One deadline or protocol delay at a time, scoped to this connection attempt.
        private fun schedule(delayMs: Long, action: () -> Unit) {
            mainHandler.removeCallbacksAndMessages(this)
            mainHandler.postAtTime(
                { if (activeSession === this) bluetoothCall(action) },
                this,
                SystemClock.uptimeMillis() + delayMs,
            )
        }

        private fun bluetoothCall(action: () -> Unit) {
            try {
                action()
            } catch (exception: SecurityException) {
                if (activeSession !== this) throw exception
                Log.w(TAG, "Bluetooth permission denied", exception)
                val permissionMessage = if (step == Step.SCANNING && !automatic) {
                    missingScanPermissionMessage()
                } else missingConnectPermissionMessage()
                fail(permissionMessage ?: "应用无法访问蓝牙。请在系统设置中检查权限后重试。")
            } catch (exception: IllegalStateException) {
                if (activeSession !== this) throw exception
                Log.w(TAG, "Bluetooth unavailable", exception)
                fail("蓝牙暂不可用。请确认蓝牙已开启，再重新连接。")
            }
        }

        private fun fail(message: String) {
            if (activeSession !== this) return
            endSession(message)
            scheduleReconnect()
        }

        private fun stopScan() {
            val activeScanner = scanner ?: return
            scanner = null
            activeScanner.stopScan(scanCallback)
        }

        fun dispose() {
            mainHandler.removeCallbacks(stalledBatteryRead)
            mainHandler.removeCallbacksAndMessages(this)
            releaseBluetooth { stopScan() }
            readySince?.let {
                reconnectAttempts = TourBoxReconnect.attemptsAfterDisconnect(
                    reconnectAttempts, SystemClock.elapsedRealtime() - it,
                )
            }
            val connection = gatt ?: return
            gatt = null
            closingGatt = connection
            if (!disconnected) releaseBluetooth { connection.disconnect() }
            if (disconnected || closed) finishClose(connection)
            else mainHandler.postDelayed({ finishClose(connection) }, connection, 1_500L)
        }

        // A late disconnect must only release its own client. Some stacks never call back.
        private fun finishClose(connection: BluetoothGatt) {
            if (closingGatt !== connection) return
            mainHandler.removeCallbacksAndMessages(connection)
            releaseBluetooth { connection.close() }
            closingGatt = null
            activeSession?.resumeAfterClose()
        }

        private fun releaseBluetooth(action: () -> Unit) {
            try {
                action()
            } catch (exception: SecurityException) {
                Log.w(TAG, "Could not release Bluetooth after permission change", exception)
            } catch (exception: IllegalStateException) {
                Log.w(TAG, "Could not release Bluetooth after adapter state change", exception)
            }
        }
    }

    private companion object {
        const val TAG = "TourBoxBleController"
        const val ACTION_KEY_MISSING = "android.bluetooth.device.action.KEY_MISSING"
        const val SCAN_TIMEOUT_MS = 10_000L
        const val SUBSCRIPTION_TO_UNLOCK_DELAY_MS = 80L
        const val UNLOCK_TO_CONFIGURATION_DELAY_MS = 1_000L
        const val CONFIGURATION_PACKET_DELAY_MS = 10L
        const val BATTERY_GATT_RECOVERY_MS = 10_000L
        val SERVICE_UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
        val NOTIFY_UUID = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb")
        val COMMAND_UUID = UUID.fromString("0000fff2-0000-1000-8000-00805f9b34fb")
        val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

internal class TourBoxBatteryReadings {
    private var standard: DeviceBattery? = null
    private var notification: DeviceBattery? = null

    val current: DeviceBattery? get() = standard ?: notification

    fun completeStandardRead(battery: DeviceBattery?): DeviceBattery? {
        standard = battery
        return current
    }

    fun acceptNotification(battery: DeviceBattery): DeviceBattery? {
        val previous = current
        notification = battery
        return current?.takeIf { it != previous }
    }
}
