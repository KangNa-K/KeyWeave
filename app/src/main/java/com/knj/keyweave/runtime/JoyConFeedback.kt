package com.knj.keyweave.runtime

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice
import com.knj.keyweave.bridge.IInputProbeListener
import com.knj.keyweave.bridge.IKeyInjection
import com.knj.keyweave.bridge.KeyboardBridge
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.JoyConRumblePulse
import com.knj.keyweave.model.JoyConRumbleSettings
import com.knj.keyweave.model.JoyConRumbleSettings.Companion.MAX_PULSE_AGE_MS
import com.knj.keyweave.model.JoyConRumbleSettings.Companion.MIN_PULSE_GAP_MS
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.isJoyCon2Ble
import com.knj.keyweave.model.joyConLayout
import com.knj.keyweave.ui.UiJoyConRumbleStatus
import com.knj.keyweave.runtime.joycon2.JoyCon2RumbleOutput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Accents the first emitted output and sends a lighter pulse for each subsequent step. */
internal class JoyConPulse(private val trigger: (first: Boolean, intervalMs: Long?) -> Unit) {
    private var started = false

    fun start() {
        if (started) return
        started = true
        trigger(true, null)
    }

    fun step(intervalMs: Long) {
        val first = !started
        started = true
        trigger(first, intervalMs)
    }
}

