package com.knj.keyweave.protocol

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Q36MotionSettings
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.isQ36ProKMode
import com.knj.keyweave.runtime.isHardwareKeySource
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.Closeable
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object Q36MotionProtocolCodec {
    val request = byteArrayOf(0x02, 0x03, 0x49)
    val handshake = byteArrayOf(0xBA.toByte(), 0x12)

    fun responsePayload(frame: ByteArray, requireCompleteFrame: Boolean = false): ByteArray? {
        if (frame.size < 8 || frame[2].toInt() and 0xff != 0x49) return null
        val declaredLength = frame[1].toInt() and 0xff
        if (requireCompleteFrame && declaredLength !in 8..frame.size) return null
        val end = when {
            declaredLength in 3..frame.size -> declaredLength
            declaredLength + 3 in 8..frame.size -> declaredLength + 3
            else -> frame.size
        }
        if (end < 8) return null
        return frame.copyOfRange(3, end)
    }

    fun encodeSensorWrite(payload: ByteArray, largeFormat: Boolean = false): ByteArray {
        require(payload.size >= 5) { "Q36 体感配置长度不足" }
        val frame = ByteArray(payload.size + 3)
        frame[0] = if (largeFormat) 0x20 else 0x10
        frame[1] = frame.size.toByte()
        frame[2] = 0x3F
        payload.copyInto(frame, destinationOffset = 3)
        return frame
    }
}

internal class Q36MotionConfiguration(
    writePayload: ByteArray?,
    private val isolateRightStick: Boolean,
    private val read: (() -> Unit) -> Unit,
    private val write: (ByteArray, () -> Unit) -> Unit,
    private val onVerified: (Q36MotionSettings) -> Unit,
) {
    private var expectedPayload = writePayload
    private var largeFormat = isolateRightStick
    private var retried = false
    private var reading = false
    private var readWriteComplete = false
    private var response: ByteArray? = null

    fun start() {
        val payload = expectedPayload
        if (payload == null) requestRead() else requestWrite(payload)
    }

    fun accept(frame: ByteArray) {
        if (!reading || response != null) return
        response = Q36MotionProtocolCodec.responsePayload(frame, requireCompleteFrame = isolateRightStick)
        completeRead()
    }

    private fun requestRead() {
        reading = true
        readWriteComplete = false
        read {
            readWriteComplete = true
            completeRead()
        }
    }

    private fun requestWrite(payload: ByteArray) {
        write(Q36MotionProtocolCodec.encodeSensorWrite(payload, largeFormat), ::requestRead)
    }

    private fun completeRead() {
        val payload = response ?: return
        if (!readWriteComplete) return
        response = null
        reading = false
        val settings = Q36MotionSettings.fromPayload(payload)
        val expected = expectedPayload
        if (expected != null && !payload.contentEquals(expected)) {
            check(!retried) { "Q36 写入后回读不一致，手柄可能不接受当前固件格式" }
            retried = true
            largeFormat = !largeFormat
            requestWrite(expected)
            return
        }
        if (expected == null && isolateRightStick) {
            val isolated = settings.withFlags((settings.flags and 0xF4) or 0x02).payload()
            if (!payload.contentEquals(isolated)) {
                expectedPayload = isolated
                requestWrite(isolated)
                return
            }
        }
        onVerified(settings)
    }
}

internal fun q36BluetoothNameMatches(inputName: String, bluetoothName: String): Boolean {
    fun normalized(value: String): String = value.lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")
        .trim()

    fun withoutInputRole(value: String): String = normalized(value).removeSuffix(" keyboard")
        .removeSuffix(" mouse")
        .removeSuffix(" gamepad")
        .removeSuffix(" controller")
        .trim()

    val input = normalized(inputName)
    val peer = normalized(bluetoothName)
    return input == peer || withoutInputRole(input) == withoutInputRole(peer)
}

internal suspend fun readQ36Motion(
    context: Context,
    device: DeviceIdentity,
    progress: (String) -> Unit = {},
): Q36MotionSettings = Q36MotionClient(context.applicationContext, device, null, progress).run()

internal suspend fun writeQ36Motion(
    context: Context,
    device: DeviceIdentity,
    settings: Q36MotionSettings,
    progress: (String) -> Unit = {},
): Q36MotionSettings = Q36MotionClient(
    context.applicationContext, device, settings.payload(), progress,
).run()

