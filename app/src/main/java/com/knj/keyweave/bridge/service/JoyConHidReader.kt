package com.knj.keyweave.bridge.service

import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.knj.keyweave.model.HidDiagram
import com.knj.keyweave.model.joyConControls
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Read only rail buttons missing from the driver's EV_KEY capability list. */
internal class JoyConRails(right: Boolean, keys: Set<Int>) {
    private val layout = if (right) HidDiagram.JOY_CON_RIGHT else HidDiagram.JOY_CON_LEFT
    private val offset = if (right) 3 else 5
    private val slots = layout.joyConControls().filter { (slot, key) -> slot in 27..30 && key.scanCode !in keys }.keys
    val missing = slots.joinToString("、") { if (it % 2 == 1) "SL" else "SR" }
    private var held = 0

    fun accept(report: ByteArray, size: Int, emit: (String) -> Unit): Boolean {
        if (size > report.size) return false
        val buttons = when (report.getOrNull(0)?.toInt()?.and(0xff)) {
            0x30 -> {
                if (size != 49) return false
                report[offset].toInt()
            }
            0x3f -> {
                if (size != 12) return false
                // Simple reports put both rail buttons in byte 1, with SL and SR swapped.
                val simpleButtons = report[1].toInt()
                ((simpleButtons and 0x10) shl 1) or ((simpleButtons and 0x20) shr 1)
            }
            else -> return false
        }
        for (slot in slots) {
            val bit = if (slot % 2 == 1) 0x20 else 0x10
            if ((buttons xor held) and bit != 0) emit("JOY:$slot:${if (buttons and bit != 0) 1 else 0}")
        }
        held = buttons
        return true
    }
}

/** 0x30 contains three consecutive 5 ms samples. Average them for one wheel update per report. */
internal fun joyConMotion(report: ByteArray, size: Int, right: Boolean, timestamp: Long, emit: (String) -> Unit): Boolean {
    if (size != 49 || report.size < size || report[0] != 0x30.toByte() || timestamp <= 0) return false
    val data = ByteBuffer.wrap(report).order(ByteOrder.LITTLE_ENDIAN)
    val sums = IntArray(6)
    var active = false
    for (sample in 0..2) {
        for (axis in 0..5) {
            val value = data.getShort(13 + sample * 12 + axis * 2).toInt()
            if (value != 0) active = true
            sums[axis] += if (right && axis % 3 != 0) -value else value
        }
    }
    // With the IMU off, the entire payload is zero even while stick reports are live.
    if (!active) return false
    val acceleration = 9.80665f / (4096 * 3)
    val angular = (Math.PI / 180 / (14.247 * 3)).toFloat()
    emit("ACCEL:${sums[0] * acceleration}:${sums[1] * acceleration}:${sums[2] * acceleration}:$timestamp")
    emit("GYRO:${sums[3] * angular}:${sums[4] * angular}:${sums[5] * angular}:$timestamp")
    return true
}

