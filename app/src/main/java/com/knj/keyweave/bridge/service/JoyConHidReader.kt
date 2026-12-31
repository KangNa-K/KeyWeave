package com.knj.keyweave.bridge.service

import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.knj.keyweave.model.HidDiagram
import com.knj.keyweave.model.JoyConRumbleSettings.Companion.MAX_PULSE_AGE_MS
import com.knj.keyweave.model.JoyConRumbleSettings.Companion.MIN_PULSE_GAP_MS
import com.knj.keyweave.model.joyConControls
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit.MILLISECONDS
import kotlin.concurrent.thread

private const val CONTROLLER_STATE: Byte = 0x00
private const val BATTERY_VOLTAGE: Byte = 0x50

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

/** Shared Bluetooth HID session for raw motion and rumble. */
internal class JoyConHidReader private constructor(
    private val instance: String,
    private val node: String,
    private val fd: FileDescriptor,
    private val writable: Boolean,
) {
    companion object {
        private const val ENABLE_RUMBLE: Byte = 0x48
        private const val SET_HCI_STATE: Byte = 0x06
        private val active = mutableMapOf<String, JoyConHidReader>()
        private val nodeName = Regex("hidraw[0-9]+")
        private val stopTimer = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "keyweave-joycon-stop").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
        private val neutral = byteArrayOf(0, 1, 64, 64, 0, 1, 64, 64)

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
        fun open(instance: String): Lease? {
            if (!instance.substringAfterLast('/').startsWith("0005:")) return null
            val node = runCatching { nodeFor(instance) }.getOrNull() ?: return null
            val existing = active[instance]
            if (existing != null) {
                if (!existing.matches(instance)) return null
                existing.references++
                return Lease(existing)
            }
            val flags = OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC or OsConstants.O_NOFOLLOW
            val writable = try {
                Os.open("/dev/$node", OsConstants.O_RDWR or flags, 0)
            } catch (_: ErrnoException) {
                null
            }
            val fd = writable ?: Os.open("/dev/$node", OsConstants.O_RDONLY or flags, 0)
            val reader = JoyConHidReader(instance, node, fd, writable != null)
            if (!reader.matches(instance)) {
                Os.close(fd)
                return null
            }
            active[instance] = reader
            thread(name = "keyweave-joycon-hid", isDaemon = true, block = reader::readReports)
            return Lease(reader)
        }

        @Synchronized
        private fun release(reader: JoyConHidReader) {
            if (--reader.references != 0) return
            reader.closeTransport()
            active.remove(reader.instance)
        }
    }

    internal class Lease(val reader: JoyConHidReader) : Closeable {
        private var closed = false

        @Synchronized
        override fun close() {
            if (closed) return
            closed = true
            release(reader)
        }
    }

    @Synchronized
    fun matches(instance: String): Boolean = available && this.instance == instance && runCatching {
        nodeFor(instance) == node && Os.fstat(fd).st_rdev == Os.stat("/dev/$node").st_rdev
    }.getOrDefault(false)

    private var references = 1
    @Volatile private var available = true
    private val gyroReports = JoyConGyroReports()
    private var rumble: Rumble? = null
    private var sequence = 0
    private var rumbleData = neutral
    private var stopTask: ScheduledFuture<*>? = null
    private var pulseGeneration = 0L
    private var nextPulseAtMs = 0L
    private var sleepSentAtMs: Long? = null
    private var buttonsHeld: Boolean? = null
    private val buttonObservers = mutableSetOf<(Boolean) -> Unit>()
    private val controllerStateLock = Any()
    private class StateQuery(val subcommand: Byte) {
        val reply = ArrayBlockingQueue<JoyConControllerState>(1)
    }
    private var controllerState: StateQuery? = null

    @Synchronized
    fun watchButtons(observer: (Boolean) -> Unit): Boolean? {
        buttonObservers.add(observer)
        return buttonsHeld
    }

    @Synchronized
    fun stopWatchingButtons(observer: (Boolean) -> Unit) {
        buttonObservers.remove(observer)
        if (buttonObservers.isEmpty()) buttonsHeld = null
    }

    val canWrite get() = available && writable

    fun queryButtons(): Boolean? = queryControllerState()?.buttonsHeld

    fun queryBatteryStatus(): Int? = queryControllerState()?.batteryStatus

    fun queryBatterySample(): JoyConControllerState? =
        queryControllerState(BATTERY_VOLTAGE) ?: queryControllerState()

    private fun queryControllerState(subcommand: Byte = CONTROLLER_STATE): JoyConControllerState? = synchronized(controllerStateLock) {
        val query = StateQuery(subcommand)
        synchronized(this) {
            if (!runCatching { writeReport(subcommand) }.getOrDefault(false)) return null
            controllerState = query
        }
        try {
            query.reply.poll(450, MILLISECONDS)
        } finally {
            synchronized(this) { controllerState = null }
        }
    }

    @Synchronized
    fun requestSleep(): Boolean {
        if (!available || !writable) return false
        stopMotor()
        val sent = runCatching { writeReport(SET_HCI_STATE, 0) }.getOrDefault(false)
        if (sent) sleepSentAtMs = SystemClock.elapsedRealtime()
        return sent
    }

    @Synchronized
    private fun writeReport(id: Byte? = null, value: Byte = 0): Boolean {
        if (!writable || !matches(instance)) return false
        if (sleepSentAtMs?.let { SystemClock.elapsedRealtime() - it < 3_000 } == true) return false
        val packet = joyConOutputReport(sequence++, rumbleData, id, value)
        return Os.write(fd, packet, 0, packet.size) == packet.size
    }

    private fun readReports() {
        val poll = arrayOf(StructPollfd().also { it.fd = fd; it.events = OsConstants.POLLIN.toShort() })
        val report = ByteArray(64)
        try {
            while (available) {
                try {
                    if (Os.poll(poll, 100) == 0) continue
                    val buttonUpdate = synchronized(this) {
                        if (!available || poll[0].revents.toInt() and OsConstants.POLLIN == 0) return
                        val size = Os.read(fd, report, 0, report.size)
                        if (size <= 0) return
                        if (size >= 15 && report[0] == 0x21.toByte() && report[14] == ENABLE_RUMBLE) {
                            rumble?.acknowledgements?.offer(report[13].toInt() and 0x80 != 0)
                        } else {
                            gyroReports.offer(report, size, System.nanoTime())
                        }
                        controllerState?.let { pending ->
                            joyConControllerState(report, size, pending.subcommand)?.let(pending.reply::offer)
                        }
                        val next = if (buttonObservers.isEmpty()) null else joyConInputButtonsHeld(report, size)
                        if (next != null && buttonsHeld != next) {
                            buttonsHeld = next
                            buttonObservers.toList() to next
                        } else null
                    }
                    buttonUpdate?.let { (observers, held) -> observers.forEach { it(held) } }
                } catch (error: ErrnoException) {
                    if (error.errno != OsConstants.EAGAIN && error.errno != OsConstants.EINTR) return
                }
            }
        } finally {
            synchronized(this) { available = false }
        }
    }

    @Synchronized
    fun openRumble(right: Boolean): Rumble? {
        if (!available || rumble != null) return null
        return Rumble(right).also { rumble = it }
    }

    internal inner class Rumble(private val right: Boolean) : Closeable {
        val acknowledgements = ArrayBlockingQueue<Boolean>(2)
        @Volatile private var closed = false
        private var ready = false
        @Volatile private var failure: String? = null

        fun observe(emit: (String) -> Unit): String {
            if (!writable) return "系统拒绝写入 Joy-Con HID 设备"
            repeat(3) {
                val sent = synchronized(this@JoyConHidReader) {
                    if (closed || !available) return "Joy-Con 连接已结束"
                    runCatching { writeReport(ENABLE_RUMBLE, 1) }.getOrDefault(false)
                }
                if (!sent) return "Joy-Con 震动启用命令写入失败"
                when (acknowledgements.poll(450, MILLISECONDS)) {
                    false -> return "Joy-Con 拒绝启用震动"
                    true -> {
                        synchronized(this@JoyConHidReader) { if (!closed) ready = true }
                        emit("RUMBLE_READY")
                        while (!closed && available) {
                            val message = failure
                            if (message != null) {
                                failure = null
                                emit(message)
                            }
                            Thread.sleep(50)
                        }
                        return "Joy-Con 震动连接已结束"
                    }
                    null -> Unit
                }
            }
            return "Joy-Con 未确认启用震动"
        }

        fun pulse(lowAmplitudeCode: Int, highAmplitudeCode: Int, durationMs: Int, requestedAtMs: Long): Boolean =
            synchronized(this@JoyConHidReader) {
                if (!ready || closed || !available) return false
                val now = SystemClock.elapsedRealtime()
                if (requestedAtMs !in (now - MAX_PULSE_AGE_MS)..now ||
                    now < nextPulseAtMs || rumbleData !== neutral
                ) return true
                rumbleData = joyConRumbleData(right, lowAmplitudeCode, highAmplitudeCode)
                if (!runCatching { writeReport() }.getOrDefault(false)) {
                    stopMotor()
                    failure = "Joy-Con 震动报告写入失败"
                    return false
                }
                val generation = ++pulseGeneration
                stopTask = stopTimer.schedule({
                    synchronized(this@JoyConHidReader) {
                        if (generation == pulseGeneration && !stopMotor()) {
                            failure = "Joy-Con 停止震动报告写入失败"
                        }
                    }
                }, durationMs.toLong(), MILLISECONDS)
                true
            }

        fun cancel() = synchronized(this@JoyConHidReader) {
            if (!closed && !stopMotor()) failure = "Joy-Con 停止震动报告写入失败"
        }

        override fun close(): Unit = synchronized(this@JoyConHidReader) {
            if (closed) return
            closed = true
            stopMotor()
            rumble = null
        }
    }

    private fun stopMotor(): Boolean {
        ++pulseGeneration
        stopTask?.cancel(false)
        stopTask = null
        if (rumbleData === neutral) return true
        rumbleData = neutral
        val stopped = runCatching { writeReport() }.getOrDefault(false) ||
            runCatching { writeReport() }.getOrDefault(false)
        nextPulseAtMs = SystemClock.elapsedRealtime() + MIN_PULSE_GAP_MS
        return stopped
    }

    private enum class SetupCommand(val id: Byte, val value: Byte, val action: String) {
        REPORT_MODE(0x03, 0x30, "切换报告模式"),
        ENABLE_IMU(0x40, 1, "启用体感"),
    }

    fun read(right: Boolean, closed: () -> Boolean, emit: (String) -> Unit): String {
        val reports = synchronized(this) { gyroReports.subscribe() }
            ?: return "Joy-Con 体感已被另一个会话使用"
        var changedMode = false
        var enabledImu = false
        try {
            return readGyro(reports, right, closed, emit) { setup ->
                if (setup == SetupCommand.REPORT_MODE) changedMode = true
                if (setup == SetupCommand.ENABLE_IMU) enabledImu = true
            }
        } finally {
            synchronized(this) {
                if (enabledImu) runCatching { writeReport(0x40, 0) }
                val restoringSimpleMode = changedMode && runCatching { writeReport(0x03, 0x3f) }.getOrDefault(false)
                gyroReports.unsubscribe(restoringSimpleMode)
            }
        }
    }

    private fun readGyro(
        reports: JoyConGyroReports.Subscription,
        right: Boolean,
        closed: () -> Boolean,
        emit: (String) -> Unit,
        configured: (SetupCommand) -> Unit,
    ): String {
        var emptyFrames = 0
        var ready = false
        var pending: SetupCommand? = null
        var attempts = 0
        var retryAt = 0L
        var acknowledged: Boolean? = null
        var wasInSimpleMode = reports.mayBeInSimpleMode

        fun request(next: SetupCommand) {
            pending = next
            attempts = 0
            retryAt = 0L
            acknowledged = null
        }

        while (!closed() && available) {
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
                    writeReport(setup.id, setup.value)
                } catch (error: ErrnoException) {
                    if (error.errno != OsConstants.EAGAIN && error.errno != OsConstants.EINTR) {
                        return "Joy-Con 无法${setup.action}：写入手柄命令失败"
                    }
                    false
                }
                if (written) configured(setup)
                attempts++
                retryAt = now + 450
            }

            val frame = reports.frames.poll(100, MILLISECONDS)
            if (closed() || !available) break
            if (frame == null) {
                // Simple reports arrive only on input changes, including after a mode restore.
                if (wasInSimpleMode && pending == null && !ready) {
                    if (!writable) return "Joy-Con 体感需要切换报告模式，但系统只允许读取"
                    request(SetupCommand.REPORT_MODE)
                }
                continue
            }
            val report = frame.bytes
            val size = report.size
            if (size >= 15 && report[0] == 0x21.toByte() && report[14] == pending?.id) {
                acknowledged = report[13].toInt() and 0x80 != 0
            }
            if (size == 12 && report[0] == 0x3f.toByte() && pending == null && !ready) {
                if (!writable) return "Joy-Con 体感需要切换报告模式，但系统只允许读取"
                request(SetupCommand.REPORT_MODE)
            }
            if (size != 49 || report[0] != 0x30.toByte()) continue
            wasInSimpleMode = false
            if (pending == SetupCommand.REPORT_MODE) pending = null
            val valid = joyConMotion(report, size, right, frame.timestamp) { message ->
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

    @Synchronized
    private fun closeTransport() {
        rumble?.close()
        available = false
        runCatching { Os.close(fd) }
    }
}

