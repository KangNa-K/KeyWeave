package com.knj.keyweave.bridge.service

import com.knj.keyweave.bridge.StylusSnapshot

internal data class StylusDevice(
    val path: String,
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float,
    val initialX: Float = minX,
    val initialY: Float = minY,
    val initialPen: Boolean = false,
    val initialRubber: Boolean = false,
    val initialTouching: Boolean = false,
)


internal object GeteventStylusDevices {
    private val deviceStart = Regex("add device \\d+:\\s*(/dev/input/event\\d+)")
    private val penKey = Regex("\\b(?:BTN_TOOL_PEN|BTN_DIGI|BTN_TOOL_RUBBER|0140|0141)\\b")
    private val axis = Regex("\\b(ABS_X|ABS_Y|0000|0001)\\s*:\\s*value\\s+(-?(?:0x[0-9a-fA-F]+|\\d+)),\\s*min\\s+(-?(?:0x[0-9a-fA-F]+|\\d+)),\\s*max\\s+(-?(?:0x[0-9a-fA-F]+|\\d+))")

    fun parse(output: String): List<StylusDevice> {
        val starts = deviceStart.findAll(output).toList()
        return starts.mapIndexedNotNull { index, start ->
            val block = output.substring(start.range.last + 1, starts.getOrNull(index + 1)?.range?.first ?: output.length)

            val events = block.substringAfter("events:", "")
            val keySection = events.substringAfter("KEY (0001):", "").substringBefore("ABS (0003):")
            if (!penKey.containsMatchIn(keySection)) return@mapIndexedNotNull null
            val axes = axis.findAll(events.substringAfter("ABS (0003):", "")).associate { match ->
                val key = if (match.groupValues[1] in listOf("ABS_X", "0000")) "x" else "y"
                key to match.groupValues.drop(2).map(::number)
            }
            val x = axes["x"] ?: return@mapIndexedNotNull null
            val y = axes["y"] ?: return@mapIndexedNotNull null
            val minX = x[1] ?: return@mapIndexedNotNull null
            val maxX = x[2] ?: return@mapIndexedNotNull null
            val minY = y[1] ?: return@mapIndexedNotNull null
            val maxY = y[2] ?: return@mapIndexedNotNull null
            if (maxX <= minX || maxY <= minY) return@mapIndexedNotNull null
            fun pressed(vararg keys: String): Boolean =
                Regex("\\b(?:${keys.joinToString("|")})\\*(?=\\s|$)").containsMatchIn(keySection)
            StylusDevice(start.groupValues[1], minX.toFloat(), maxX.toFloat(), minY.toFloat(), maxY.toFloat(),
                x[0]?.toFloat() ?: return@mapIndexedNotNull null, y[0]?.toFloat() ?: return@mapIndexedNotNull null,
                initialPen = pressed("BTN_DIGI", "BTN_TOOL_PEN", "0140"),
                initialRubber = pressed("BTN_TOOL_RUBBER", "0141"),
                initialTouching = pressed("BTN_TOUCH", "014a"))
        }
    }

    private fun number(value: String): Long? = if (value.removePrefix("-").startsWith("0x")) {
        value.removePrefix("-").removePrefix("0x").toLongOrNull(16)?.let { if (value.startsWith('-')) -it else it }
    } else value.toLongOrNull()
}


internal class GeteventStylusParser(private val device: StylusDevice) {
    private var x = device.initialX
    private var y = device.initialY
    private var pen = device.initialPen
    private var rubber = device.initialRubber
    private var touching = device.initialTouching && (pen || rubber)
    private var dirty = false
    private var dropping = false

    var hasObservedContact: Boolean = pen || rubber
        private set


    fun snapshot(uptimeMillis: Long) = StylusSnapshot(x, y, device.minX, device.maxX, device.minY, device.maxY,
        pen || rubber, touching && (pen || rubber), uptimeMillis)

    fun accept(line: String, uptimeMillis: Long): StylusSnapshot? {
        val match = EVENT.find(line) ?: return null
        val prefixPath = PATH.find(line)?.value
        if (prefixPath != null && prefixPath != device.path) return null
        val type = match.groupValues[1]
        val code = match.groupValues[2]
        val value = match.groupValues[3]
        if (type == "EV_SYN" || type == "0000") {
            if (code == "SYN_DROPPED" || code == "0003") {

                dropping = true
                throw IllegalStateException("Stylus input dropped; a fresh subscription is required")
            }
            if ((code != "SYN_REPORT" && code != "0000") || dropping || !dirty) return null
            dirty = false
            val inRange = pen || rubber
            if (!inRange) touching = false
            return StylusSnapshot(x, y, device.minX, device.maxX, device.minY, device.maxY,
                inRange, touching && inRange, uptimeMillis)
        }
        if (dropping) return null
        when (type) {
            "EV_ABS", "0003" -> when (code) {
                "ABS_X", "0000" -> { x = eventNumber(value)?.toFloat() ?: return null; dirty = true }
                "ABS_Y", "0001" -> { y = eventNumber(value)?.toFloat() ?: return null; dirty = true }


                "ABS_DISTANCE", "0019" -> { eventNumber(value) ?: return null; dirty = true }
            }
            "EV_KEY", "0001" -> {
                val down = when (value.uppercase()) {
                    "DOWN" -> true
                    "UP" -> false
                    else -> eventNumber(value)?.let { it != 0 } ?: return null
                }
                when (code) {
                    "BTN_DIGI", "BTN_TOOL_PEN", "0140" -> pen = down
                    "BTN_TOOL_RUBBER", "0141" -> rubber = down
                    "BTN_TOUCH", "014a" -> {
                        touching = down


                        if (down && !pen && !rubber) pen = true
                    }
                    else -> return null
                }
                hasObservedContact = true
                dirty = true
            }
        }
        return null
    }

    companion object {
        private val PATH = Regex("/dev/input/event\\d+")
        private val EVENT = Regex("\\b(EV_ABS|EV_KEY|EV_SYN|0000|0001|0003)\\s+(\\w+)\\s+(\\w+|-\\w+)\\s*$")

        private fun eventNumber(value: String): Int? {
            val negative = value.startsWith('-')
            val parsed = value.removePrefix("-").removePrefix("0x").toLongOrNull(16) ?: return null
            if (parsed > 0xffffffffL) return null
            return (if (negative) -parsed else parsed).toInt()
        }
    }
}