internal fun observeQ36Input(
    context: Context,
    device: DeviceIdentity,
    onFrame: (ByteArray) -> Unit,
    onFailure: (String) -> Unit,
): Closeable = Q36InputObservers.subscriptions.observe(
    descriptor = device.id,
    open = { frame, failure ->
        val client = Q36MotionClient(context.applicationContext, device, null, {}, frame)
        val job = Q36InputObservers.scope.launch {
            try {
                client.run()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = error.message ?: "Q36 实时输入订阅失败"
                Log.e("KeyWeaveQ36", "motion channel failed: $message", error)
                failure(message)
            } finally {
                client.close()
            }
        }
        object : Q36InputConnection {
            override fun close() = close {}

            override fun close(onClosed: () -> Unit) {
                client.close(onClosed)
                job.cancel()
            }
        }
    },
    onFrame = onFrame,
    onFailure = onFailure,
)

private object Q36InputObservers {
    private val main = Handler(Looper.getMainLooper())
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val subscriptions = Q36InputSubscriptions { action ->
        if (Looper.myLooper() == main.looper) action() else main.post { action() }
    }
}

internal class Q36MotionOperation(
    private val schedule: (Runnable, Long) -> Unit,
    private val clearCallbacks: () -> Unit,
    private val release: (() -> Unit) -> Unit,
) : Closeable {
    private var continuation: CancellableContinuation<Q36MotionSettings>? = null
    private val closeCallbacks = ConcurrentLinkedQueue<() -> Unit>()
    private var released = false
    var finished = false
        private set

    suspend fun run(start: () -> Unit): Q36MotionSettings = suspendCancellableCoroutine { result ->
        continuation = result
        result.invokeOnCancellation { close() }
        post { start() }
    }

    fun post(delayMillis: Long = 0L, action: () -> Unit) {
        schedule(Runnable {
            if (finished || continuation?.isActive != true) return@Runnable
            try {
                action()
            } catch (error: CancellationException) {
                stop()?.cancel(error)
            } catch (error: Exception) {
                fail(error)
            }
        }, delayMillis)
    }

    fun finish(value: Q36MotionSettings) {
        stop()?.resume(value)
    }

    fun fail(error: Throwable) {
        stop()?.resumeWithException(error)
    }

    override fun close() {
        schedule(Runnable { stop()?.cancel() }, 0L)
    }

    fun close(onClosed: () -> Unit) {
        // Registration survives stop() clearing queued cancellation/close callbacks.
        closeCallbacks.add(onClosed)
        schedule(Runnable {
            if (released) notifyClosed() else stop()?.cancel()
        }, 0L)
    }

    fun postRelease(delayMillis: Long, action: () -> Unit) {
        schedule(Runnable { if (finished && !released) action() }, delayMillis)
    }

    private fun completeRelease() {
        if (released) return
        released = true
        clearCallbacks()
        notifyClosed()
    }

    private fun notifyClosed() {
        while (true) {
            val callback = closeCallbacks.poll() ?: return
            runCatching { callback() }
        }
    }

    private fun stop(): CancellableContinuation<Q36MotionSettings>? {
        if (finished) return null
        finished = true
        clearCallbacks()
        val result = continuation
        continuation = null
        release(::completeRelease)
        return result
    }
}

