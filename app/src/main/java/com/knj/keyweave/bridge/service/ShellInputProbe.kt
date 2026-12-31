package com.knj.keyweave.bridge.service

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.isMicro
import com.knj.keyweave.model.isQ37Pro
import com.knj.keyweave.model.JoyConDirections
import com.knj.keyweave.model.JoyConEdge
import com.knj.keyweave.model.isLeftJoyCon
import com.knj.keyweave.model.isRightJoyCon
import com.knj.keyweave.model.joyConLayout
import com.knj.keyweave.model.supportsJoyConSleep
import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.util.Timer
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.schedule
import kotlin.concurrent.thread

// Reading a class symlink does not require traversing the whole HID device tree.
internal fun sysfsClassTarget(node: File): String? {
    val link = runCatching { Os.readlink(node.path) }.getOrNull() ?: return null
    return when {
        link.startsWith("../../devices/") -> "/sys/" + link.removePrefix("../../")
        link.startsWith("/sys/devices/") -> link
        else -> null
    }
}

internal fun inputEventLinks(): Map<String, String> {
    val events = File("/sys/class/input").listFiles() ?: return emptyMap()
    return buildMap {
        for (event in events) {
            if (!event.name.startsWith("event")) continue
            val link = sysfsClassTarget(event) ?: continue
            put(event.name, link)
        }
    }
}

