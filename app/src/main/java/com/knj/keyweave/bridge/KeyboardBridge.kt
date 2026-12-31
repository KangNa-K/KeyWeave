package com.knj.keyweave.bridge

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.os.Binder
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import com.knj.keyweave.BuildConfig
import com.knj.keyweave.model.DeviceBattery
import com.knj.keyweave.model.JoyConBatterySample
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.joyConBattery
import java.io.Closeable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class KeyboardBridge(context: Context, private val scope: CoroutineScope) {
    enum class State(val label: String) {
        OFFLINE("请启动 Shizuku"), PERMISSION("等待授权"), CONNECTING("正在连接"),
        READY("键盘输出可用"), FAILED("键盘桥接不可用"),
    }

    private val handler = Handler(Looper.getMainLooper())
    private val inputManager = context.getSystemService(InputManager::class.java)
    private var probe: InputProbe? = null
    private val probeLock = Mutex()
    private val gyros = mutableSetOf<InputProbe>()
    private val sticks = mutableSetOf<InputProbe>()

    fun startInputProbe(device: DeviceIdentity, onUpdate: (String) -> Unit): Closeable {
        val next = InputProbe(inputManager, handler, device, token, onUpdate)
        handler.post {
            if (!next.closed) {
                probe?.close()
                probe = next
                next.start(scope, lease(), probeLock) { if (probe === next) probe = null }
            }
        }
        return next
    }
    internal fun startWheels(device: DeviceIdentity, onUpdate: (String) -> Unit): InputProbe {
        val next = InputProbe(inputManager, handler, device, token, onUpdate, wheelsOnly = true)
        handler.post {
            if (!next.closed) next.start(scope, lease(), Mutex()) {}
        }
        return next
    }

    internal fun startGyro(device: DeviceIdentity, onUpdate: (String) -> Unit): InputProbe {
        val next = InputProbe(inputManager, handler, device, token, onUpdate, gyroOnly = true)
        handler.post {
            if (!next.closed) {
                gyros.add(next)
                next.start(scope, lease(), Mutex()) { gyros.remove(next) }
            }
        }
        return next
    }

    internal fun startStick(device: DeviceIdentity, onUpdate: (String) -> Unit): InputProbe {
        val next = InputProbe(inputManager, handler, device, token, onUpdate, stickOnly = true)
        handler.post {
            if (!next.closed) {
                sticks.add(next)
                next.start(scope, lease(), Mutex()) { sticks.remove(next) }
            }
        }
        return next
    }

    private val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, KeyInjectionService::class.java.name))
        .daemon(false).tag("keyweave-keyboard").processNameSuffix("keyboard")
        .debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE + BRIDGE_REVISION)
    private val token = Binder()
    internal val joyConRumbleClient: IBinder get() = token
    private val mutableState = MutableStateFlow(State.OFFLINE)
    val state = mutableState.asStateFlow()
    @Volatile private var remote: IKeyInjection? = null
    private var connection: ServiceConnection? = null
    private var boundTo: IBinder? = null
    private var timeout: Job? = null
    private var teardown: Job? = null
    private var bindingStarted = false

    init {
        Shizuku.addBinderReceivedListenerSticky { handler.post { refresh() } }
        Shizuku.addBinderDeadListener { handler.post { refresh() } }
        Shizuku.addRequestPermissionResultListener { request, _ ->
            if (request == PERMISSION_REQUEST) handler.post { refresh(retry = true) }
        }
    }

    fun refresh(retry: Boolean = false) {
        val shizukuBinder = Shizuku.getBinder()?.takeIf { it.isBinderAlive }
        if (shizukuBinder == null) {
            clear()
            mutableState.value = State.OFFLINE
            return
        }
        if (!permitted()) {
            clear()
            mutableState.value = State.PERMISSION
            return
        }
        if (connection != null && boundTo == shizukuBinder && !retry) return
        clear()
        boundTo = shizukuBinder
        val candidate = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (connection !== this) return
                val thisConnection = this
                val bridge = IKeyInjection.Stub.asInterface(binder)
                scope.launch {
                    val ready = withContext(Dispatchers.IO) {
                        runCatching { bridge.attachClient(token) && bridge.isReady() }.getOrDefault(false)
                    }
                    if (connection === thisConnection) {
                        timeout?.cancel()
                        if (ready) {
                            remote = bridge
                            mutableState.value = State.READY
                        } else fail(retryOnce = !retry)
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                if (connection === this) {
                    fail(retryOnce = remote != null || !retry)
                }
            }
        }
        connection = candidate
        mutableState.value = State.CONNECTING
        timeout = scope.launch {
            teardown?.join()
            if (connection !== candidate) return@launch
            bindingStarted = true
            if (runCatching { Shizuku.bindUserService(args, candidate) }.isFailure) {
                fail(retryOnce = !retry)
                return@launch
            }
            delay(7_000)
            if (connection === candidate && remote == null) fail(retryOnce = !retry)
        }
    }

    fun requestPermission(): Boolean {
        if (!Shizuku.pingBinder()) return false
        return runCatching {
            if (permitted()) refresh(retry = true) else Shizuku.requestPermission(PERMISSION_REQUEST)
            true
        }.getOrDefault(false)
    }

    fun lease(): IKeyInjection? = remote?.takeIf { it.asBinder().isBinderAlive && state.value == State.READY }

    internal suspend fun readJoyConBattery(device: DeviceIdentity, runtimeId: Int): DeviceBattery? {
        val bridge = lease() ?: return null
        val status = withContext(Dispatchers.IO) {
            runCatching {
                bridge.readJoyConBatteryStatus(token, device.id, device.name, device.vendorId, device.productId, runtimeId)
            }.getOrDefault(-1)
        }
        return joyConBattery(status)
    }

    internal suspend fun readJoyConBatterySample(device: DeviceIdentity, runtimeId: Int): JoyConBatterySample? {
        val bridge = lease() ?: return null
        val reply = withContext(Dispatchers.IO) {
            runCatching {
                bridge.readJoyConBatterySample(token, device.id, device.name, device.vendorId, device.productId, runtimeId)
            }.getOrNull()
        } ?: return null
        if (reply.size != 2 || reply[0] !in 0..255 || lease() !== bridge) return null
        return JoyConBatterySample(reply[0], reply[1].takeIf { it > 0 })
    }

    private fun permitted(): Boolean = runCatching {
        !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private fun fail(retryOnce: Boolean) {
        // A timed-out start leaves a pending service record in Shizuku. Reusing
        // that record never starts another process, even after the provider recovers.
        clear(removeFailedService = remote == null)
        mutableState.value = State.FAILED
        // After an in-place update Shizuku can deliver its binder before its
        // provider is ready to start the user service. Allow one delayed retry.
        if (retryOnce) {
            timeout = scope.launch {
                delay(1_500)
                if (state.value == State.FAILED) refresh(retry = true)
            }
        }
    }

    private fun clear(removeFailedService: Boolean = false) {
        probe?.disconnect()
        gyros.toList().forEach { it.disconnect() }
        sticks.toList().forEach { it.disconnect() }
        timeout?.cancel()
        timeout = null
        val old = remote
        remote = null
        val previous = connection
        val needsUnbind = bindingStarted
        connection = null
        boundTo = null
        bindingStarted = false
        if (previous != null && needsUnbind) {
            val lastTeardown = teardown
            teardown = scope.launch(Dispatchers.IO) {
                lastTeardown?.join()
                runCatching { old?.releaseAll() }
                runCatching { Shizuku.unbindUserService(args, previous, removeFailedService) }
            }
        }
    }

    private companion object {
        const val PERMISSION_REQUEST = 5101
        const val BRIDGE_REVISION = 26
    }
}