internal data class JoyConControllerState(
    val buttonsHeld: Boolean,
    val batteryStatus: Int,
    val voltageMillivolts: Int? = null,
)

internal fun joyConControllerState(
    report: ByteArray,
    size: Int,
    subcommand: Byte = CONTROLLER_STATE,
): JoyConControllerState? {
    if (size !in 15..report.size || report[0] != 0x21.toByte() || report[14] != subcommand ||
        report[13].toInt() and 0x80 == 0
    ) return null
    val voltage = if (subcommand == BATTERY_VOLTAGE && size >= 17 && report[13] == 0xd0.toByte()) {
        val raw = (report[15].toInt() and 0xff) or ((report[16].toInt() and 0xff) shl 8)
        // Each unit from 0x50 represents approximately 2.5 mV at the battery.
        raw.takeIf { it in 1200..1800 }?.let { (it * 5 + 1) / 2 }
    } else null
    return JoyConControllerState(joyConStandardButtonsHeld(report), report[2].toInt() and 0xff, voltage)
}

private fun joyConStandardButtonsHeld(report: ByteArray): Boolean =
    report[3].toInt() != 0 || report[4].toInt() and 0x3f != 0 || report[5].toInt() != 0

internal fun joyConInputButtonsHeld(report: ByteArray, size: Int): Boolean? {
    if (size <= 0 || size > report.size) return null
    return when (report[0].toInt()) {
        0x30 -> if (size == 49) joyConStandardButtonsHeld(report) else null
        0x3f -> if (size == 12) report[1].toInt() and 0x3f != 0 || report[2].toInt() != 0 else null
        else -> null
    }
}

