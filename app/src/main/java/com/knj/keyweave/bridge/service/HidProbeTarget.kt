package com.knj.keyweave.bridge.service

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import java.io.BufferedReader

internal data class HidProbeNode(
    val hubId: Int,
    val path: String,
    val device: DeviceIdentity,
    val bus: String,
    val name: String,
    private val alternateName: String? = null,
) {
    // Add capabilities (32) and properties (64) on the same fd for axis metadata.
    // Unlike -p, the verbosity mask keeps reading events after printing metadata.
    fun command(gyroOnly: Boolean = false, stickOnly: Boolean = false) =
        listOf("/system/bin/getevent", if (gyroOnly || stickOnly) "-v110" else "-v14", path)

    fun matchesHeader(reader: BufferedReader): Boolean {
        fun field(label: String) = reader.readLine()?.trim()?.split(whitespace, limit = 2)
            ?.takeIf { it.size == 2 && it.first() == label }?.last()
        return reader.readLine() == "add device 1: $path" &&
            field("bus:") == bus &&
            field("vendor")?.toIntOrNull(16) == device.vendorId &&
            field("product")?.toIntOrNull(16) == device.productId &&
            field("version")?.toIntOrNull(16) != null &&
            field("name:")?.let { value ->
                value == "\"${device.name}\"" || alternateName?.let { value == "\"$it\"" } == true
            } == true
    }
}

private val whitespace = Regex("\\s+")

