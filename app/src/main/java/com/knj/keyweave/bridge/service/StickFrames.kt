package com.knj.keyweave.bridge.service

import java.io.BufferedReader
import kotlin.math.abs

internal data class StickAxisInfo(val value: Int, val min: Int, val max: Int, val flat: Int) {
    private val center = if (min < 0 && max > 0) 0.0 else (min.toDouble() + max) / 2.0
    val valid: Boolean
        get() = max.toLong() - min > 2 && value in min..max &&
            flat >= 0 && flat < minOf(center - min, max - center)

    fun normalize(raw: Int): Float {
        val offset = raw.toDouble().coerceIn(min.toDouble(), max.toDouble()) - center
        if (abs(offset) <= flat) return 0f
        val extent = if (offset < 0) center - min else max - center
        val magnitude = ((abs(offset) - flat) / (extent - flat)).toFloat()
        return if (offset < 0) -magnitude else magnitude
    }
}

internal data class StickInputCapability(
    val absoluteAxes: List<StickAxisInfo>? = null,
    val absoluteAxisCodes: List<Int> = listOf(0, 1),
    val relativeAxes: Boolean = false,
    val additionalAbsolutePairs: List<StickAxisPair> = emptyList(),
    val keyCodes: Set<Int> = emptySet(),
)

internal data class StickAxisPair(val axes: List<StickAxisInfo>, val codes: List<Int>)

private val stickCapabilitySection = Regex("""[A-Z_?]+\s+\(([0-9a-f]{4})\):\s*(.*)""")
private val stickAxisMetadata = Regex(
    """(?:[0-9a-fA-F]{4}|ABS_[A-Z0-9]+)\s*:\s*value (-?\d+), min (-?\d+), max (-?\d+), fuzz (-?\d+), flat (-?\d+)(?:, resolution (-?\d+))?""",
)
private val stickWhitespace = Regex("""\s+""")
private val absoluteStickAxisCodes = listOf(0, 1, 3, 4)

private fun absoluteStickAxisCode(token: String): Int? {
    return token.toIntOrNull(16) ?: when (token.uppercase()) {
        "ABS_X" -> 0
        "ABS_Y" -> 1
        "ABS_RX" -> 3
        "ABS_RY" -> 4
        else -> null
    }
}

private fun parseAbsoluteStickAxis(codes: String): Pair<Int, StickAxisInfo>? {
    val code = absoluteStickAxisCode(codes.substringBefore(':').trim()) ?: return null
    if (code !in absoluteStickAxisCodes) return null
    val fields = stickAxisMetadata.matchEntire(codes)?.groupValues ?: return null
    val value = fields[1].toIntOrNull() ?: return null
    val min = fields[2].toIntOrNull() ?: return null
    val max = fields[3].toIntOrNull() ?: return null
    val fuzz = fields[4].toIntOrNull() ?: return null
    val flat = fields[5].toIntOrNull() ?: return null
    if (fuzz < 0 || (fields[6].isNotEmpty() && (fields[6].toIntOrNull() ?: -1) < 0)) return null
    return code to (StickAxisInfo(value, min, max, flat).takeIf { it.valid } ?: return null)
}

private fun preferredAbsoluteStick(
    axes: Map<Int, StickAxisInfo>,
): Pair<List<StickAxisInfo>, List<Int>>? {
    // Use the left stick as the initial reference. StickFrames also monitors
    // the right pair because firmware can route emulated motion to either one.
    val codes = listOf(0, 1).takeIf { axes[it[0]] != null && axes[it[1]] != null }
        ?: listOf(3, 4).takeIf { axes[it[0]] != null && axes[it[1]] != null }
        ?: return null
    return codes.map { axes.getValue(it) } to codes
}

private fun additionalAbsoluteSticks(
    axes: Map<Int, StickAxisInfo>,
    primaryCodes: List<Int>,
): List<StickAxisPair> = listOf(3 to 4, 0 to 1).mapNotNull { (x, y) ->
    val codes = listOf(x, y)
    if (codes == primaryCodes || axes[x] == null || axes[y] == null) return@mapNotNull null
    StickAxisPair(listOf(axes.getValue(x), axes.getValue(y)), codes)
}