@SuppressLint("MissingPermission")
private class Q36MotionClient(
    private val app: Context,
    private val inputDevice: DeviceIdentity,
    writePayload: ByteArray?,
    private val progress: (String) -> Unit,
    onInputFrame: ((ByteArray) -> Unit)? = null,
) : BluetoothGattCallback(), Closeable {
    private val main = Handler(Looper.getMainLooper())
    private val operation = Q36MotionOperation(
        schedule = { callback, delay -> main.postDelayed(callback, delay) },
        clearCallbacks = { main.removeCallbacksAndMessages(null) },
        release = ::releaseGatt,
    )
    private var gatt: BluetoothGatt? = null
    private var control: BluetoothGattCharacteristic? = null
    private var handshakeTarget: BluetoothGattCharacteristic? = null
    private var notifications = emptyList<BluetoothGattCharacteristic>()
    private var informationReads = emptyList<BluetoothGattCharacteristic>()
    private var informationIndex = 0
    private var manufacturerName = ""
    private var firmwareRevision = ""
    private var notificationIndex = 0
    private var pendingDescriptor: BluetoothGattDescriptor? = null
    private var pendingWrite: PendingWrite? = null
    private var writeSerial = 0
    private var phase = Phase.CONNECTING
    private val finished get() = operation.finished
    private val inputPolling = onInputFrame?.let { frame ->
        Q36InputPolling(
            schedule = { delay, action -> operation.post(delay, action) },
            request = { value, afterWrite ->
                val source = gatt
                val target = control
                source != null && target != null && write(source, target, value, afterWrite)
            },
            onFrame = frame,
            onFailure = { message -> fail(IllegalStateException(message)) },
        )
    }
    private val configuration = Q36MotionConfiguration(
        writePayload = writePayload,
        isolateRightStick = inputPolling != null,
        read = ::sendReadRequest,
        write = ::sendSensorWrite,
        onVerified = ::onConfigurationVerified,
    )

    suspend fun run(): Q36MotionSettings = operation.run {
        operation.post(15_000L) {
            when {
                inputPolling == null -> fail(IllegalStateException("Q36 体感配置读取超时，请确认手柄处于 K 档并已重新连接"))
                phase == Phase.CONFIGURING -> fail(IllegalStateException("Q36 右轴隔离配置读取或回读校验超时"))
                else -> inputPolling.checkInitialTimeout()
            }
        }
        start()
    }

    private fun start() {
        report("正在确认 Q36 K 档输入设备")
        if (!inputDevice.isQ36ProKMode()) {
            return fail(IllegalArgumentException("仅支持 Q36 Pro K 档的厂商体感配置"))
        }
        val inputs = app.getSystemService(InputManager::class.java)
            ?: return fail(IllegalStateException("无法获取系统输入设备列表"))
        val selected = inputs.inputDeviceIds.asSequence().mapNotNull { inputs.getInputDevice(it) }.singleOrNull {
            it.isExternal && !it.isVirtual && isHardwareKeySource(it.sources) &&
                it.descriptor == inputDevice.id && it.vendorId == inputDevice.vendorId &&
                it.productId == inputDevice.productId
        }
        if (selected == null) return fail(IllegalStateException("无法唯一确认所选 Q36 Pro 外接设备"))
        val manager = app.getSystemService(BluetoothManager::class.java)
            ?: return fail(IllegalStateException("系统未提供蓝牙服务"))
        val adapter = manager.adapter ?: return fail(IllegalStateException("系统未提供蓝牙适配器"))
        if (!adapter.isEnabled) return fail(IllegalStateException("蓝牙未开启"))
        val peer = adapter.bondedDevices.singleOrNull { candidate ->
            q36BluetoothNameMatches(inputDevice.name, candidate.name.orEmpty())
        } ?: return fail(IllegalStateException("无法匹配 Q36 Pro 蓝牙设备，请保持 K 档连接后重试"))
        report("正在连接 Q36 GATT")
        gatt = peer.connectGatt(app, false, this, BluetoothDevice.TRANSPORT_LE)
            ?: return fail(IllegalStateException("无法创建 Q36 Pro GATT 连接"))
    }

    override fun onConnectionStateChange(source: BluetoothGatt, status: Int, newState: Int) {
        operation.post {
            if (source !== gatt || finished) return@post
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                fail(IllegalStateException("Q36 Pro GATT 连接失败，状态码 $status"))
            } else if (newState == BluetoothProfile.STATE_CONNECTED && phase == Phase.CONNECTING) {
                if (inputPolling == null) {
                    discoverServices(source)
                } else {
                    phase = Phase.NEGOTIATING_MTU
                    report("正在协商 Q36 实时输入 MTU")
                    if (!source.requestMtu(64)) fail(IllegalStateException("无法请求 Q36 实时输入 MTU"))
                }
            }
        }
    }

    override fun onMtuChanged(source: BluetoothGatt, mtu: Int, status: Int) {
        operation.post {
            if (source !== gatt || phase != Phase.NEGOTIATING_MTU) return@post
            if (status != BluetoothGatt.GATT_SUCCESS || mtu < 35) {
                return@post fail(IllegalStateException("Q36 实时输入需要至少 35 字节 MTU，当前 $mtu，状态码 $status"))
            }
            discoverServices(source)
        }
    }

    private fun discoverServices(source: BluetoothGatt) {
        report("正在发现 Q36 服务")
        phase = Phase.DISCOVERING
        if (!source.discoverServices()) fail(IllegalStateException("无法发现 Q36 Pro GATT 服务"))
    }

    override fun onServicesDiscovered(source: BluetoothGatt, status: Int) {
        operation.post {
            if (source !== gatt || phase != Phase.DISCOVERING) return@post
            if (status != BluetoothGatt.GATT_SUCCESS) {
                return@post fail(IllegalStateException("Q36 Pro GATT 服务发现失败，状态码 $status"))
            }
            val controlService = source.getService(CONTROL_SERVICE)
                ?: return@post fail(IllegalStateException("未找到 Q36 厂商控制服务"))
            control = controlService.getCharacteristic(CONTROL_CHARACTERISTIC)
                ?: return@post fail(IllegalStateException("未找到 Q36 厂商写入特征"))
            val genericService = source.getService(GENERIC_SERVICE)
            handshakeTarget = genericService?.getCharacteristic(HANDSHAKE_CHARACTERISTIC)
            notifications = listOfNotNull(
                source.getService(CONTROL_SERVICE)?.getCharacteristic(NOTIFY_CHARACTERISTIC),
                genericService?.getCharacteristic(GENERIC_NOTIFY_CHARACTERISTIC),
            ).filter { characteristic ->
                characteristic.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                    BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
            }
            if (notifications.isEmpty()) {
                return@post fail(IllegalStateException("未找到 Q36 体感配置通知特征"))
            }
            if (inputPolling != null && notifications.none { it.uuid == NOTIFY_CHARACTERISTIC }) {
                return@post fail(IllegalStateException("未找到 Q36 实时输入通知特征"))
            }
            report("正在订阅 Q36 配置通知")
            notificationIndex = 0
            val information = source.getService(DEVICE_INFORMATION_SERVICE)
            informationReads = if (inputPolling != null) emptyList() else listOfNotNull(
                information?.getCharacteristic(MANUFACTURER_CHARACTERISTIC),
                information?.getCharacteristic(FIRMWARE_CHARACTERISTIC),
            )
            informationIndex = 0
            phase = Phase.READING_INFORMATION
            readNextInformation(source)
        }
    }

    private fun readNextInformation(source: BluetoothGatt) {
        val characteristic = informationReads.getOrNull(informationIndex)
        if (characteristic == null) {
            enableNextNotification(source)
            return
        }
        if (!source.readCharacteristic(characteristic)) {
            informationIndex++
            readNextInformation(source)
        }
    }

    override fun onCharacteristicRead(
        source: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        status: Int,
    ) {
        onInformationRead(source, characteristic, value, status)
    }

    @Deprecated("Android 12 and earlier")
    @Suppress("DEPRECATION")
    override fun onCharacteristicRead(
        source: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        status: Int,
    ) {
        if (Build.VERSION.SDK_INT < 33) {
            onInformationRead(source, characteristic, characteristic.value ?: byteArrayOf(), status)
        }
    }

    private fun onInformationRead(
        source: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        status: Int,
    ) {
        operation.post {
            if (source !== gatt || phase != Phase.READING_INFORMATION ||
                characteristic !== informationReads.getOrNull(informationIndex)
            ) return@post
            if (status == BluetoothGatt.GATT_SUCCESS) {
                val text = value.toString(Charsets.UTF_8).trim { it == '\u0000' || it.isWhitespace() }.take(128)
                when (characteristic.uuid) {
                    MANUFACTURER_CHARACTERISTIC -> manufacturerName = text
                    FIRMWARE_CHARACTERISTIC -> firmwareRevision = text
                }
            }
            informationIndex++
            readNextInformation(source)
        }
    }

    private fun enableNextNotification(source: BluetoothGatt) {
        if (notificationIndex >= notifications.size) return sendHandshake(source)
        val characteristic = notifications[notificationIndex]
        if (!source.setCharacteristicNotification(characteristic, true)) {
            return fail(IllegalStateException("无法开启 Q36 体感配置通知"))
        }
        val descriptor = characteristic.getDescriptor(CLIENT_CONFIG_DESCRIPTOR)
            ?: return fail(IllegalStateException("Q36 通知特征缺少 CCCD"))
        pendingDescriptor = descriptor
        descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        if (!writeDescriptor(source, descriptor)) {
            pendingDescriptor = null
            fail(IllegalStateException("无法写入 Q36 通知订阅"))
        }
    }

    override fun onDescriptorWrite(source: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
        operation.post {
            if (source !== gatt || finished || descriptor !== pendingDescriptor) return@post
            pendingDescriptor = null
            if (status != BluetoothGatt.GATT_SUCCESS) {
                return@post fail(IllegalStateException("Q36 通知订阅失败，状态码 $status"))
            }
            notificationIndex++
            enableNextNotification(source)
        }
    }

    private fun sendHandshake(source: BluetoothGatt) {
        val target = handshakeTarget
            ?: return fail(IllegalStateException("未找到 Q36 握手特征"))
        report("正在初始化 Q36 配置通道")
        phase = Phase.HANDSHAKING
        val started = write(source, target, Q36MotionProtocolCodec.handshake) {
            phase = Phase.CONFIGURING
            configuration.start()
        }
        if (!started) {
            return fail(IllegalStateException("无法发送 Q36 厂商握手"))
        }
    }

    private fun sendSensorWrite(frame: ByteArray, afterWrite: () -> Unit) {
        report("正在写入 Q36 体感配置")
        val source = gatt
        val target = control
        if (source == null || target == null || !write(source, target, frame, afterWrite)) {
            fail(IllegalStateException("无法发送 Q36 体感配置保存"))
        }
    }

    private fun sendReadRequest(afterWrite: () -> Unit) {
        report("正在读取 Q36 体感配置")
        val source = gatt
        val target = control
        // The input client paces no-response writes, even when a reply arrives immediately.
        val completion = if (inputPolling != null) afterWrite else null
        if (source == null || target == null || !write(source, target, Q36MotionProtocolCodec.request, completion)) {
            fail(IllegalStateException("无法发送 Q36 体感配置查询"))
        } else if (completion == null) {
            afterWrite()
        }
    }

    private fun onConfigurationVerified(settings: Q36MotionSettings) {
        if (inputPolling == null) {
            finish(settings.copy(manufacturerName = manufacturerName, firmwareRevision = firmwareRevision))
        } else {
            phase = Phase.STREAMING
            report("正在初始化 Q36 实时输入")
            val flags = settings.flags.toString(16).padStart(2, '0')
            Log.i("KeyWeaveQ36", "motion channel ready stick=right gate=software flags=0x$flags")
            inputPolling.initialize()
        }
    }

    override fun onCharacteristicChanged(source: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        onNotification(source, characteristic, value)
    }

    @Deprecated("Android 12 and earlier")
    @Suppress("DEPRECATION")
    override fun onCharacteristicChanged(source: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        if (Build.VERSION.SDK_INT < 33) {
            onNotification(source, characteristic, characteristic.value ?: byteArrayOf())
        }
    }

    private fun onNotification(source: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        val frame = value.copyOf()
        operation.post {
            if (source !== gatt || finished || characteristic !in notifications) return@post
            if (inputPolling != null && characteristic.uuid != NOTIFY_CHARACTERISTIC) return@post
            when (phase) {
                Phase.CONFIGURING -> configuration.accept(frame)
                Phase.STREAMING -> inputPolling?.accept(frame)
                else -> Unit
            }
        }
    }

    private fun write(
        source: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        afterWrite: (() -> Unit)? = null,
    ): Boolean {
        if (finished || pendingWrite != null) return false
        val acknowledged = inputPolling == null &&
            characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
        val writeType = if (acknowledged) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        val serial = ++writeSerial
        pendingWrite = afterWrite?.let { PendingWrite(source, characteristic, serial, acknowledged, it) }
        val accepted = submitWrite(source, characteristic, value, writeType)
        if (!accepted) pendingWrite = null
        if (accepted && afterWrite != null && !acknowledged) {
            operation.post(120L) { completeWrite(source, characteristic, serial) }
        }
        return accepted
    }

    private fun submitWrite(
        source: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        writeType: Int,
    ): Boolean {
        characteristic.writeType = writeType
        return if (Build.VERSION.SDK_INT >= 33) {
            source.writeCharacteristic(characteristic, value, characteristic.writeType) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.setValue(value) && source.writeCharacteristic(characteristic)
        }
    }

    override fun onCharacteristicWrite(
        source: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        status: Int,
    ) {
        operation.post {
            val pending = pendingWrite
            if (source !== gatt || finished || pending == null || pending.characteristic !== characteristic ||
                pending.serial != writeSerial || !pending.acknowledged
            ) return@post
            if (status != BluetoothGatt.GATT_SUCCESS) {
                pendingWrite = null
                fail(IllegalStateException("Q36 控制命令写入失败，状态码 $status"))
            } else {
                completeWrite(source, characteristic, pending.serial)
            }
        }
    }

    private fun completeWrite(source: BluetoothGatt, characteristic: BluetoothGattCharacteristic, serial: Int) {
        val pending = pendingWrite ?: return
        if (pending.source !== source || pending.characteristic !== characteristic || pending.serial != serial) return
        pendingWrite = null
        pending.afterWrite()
    }

    private fun writeDescriptor(source: BluetoothGatt, descriptor: BluetoothGattDescriptor): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            source.writeDescriptor(descriptor, descriptor.value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            source.writeDescriptor(descriptor)
        }

    private fun finish(value: Q36MotionSettings) {
        operation.finish(value)
    }

    private fun fail(error: Throwable) {
        operation.fail(error)
    }

    override fun close() {
        operation.close()
    }

    fun close(onClosed: () -> Unit) {
        operation.close(onClosed)
    }

    private fun releaseGatt(onClosed: () -> Unit) {
        inputPolling?.close()
        val source = gatt
        val target = control
        val subscribed = notifications
        val restoreInput = inputPolling != null && phase == Phase.STREAMING
        val waitForWrite = inputPolling != null && pendingWrite?.acknowledged == false
        gatt = null
        control = null
        handshakeTarget = null
        notifications = emptyList()
        informationReads = emptyList()
        pendingDescriptor = null
        pendingWrite = null
        Q36InputShutdown(
            schedule = { delay, action -> operation.postRelease(delay, action) },
            request = { value ->
                source != null && target != null && submitWrite(
                    source, target, value, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE,
                )
            },
            release = {
                if (source != null) {
                    subscribed.forEach { runCatching { source.setCharacteristicNotification(it, false) } }
                    runCatching { source.disconnect() }
                    runCatching { source.close() }
                }
                onClosed()
            },
        ).close(restoreInput = restoreInput, waitForWrite = waitForWrite)
    }

    private fun report(message: String) {
        operation.post {
            progress(message)
        }
    }

    private enum class Phase { CONNECTING, NEGOTIATING_MTU, DISCOVERING, READING_INFORMATION, HANDSHAKING, CONFIGURING, STREAMING }

    private data class PendingWrite(
        val source: BluetoothGatt,
        val characteristic: BluetoothGattCharacteristic,
        val serial: Int,
        val acknowledged: Boolean,
        val afterWrite: () -> Unit,
    )

    private companion object {
        val DEVICE_INFORMATION_SERVICE = UUID.fromString("0000180A-0000-1000-8000-00805F9B34FB")
        val MANUFACTURER_CHARACTERISTIC = UUID.fromString("00002A29-0000-1000-8000-00805F9B34FB")
        val FIRMWARE_CHARACTERISTIC = UUID.fromString("00002A26-0000-1000-8000-00805F9B34FB")
        val CONTROL_SERVICE = UUID.fromString("95990001-1111-6666-8888-0123456789AB")
        val CONTROL_CHARACTERISTIC = UUID.fromString("95990002-1111-6666-8888-0123456789AB")
        val NOTIFY_CHARACTERISTIC = UUID.fromString("95990003-1111-6666-8888-0123456789AB")
        val GENERIC_SERVICE = UUID.fromString("0000FFFF-0000-1000-8000-00805F9B34FB")
        val GENERIC_NOTIFY_CHARACTERISTIC = UUID.fromString("0000FF11-0000-1000-8000-00805F9B34FB")
        val HANDSHAKE_CHARACTERISTIC = UUID.fromString("0000FF22-0000-1000-8000-00805F9B34FB")
        val CLIENT_CONFIG_DESCRIPTOR = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
    }
}