@ConsistentCopyVisibility
internal data class HidProbeTarget private constructor(
    val nodes: List<HidProbeNode>,
    val readerId: Int?,
    /** Exact HID instance directory of the selected first-generation Joy-Con, independent of IMU availability. */
    val joyConSysfsPath: String?,
    // Include the split reader in the identity checked again after opening the stream.
    private val imuReaderId: Int?,
) {
    private class Entry(val id: Int, val name: String) {
        var path: String? = null
        var sysfsDevicePath: String? = null
        var descriptor: String? = null
        var identifier: String? = null

        fun verified(device: DeviceIdentity): HidProbeNode? {
            val event = path?.takeIf(node::matches) ?: return null
            val key = descriptor?.takeIf { it.isNotBlank() } ?: return null
            val fields = identity.matchEntire(identifier ?: return null)?.groupValues ?: return null
            if (id <= 0 || name.isBlank() || fields[2].toInt(16) != device.vendorId ||
                fields[3].toInt(16) != device.productId) return null
            return HidProbeNode(id, event, device.copy(id = key, name = name), fields[1], name)
        }
    }

    // EventHub may omit a dedicated IMU from InputReader. Only accept a sibling
    // of the selected evdev node on the exact same HID instance. The getevent
    // stream must still pass the expected name, VID/PID, bus and axis checks.
    fun withJoyConInputLinks(
        device: DeviceIdentity, links: Map<String, String>, includeImu: Boolean = true,
    ): HidProbeTarget? {
        val anchor = nodes.singleOrNull { it.device.id == device.id } ?: return null
        fun instanceOf(event: String): String? {
            val path = links[event] ?: return null
            if (path.substringAfterLast('/') != event) return null
            val instance = inputEventPath.matchEntire(path)?.groupValues?.get(1) ?: return null
            return joyConPath(device, anchor.bus, instance)
        }
        val event = anchor.path.substringAfterLast('/')
        val instance = instanceOf(event) ?: return this
        if (joyConSysfsPath != null && instance != joyConSysfsPath) {
            return if (includeImu) null else copy(joyConSysfsPath = null)
        }
        val verified = copy(joyConSysfsPath = instance)
        if (!includeImu) return verified
        val siblings = links.keys.filter { candidate ->
            candidate != event && eventName.matches(candidate) && instanceOf(candidate) == instance &&
                nodes.none { it.path == "/dev/input/$candidate" }
        }
        val sibling = siblings.singleOrNull() ?: return verified
        val name = "${device.name} (IMU)"
        val sensor = HidProbeNode(
            -1, "/dev/input/$sibling", device.copy(name = name), anchor.bus, name,
            alternateName = "${device.name} IMU",
        )
        return verified.copy(nodes = nodes + sensor)
    }

    companion object {
        private val eventName = Regex("event[0-9]+")
        private val inputEventPath = Regex("""(.+)/input/input[0-9]+/event[0-9]+""")

        private fun joyConPath(device: DeviceIdentity, bus: String, path: String?): String? {
            if (device.vendorId != 0x057e || path == null) return null
            val match = joyConHidPath.matchEntire(path) ?: return null
            val (pathBus, product) = match.destructured
            if (pathBus != bus || product.toInt(16) != device.productId) return null
            val validName = when (device.productId) {
                0x2006 -> device.name == "Nintendo Switch Left Joy-Con" || device.name == "Joy-Con (L)" || device.name == "Nintendo Joy-Con (L)"
                0x2007 -> device.name == "Nintendo Switch Right Joy-Con" || device.name == "Joy-Con (R)" || device.name == "Nintendo Joy-Con (R)"
                else -> false
            }
            return path.takeIf { validName }
        }

        private val node = Regex("/dev/input/event[0-9]+")
        private val joyConHidPath = Regex(
            """/sys/devices/(?:[a-zA-Z0-9_:@,+-][a-zA-Z0-9_.:@,+-]*/)+(000[35]):057[eE]:(200[67])\.[0-9a-fA-F]{4}""",
        )
        private val heading = Regex("(-?\\d+): (.*)")
        private val identity = Regex("bus=0x(000[35]), vendor=0x([0-9a-fA-F]{4}), product=0x([0-9a-fA-F]{4}), .+")
        private val readerHeading = Regex("Input Reader State(?: \\(.*\\))?:")
        private val group = Regex("EventHub Devices:\\s*\\[\\s*(-?\\d+(?:\\s+-?\\d+)*)\\s*]")

        fun resolve(lines: Sequence<String>, device: DeviceIdentity, gyroOnly: Boolean = false): HidProbeTarget? {
            if (device.transport != Transport.HID || device.id.isBlank() || device.name.isBlank()) return null
            val entries = mutableMapOf<Int, Entry>()
            val paths = mutableSetOf<String>()
            val groups = mutableMapOf<Int, List<Int>>()
            val owners = mutableMapOf<Int, Int>()
            var current: Entry? = null
            var readerId: Int? = null
            var inHub = false
            var inReader = false
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                if (line == "Event Hub State:") {
                    if (inHub || inReader) return null
                    inHub = true
                    continue
                }
                if (!inHub) continue
                if (readerHeading.matches(line)) {
                    if (inReader) return null
                    inReader = true
                    continue
                }
                if (!raw.first().isWhitespace()) break
                if (inReader) {
                    if (line.startsWith("Device ")) {
                        readerId = heading.matchEntire(line.removePrefix("Device "))?.groupValues?.get(1)?.toIntOrNull()
                    } else if (line.startsWith("EventHub Devices:")) {
                        val owner = readerId ?: return null
                        val members = group.matchEntire(line)?.groupValues?.get(1) ?: return null
                        val ids = members.split(whitespace).map { it.toIntOrNull() ?: return null }
                        if (groups.put(owner, ids) != null || ids.any { owners.put(it, owner) != null }) return null
                    }
                    continue
                }
                val header = heading.matchEntire(line)
                if (header != null) {
                    val id = header.groupValues[1].toIntOrNull() ?: return null
                    current = Entry(id, header.groupValues[2])
                    if (entries.put(id, current) != null) return null
                    continue
                }
                val entry = current ?: continue
                when {
                    line.startsWith("Path:") -> {
                        val path = line.substringAfter(':').trim()
                        if (entry.path != null || (path.isNotEmpty() && !paths.add(path))) return null
                        entry.path = path
                    }
                    line.startsWith("SysfsDevicePath:") -> {
                        if (entry.sysfsDevicePath != null) return null
                        entry.sysfsDevicePath = line.substringAfter(':').trim()
                    }
                    line.startsWith("Descriptor:") -> {
                        if (entry.descriptor != null) return null
                        entry.descriptor = line.substringAfter(':').trim()
                    }
                    line.startsWith("Identifier:") -> {
                        if (entry.identifier != null) return null
                        entry.identifier = line.substringAfter(':').trim()
                    }
                }
            }
            val anchor = entries.values.singleOrNull { it.descriptor == device.id } ?: return null
            if (anchor.name != device.name) return null
            // Older dumps without reader groups can only establish the selected node itself.
            val owner = owners[anchor.id]
            if (groups.isNotEmpty() && owner == null) return null
            val ids = groups[owner] ?: listOf(anchor.id)
            val nodes = ids.mapTo(mutableListOf<HidProbeNode>()) { entries[it]?.verified(device) ?: return null }
            val bus = nodes.first { it.hubId == anchor.id }.bus
            val joyConPath = joyConPath(device, bus, anchor.sysfsDevicePath)
            var imuReaderId: Int? = null
            if (gyroOnly && joyConPath != null) {
                // Android may expose hid-nintendo's IMU as a separate InputReader device.
                // Identically named controllers can coexist, so compare the full instance path.
                val instance = entries.values.filter { it.sysfsDevicePath == joyConPath }
                if (instance.count { it.name == anchor.name } != 1) return null
                for (id in ids) {
                    val path = entries.getValue(id).sysfsDevicePath ?: continue
                    if (path != joyConPath) return null
                }
                val sensors = instance.filter { motionNodeName.containsMatchIn(it.name) }
                if (sensors.size > 1) return null
                val sensor = sensors.singleOrNull()
                if (sensor != null && sensor.name != "${anchor.name} (IMU)" &&
                    sensor.name != "${anchor.name} IMU"
                ) return null
                if (sensor != null && sensor.id !in ids && owner != null) {
                    if (nodes.any { it.isMotionSensor }) return null
                    val sensorOwner = owners[sensor.id] ?: return null
                    if (owner <= 0 || sensorOwner <= 0 || groups[sensorOwner]?.singleOrNull() != sensor.id) return null
                    nodes.add(sensor.verified(device) ?: return null)
                    imuReaderId = sensorOwner
                }
            }
            if (nodes.any { it.bus != bus }) return null
            if (nodes.any { node -> entries.values.count { it.descriptor == node.device.id } != 1 }) return null
            return HidProbeTarget(nodes.sortedBy { it.hubId }, owner, joyConPath, imuReaderId)
        }
    }
}