/** Accessed under the HID reader lock. Retains the input mode while no gyro session is attached. */
internal class JoyConGyroReports {
    data class Frame(val bytes: ByteArray, val timestamp: Long)

    class Subscription(val mayBeInSimpleMode: Boolean) {
        val frames = ArrayBlockingQueue<Frame>(8)
    }

    private var subscription: Subscription? = null
    private var simpleModeObserved = false
    private var simpleModeRequested = false

    fun subscribe(): Subscription? {
        if (subscription != null) return null
        return Subscription(simpleModeObserved || simpleModeRequested).also { subscription = it }
    }

    fun offer(report: ByteArray, size: Int, timestamp: Long) {
        if (size == 12 && report[0] == 0x3f.toByte()) simpleModeObserved = true
        if (size == 49 && report[0] == 0x30.toByte()) {
            simpleModeObserved = false
            if (subscription != null) simpleModeRequested = false
        }
        val frames = subscription?.frames ?: return
        val frame = Frame(report.copyOf(size), timestamp)
        if (!frames.offer(frame)) {
            frames.poll()
            frames.offer(frame)
        }
    }

    fun unsubscribe(restoringSimpleMode: Boolean) {
        subscription = null
        if (restoringSimpleMode) simpleModeRequested = true
    }
}

internal fun joyConRumbleData(right: Boolean, lowAmplitudeCode: Int, highAmplitudeCode: Int): ByteArray {
    // At 320/160 Hz the frequency fields are 0x0001 and 0x40 respectively.
    // Odd low-band amplitudes set the top bit of the low-frequency byte.
    val motor = byteArrayOf(
        0, (1 + 2 * highAmplitudeCode).toByte(),
        (0x40 or ((lowAmplitudeCode and 1) shl 7)).toByte(), (0x40 + lowAmplitudeCode / 2).toByte(),
    )
    val neutralMotor = byteArrayOf(0, 1, 64, 64)
    return if (right) neutralMotor + motor else motor + neutralMotor
}

internal fun joyConOutputReport(sequence: Int, rumble: ByteArray, id: Byte?, value: Byte): ByteArray =
    ByteArray(49).apply {
        this[0] = if (id == null) 0x10 else 0x01
        this[1] = (sequence and 0x0f).toByte()
        rumble.copyInto(this, destinationOffset = 2)
        if (id != null) {
            this[10] = id
            this[11] = value
        }
    }