/** Reads either a conventional ABS_X/ABS_Y stick or a relative REL_X/REL_Y stick. */
internal fun readStickInputCapability(reader: BufferedReader): StickInputCapability? {
    val axes = mutableMapOf<Int, StickAxisInfo>()
    val keys = mutableSetOf<Int>()
    var relativeX = false
    var relativeY = false
    var type: String? = null
    while (true) {
        val line = reader.readLine()?.trim() ?: return null
        if (line == "input props:") {
            val properties = reader.readLine()?.trim() ?: return null
            val absolute = preferredAbsoluteStick(axes)
            val relative = relativeX && relativeY && absolute == null
            if (absolute != null) {
                // Absolute joystick nodes must not be pointer, touch, or sensor nodes.
                if (properties != "<none>") return null
                return StickInputCapability(
                    absoluteAxes = absolute.first,
                    absoluteAxisCodes = absolute.second,
                    additionalAbsolutePairs = additionalAbsoluteSticks(axes, absolute.second),
                    keyCodes = keys,
                )
            }
            if (relative) {
                // Q36 K mode publishes firmware motion-to-stick as REL_X/REL_Y on
                // its companion mouse node. Android therefore reports POINTER here.
                // The caller still restricts this exception to the verified Q36 node.
                if (properties != "<none>" && properties != "INPUT_PROP_POINTER" && properties != "0000") {
                    return null
                }
                return StickInputCapability(relativeAxes = true)
            }
            return null
        }
        val section = stickCapabilitySection.matchEntire(line)?.groupValues
        if (section != null) type = section[1]
        val codes = section?.get(2) ?: line
        if (type == "0001") {
            codes.split(stickWhitespace).mapNotNullTo(keys) {
                when (it) {
                    "BTN_TL" -> 310
                    "BTN_TR" -> 311
                    "BTN_TL2" -> 312
                    "BTN_TR2" -> 313
                    else -> it.toIntOrNull(16)
                }
            }
        }
        if (type == "0002") {
            // getevent -p uses symbolic names on some Android builds and
            // numeric evdev codes on others. Q36 K reports the latter.
            val relativeCodes = codes.split(stickWhitespace)
            relativeX = relativeX || relativeCodes.any { it == "REL_X" || it.equals("0000", ignoreCase = true) }
            relativeY = relativeY || relativeCodes.any { it == "REL_Y" || it.equals("0001", ignoreCase = true) }
        }
        if (type != "0003") continue
        val axisToken = codes.substringBefore(':').trim()
        val code = absoluteStickAxisCode(axisToken) ?: continue
        if (code in 0x2f..0x3d) return null
        if (code !in absoluteStickAxisCodes) continue
        val axis = parseAbsoluteStickAxis(codes) ?: return null
        if (axes.put(axis.first, axis.second) != null) return null
    }
}

/** Reads ABS_X/Y or ABS_RX/RY and excludes pointer, touch and sensor capabilities on the verified fd. */
internal fun readStickAxes(reader: BufferedReader): List<StickAxisInfo>? {
    val axes = mutableMapOf<Int, StickAxisInfo>()
    var type: String? = null
    while (true) {
        val line = reader.readLine()?.trim() ?: return null
        if (line == "input props:") {
            // Joysticks have no pointer/direct/accelerometer input properties.
            if (reader.readLine()?.trim() != "<none>") return null
            return preferredAbsoluteStick(axes)?.first
        }
        val section = stickCapabilitySection.matchEntire(line)?.groupValues
        if (section != null) type = section[1]
        val codes = section?.get(2) ?: line
        if (type == "0001") {
            val buttons = codes.split(stickWhitespace).mapNotNull { it.toIntOrNull(16) }
            if (buttons.any { it in 0x110..0x117 || it in 0x140..0x14f }) return null
        }
        if (type != "0003") continue
        val code = absoluteStickAxisCode(codes.substringBefore(':').trim()) ?: continue
        if (code in 0x2f..0x3d) return null // ABS_MT_* identifies a touch surface.
        if (code !in absoluteStickAxisCodes) continue
        val axis = parseAbsoluteStickAxis(codes) ?: return null
        if (axes.put(axis.first, axis.second) != null) return null
    }
}

private val stickEvent = Regex("([0-9a-fA-F]{4}) ([0-9a-fA-F]{4}) ([0-9a-fA-F]{8})")

/** Keeps evdev's changed-axis state, publishing only at SYN_REPORT. Y remains positive down. */
internal class StickFrames(
    private val axes: List<StickAxisInfo>,
    private val emit: (String) -> Unit,
    private val axisCodes: List<Int> = listOf(0, 1),
    additionalPairs: List<StickAxisPair> = emptyList(),
    private val onPair: ((right: Boolean, x: Float, y: Float) -> Unit)? = null,
) {
    init {
        require(axes.size == 2 && axes.all { it.valid } && axisCodes.size == 2 && axisCodes.distinct().size == 2)
        require(additionalPairs.all { it.axes.size == 2 && it.axes.all(StickAxisInfo::valid) &&
            it.codes.size == 2 && it.codes.distinct().size == 2 })
    }

    private data class PairState(val axes: List<StickAxisInfo>, val codes: List<Int>, val values: IntArray)

    private val pairs = listOf(StickAxisPair(axes, axisCodes)) + additionalPairs
    private val states = pairs.map { pair -> PairState(pair.axes, pair.codes, pair.axes.map { it.value }.toIntArray()) }
    private var pending = true
    private var dropped = false

    fun initialSample(): Pair<Float, Float> {
        val selected = strongestPair()
        return selected.axes[0].normalize(selected.values[0]) to selected.axes[1].normalize(selected.values[1])
    }

    /** False permanently invalidates this stream. The caller must close and reopen it. */
    fun accept(line: String): Boolean {
        if (dropped) return false
        val fields = stickEvent.matchEntire(line)?.groupValues ?: return true
        val type = fields[1].toInt(16)
        val code = fields[2].toInt(16)
        if (type == 0 && code == 3) {
            dropped = true
            pending = false
            return false
        }
        if (type == 0 && code == 0) {
            if (pending) {
                pending = false
                if (onPair != null) {
                    for (state in states) {
                        onPair(state.codes[0] == 3, state.axes[0].normalize(state.values[0]),
                            state.axes[1].normalize(state.values[1]))
                    }
                } else {
                    val (x, y) = initialSample()
                    emit("STICK:$x:$y")
                }
            }
        } else if (type == 3) {
            val state = states.firstOrNull { code in it.codes } ?: return true
            val axis = state.codes.indexOf(code)
            state.values[axis] = fields[3].toLong(16).toInt()
            pending = true
        }
        return true
    }

    private fun strongestPair(): PairState = states.maxBy { state ->
        val x = state.axes[0].normalize(state.values[0])
        val y = state.axes[1].normalize(state.values[1])
        x * x + y * y
    }
}
