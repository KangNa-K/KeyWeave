package com.knj.keyweave.bridge.service

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.isMicro
import java.io.BufferedReader
import java.io.Closeable
import java.util.Timer
import kotlin.concurrent.schedule
import kotlin.concurrent.thread

internal class ShellInputProbe(
    private val device: DeviceIdentity,
    private val update: (String, Boolean) -> Unit,
    private val onClosed: () -> Unit,
    private val wheelsOnly: Boolean = false,
    private val gyroOnly: Boolean = false,
    private val stickOnly: Boolean = false,
    private val launch: (List<String>) -> Process = { ProcessBuilder(it).redirectErrorStream(true).start() },
) : Closeable {
    private val processes = mutableSetOf<Process>()
    private var started = false
    @Volatile private var closed = false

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
            var relativeStick = false
            var reason = "无法唯一确认外接设备的输入节点"
            var handedOff = false
            try {
                val startup = timeout.schedule(6000L) { finish("读取输入设备超时") }
                val target = discover() ?: return@thread
                val nodes = when {
                    stickOnly -> target.nodes.filter { it.isStickCandidate || it.isQ36RelativeStickCandidate }
                    gyroOnly -> target.nodes.filter { it.isMotionSensor }
                    else -> target.nodes
                }
                if (gyroOnly && nodes.size != 1) {
                    reason = if (nodes.isEmpty()) "当前连接模式未提供可读取的手柄陀螺仪"
                        else "无法唯一确认手柄陀螺仪节点"
                    return@thread
                }
                reason = "无法核实输入节点，诊断已停止"
                val selectedNodes = mutableListOf<HidProbeNode>()
                for (node in nodes) {
                    val process = spawn(node.command(gyroOnly, stickOnly))
                    val reader = process.inputStream.bufferedReader()
                    readers.add(reader)
                    if (!node.matchesHeader(reader)) return@thread
                    if (stickOnly) {
                        val capability = readStickInputCapability(reader)
                        if (capability?.absoluteAxes != null) {
                            if (stickAxes != null || relativeStick) {
                                reason = "无法唯一确认手柄摇杆节点"
                                return@thread
                            }
                            stickAxes = capability.absoluteAxes
                            stickAxisCodes = capability.absoluteAxisCodes
                            additionalStickPairs = capability.additionalAbsolutePairs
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
                if (stickOnly && stickAxes == null && !relativeStick) {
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
                    if (wheelsOnly && device.isMicro) emit("MICRO:READY")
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
                val stick = stickAxes?.let { StickFrames(it, ::emit, stickAxisCodes, additionalStickPairs) }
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
                if (stickAxes != null) {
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
        if (!closed) update(message, false)
    }

    private fun discover(): HidProbeTarget? {
        val dump = spawn(listOf("/system/bin/dumpsys", "input"))
        val target = dump.inputStream.bufferedReader().use { reader ->
            val result = HidProbeTarget.resolve(reader.lineSequence(), device)
            // Drain the rest without retaining the dispatcher dump.
            while (reader.readLine() != null) continue
            result
        }
        val status = dump.waitFor()
        synchronized(this) { processes.remove(dump) }
        return target.takeIf { status == 0 }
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
            processes.toList().also { processes.clear() }
        }
        active.forEach { runCatching { it.destroyForcibly() } }
        onClosed()
        if (message != null) runCatching { update(message, true) }
    }

    override fun close() = finish(null)
}