internal class ShellInputProbe(
    private val device: DeviceIdentity,
    private val update: (String, Boolean) -> Unit,
    private val onClosed: () -> Unit,
    private val wheelsOnly: Boolean = false,
    private val gyroOnly: Boolean = false,
    private val stickOnly: Boolean = false,
    private val rumbleRuntimeId: Int? = null,
    private val inputLinks: () -> Map<String, String> = ::inputEventLinks,
    private val launch: (List<String>) -> Process = { ProcessBuilder(it).redirectErrorStream(true).start() },
) : Closeable {
    private val joyCon = if (wheelsOnly) device.joyConLayout() else null
    private val q37Pro = wheelsOnly && device.isQ37Pro
    private val readStick = stickOnly || joyCon != null || q37Pro
    private val processes = mutableSetOf<Process>()
    private val joyConPresses = ConcurrentHashMap<Int, Long>()
    private var started = false
    @Volatile private var closed = false
    @Volatile private var rumble: JoyConHidReader.Rumble? = null
    @Volatile private var idleSleep: JoyConIdleSleep? = null

    @Synchronized
    fun start() {
        if (started || closed) return
        started = true
        thread(name = "keyweave-hid-probe", isDaemon = true) {
            val timeout = Timer(true)
            val readers = mutableListOf<BufferedReader>()
            var gyroAxes: List<GyroAxisInfo>? = null
            var stickAxes: List<StickAxisInfo>? = null
            var stickAxisCodes = listOf(0, 1)
            var additionalStickPairs = emptyList<StickAxisPair>()
            var rails: JoyConRails? = null
            var relativeStick = false
            var reason = "无法唯一确认外接设备的输入节点"
            var handedOff = false
            try {
                if (rumbleRuntimeId != null) reason = "无法唯一确认当前 Joy-Con 的连接"
                val startup = timeout.schedule(6000L) { finish("读取输入设备超时") }
                val target = discover() ?: return@thread
                if (rumbleRuntimeId != null) {
                    if (target.readerId != rumbleRuntimeId) return@thread
                    reason = "当前 Joy-Con 连接未提供可用的蓝牙 HID 节点"
                    val instance = target.joyConSysfsPath ?: return@thread
                    val lease = try {
                        JoyConHidReader.open(instance) ?: return@thread
                    } catch (_: ErrnoException) {
                        reason = "系统无法打开 Joy-Con HID 设备"
                        return@thread
                    }
                    lease.use {
                        val reader = lease.reader
                        reason = "Joy-Con 连接已变化，请重新连接后再试"
                        if (discover() != target || !reader.matches(instance) || !startup.cancel()) return@thread
                        timeout.cancel()
                        synchronized(this) {
                            if (closed) return@thread
                            rumble = reader.openRumble(device.productId == 0x2007)
                        }
                        reason = rumble?.use { it.observe(::emit) } ?: "Joy-Con 震动通道已结束或正在使用"
                    }
                    return@thread
                }
                val nodes = when {
                    joyCon != null || q37Pro -> target.nodes.filter { it.isStickCandidate }
                    stickOnly -> target.nodes.filter { it.isStickCandidate || it.isQ36RelativeStickCandidate }
                    gyroOnly -> target.nodes.filter { it.isMotionSensor }
                    else -> target.nodes
                }
                if (gyroOnly && nodes.isEmpty() && device.joyConLayout() != null) {
                    reason = "未找到 Joy-Con 体感节点，无法确认手柄的 HID 路径"
                    val instance = target.joyConSysfsPath ?: return@thread
                    reason = "未找到独立体感节点，系统也未开放这只 Joy-Con 的 HID 报告"
                    val lease = try {
                        JoyConHidReader.open(instance) ?: return@thread
                    } catch (error: ErrnoException) {
                        if (error.errno == OsConstants.EACCES || error.errno == OsConstants.EPERM) {
                            reason = "Joy-Con 体感不可用：系统未提供陀螺仪，且拒绝读取手柄原始数据"
                        }
                        return@thread
                    }
                    reason = "Joy-Con 连接已变化，请重新连接后再试"
                    lease.use {
                        val raw = lease.reader
                        if (discover() != target || closed || !raw.matches(instance)) return@thread
                        if (!startup.cancel()) return@thread
                        timeout.cancel()
                        reason = raw.read(device.productId == 0x2007, { closed }, ::emit)
                    }
                    return@thread
                }
                if (gyroOnly && nodes.size != 1) {
                    reason = if (nodes.isEmpty()) "当前连接模式未提供可读取的手柄陀螺仪"
                        else "无法唯一确认手柄陀螺仪节点"
                    return@thread
                }
                reason = "无法核实输入节点，诊断已停止"
                val selectedNodes = mutableListOf<HidProbeNode>()
                for (node in nodes) {
                    val process = spawn(node.command(gyroOnly, readStick))
                    val reader = process.inputStream.bufferedReader()
                    readers.add(reader)
                    if (!node.matchesHeader(reader)) return@thread
                    if (readStick) {
                        val capability = readStickInputCapability(reader)
                        if (capability?.absoluteAxes != null) {
                            if (stickAxes != null || relativeStick) {
                                reason = "无法唯一确认手柄摇杆节点"
                                return@thread
                            }
                            stickAxes = capability.absoluteAxes
                            stickAxisCodes = capability.absoluteAxisCodes
                            additionalStickPairs = capability.additionalAbsolutePairs
                            if (joyCon != null && device.vendorId == 0x057e && device.productId in 0x2006..0x2007 &&
                                node.bus == "0005" && node.device.id == device.id && node.name == device.name &&
                                target.nodes.size == 1 && capability.keyCodes.isNotEmpty()
                            ) {
                                rails = JoyConRails(joyCon.isRightJoyCon, capability.keyCodes)
                            }
                        } else if (node.isQ36RelativeStickCandidate && capability?.relativeAxes == true &&
                            stickAxes == null && !relativeStick
                        ) {
                            relativeStick = true
                        } else {
                            val removed = synchronized(this) { processes.remove(process) }
                            if (removed) runCatching { process.destroyForcibly() }
                            reader.close()
                            readers.remove(reader)
                            continue
                        }
                        if (stickAxes != null && relativeStick) {
                            reason = "无法唯一确认手柄摇杆节点"
                            return@thread
                        }
                    } else if (gyroOnly) {
                        reason = "无法确认陀螺仪三轴分辨率或传感器单位"
                        gyroAxes = readGyroAxes(reader) ?: return@thread
                        reason = "无法核实输入节点，诊断已停止"
                    }
                    selectedNodes.add(node)
                }
                if (readStick && stickAxes == null && !relativeStick) {
                    reason = "当前连接模式未提供参数有效的手柄摇杆 X/Y 轴"
                    return@thread
                }
                if (discover() != target || closed) return@thread
                if (!startup.cancel()) {
                    reason = "读取输入设备超时"
                    return@thread
                }
                timeout.cancel()
                val paths = selectedNodes.joinToString { it.path }
                if (!gyroOnly && !stickOnly) {
                    if (joyCon != null || q37Pro) {
                        val anchor = selectedNodes.singleOrNull()
                        val runtimeId = target.readerId
                        val instance = target.joyConSysfsPath
                        if (device.supportsJoyConSleep && anchor?.bus == "0005" && runtimeId != null && instance != null) {
                            synchronized(this) {
                                if (closed) return@thread
                                idleSleep = JoyConIdleSleep(runtimeId, instance, isStillConnected = {
                                    !closed && sysfsClassTarget(File("/sys/class/input", anchor.path.substringAfterLast('/')))
                                        ?.startsWith("$instance/input/") == true
                                }) { message -> emit("JOY_SLEEP:$message") }
                            }
                        }
                        emit("JOY:READY")
                        rails?.let { startRails(target.joyConSysfsPath, it) }
                    } else if (wheelsOnly && device.isMicro) emit("MICRO:READY")
                    else emit("已连接 $paths，请操作所选设备")
                }
                for ((index, reader) in readers.withIndex()) {
                    if (closed) return@thread
                    val node = selectedNodes[index]
                    val prefix = if (readers.size == 1) "" else "${node.path}  "
                    thread(name = "keyweave-hid-${node.hubId}", isDaemon = true) {
                        readEvents(
                            reader, prefix, gyroAxes, stickAxes, stickAxisCodes,
                            additionalStickPairs, relativeStick,
                        )
                    }
                }
                handedOff = true
            } catch (_: Exception) {
                reason = "无法读取所选设备的输入事件"
            } finally {
                timeout.cancel()
                if (!handedOff) {
                    finish(reason)
                    readers.forEach { runCatching { it.close() } }
                }
            }
        }
    }

    private fun startRails(instance: String?, rails: JoyConRails) {
        if (rails.missing.isEmpty()) return
        if (instance == null) {
            emit("RAIL:UNAVAILABLE:${rails.missing}")
            return
        }
        thread(name = "keyweave-joycon-rails", isDaemon = true) {
            var status = "UNAVAILABLE"
            try {
                JoyConHidReader.readRails(instance, rails, { closed }, ::emit)
            } catch (error: ErrnoException) {
                if (error.errno == OsConstants.EACCES || error.errno == OsConstants.EPERM) status = "DENIED"
            } catch (_: Exception) {
                // Loss of raw access must not stop the verified stick stream.
            } finally {
                emit("RAIL:$status:${rails.missing}")
            }
        }
    }

    private fun readEvents(
        reader: BufferedReader,
        prefix: String,
        gyroAxes: List<GyroAxisInfo>?,
        stickAxes: List<StickAxisInfo>?,
        stickAxisCodes: List<Int>,
        additionalStickPairs: List<StickAxisPair>,
        relativeStick: Boolean,
    ) {
        var reason = "输入设备已断开或读取已结束"
        try {
            reader.use {
                val micro = if (wheelsOnly && device.isMicro) MicroFrames(::emit) else null
                val wheels = if (wheelsOnly) WheelFrames(::emit) else null
                val directions = JoyConDirections(singleDirection = q37Pro)
                val joyConLayout = joyCon
                val onPair: ((Boolean, Float, Float) -> Unit)? = when {
                    joyConLayout != null -> {
                        { right, x, y ->
                            idleSleep?.stick(right, x, y)
                            val useRight = joyConLayout.isRightJoyCon || (!joyConLayout.isLeftJoyCon && right)
                            if (additionalStickPairs.isEmpty() || right == useRight) {
                                directions.update(useRight, x, y) { slot, down ->
                                    emit("JOY:$slot:${if (down) 1 else 0}")
                                }
                            }
                        }
                    }
                    q37Pro -> {
                        { right, x, y ->
                            directions.update(right, x, y) { slot, down ->
                                emit("JOY:$slot:${if (down) 1 else 0}")
                            }
                        }
                    }
                    else -> null
                }
                val stick = stickAxes?.let { StickFrames(it, ::emit, stickAxisCodes, additionalStickPairs, onPair) }
                if (idleSleep != null) {
                    stick?.initialSample()?.let { (x, y) -> idleSleep?.stick(stickAxisCodes[0] == 3, x, y) }
                }
                val relative = relativeStick.takeIf { it }?.let { RelativeStickFrames(::emit) }
                var gyroReady = false
                val gyro = gyroAxes?.let { axes ->
                    GyroFrames(axes) { sample ->
                        if (!gyroReady) {
                            gyroReady = true
                            emit("GYRO_READY")
                        }
                        emit(sample)
                    }
                }
                var lastMotion = 0L
                if (stickOnly && stickAxes != null) {
                    val initial = stick!!.initialSample()
                    emit("STICK_INITIAL:${initial.first}:${initial.second}")
                } else if (relativeStick) {
                    // Relative reports have no resting ABS snapshot. Seed the
                    // wheel selector at center so its first motion can arm it.
                    emit("STICK_INITIAL:0.0:0.0")
                }
                while (!closed) {
                    val line = reader.readLine() ?: break
                    if (stick != null || relative != null) {
                        if (line.startsWith("0001 ") && line.length == 18) {
                            val code = line.substring(5, 9).toIntOrNull(16)
                            val value = line.substring(10).toIntOrNull(16)
                            if (code != null && value != null) idleSleep?.key(code, value)
                        }
                        wheels?.accept(line)
                        val accepted = stick?.accept(line) ?: relative!!.accept(line)
                        if (!accepted) {
                            reason = "摇杆事件同步丢失，请重新连接"
                            break
                        }
                        continue
                    } else if (gyro != null) {
                        if (line.startsWith("0000 0003 ")) {
                            // getevent cannot re-query EVIOCGABS after SYN_DROPPED on this stream.
                            reason = "陀螺仪事件同步丢失，请重新连接"
                            break
                        }
                        gyro.accept(line)
                        continue
                    } else if (wheels != null) {
                        micro?.accept(line)
                        wheels.accept(line)
                        continue
                    }
                    val event = describeHidEvent(line) ?: continue
                    if (!line.startsWith("0001")) {
                        val now = System.nanoTime()
                        if (now - lastMotion < 32_000_000L) continue
                        lastMotion = now
                    }
                    emit(prefix + event)
                }
            }
        } catch (_: Exception) {
            reason = "无法读取所选设备的输入事件"
        } finally {
            finish(reason)
        }
    }

    @Synchronized
    private fun emit(message: String) {
        if (closed) return
        val timed = if (message.startsWith("JOY:") && message != "JOY:READY") {
            val frame = "$message:${System.nanoTime()}"
            JoyConEdge.decode(frame)?.let { edge ->
                if (edge.down) joyConPresses[edge.slot] = edge.timestampNanos
                else joyConPresses.remove(edge.slot)
            }
            frame
        } else message
        update(timed, false)
    }

    // The output bridge checks the same press even if the app has not received its release yet.
    fun isJoyConHeld(slot: Int, pressedAtNanos: Long): Boolean =
        !closed && joyConPresses[slot] == pressedAtNanos

    fun pulseRumble(lowAmplitudeCode: Int, highAmplitudeCode: Int, durationMs: Int, requestedAtMs: Long): Boolean =
        !closed && rumble?.pulse(lowAmplitudeCode, highAmplitudeCode, durationMs, requestedAtMs) == true

    fun cancelRumble() {
        rumble?.cancel()
    }

    fun configureJoyConSleep(runtimeId: Int, idleMinutes: Int, inUse: Boolean) {
        if (closed || !device.supportsJoyConSleep) return
        val sleep = idleSleep
        if (sleep != null && sleep.runtimeId == runtimeId) {
            sleep.configure(idleMinutes, inUse)
        } else if (idleMinutes > 0) {
            emit("JOY_SLEEP:无法确认此 Joy-Con 的蓝牙 HID 节点")
        }
    }

    private fun discover(): HidProbeTarget? {
        val dump = spawn(listOf("/system/bin/dumpsys", "input"))
        val target = dump.inputStream.bufferedReader().use { reader ->
            val result = HidProbeTarget.resolve(reader.lineSequence(), device, gyroOnly)
            // Drain the rest without retaining the dispatcher dump.
            while (reader.readLine() != null) continue
            result
        }
        val status = dump.waitFor()
        synchronized(this) { processes.remove(dump) }
        if (status != 0 || target == null) return null
        if (rumbleRuntimeId != null || (gyroOnly && device.joyConLayout() != null && target.nodes.none { it.isMotionSensor })) {
            return target.withJoyConInputLinks(device, inputLinks())
        }
        if (wheelsOnly && device.supportsJoyConSleep) {
            return target.withJoyConInputLinks(device, inputLinks(), includeImu = false) ?: target
        }
        return target
    }

    @Synchronized
    private fun spawn(command: List<String>): Process {
        check(!closed)
        return launch(command).also { processes.add(it) }
    }

    private fun finish(message: String?) {
        val active = synchronized(this) {
            if (closed) return
            closed = true
            rumble?.close()
            rumble = null
            processes.toList().also { processes.clear() }
        }
        idleSleep?.close()
        active.forEach { runCatching { it.destroyForcibly() } }
        onClosed()
        if (message != null) runCatching { update(message, true) }
    }

    override fun close() = finish(null)
}