internal class JoyConFeedback(
    context: Context,
    private val scope: CoroutineScope,
    private val bridge: KeyboardBridge,
    private val hid: HidDevices,
    private val config: StateFlow<MappingConfig>,
    private val joyCon2: JoyCon2RumbleOutput,
) {
    private val inputManager = context.getSystemService(InputManager::class.java)
    private val connections = mutableMapOf<String, Connection>()
    private var ambiguousDevices = emptySet<String>()
    private val mutableStatus = MutableStateFlow<Map<String, UiJoyConRumbleStatus>>(emptyMap())
    val status: StateFlow<Map<String, UiJoyConRumbleStatus>> = mutableStatus.asStateFlow()

    init {
        scope.launch {
            combine(hid.entries, config, bridge.state) { _, _, _ -> Unit }.collect { reconcile() }
        }
    }

    fun trigger(deviceId: String, first: Boolean, repeatIntervalMs: Long?) {
        val outputAtMs = SystemClock.elapsedRealtime()
        val connection = connections[deviceId] ?: return
        val preferences = config.value.rumblePreferences(deviceId)
        connection.updatePreferences(preferences)
        val settings = preferences.settings
        if (preferences.paused || !settings.enabled || connection.previewing) return
        connection.pulse(settings.pulse(first, repeatIntervalMs), outputAtMs)
    }

    fun test(device: DeviceIdentity, settings: JoyConRumbleSettings, repeat: Boolean) {
        if (!settings.enabled) return
        val connection = connections[device.id]?.takeIf { it.entry.identity == device } ?: return
        connection.updatePreferences(config.value.rumblePreferences(device.id))
        connection.preview(settings, repeat)
    }

    fun cancelTest(device: DeviceIdentity) {
        connections[device.id]?.takeIf { it.entry.identity == device && it.previewing }?.stop()
    }

    private fun reconcile() {
        val grouped = hid.entries.value.groupBy { it.identity.id }
            .filterValues { entries -> entries.any { it.identity.joyConLayout() != null } }
        ambiguousDevices = grouped.filterValues { it.size > 1 }.keys
        val unique = grouped.mapNotNull { (id, entries) -> entries.singleOrNull()?.let { id to it } }.toMap()
        val lease = bridge.lease()
        for ((id, connection) in connections.toMap()) {
            if (unique[id] != connection.entry || connection.needsNewLease(lease)) {
                connections.remove(id)
                connection.stop(close = true)
            }
        }
        for ((id, entry) in unique) {
            val preferences = config.value.rumblePreferences(id)
            val connection = connections[id]
            if (connection == null) {
                val next = Connection(entry, lease, preferences)
                connections[id] = next
                next.start()
            } else {
                connection.updatePreferences(preferences)
                connection.updateBridgeStatus()
            }
        }
        publishStatus()
    }

    private fun publishStatus() {
        mutableStatus.value = connections.mapValues { it.value.outputStatus } + ambiguousDevices.associateWith {
            UiJoyConRumbleStatus(message = "手柄标识重复 · 请仅连接一只相同标识的手柄")
        }
    }

    private fun connected(entry: HidDevices.Entry): Boolean =
        hid.entries.value.singleOrNull { it.identity.id == entry.identity.id } == entry

    private fun currentDevice(entry: HidDevices.Entry): InputDevice? {
        val identity = entry.identity
        return inputManager.getInputDevice(entry.runtimeId)?.takeIf {
            it.isExternal && !it.isVirtual && it.descriptor == identity.id && it.name == identity.name &&
                it.vendorId == identity.vendorId && it.productId == identity.productId
        }
    }

    @Suppress("DEPRECATION")
    private fun nativeMotor(device: InputDevice): Vibrator? {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            device.vibratorManager.defaultVibrator
        } else {
            device.vibrator
        }
        return vibrator.takeIf { it.hasVibrator() }
    }

    private data class Preferences(val paused: Boolean, val settings: JoyConRumbleSettings)

    private fun MappingConfig.rumblePreferences(id: String) =
        Preferences(paused, hidSettings[id]?.joyConRumble ?: JoyConRumbleSettings())

    private inner class Connection(
        val entry: HidDevices.Entry,
        private val rawBridge: IKeyInjection?,
        private var preferences: Preferences,
    ) {
        private val identity = entry.identity
        private val directBle = identity.isJoyCon2Ble
        private val supportsRaw = identity.vendorId == 0x057e && identity.productId in 0x2006..0x2007
        private val worker = Dispatchers.IO.limitedParallelism(1)
        private var native: Vibrator? = null
        private var checkedNative = false
        private var rawStarted = false
        private var rawFinished = false
        private var callbackVersion = 0
        private var pulseJob: Job? = null
        private var previewJob: Job? = null
        private var nextNativePulseAtMs = 0L

        val previewing get() = previewJob?.isActive == true

        var outputStatus = UiJoyConRumbleStatus(message = "已连接 · 正在检测震动")
            private set

        private val current get() = connections[identity.id] === this && connected(entry)
        private val readyMessage get() = if (native != null) "已连接 · 系统震动可用" else "已连接 · HID 震动可用"

        private val listener = object : IInputProbeListener.Stub() {
            override fun onUpdate(message: String, finished: Boolean) {
                scope.launch {
                    if (!current || rawFinished) return@launch
                    callbackVersion++
                    if (finished) {
                        rawFinished = true
                        report(false, message.ifBlank { "HID 震动已停止" })
                    } else if (message == RUMBLE_READY) {
                        report(true, readyMessage)
                    } else {
                        report(outputStatus.available, message.ifBlank { "HID 震动失败" })
                    }
                }
            }
        }

        fun needsNewLease(lease: IKeyInjection?) = !directBle && supportsRaw && native == null && rawBridge !== lease

        fun updateBridgeStatus() {
            if (!checkedNative || native != null || !supportsRaw || rawBridge != null) return
            val message = when (bridge.state.value) {
                KeyboardBridge.State.OFFLINE -> "请启动 Shizuku 以启用 HID 震动"
                KeyboardBridge.State.PERMISSION -> "请授权 Shizuku 以启用 HID 震动"
                KeyboardBridge.State.CONNECTING -> "正在连接 Shizuku 震动桥接"
                KeyboardBridge.State.READY, KeyboardBridge.State.FAILED -> "Shizuku 震动桥接不可用"
            }
            report(false, message)
        }

        fun start() {
            scope.launch {
                val vibrator = withContext(worker) {
                    runCatching { currentDevice(entry)?.let(::nativeMotor) }.getOrNull()
                }
                if (!current) return@launch
                checkedNative = true
                native = vibrator
                when {
                    directBle -> {
                        val available = joyCon2.isConnected(identity.id)
                        report(available, if (available) "已连接 · BLE HD 震动可用" else "Joy-Con 2 BLE 震动通道不可用")
                    }
                    vibrator != null -> report(true, readyMessage)
                    !supportsRaw -> report(false, "此手柄未提供系统震动")
                    rawBridge == null -> updateBridgeStatus()
                    else -> {
                        report(false, "已连接 · 正在初始化 HID 震动")
                        rawStarted = true
                        val accepted = withContext(worker) {
                            runCatching {
                                rawBridge.startJoyConRumble(
                                    bridge.joyConRumbleClient, identity.id, identity.name, identity.vendorId,
                                    identity.productId, entry.runtimeId, listener,
                                )
                            }.getOrDefault(false)
                        }
                        if (!accepted && current && !rawFinished) {
                            rawFinished = true
                            report(false, "无法建立 HID 震动会话")
                        }
                    }
                }
            }
        }

        fun updatePreferences(next: Preferences) {
            if ((!preferences.paused && next.paused) || preferences.settings != next.settings) stop()
            preferences = next
        }

        fun preview(settings: JoyConRumbleSettings, repeat: Boolean) {
            if (!current || !outputStatus.available) return
            val stopping = stop()
            val first = settings.pulse(first = true, intervalMs = PREVIEW_INTERVAL_MS.takeIf { repeat })
            val tick = settings.pulse(first = false, intervalMs = PREVIEW_INTERVAL_MS)
            previewJob = scope.launch {
                stopping?.join()
                delay(MIN_PULSE_GAP_MS)
                pulse(first, SystemClock.elapsedRealtime())
                if (repeat) repeat(5) {
                    delay(PREVIEW_INTERVAL_MS)
                    pulse(tick, SystemClock.elapsedRealtime())
                }
                // Keep the last pulse cancellable while its request is in flight and its motor is active.
                delay((if (repeat) tick else first).durationMs + MAX_PULSE_AGE_MS)
            }
        }

        fun pulse(pulse: JoyConRumblePulse, requestedAt: Long) {
            if (!current || !outputStatus.available || pulseJob?.isActive == true) return
            val expectedPreferences = preferences
            val vibrator = native
            val previousCallback = callbackVersion
            pulseJob = scope.launch {
                val accepted = withContext(worker) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - requestedAt >= MAX_PULSE_AGE_MS || !connected(entry) ||
                        config.value.rumblePreferences(identity.id) != expectedPreferences
                    ) return@withContext null
                    ensureActive()
                    if (vibrator != null && now < nextNativePulseAtMs) return@withContext null
                    runCatching {
                        if (directBle) {
                            joyCon2.pulse(
                                identity.id, pulse.lowAmplitudeCode, pulse.highAmplitudeCode,
                                pulse.durationMs, requestedAt,
                            ) == true
                        } else if (vibrator != null) {
                            if (currentDevice(entry) == null) return@runCatching false
                            val amplitude = if (vibrator.hasAmplitudeControl()) pulse.systemAmplitude
                                else VibrationEffect.DEFAULT_AMPLITUDE
                            vibrator.vibrate(VibrationEffect.createOneShot(pulse.durationMs.toLong(), amplitude))
                            nextNativePulseAtMs = SystemClock.elapsedRealtime() + pulse.durationMs + MIN_PULSE_GAP_MS
                            true
                        } else {
                            rawBridge?.pulseJoyCon(
                                bridge.joyConRumbleClient, listener, pulse.lowAmplitudeCode, pulse.highAmplitudeCode,
                                pulse.durationMs, requestedAt,
                            ) == true
                        }
                    }.getOrDefault(false)
                }
                if (accepted != null && current && !rawFinished && callbackVersion == previousCallback) {
                    report(true, if (accepted) readyMessage else "震动请求失败 · 可再次测试")
                }
            }
        }

        fun stop(close: Boolean = false): Job? {
            previewJob?.cancel()
            pulseJob?.cancel()
            val vibrator = native
            val remote = rawBridge.takeIf { rawStarted && !rawFinished }
            if (directBle) return scope.launch(worker) { joyCon2.stop(identity.id) }
            if (vibrator == null && remote == null) return null
            return scope.launch(worker) {
                runCatching {
                    if (vibrator != null && currentDevice(entry) != null) {
                        vibrator.cancel()
                        nextNativePulseAtMs = SystemClock.elapsedRealtime() + MIN_PULSE_GAP_MS
                    }
                    if (close) remote?.stopJoyConRumble(bridge.joyConRumbleClient, listener)
                    else remote?.cancelJoyConRumble(bridge.joyConRumbleClient, listener)
                }
            }
        }

        private fun report(available: Boolean, message: String) {
            val next = UiJoyConRumbleStatus(available, message)
            if (outputStatus != next) {
                outputStatus = next
                publishStatus()
            }
        }
    }

    private companion object {
        const val RUMBLE_READY = "RUMBLE_READY"
        const val PREVIEW_INTERVAL_MS = 110L
    }
}
