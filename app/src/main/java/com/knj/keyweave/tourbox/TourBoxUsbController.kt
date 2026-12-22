package com.knj.keyweave.tourbox

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.knj.keyweave.model.DeviceIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/** USB permission, candidate selection and CDC session. State is confined to the main thread. */
internal class TourBoxUsbController(
    context: Context,
    private val haptics: () -> Map<TourBoxWheel, TourBoxHapticSetting>,
    private val onStatus: (TourBoxStatus) -> Unit,
    private val onInput: (List<TourBoxControlEvent>, Long) -> Unit,
) {
    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(UsbManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val portLock = Mutex()
    private val permissionAction = "${appContext.packageName}.TOURBOX_USB_PERMISSION.${UUID.randomUUID()}"
    private var nextRequestId = 0
    private var permissionRequest: PermissionRequest? = null
    private var activeSession: Session? = null
    private var enabled = false
    private var selectedName: String? = null
    private var offeredCandidates = emptyMap<String, String>()
    private val rejectedNames = mutableSetOf<String>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!enabled) return
            when (intent.action) {
                permissionAction -> onPermissionResult(intent.getIntExtra(REQUEST_ID, -1))
                UsbManager.ACTION_USB_DEVICE_ATTACHED, UsbManager.ACTION_USB_DEVICE_DETACHED -> refresh()
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(permissionAction)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun connect() {
        enabled = true
        refresh(requestAccess = true)
    }

    fun confirm(name: String) {
        if (!enabled) return
        val deviceName = offeredCandidates[name] ?: return
        val device = attachedDevices()[deviceName]
        if (device == null || deviceName in rejectedNames) {
            refresh()
            return
        }
        selectedName = deviceName
        connectTo(device, requestAccess = true)
    }

    fun disconnect() {
        enabled = false
        selectedName = null
        offeredCandidates = emptyMap()
        cancelPermissionRequest()
        endSession()
    }

    fun close() {
        disconnect()
        appContext.unregisterReceiver(receiver)
        scope.cancel()
    }

    private fun attachedDevices() = usbManager?.deviceList.orEmpty().filterValues(TourBoxUsbPort::matches)

    private fun refresh(requestAccess: Boolean = false) {
        val attached = attachedDevices()
        rejectedNames.retainAll(attached.keys)
        val currentName = activeSession?.deviceName ?: permissionRequest?.deviceName
        if (currentName != null && currentName in attached) return
        cancelPermissionRequest()
        endSession()
        val candidates = attached.filterKeys { it !in rejectedNames }
        val selected = selectedName?.let(candidates::get)
        if (selected == null) selectedName = null

        val trusted = candidates.values.singleOrNull()?.takeUnless { it.requiresConfirmation() }
        val device = selected ?: trusted
        when {
            device != null -> connectTo(device, requestAccess)
            candidates.isNotEmpty() -> {
                offeredCandidates = candidates.toSortedMap().values.associate {
                    "${it.displayName()} · ${it.deviceName}" to it.deviceName
                }
                val status = TourBoxStatus("请选择要连接的 TourBox USB 设备。", false, offeredCandidates.keys.toList())
                onStatus(status)
            }
            rejectedNames.isNotEmpty() -> report("未收到有效的 TourBox 握手响应。请重新插拔后重试。")
            usbManager == null -> report("此设备不支持 USB 主机模式。")
            else -> report("未找到 TourBox USB 设备。请连接后重试。")
        }
    }

    private fun connectTo(device: UsbDevice, requestAccess: Boolean) {
        val manager = usbManager ?: return
        when {
            manager.hasPermission(device) -> start(manager, device)
            requestAccess -> requestPermission(manager, device)
            else -> report("已找到 ${device.displayName()}。请点「连接 USB」授权。")
        }
    }

    private fun requestPermission(manager: UsbManager, device: UsbDevice) {
        val id = ++nextRequestId
        val intent = Intent(permissionAction).setPackage(appContext.packageName).putExtra(REQUEST_ID, id)
        // The immutable intent identifies the request. Query UsbManager for the grant itself.
        val pending = PendingIntent.getBroadcast(
            appContext, id, intent, PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE,
        )
        permissionRequest = PermissionRequest(id, device.deviceName, pending)
        report("等待 USB 访问授权…", connecting = true)
        try {
            manager.requestPermission(device, pending)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not request TourBox USB permission", error)
            pending.cancel()
            permissionRequest = null
            report("无法请求 USB 授权，请重新插拔后重试。")
        }
    }

    private fun onPermissionResult(requestId: Int) {
        val request = permissionRequest?.takeIf { it.id == requestId } ?: return
        permissionRequest = null
        val manager = usbManager ?: return
        val device = attachedDevices()[request.deviceName]
        when {
            device == null -> refresh()
            manager.hasPermission(device) -> start(manager, device)
            else -> report("USB 访问未获授权。请点「连接 USB」重试。")
        }
    }

    private fun start(manager: UsbManager, device: UsbDevice) {
        if (activeSession != null) return
        val session = Session(device.deviceName)
        activeSession = session
        report("正在初始化 ${device.displayName()} USB 连接…", connecting = true)
        session.job = scope.launch {
            try {
                portLock.withLock {
                    withContext(Dispatchers.IO) {
                        TourBoxUsbPort.open(manager, device).use { runPort(session, device, it) }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (activeSession !== session) return@launch
                Log.w(TAG, "TourBox USB session failed", error)
                activeSession = null
                when {
                    error is InvalidUnlockReplyException -> {
                        rejectedNames += device.deviceName
                        refresh()
                    }
                    device.deviceName !in attachedDevices() -> refresh()
                    error is IOException -> report("USB 连接失败，${error.message}。")
                    else -> report("USB 连接中断。请点「连接 USB」重试。")
                }
            }
        }
    }

    private fun cancelPermissionRequest() {
        val request = permissionRequest
        permissionRequest = null
        request?.intent?.cancel()
    }

    private fun endSession() {
        val session = activeSession
        activeSession = null
        session?.job?.cancel()
    }

    private suspend fun runPort(session: Session, device: UsbDevice, port: TourBoxUsbPort) {
        val buffer = ByteArray(256)
        readSetupReplies(port, buffer, 100)
        port.write(TourBoxProtocol.unlockCommand())
        val reply = readSetupReplies(port, buffer, 500)
        if (device.requiresUnlockReply() && !TourBoxProtocol.isUsbUnlockReply(reply)) {
            throw InvalidUnlockReplyException()
        }
        val identity = TourBoxDeviceIdentity.usb(
            device.vendorId, device.productId, device.manufacturerName, device.productName, device.authorizedSerial(),
        )
        val supportsHaptics = TourBoxDeviceIdentity.supportsHaptics(identity)
        var lastSettings = if (supportsHaptics) haptics() else emptyMap()
        // The configuration frame also enables the device's input reporting.
        port.write(TourBoxProtocol.configurationCommand(lastSettings))
        readSetupReplies(port, buffer, 150)
        val connectedMessage = "${identity.name} 已通过 USB 连接"
        withContext(Dispatchers.Main) {
            if (activeSession === session) {
                report(connectedMessage, identity)
            }
        }
        var consecutiveReadErrors = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val settings = if (supportsHaptics) haptics() else emptyMap()
            if (settings != lastSettings) {
                lastSettings = settings
                val failed = try {
                    port.write(TourBoxProtocol.configurationCommand(settings))
                    false
                } catch (error: IOException) {
                    Log.w(TAG, "TourBox USB haptics write failed", error)
                    true
                }
                withContext(Dispatchers.Main) {
                    if (activeSession === session) report(connectedMessage, identity, failed)
                }
            }
            val readStarted = SystemClock.elapsedRealtime()
            val count = port.read(buffer)
            // Android reports both timeouts and read failures as -1. Count fast failures only.
            if (count < 0 && SystemClock.elapsedRealtime() - readStarted < 50) {
                consecutiveReadErrors++
                if (consecutiveReadErrors >= 5 || usbManager?.deviceList?.containsKey(device.deviceName) != true) {
                    throw IOException("TourBox USB 输入端点不可用，请重新插拔后重试")
                }
                delay(50)
                continue
            }
            consecutiveReadErrors = 0
            if (count <= 0) continue
            val receivedAt = SystemClock.uptimeMillis()
            val events = TourBoxProtocol.decodeNotification(buffer, count)
            if (events.isNotEmpty()) withContext(Dispatchers.Main) {
                if (activeSession === session) onInput(events, receivedAt)
            }
        }
    }

    private suspend fun readSetupReplies(port: TourBoxUsbPort, buffer: ByteArray, durationMs: Long): ByteArray {
        // Keep one extra byte to distinguish an overlong reply from a valid one.
        val reply = ByteArray(TourBoxProtocol.USB_UNLOCK_REPLY_SIZE + 1)
        var received = 0
        val deadline = SystemClock.elapsedRealtime() + durationMs
        while (true) {
            currentCoroutineContext().ensureActive()
            val started = SystemClock.elapsedRealtime()
            val remaining = deadline - started
            if (remaining <= 0) return reply.copyOf(received)
            val count = port.read(buffer, minOf(remaining, 100).toInt())
            if (count > 0) {
                val copied = minOf(count, reply.size - received)
                buffer.copyInto(reply, destinationOffset = received, endIndex = copied)
                received += copied
            } else if (SystemClock.elapsedRealtime() - started < 10) {
                delay(10)
            }
        }
    }

    private fun UsbDevice.displayName() =
        TourBoxDeviceIdentity.usbName(vendorId, productId, manufacturerName, productName)

    private fun UsbDevice.authorizedSerial(): String? = try {
        if (usbManager?.hasPermission(this) == true) serialNumber else null
    } catch (_: SecurityException) {
        // Permission can change between the check and Android's serial-number lookup.
        null
    }

    private fun UsbDevice.requiresUnlockReply() =
        TourBoxDeviceIdentity.requiresUsbUnlockReply(vendorId, productId, manufacturerName, productName)

    private fun UsbDevice.requiresConfirmation() =
        TourBoxDeviceIdentity.requiresUsbConfirmation(vendorId, productId, manufacturerName, productName)

    private fun report(
        text: String,
        device: DeviceIdentity? = null,
        hapticWriteFailed: Boolean = false,
        connecting: Boolean = false,
    ) {
        offeredCandidates = emptyMap()
        onStatus(TourBoxStatus(
            text, connected = device != null, device = device, hapticWriteFailed = hapticWriteFailed, connecting = connecting,
        ))
    }

    private class Session(val deviceName: String) {
        var job: Job? = null
    }

    private data class PermissionRequest(val id: Int, val deviceName: String, val intent: PendingIntent)

    private class InvalidUnlockReplyException : IOException("USB device did not return a valid TourBox unlock reply")

    private companion object {
        const val TAG = "TourBoxUsb"
        const val REQUEST_ID = "permission_request_id"
    }
}