/** Fallback for Bluetooth HID hosts that expose a permitted hidraw fd but no IMU input node. */
internal class JoyConHidReader private constructor(
    private val node: String,
    private val fd: FileDescriptor,
    private val writable: Boolean,
) : Closeable {
    companion object {
        private val active = mutableSetOf<String>()
        private val nodeName = Regex("hidraw[0-9]+")

        private fun nodeFor(instance: String): String? = File("/sys/class/hidraw").listFiles()?.singleOrNull {
            nodeName.matches(it.name) && sysfsClassTarget(it) == "$instance/hidraw/${it.name}"
        }?.name

        // An independent read-only fd can coexist with the optional IMU session.
        // Never change report mode or acquire the IMU writer lock for buttons.
        fun readRails(instance: String, rails: JoyConRails, closed: () -> Boolean, emit: (String) -> Unit) {
            val node = nodeFor(instance) ?: return
            val flags = OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC or OsConstants.O_NOFOLLOW
            val fd = Os.open("/dev/$node", flags, 0)
            try {
                if (nodeFor(instance) != node || Os.fstat(fd).st_rdev != Os.stat("/dev/$node").st_rdev) return
                val poll = arrayOf(StructPollfd().also { it.fd = fd; it.events = OsConstants.POLLIN.toShort() })
                val report = ByteArray(64)
                var ready = false
                // Simple reports arrive on input changes, so idle is normal.
                while (!closed()) {
                    if (Os.poll(poll, 100) == 0) continue
                    if (closed() || poll[0].revents.toInt() and OsConstants.POLLIN == 0) return
                    val size = Os.read(fd, report, 0, report.size)
                    if (size <= 0) return
                    if (!rails.accept(report, size, emit)) continue
                    if (!ready) {
                        ready = true
                        emit("RAIL:READY:${rails.missing}")
                    }
                }
            } finally {
                Os.close(fd)
            }
        }

        @Synchronized
        fun open(instance: String): JoyConHidReader? {
            if (!instance.substringAfterLast('/').startsWith("0005:")) return null
            val node = runCatching { nodeFor(instance) }.getOrNull() ?: return null
            if (node in active) return null
            val flags = OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC or OsConstants.O_NOFOLLOW
            val writable = try {
                Os.open("/dev/$node", OsConstants.O_RDWR or flags, 0)
            } catch (_: ErrnoException) {
                null
            }
            val fd = writable ?: Os.open("/dev/$node", OsConstants.O_RDONLY or flags, 0)
            active.add(node)
            return JoyConHidReader(node, fd, writable != null)
        }
    }

    fun matches(instance: String) = nodeFor(instance) == node &&
        Os.fstat(fd).st_rdev == Os.stat("/dev/$node").st_rdev

    private var sequence = 0
    private var changedMode = false
    private var enabledImu = false

    // Output report 0x01, packet counter, neutral rumble for both motors, subcommand and value.
    private fun command(id: Byte, value: Byte): Boolean {
        val packet = ByteArray(49)
        byteArrayOf(1, (sequence++ and 0x0f).toByte(), 0, 1, 64, 64, 0, 1, 64, 64, id, value).copyInto(packet)
        return Os.write(fd, packet, 0, packet.size) == packet.size
    }

    private enum class SetupCommand(val id: Byte, val value: Byte, val action: String) {
        REPORT_MODE(0x03, 0x30, "切换报告模式"),
        ENABLE_IMU(0x40, 1, "启用体感"),
    }

    fun read(right: Boolean, closed: () -> Boolean, emit: (String) -> Unit): String {
        val poll = arrayOf(StructPollfd().also { it.fd = fd; it.events = OsConstants.POLLIN.toShort() })
        val report = ByteArray(64)
        var emptyFrames = 0
        var ready = false
        var pending: SetupCommand? = null
        var attempts = 0
        var retryAt = 0L
        var acknowledged: Boolean? = null

        fun request(next: SetupCommand) {
            pending = next
            attempts = 0
            retryAt = 0L
            acknowledged = null
        }

        while (!closed()) {
            val setup = pending
            val now = SystemClock.elapsedRealtime()
            if (setup != null && now >= retryAt) {
                // A write or ACK alone does not establish that the requested reports are arriving.
                if (attempts == 3) {
                    val reason = when (acknowledged) {
                        true -> "已确认，未收到所需的报告"
                        false -> "手柄拒绝命令"
                        null -> "未收到手柄的命令确认"
                    }
                    return "Joy-Con ${setup.action}失败：$reason"
                }
                val written = try {
                    command(setup.id, setup.value)
                } catch (error: ErrnoException) {
                    if (error.errno != OsConstants.EAGAIN && error.errno != OsConstants.EINTR) {
                        return "Joy-Con 无法${setup.action}：写入手柄命令失败"
                    }
                    false
                }
                if (written && setup == SetupCommand.REPORT_MODE) changedMode = true
                if (written && setup == SetupCommand.ENABLE_IMU) enabledImu = true
                attempts++
                retryAt = now + 450
            }

            if (Os.poll(poll, 100) == 0) continue
            if (closed() || poll[0].revents.toInt() and OsConstants.POLLIN == 0) break
            val size = Os.read(fd, report, 0, report.size)
            if (size <= 0 || closed()) break
            if (size >= 15 && report[0] == 0x21.toByte() && report[14] == pending?.id) {
                acknowledged = report[13].toInt() and 0x80 != 0
            }
            if (size == 12 && report[0] == 0x3f.toByte() && pending == null && !ready) {
                if (!writable) return "Joy-Con 体感需要切换报告模式，但系统只允许读取"
                request(SetupCommand.REPORT_MODE)
            }
            if (size != 49 || report[0] != 0x30.toByte()) continue
            if (pending == SetupCommand.REPORT_MODE) pending = null
            val valid = joyConMotion(report, size, right, System.nanoTime()) { message ->
                if (!ready) {
                    ready = true
                    pending = null
                    emit("GYRO_READY")
                }
                emit(message)
            }
            if (!valid && !ready && pending == null && ++emptyFrames >= 6) {
                if (!writable) return "系统允许读取 Joy-Con 报告，但无法启用体感"
                request(SetupCommand.ENABLE_IMU)
            }
        }
        return "Joy-Con 体感连接已结束"
    }

    override fun close() {
        // Undo only the temporary changes made during this session, on the same open fd.
        if (enabledImu) runCatching { command(0x40, 0) }
        if (changedMode) runCatching { command(0x03, 0x3f) }
        runCatching { Os.close(fd) }
        synchronized(Companion) { active.remove(node) }
    }
}
