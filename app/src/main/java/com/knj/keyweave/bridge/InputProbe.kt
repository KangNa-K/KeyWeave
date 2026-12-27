package com.knj.keyweave.bridge

import android.hardware.input.InputManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import com.knj.keyweave.runtime.isHidDeviceSource
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class InputProbe(
    private val manager: InputManager,
    private val handler: Handler,
    private val device: DeviceIdentity,
    private val token: IBinder,
    private val update: (String) -> Unit,
    private val wheelsOnly: Boolean = false,
    private val gyroOnly: Boolean = false,
    private val stickOnly: Boolean = false,
) : Closeable, InputManager.InputDeviceListener {
    private val stopped = AtomicBoolean()
    val closed get() = stopped.get()
    private var runtimeId: Int? = null
    private var job: Job? = null
    private var detach: (() -> Unit)? = null
    private val listener = object : IInputProbeListener.Stub() {
        override fun onUpdate(message: String, finished: Boolean) {
            handler.post {
                if (finished) finish(message) else if (!closed) update(message)
            }
        }
    }
    val listenerToken: IBinder get() = listener.asBinder()

    fun start(scope: CoroutineScope, bridge: IKeyInjection?, lock: Mutex, onClose: () -> Unit) {
        detach = onClose
        if (bridge == null) return finish("Shizuku 桥接未连接")
        if (device.transport != Transport.HID || device.id.isBlank()) return finish("请选择外接 HID 设备")
        try {
            manager.registerInputDeviceListener(this, handler)
            runtimeId = resolve() ?: return finish("外接设备未连接或标识不唯一")
        } catch (_: Exception) {
            return finish("无法确认外接设备")
        }
        job = scope.launch(Dispatchers.IO) {
            lock.withLock {
                if (closed) return@withLock
                try {
                    val started = runCatching {
                        if (stickOnly) {
                            bridge.startStick(token, device.id, device.name, device.vendorId, device.productId, listener)
                        } else if (gyroOnly) {
                            bridge.startGyro(token, device.id, device.name, device.vendorId, device.productId, listener)
                        } else if (wheelsOnly) {
                            bridge.startWheels(token, device.id, device.name, device.vendorId, device.productId, listener)
                        } else {
                            bridge.startInputProbe(token, device.id, device.name, device.vendorId, device.productId, listener)
                        }
                    }.getOrDefault(false)
                    if (started) awaitCancellation()
                } finally {
                    runCatching {
                        if (stickOnly) bridge.stopStick(listener)
                        else if (gyroOnly) bridge.stopGyro(listener)
                        else bridge.stopInputProbe(listener)
                    }
                }
            }
        }.also { task -> task.invokeOnCompletion { handler.post { finish("输入诊断已停止") } } }
    }

    private fun resolve(): Int? {
        val current = manager.inputDeviceIds.map { manager.getInputDevice(it) ?: return null }
            .singleOrNull { it.descriptor == device.id } ?: return null
        return current.id.takeIf {
            !current.isVirtual && current.isExternal && isHidDeviceSource(current.sources) &&
                current.name == device.name && current.vendorId == device.vendorId && current.productId == device.productId
        }
    }

    override fun onInputDeviceAdded(deviceId: Int) = recheck()
    override fun onInputDeviceChanged(deviceId: Int) = recheck()
    override fun onInputDeviceRemoved(deviceId: Int) {
        if (runtimeId == deviceId) finish("外接设备已断开") else recheck()
    }

    private fun recheck() {
        if (!closed && runCatching { resolve() }.getOrNull() != runtimeId) finish("设备已断开或标识不唯一")
    }

    fun disconnect() = finish("Shizuku 桥接已断开")

    private fun finish(message: String?) {
        if (!stopped.compareAndSet(false, true)) return
        fun cleanup() {
            job?.cancel()
            runCatching { manager.unregisterInputDeviceListener(this) }
            detach?.invoke()
            if (message != null) update(message)
        }
        if (Looper.myLooper() == handler.looper) cleanup() else handler.post { cleanup() }
    }

    override fun close() = finish(null)
}
