package com.knj.keyweave.model

private val joyConName = Regex("""(?i)(?<![a-z0-9])joy[\s_-]*con(?:[\s_-]*(2))?(?=\b|_|(?:l|r|lr|rl|left|right|pair)\b)""")
private val joyConSide = Regex("""(?i)\b(left|right|l|r)\b""")

internal val DeviceIdentity.isFirstGenerationJoyCon: Boolean
    get() = transport == Transport.HID && vendorId == 0x057e && productId in 0x2006..0x2007

internal val DeviceIdentity.supportsJoyConSleep: Boolean
    get() = transport == Transport.HID && (
        vendorId == 0x057e && productId in 0x2006..0x2007 ||
            vendorId == 0x057e && productId in 0x2066..0x2067
        )

internal val DeviceIdentity.isJoyCon2Ble: Boolean
    get() = transport == Transport.HID && id.startsWith("joycon2:")

internal fun DeviceIdentity.joyConLayout(): HidDiagram? {
    if (transport != Transport.HID) return null
    if (vendorId == 0x057E) {
        when (productId) {
            0x2006 -> return HidDiagram.JOY_CON_LEFT
            0x2007 -> return HidDiagram.JOY_CON_RIGHT
        }
    }
    if (vendorId == 0x057e) {
        when (productId) {
            0x2067 -> return HidDiagram.JOY_CON_2_LEFT
            0x2066 -> return HidDiagram.JOY_CON_2_RIGHT
        }
    }
    val match = joyConName.find(name) ?: return null
    val secondGeneration = match.groups[1] != null
    val tokens = joyConName.replace(name, " ").replace('_', ' ')
    val sides = joyConSide.findAll(tokens).map { it.value.lowercase() }.toSet()
    val left = "left" in sides || "l" in sides
    val right = "right" in sides || "r" in sides
    return when {
        left && !right -> if (secondGeneration) HidDiagram.JOY_CON_2_LEFT else HidDiagram.JOY_CON_LEFT
        right && !left -> if (secondGeneration) HidDiagram.JOY_CON_2_RIGHT else HidDiagram.JOY_CON_RIGHT
        else -> if (secondGeneration) HidDiagram.JOY_CON_2_PAIR else HidDiagram.JOY_CON_PAIR
    }
}

internal val HidDiagram.isLeftJoyCon get() = this == HidDiagram.JOY_CON_LEFT || this == HidDiagram.JOY_CON_2_LEFT
internal val HidDiagram.isRightJoyCon get() = this == HidDiagram.JOY_CON_RIGHT || this == HidDiagram.JOY_CON_2_RIGHT

// Analog directions are independent of both DPAD keys and the user's calibrated K slots.
private const val STICK_BASE = 0x5100

internal fun stickKey(slot: Int): InputControl.Key {
    require(slot in 17..24)
    return InputControl.Key(STICK_BASE + slot - 17)
}

internal fun Int.hidStickSlot(): Int? = if (this in STICK_BASE..STICK_BASE + 7) this - STICK_BASE + 17 else null

internal fun stickLabel(slot: Int): String {
    val side = if (slot <= 20) "左" else "右"
    val direction = when ((slot - 17) % 4) {
        0 -> "上"
        1 -> "下"
        2 -> "左"
        else -> "右"
    }
    return "${side}摇杆$direction"
}

internal fun HidDiagram.joyConControls() = buildMap {
    if (!isRightJoyCon) {
        put(15, InputControl.Key(106, 317))
        for (slot in 17..20) put(slot, stickKey(slot))
    }
    if (!isLeftJoyCon) {
        put(25, InputControl.Key(107, 318))
        for (slot in 21..24) put(slot, stickKey(slot))
    }
    // hid-nintendo assigns the unused opposite shoulder buttons to the rail on single Joy-Cons.
    if (isLeftJoyCon) {
        put(27, InputControl.Key(103, 311))
        put(28, InputControl.Key(105, 313))
    }
    if (isRightJoyCon) {
        put(29, InputControl.Key(102, 310))
        put(30, InputControl.Key(104, 312))
    }
}

internal data class JoyConEdge(val slot: Int, val down: Boolean, val timestampNanos: Long) {
    // A delayed release still owns the matching press. A delayed press can
    // otherwise start an action after the bridge has already seen it released.
    fun shouldDispatch(nowNanos: Long): Boolean = !down || nowNanos - timestampNanos in 0..250_000_000L

    companion object {
        fun decode(message: String): JoyConEdge? {
            val fields = message.split(':')
            if (fields.size != 4 || fields[0] != "JOY") return null
            val slot = fields[1].toIntOrNull() ?: return null
            val down = when (fields[2]) {
                "1" -> true
                "0" -> false
                else -> return null
            }
            val timestamp = fields[3].toLongOrNull() ?: return null
            return JoyConEdge(slot, down, timestamp)
        }
    }
}

/** A separate release threshold keeps a partially tilted stick from repeating presses. */
internal class JoyConDirections(
    private val pressThreshold: Float = .50f,
    private val releaseThreshold: Float = .32f,
    private val singleDirection: Boolean = false,
) {
    private var held = 0

    fun update(right: Boolean, x: Float, y: Float, emit: (slot: Int, down: Boolean) -> Unit) {
        if (!x.isFinite() || !y.isFinite()) return
        val shift = if (right) 4 else 0
        val previous = (held shr shift) and 15
        fun active(bit: Int, value: Float): Int {
            val threshold = if (previous and bit == 0) pressThreshold else releaseThreshold
            return if (value >= threshold) bit else 0
        }

        val vertical = active(1, -y) or active(2, y)
        val horizontal = active(4, -x) or active(8, x)
        val next = if (!singleDirection || vertical == 0 || horizontal == 0) {
            vertical or horizontal
        } else if (kotlin.math.abs(y) >= kotlin.math.abs(x)) {
            vertical
        } else {
            horizontal
        }
        if (previous == next) return
        held = held xor ((previous xor next) shl shift)
        // Release the old direction before pressing its opposite, even for a fast reversal.
        for (bit in 0..3) {
            if ((previous and next.inv()) and (1 shl bit) != 0) emit(17 + shift + bit, false)
        }
        for (bit in 0..3) {
            if ((next and previous.inv()) and (1 shl bit) != 0) emit(17 + shift + bit, true)
        }
    }

    fun reset() {
        held = 0
    }
}
