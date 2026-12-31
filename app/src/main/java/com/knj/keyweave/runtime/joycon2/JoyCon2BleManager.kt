package com.knj.keyweave.runtime.joycon2

import android.annotation.SuppressLint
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
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.DeviceBattery
import com.knj.keyweave.model.BluetoothBatteryLevel
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.JoyConDirections
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.joyConControls
import com.knj.keyweave.model.joyConLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.Closeable
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal interface JoyCon2RumbleOutput {
    fun isConnected(deviceId: String): Boolean
    fun pulse(deviceId: String, lowAmplitudeCode: Int, highAmplitudeCode: Int, durationMs: Int, requestedAtMs: Long): Boolean
    fun stop(deviceId: String)
}

/** Owns the direct BLE link used by Joy-Con 2 and reconnects only to SYNC advertisements. */
internal class JoyCon2BleManager(
    context: Context,
    private val scope: CoroutineScope,
    private val config: StateFlow<MappingConfig>,
    private val onDevicesChanged: (List<DeviceIdentity>) -> Unit,
    private val onButton: (DeviceIdentity, InputControl.Key, Boolean) -> Unit,
    private val onStatus: (String, String?) -> Unit,
    private val onBattery: (String, DeviceBattery?) -> Unit,
) : Closeable, JoyCon2RumbleOutput {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val bluetooth = appContext.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = bluetooth?.adapter
    private var scanner: BluetoothLeScanner? = null
    private var scanStop: Runnable? = null
    private var started = false
    private val sessions = mutableMapOf<String, Session>()
    @Volatile private var rumbleDeviceIds = emptySet<String>()
    private var lastPermissionMessageAt = 0L
    private val configJob: Job = scope.launch {
        config.collect {
            sessions.values.toList().forEach { it.scheduleIdleCheck() }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post { handleScanResult(result) }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            val batch = results.toList()
            handler.post { batch.forEach(::handleScanResult) }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post {
                publishPermissionOrStatus("蓝牙扫描失败（$errorCode），请长按 SYNC 后重试")
                stopScan()
                if (started) handler.postDelayed({ scanIfNeeded() }, SCAN_RETRY_DELAY_MS)
            }
        }
    }

    fun start() {
        started = true
        handler.post { scanIfNeeded() }
    }

    fun stop() {
        started = false
        handler.post {
            stopScan()
            sessions.values.toList().forEach { it.close(intentional = false) }
            sessions.clear()
            publishDevices()
        }
    }

    fun recheckIdleOnWake() {
        handler.post { sessions.values.toList().forEach { it.recheckIdleOnWake() } }
    }

    fun refreshBatteries() {
        handler.post { sessions.values.toList().forEach { it.readBattery() } }
    }

    override fun close() {
        configJob.cancel()
        stop()
    }

    override fun isConnected(deviceId: String): Boolean = deviceId in rumbleDeviceIds

    override fun pulse(
        deviceId: String,
        lowAmplitudeCode: Int,
        highAmplitudeCode: Int,
        durationMs: Int,
        requestedAtMs: Long,
    ): Boolean {
        if (deviceId !in rumbleDeviceIds || SystemClock.elapsedRealtime() - requestedAtMs >= MAX_PULSE_AGE_MS) return false
        handler.post {
            sessions.values.firstOrNull { it.identity.id == deviceId && it.ready && !it.closed }
                ?.pulse(lowAmplitudeCode, highAmplitudeCode, durationMs)
        }
        return true
    }

    override fun stop(deviceId: String) {
        handler.post {
            sessions.values.firstOrNull { it.identity.id == deviceId }?.stopRumble()
        }
    }

    private fun handleScanResult(result: ScanResult) {
        if (!started) return
        val data = result.scanRecord?.manufacturerSpecificData?.get(JoyCon2ProtocolCodec.NINTENDO_COMPANY_ID)
            ?: return
        val side = JoyCon2ProtocolCodec.classifySide(JoyCon2ProtocolCodec.NINTENDO_COMPANY_ID, data) ?: return
        if (!JoyCon2ProtocolCodec.isSyncAdvertisement(data)) return
        if (sessions.values.count { !it.closed } >= MAX_CONTROLLERS) {
            stopScan()
            return
        }
        if (sessions.values.any { !it.closed && it.side == side }) return
        val address = result.device.address ?: return
        val existing = sessions[address]
        if (existing != null && !existing.closed) return
        if (existing != null) sessions.remove(address)
        val session = Session(result.device, address, side)
        sessions[address] = session
        publishDevices()
        session.connect()
    }

    @SuppressLint("MissingPermission")
    private fun scanIfNeeded() {
        if (!started || scanner != null || sessions.values.count { it.ready && !it.closed } >= MAX_CONTROLLERS) return
        val localAdapter = adapter
        if (localAdapter == null || !localAdapter.isEnabled) {
            publishPermissionOrStatus("请打开蓝牙后长按 SYNC")
            if (started) handler.postDelayed({ scanIfNeeded() }, SCAN_RETRY_DELAY_MS)
            return
        }
        val next = try {
            localAdapter.bluetoothLeScanner
        } catch (_: SecurityException) {
            publishPermissionOrStatus("需要蓝牙扫描权限才能连接 Joy-Con 2")
            return
        } ?: return
        scanner = next
        try {
            next.startScan(
                scanFilters(),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                scanCallback,
            )
            val stop = Runnable {
                stopScan()
                if (started) handler.postDelayed({ scanIfNeeded() }, SCAN_RETRY_DELAY_MS)
            }
            scanStop = stop
            handler.postDelayed(stop, SCAN_DURATION_MS)
        } catch (_: SecurityException) {
            scanner = null
            publishPermissionOrStatus("需要蓝牙扫描权限才能连接 Joy-Con 2")
        }
    }

    private fun scanFilters(): List<ScanFilter> {
        val mask = ByteArray(7).also {
            it[5] = 0xff.toByte()
            it[6] = 0xff.toByte()
        }
        return listOf(JoyCon2ProtocolCodec.LEFT_PRODUCT_ID, JoyCon2ProtocolCodec.RIGHT_PRODUCT_ID).map { productId ->
            val data = ByteArray(7).also {
                it[5] = (productId and 0xff).toByte()
                it[6] = (productId ushr 8).toByte()
            }
            ScanFilter.Builder()
                .setManufacturerData(JoyCon2ProtocolCodec.NINTENDO_COMPANY_ID, data, mask)
                .build()
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        scanStop?.let(handler::removeCallbacks)
        scanStop = null
        val activeScanner = scanner ?: return
        scanner = null
        runCatching { activeScanner.stopScan(scanCallback) }
    }

    private fun publishDevices() {
        val devices = sessions.values.filter { !it.closed && it.ready }.map { it.identity }
        rumbleDeviceIds = sessions.values
            .filter { !it.closed && it.ready && it.hasRumble }
            .mapTo(mutableSetOf()) { it.identity.id }
        onDevicesChanged(devices)
    }

    private fun publishPermissionOrStatus(message: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastPermissionMessageAt < 1_000L) return
        lastPermissionMessageAt = now
        onStatus(STATUS_ID, message)
    }

    private fun onReady(session: Session) {
        publishDevices()
        onStatus(
            session.identity.id,
            if (session.hasRumble) "已连接 · BLE 输入与 HD 震动可用" else "已连接 · BLE 输入可用，当前链路不支持 HD 震动",
        )
        session.scheduleIdleCheck()
        if (sessions.values.count { it.ready && !it.closed } >= MAX_CONTROLLERS) stopScan() else scanIfNeeded()
    }

    private fun onClosed(session: Session, message: String?, intentionalSleep: Boolean) {
        if (sessions[session.address] === session) sessions.remove(session.address)
        publishDevices()
        if (message != null) onStatus(session.identity.id, message)
        if (intentionalSleep) {
            val sleepStatus = if (session.sleepCommandAccepted) {
                "空闲超时 · 休眠命令已写入并断开 BLE（手柄休眠效果待实测）· 长按 SYNC 回连"
            } else {
                "空闲超时 · 休眠命令未确认，BLE 已断开 · 长按 SYNC 回连"
            }
            onStatus(session.identity.id, sleepStatus)
        }
        if (started) handler.postDelayed(
            { if (started) scanIfNeeded() },
            if (intentionalSleep) 0L else SCAN_RETRY_DELAY_MS,
        )
    }

    private inner class Session(
        private val device: BluetoothDevice,
        val address: String,
        val side: JoyCon2Side,
    ) {
        val identity = DeviceIdentity(
            id = stableId(address),
            name = if (side == JoyCon2Side.LEFT) "Joy-Con 2 (L)" else "Joy-Con 2 (R)",
            transport = Transport.HID,
            vendorId = JoyCon2ProtocolCodec.NINTENDO_VENDOR_ID,
            productId = if (side == JoyCon2Side.LEFT) JoyCon2ProtocolCodec.LEFT_PRODUCT_ID else JoyCon2ProtocolCodec.RIGHT_PRODUCT_ID,
        )
        private var gatt: BluetoothGatt? = null
        private var notifyCharacteristic: BluetoothGattCharacteristic? = null
        private var commandResponseCharacteristic: BluetoothGattCharacteristic? = null
        private var writeCharacteristic: BluetoothGattCharacteristic? = null
        private var rumbleCharacteristic: BluetoothGattCharacteristic? = null
        private var batteryCharacteristic: BluetoothGattCharacteristic? = null
        private var batteryReadOutstanding = false
        private var rumbleWriteType: Int? = null
        private var rumbleWriteInFlight = false
        private var pendingRumble: Pair<Int, Int>? = null
        private var negotiatedMtu = DEFAULT_ATT_MTU
        private var initCommands: List<ByteArray> = emptyList()
        private var initStep = 0
        private var intentionalSleep = false
        private var closing = false
        private val stalledBatteryRead = Runnable {
            checkIdle(waitForBattery = false)
            if (!closing && batteryReadOutstanding && pendingRumble != null) {
                finishClose("Joy-Con 2 电量读取未完成，蓝牙已断开 · 长按 SYNC 回连")
            }
        }
        private val stalledRumbleStop = Runnable { disconnectGatt() }
        var sleepCommandAccepted = false
        private var idleJob: Job? = null
        private var rumbleJob: Job? = null
        private var connectionTimeout: Runnable? = null
        private var rumbleCounter = 0
        private var lastActivityAt = SystemClock.elapsedRealtime()
        private var lastButtons = 0L
        private var activeButtons = false
        private var activeStick = false
        private var directions = JoyConDirections(.25f, .18f)
        @Volatile var ready = false
            private set
        @Volatile var closed = false
            private set

        val hasRumble: Boolean
            get() = rumbleCharacteristic != null && rumbleWriteType != null && negotiatedMtu >= MIN_RUMBLE_MTU

        private val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(source: BluetoothGatt, status: Int, newState: Int) {
                handler.post {
                    if (source !== gatt || closed) return@post
                    if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                        finishClose(if (intentionalSleep) null else "Joy-Con 2 蓝牙连接已断开")
                        return@post
                    }
                    if (closing) return@post
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            val requested = runCatching { source.requestMtu(247) }.getOrDefault(false)
                            if (!requested) finishClose("无法协商 Joy-Con 2 输入所需的 BLE MTU")
                        } else discover(source)
                    }
                }
            }

            override fun onMtuChanged(source: BluetoothGatt, mtu: Int, status: Int) {
                handler.post {
                    if (source !== gatt || closed || closing) return@post
                    if (status != BluetoothGatt.GATT_SUCCESS || mtu < MIN_INPUT_MTU) {
                        finishClose("Joy-Con 2 BLE MTU 不足，无法接收完整输入报告")
                        return@post
                    }
                    negotiatedMtu = mtu
                    discover(source)
                }
            }

            override fun onServicesDiscovered(source: BluetoothGatt, status: Int) {
                handler.post {
                    if (source !== gatt || closed || closing) return@post
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        finishClose("Joy-Con 2 服务发现失败（$status）")
                        return@post
                    }
                    prepareCharacteristics(source)
                }
            }

            override fun onDescriptorWrite(source: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                handler.post {
                    if (source !== gatt || closed || closing) return@post
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        finishClose("Joy-Con 2 输入订阅失败（$status）")
                        return@post
                    }
                    when (descriptor.characteristic) {
                        commandResponseCharacteristic -> {
                            initStep = 0
                            writeNextInit(source)
                        }
                        notifyCharacteristic -> Unit
                    }
                }
            }

            override fun onCharacteristicWrite(
                source: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                handler.post {
                    if (source !== gatt || characteristic !== rumbleCharacteristic || closed) return@post
                    rumbleWriteInFlight = false
                    val next = pendingRumble
                    pendingRumble = null
                    if (closing) {
                        if (handler.hasCallbacks(stalledRumbleStop) &&
                            (next == null || !writeRumble(0, 0))
                        ) sendSleepAndDisconnect()
                        return@post
                    }
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        return@post
                    }
                    if (next != null) writeRumble(next.first, next.second)
                }
            }

            override fun onCharacteristicRead(
                source: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) {
                handler.post {
                    if (source !== gatt || characteristic !== batteryCharacteristic ||
                        !batteryReadOutstanding || closed || closing
                    ) return@post
                    batteryReadOutstanding = false
                    onBattery(identity.id, if (status == BluetoothGatt.GATT_SUCCESS) {
                        BluetoothBatteryLevel.parse(value)
                    } else null)
                    if (handler.hasCallbacks(stalledBatteryRead)) {
                        handler.removeCallbacks(stalledBatteryRead)
                        checkIdle()
                    }
                    if (closing) return@post
                    val pending = pendingRumble
                    if (pending != null) {
                        pendingRumble = null
                        writeRumble(pending.first, pending.second)
                    }
                }
            }

            @Deprecated("Android 12 and earlier")
            @Suppress("DEPRECATION")
            override fun onCharacteristicRead(
                source: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    onCharacteristicRead(source, characteristic, characteristic.value?.copyOf() ?: byteArrayOf(), status)
                }
            }

            @Deprecated("Android 12 and earlier")
            @Suppress("DEPRECATION")
            override fun onCharacteristicChanged(
                source: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
            ) {
                val value = characteristic.value?.copyOf() ?: return
                handler.post { if (source === gatt && characteristic === notifyCharacteristic) receive(value) }
            }

            override fun onCharacteristicChanged(
                source: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                val report = value.copyOf()
                handler.post { if (source === gatt && characteristic === notifyCharacteristic) receive(report) }
            }
        }

        @SuppressLint("MissingPermission")
        fun connect() {
            if (closed) return
            try {
                gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
                } else {
                    @Suppress("DEPRECATION")
                    device.connectGatt(appContext, false, callback)
                }
                if (gatt == null) {
                    finishClose("无法启动 Joy-Con 2 蓝牙连接")
                    return
                }
                val timeout = Runnable {
                    if (!ready && !closed) finishClose("Joy-Con 2 连接初始化超时，请长按 SYNC 重试")
                }
                connectionTimeout = timeout
                handler.postDelayed(timeout, CONNECTION_TIMEOUT_MS)
            } catch (_: SecurityException) {
                finishClose("需要蓝牙连接权限才能连接 Joy-Con 2")
            }
        }

        @SuppressLint("MissingPermission")
        fun close(intentional: Boolean, waitForBattery: Boolean = true) {
            if (closed || closing) return
            if (intentional && waitForBattery && batteryReadOutstanding) {
                scheduleBatteryRecovery()
                return
            }
            closing = true
            handler.removeCallbacks(stalledBatteryRead)
            intentionalSleep = intentional
            sleepCommandAccepted = false
            idleJob?.cancel()
            rumbleJob?.cancel()
            rumbleJob = null
            pendingRumble = null
            when {
                batteryReadOutstanding -> disconnectGatt()
                hasRumble && ready && writeRumble(0, 0) ->
                    handler.postDelayed(stalledRumbleStop, GATT_CLOSE_TIMEOUT_MS)
                else -> sendSleepAndDisconnect()
            }
        }

        private fun sendSleepAndDisconnect() {
            handler.removeCallbacks(stalledRumbleStop)
            val source = gatt
            if (intentionalSleep && source != null) {
                sleepCommandAccepted = writeSleepCommand(source)
                handler.postDelayed(::disconnectGatt, SLEEP_COMMAND_FLUSH_DELAY_MS)
            } else disconnectGatt()
        }

        @SuppressLint("MissingPermission")
        private fun disconnectGatt() {
            if (closed) return
            ready = false
            val source = gatt ?: return finishClose(null)
            runCatching { source.disconnect() }
            handler.postDelayed({ finishClose(null) }, GATT_CLOSE_TIMEOUT_MS)
        }

        fun pulse(lowAmplitudeCode: Int, highAmplitudeCode: Int, durationMs: Int) {
            if (!ready || closed || closing || !hasRumble) return
            stopRumble()
            val startedAt = SystemClock.elapsedRealtime()
            rumbleJob = scope.launch {
                while (ready && !closed && SystemClock.elapsedRealtime() - startedAt < durationMs) {
                    if (!writeRumble(lowAmplitudeCode, highAmplitudeCode)) break
                    delay(RUMBLE_CADENCE_MS)
                }
                writeRumble(0, 0)
            }
        }

        fun stopRumble() {
            rumbleJob?.cancel()
            rumbleJob = null
            if (ready && !closed && !closing) writeRumble(0, 0)
        }

        fun scheduleIdleCheck() {
            idleJob?.cancel()
            val settings = config.value.hidSettings[identity.id]?.joyConSleep
            if (!ready || closed || closing || settings?.enabled != true) return
            val timeout = settings.idleMinutes * 60_000L
            val remaining = (timeout - (SystemClock.elapsedRealtime() - lastActivityAt)).coerceAtLeast(1_000L)
            idleJob = scope.launch {
                delay(min(remaining, IDLE_CHECK_MAX_DELAY_MS))
                checkIdle()
            }
        }

        fun recheckIdleOnWake() {
            checkIdle()
        }

        private fun checkIdle(waitForBattery: Boolean = true) {
            val settings = config.value.hidSettings[identity.id]?.joyConSleep
            if (!ready || closed || closing || settings?.enabled != true) return
            if (activeButtons || activeStick) {
                lastActivityAt = SystemClock.elapsedRealtime()
                scheduleIdleCheck()
                return
            }
            val timeout = settings.idleMinutes * 60_000L
            if (SystemClock.elapsedRealtime() - lastActivityAt >= timeout) {
                close(intentional = true, waitForBattery = waitForBattery)
            } else scheduleIdleCheck()
        }

        private fun receive(value: ByteArray) {
            if (closed || closing) return
            val report = JoyCon2ProtocolCodec.parseInputReport(value) ?: return
            val buttons = JoyCon2ProtocolCodec.buttonsForSide(side, report.buttons)
            val now = SystemClock.elapsedRealtime()
            if (!ready) {
                if (initStep < initCommands.size) return
                ready = true
                connectionTimeout?.let(handler::removeCallbacks)
                connectionTimeout = null
                lastActivityAt = now
                onReady(this)
            }
            val changed = buttons xor lastButtons
            if (changed != 0L) lastActivityAt = now
            activeButtons = buttons != 0L
            val stick = if (side == JoyCon2Side.LEFT) report.leftStick else report.rightStick
            val x = normalizeStick(stick.x)
            val y = normalizeStick(stick.y)
            activeStick = max(abs(x), abs(y)) >= .18f
            if (activeStick || max(abs(x), abs(y)) >= .25f) lastActivityAt = now
            lastButtons = buttons
            emitButtonEdges(buttons, changed)
            directions.update(side == JoyCon2Side.RIGHT, x, y) { slot, down ->
                val signal = identity.joyConLayout()?.joyConControls()?.get(slot) ?: return@update
                onButton(identity, signal, down)
            }
            if (activeButtons || activeStick) scheduleIdleCheck()
        }

        private fun emitButtonEdges(buttons: Long, changed: Long) {
            JoyCon2ProtocolCodec.buttonSignals(side).forEach { (mask, signal) ->
                if (changed and mask != 0L) onButton(identity, signal, buttons and mask != 0L)
            }
        }

        private fun prepareCharacteristics(source: BluetoothGatt) {
            val service = source.getService(UUID.fromString(JoyCon2ProtocolCodec.INPUT_SERVICE_UUID))
                ?: return finishClose("未找到 Joy-Con 2 输入服务")
            notifyCharacteristic = service.getCharacteristic(
                UUID.fromString(
                    JoyCon2ProtocolCodec.INPUT_NOTIFY_UUID,
                ),
            )
            commandResponseCharacteristic = service.getCharacteristic(
                UUID.fromString(JoyCon2ProtocolCodec.COMMAND_RESPONSE_UUID),
            )
            writeCharacteristic = service.getCharacteristic(UUID.fromString(JoyCon2ProtocolCodec.COMMAND_UUID))
            rumbleCharacteristic = source.getService(UUID.fromString(JoyCon2ProtocolCodec.INPUT_SERVICE_UUID))
                ?.getCharacteristic(UUID.fromString(if (side == JoyCon2Side.LEFT) JoyCon2ProtocolCodec.LEFT_RUMBLE_UUID else JoyCon2ProtocolCodec.RIGHT_RUMBLE_UUID))
                ?: source.services.flatMap { it.characteristics }.firstOrNull {
                    it.uuid == UUID.fromString(if (side == JoyCon2Side.LEFT) JoyCon2ProtocolCodec.LEFT_RUMBLE_UUID else JoyCon2ProtocolCodec.RIGHT_RUMBLE_UUID)
                }
            rumbleWriteType = rumbleCharacteristic?.properties?.let { properties ->
                when {
                    properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0 ->
                        BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0 ->
                        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    else -> null
                }
            }
            batteryCharacteristic = source.getService(UUID.fromString(BluetoothBatteryLevel.SERVICE_UUID))
                ?.getCharacteristic(UUID.fromString(BluetoothBatteryLevel.LEVEL_UUID))
                ?.takeIf { it.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0 }
            val notify = notifyCharacteristic
            val response = commandResponseCharacteristic
            val write = writeCharacteristic
            if (notify == null || response == null || write == null) return finishClose("Joy-Con 2 特征值不完整")
            initCommands = JoyCon2ProtocolCodec.initializationCommands()
            if (!enableNotifications(source, response, "Joy-Con 2 命令响应")) return
        }

        @SuppressLint("MissingPermission")
        private fun enableNotifications(
            source: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            channelName: String,
        ): Boolean {
            if (!source.setCharacteristicNotification(characteristic, true)) {
                finishClose("无法启用${channelName}通知")
                return false
            }
            val descriptor = characteristic.getDescriptor(CCCD_UUID)
            if (descriptor == null) {
                finishClose("未找到${channelName}通知描述符")
                return false
            }
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (!source.writeDescriptor(descriptor)) {
                finishClose("无法写入${channelName}通知描述符")
                return false
            }
            return true
        }

        private fun enableInputNotifications(source: BluetoothGatt) {
            val notify = notifyCharacteristic ?: return finishClose("Joy-Con 2 输入特征值不可用")
            enableNotifications(source, notify, "Joy-Con 2 输入")
        }

        @SuppressLint("MissingPermission")
        private fun writeNextInit(source: BluetoothGatt) {
            val write = writeCharacteristic ?: return finishClose("Joy-Con 2 写入特征值不可用")
            val packet = initCommands.getOrNull(initStep)
            if (packet == null) {
                enableInputNotifications(source)
                return
            }
            write.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            write.value = packet
            if (!source.writeCharacteristic(write)) {
                finishClose("Joy-Con 2 初始化命令发送失败")
                return
            }
            initStep++
            handler.postDelayed({ if (!closed && !closing && source === gatt) writeNextInit(source) }, INIT_COMMAND_DELAY_MS)
        }

        @SuppressLint("MissingPermission")
        private fun writeRumble(lowAmplitudeCode: Int, highAmplitudeCode: Int): Boolean {
            val source = gatt ?: return false
            val characteristic = rumbleCharacteristic ?: return false
            val writeType = rumbleWriteType ?: return false
            if (!ready || closed || !hasRumble) return false
            if (batteryReadOutstanding) {
                pendingRumble = lowAmplitudeCode to highAmplitudeCode
                scheduleBatteryRecovery()
                return true
            }
            val cap = JoyCon2ProtocolCodec.HD_RUMBLE_CAP
            val packet = JoyCon2ProtocolCodec.encodeHdRumble(
                counter = rumbleCounter,
                highAmplitude = highAmplitudeCode.coerceIn(0, 100) * cap / 100,
                lowAmplitude = lowAmplitudeCode.coerceIn(0, 100) * cap / 100,
            )
            if (rumbleWriteInFlight) {
                pendingRumble = lowAmplitudeCode to highAmplitudeCode
                return true
            }
            val accepted = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    source.writeCharacteristic(
                        characteristic,
                        packet,
                        writeType,
                    ) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    characteristic.writeType = writeType
                    @Suppress("DEPRECATION")
                    characteristic.value = packet
                    @Suppress("DEPRECATION")
                    source.writeCharacteristic(characteristic)
                }
            }.getOrDefault(false)
            if (accepted) {
                rumbleCounter = (rumbleCounter + 1) and 0x0f
                rumbleWriteInFlight = true
            }
            return accepted
        }

        @SuppressLint("MissingPermission")
        fun readBattery(attempt: Int = 0) {
            if (!ready || closed || closing || batteryReadOutstanding) return
            val source = gatt ?: return
            val characteristic = batteryCharacteristic
            if (characteristic == null) {
                onBattery(identity.id, null)
                return
            }
            if (rumbleWriteInFlight) {
                if (attempt < 10) handler.postDelayed({ readBattery(attempt + 1) }, 100L)
                else onBattery(identity.id, null)
                return
            }
            batteryReadOutstanding = runCatching { source.readCharacteristic(characteristic) }.getOrDefault(false)
            if (!batteryReadOutstanding) {
                onBattery(identity.id, null)
            }
        }

        private fun scheduleBatteryRecovery() {
            if (!handler.hasCallbacks(stalledBatteryRead)) {
                handler.postDelayed(stalledBatteryRead, BATTERY_GATT_RECOVERY_MS)
            }
        }

        @SuppressLint("MissingPermission")
        private fun writeSleepCommand(source: BluetoothGatt): Boolean {
            val characteristic = writeCharacteristic ?: return false
            val packet = JoyCon2ProtocolCodec.sleepCommand()
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    source.writeCharacteristic(
                        characteristic,
                        packet,
                        BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE,
                    ) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    @Suppress("DEPRECATION")
                    characteristic.value = packet
                    @Suppress("DEPRECATION")
                    source.writeCharacteristic(characteristic)
                }
            }.getOrDefault(false)
        }

        @SuppressLint("MissingPermission")
        private fun discover(source: BluetoothGatt) {
            val started = runCatching { source.discoverServices() }.getOrDefault(false)
            if (!started) finishClose("无法发现 Joy-Con 2 服务")
        }

        @SuppressLint("MissingPermission")
        private fun finishClose(message: String?) {
            if (closed) return
            closed = true
            ready = false
            connectionTimeout?.let(handler::removeCallbacks)
            connectionTimeout = null
            idleJob?.cancel()
            rumbleJob?.cancel()
            handler.removeCallbacks(stalledBatteryRead)
            handler.removeCallbacks(stalledRumbleStop)
            pendingRumble = null
            rumbleWriteInFlight = false
            batteryReadOutstanding = false
            val source = gatt
            gatt = null
            if (source != null) {
                runCatching { source.close() }
            }
            onClosed(this, message, intentionalSleep)
        }
    }

    private fun normalizeStick(value: Int): Float = ((value - STICK_CENTER) / STICK_RADIUS.toFloat()).coerceIn(-1f, 1f)

    private fun stableId(address: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(address.uppercase().encodeToByteArray())
        return "joycon2:" + digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    private companion object {
        const val STATUS_ID = "joycon2:status"
        const val SCAN_DURATION_MS = 10_000L
        const val SCAN_RETRY_DELAY_MS = 1_500L
        const val GATT_CLOSE_TIMEOUT_MS = 1_500L
        const val CONNECTION_TIMEOUT_MS = 20_000L
        const val INIT_COMMAND_DELAY_MS = 500L
        const val RUMBLE_CADENCE_MS = 12L
        const val BATTERY_GATT_RECOVERY_MS = 10_000L
        const val SLEEP_COMMAND_FLUSH_DELAY_MS = 60L
        const val MAX_CONTROLLERS = 2
        const val MAX_PULSE_AGE_MS = 32L
        const val IDLE_CHECK_MAX_DELAY_MS = 30_000L
        const val DEFAULT_ATT_MTU = 23
        const val MIN_INPUT_MTU = 65
        const val MIN_RUMBLE_MTU = 45
        const val STICK_CENTER = 2048
        const val STICK_RADIUS = 1250
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