// The controller's ordinary ABS_RX/RY/RZ axes can be sticks or triggers.
// Only consider dedicated motion-node names after verifying device ownership.
private val motionNodeName = Regex("""(?:\bmotion\s+sensors?|\(imu\)|\bimu|\bgyroscope)\s*$""", RegexOption.IGNORE_CASE)

internal val HidProbeNode.isMotionSensor: Boolean
    get() = motionNodeName.containsMatchIn(name)

private val pointerNodeName = Regex("""\b(?:mouse|touch\s*(?:pad|screen)?|trackpad|trackball|stylus|pointer)\b""", RegexOption.IGNORE_CASE)

internal val HidProbeNode.isStickCandidate: Boolean
    get() = !isMotionSensor && !pointerNodeName.containsMatchIn(name)

/**
 * Q36 K mode exposes its motion-to-stick output on the companion mouse node
 * as REL_X/REL_Y. It has to be selected explicitly because generic pointer
 * nodes must never be treated as a gamepad stick.
 */
internal val HidProbeNode.isQ36RelativeStickCandidate: Boolean
    get() = device.name.contains("q36", ignoreCase = true) &&
        name.contains("q36", ignoreCase = true) &&
        name.contains("mouse", ignoreCase = true)

private val capabilitySection = Regex("""[A-Z_?]+\s+\(([0-9a-f]{4})\):\s*(.*)""")
private val gyroAxisInfo = Regex("""value (-?\d+), min -?\d+, max -?\d+, fuzz -?\d+, flat -?\d+, resolution (-?\d+)""")

internal data class GyroAxisInfo(val value: Int, val resolution: Int)

internal fun readGyroAxes(reader: BufferedReader): List<GyroAxisInfo>? {
    val axes = arrayOfNulls<GyroAxisInfo>(3)
    var absolute = false
    var properties = false
    while (true) {
        val line = reader.readLine()?.trim() ?: return null
        if (line == "input props:") {
            if (axes.any { it == null }) return null
            properties = true
            continue
        }
        if (properties) {
            // Linux input_absinfo defines these rotational units as units/(degree/s).
            // Without this property, ABS_RX/RY/RZ can describe ordinary stick positions.
            if (line == "INPUT_PROP_ACCELEROMETER" || line == "0006") return axes.filterNotNull()
            if (!line.startsWith("INPUT_PROP_") && !line.matches(Regex("[0-9a-f]{4}"))) return null
            continue
        }
        val section = capabilitySection.matchEntire(line)?.groupValues
        if (section != null) absolute = section[1] == "0003"
        if (!absolute) continue
        val axisLine = section?.get(2) ?: line
        val axis = when (axisLine.substringBefore(':').trim()) {
            "0003", "ABS_RX" -> 0
            "0004", "ABS_RY" -> 1
            "0005", "ABS_RZ" -> 2
            else -> continue
        }
        if (axes[axis] != null) return null
        val fields = gyroAxisInfo.matchEntire(axisLine.substringAfter(':').trim())?.groupValues ?: return null
        val value = fields[1].toIntOrNull() ?: return null
        val resolution = fields[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
        axes[axis] = GyroAxisInfo(value, resolution)
    }
}

private val eventLine = Regex("000([1234]) ([0-9a-f]{4}) ([0-9a-f]{8})")

internal fun describeHidEvent(line: String): String? {
    val (type, code, raw) = eventLine.matchEntire(line)?.destructured ?: return null
    val number = code.toInt(16)
    val value = raw.toLong(16).toInt()
    return when (type) {
        "1" -> {
            val action = when (value) {
                0 -> "UP"
                1 -> "DOWN"
                2 -> "REPEAT"
                else -> return null
            }
            "EV_KEY  $number (0x$code)  $action"
        }
        "2" -> "EV_REL  $number (0x$code)  $value"
        "4" -> if (number == 4) "MSC_SCAN  0x$raw" else null
        else -> "EV_ABS  $number (0x$code)  $value"
    }
}

/** Parses ABS_RX/RY/RZ from the separate motion node used by DualSense and Joy-Con drivers. */
internal class GyroFrames(axes: List<GyroAxisInfo>, private val emit: (String) -> Unit) {
    init {
        require(axes.size == 3 && axes.all { it.resolution > 0 })
    }
    private val scales = axes.map { (Math.PI / 180.0 / it.resolution).toFloat() }
    private val values = axes.map { it.value.toFloat() }.toFloatArray()
    private val seen = BooleanArray(3) { true }
    private var hasGyroEvent = false
    private var dropped = false

    fun accept(line: String) {
        if (line.startsWith("0000 0003 ")) {
            dropped = true
            seen.fill(false)
            hasGyroEvent = false
            return
        }
        if (line == "0000 0000 00000000") {
            // evdev only reports changed values, including reports with no gyro changes.
            if (!dropped && hasGyroEvent && seen.all { it }) {
                emit("GYRO:${values[0] * scales[0]}:${values[1] * scales[1]}:${values[2] * scales[2]}:${System.nanoTime()}")
            }
            dropped = false
            return
        }
        if (dropped || !line.startsWith("0003 ")) return
        val fields = eventLine.matchEntire(line)?.groupValues ?: return
        val axis = when (fields[2].toInt(16)) {
            3 -> 0
            4 -> 1
            5 -> 2
            else -> return
        }
        values[axis] = fields[3].toLong(16).toInt().toFloat()
        seen[axis] = true
        hasGyroEvent = true
    }
}

// Each evdev stream has independent SYN_REPORT boundaries and fractional wheel motion.
internal class WheelFrames(private val emit: (String) -> Unit) {
    private class Axis {
        var steps = 0L
        var highResolution: Long? = null
        var remainder = 0L
    }

    private val pending = linkedMapOf<Int, Axis>()
    private val axes = mapOf(6 to Axis(), 7 to Axis(), 8 to Axis())
    private var dropped = false

    fun accept(line: String) {
        if (line.startsWith("0000 0003 ")) {
            dropped = true
            pending.clear()
            for (axis in axes.values) {
                axis.steps = 0
                axis.highResolution = null
                axis.remainder = 0
            }
            return
        }
        if (line == "0000 0000 00000000") {
            dropped = false
            for ((code, axis) in pending) {
                // The high-resolution sample and legacy tick describe the same movement.
                val steps = axis.highResolution?.let {
                    val total = axis.remainder + it
                    axis.remainder = total % 120
                    total / 120
                } ?: axis.steps
                if (steps != 0L) emit("REL:$code:$steps")
                axis.steps = 0
                axis.highResolution = null
            }
            pending.clear()
            return
        }
        if (dropped || !line.startsWith("0002 ")) return
        val fields = eventLine.matchEntire(line)?.groupValues ?: return
        val code = fields[2].toInt(16)
        val base = when (code) {
            0x0b -> 8 // REL_WHEEL_HI_RES
            0x0c -> 6 // REL_HWHEEL_HI_RES
            6, 7, 8 -> code
            else -> return
        }
        val value = fields[3].toLong(16).toInt()
        if (value == 0) return
        val axis = axes.getValue(base)
        pending[base] = axis
        if (code == base) axis.steps += value
        else axis.highResolution = (axis.highResolution ?: 0L) + value
    }
}

// Micro D reports a digital stick (0, 127, 255). Normalize it and HAT0 to BTN_DPAD_*.
internal class MicroFrames(private val emit: (String) -> Unit) {
    private val hats = mutableMapOf<Int, Int>()
    private var dropped = false

    fun accept(line: String) {
        if (line.startsWith("0000 0003 ")) {
            hats.clear()
            dropped = true
            emit("MICRO:RESET")
            return
        }
        if (line.startsWith("0000 0000 ")) dropped = false
        if (dropped || !(line.startsWith("0001 ") || line.startsWith("0003 "))) return
        val (_, hex, raw) = eventLine.matchEntire(line)?.destructured ?: return
        val code = hex.toInt(16)
        val value = raw.toLong(16).toInt()
        if (line.startsWith("0001 ")) {
            if (code in 1..0x2ff && value in 0..1) emit("MICRO:$code:$value")
            return
        }
        val direction = when (code) {
            0, 1 -> when (value) {
                0 -> -1
                127, 128 -> 0
                255 -> 1
                else -> return
            }
            16, 17 -> value.takeIf { it in -1..1 } ?: return
            // L2/R2 also emit ABS_BRAKE/GAS. Their EV_KEY edges are authoritative.
            else -> return
        }
        val horizontal = code == 0 || code == 16
        val next = when (direction) {
            -1 -> if (horizontal) 546 else 544
            1 -> if (horizontal) 547 else 545
            else -> null
        }
        val previous = hats[code]
        if (previous == next) return
        if (previous != null) {
            hats.remove(code)
            emit("MICRO:$previous:0")
        }
        if (next != null) {
            hats[code] = next
            emit("MICRO:$next:1")
        }
    }
}
