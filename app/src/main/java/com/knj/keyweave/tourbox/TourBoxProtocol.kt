package com.knj.keyweave.tourbox

import com.knj.keyweave.model.DeviceBattery
import kotlinx.serialization.Serializable

/** [code] is the unsigned press or rotary-step byte used in mapper bindings. */
internal enum class TourBoxControl(val code: Int, val rotary: Boolean = false) {
    SIDE(0x01),
    TOP(0x02),
    SHORT(0x03),
    TALL(0x00),
    C1(0x22),
    C2(0x23),
    DPAD_UP(0x10),
    DPAD_DOWN(0x11),
    DPAD_LEFT(0x12),
    DPAD_RIGHT(0x13),
    SCROLL_CLICK(0x0A),
    KNOB_CLICK(0x37),
    DIAL_CLICK(0x38),
    TOUR(0x2A),
    SCROLL_UP(0x49, rotary = true),
    SCROLL_DOWN(0x09, rotary = true),
    KNOB_CW(0x44, rotary = true),
    KNOB_CCW(0x04, rotary = true),
    DIAL_CW(0x4F, rotary = true),
    DIAL_CCW(0x0F, rotary = true),
}

internal data class TourBoxControlEvent(val control: TourBoxControl, val pressed: Boolean)

@Serializable
enum class TourBoxWheel { SCROLL, KNOB, DIAL }

@Serializable
enum class TourBoxHapticStrength(internal val bits: Int) {
    OFF(0x00), WEAK(0x04), STRONG(0x08),
}

@Serializable
enum class TourBoxHapticSpeed(internal val bits: Int) {
    FAST(0x00), MEDIUM(0x01), SLOW(0x02),
}

@Serializable
data class TourBoxHapticSetting(
    val strength: TourBoxHapticStrength = TourBoxHapticStrength.OFF,
    val speed: TourBoxHapticSpeed = TourBoxHapticSpeed.FAST,
)

/** TourBox initialization and input framing from CSPDeck and TuxBox v3.9.1 (MIT). */
internal object TourBoxProtocol {
    const val USB_UNLOCK_REPLY_SIZE = 26
    private val controlsByCode = TourBoxControl.entries.associateBy(TourBoxControl::code)
    private val hapticOffsets = mapOf(
        TourBoxWheel.KNOB to intArrayOf(4, 6, 8, 10, 12, 34, 36, 38, 40, 42, 44, 46, 48, 50, 52),
        TourBoxWheel.SCROLL to intArrayOf(14, 16, 18, 20, 22, 26, 28, 30, 32, 54, 56, 58, 60, 62, 64),
        TourBoxWheel.DIAL to intArrayOf(24, 66, 68, 70, 72, 74, 76, 78, 80, 82, 84, 86, 88, 90, 92),
    )
    private val configTemplate = (
        "b5005d0400050006000700080009000b000c000d" +
            "000e000f0026002700280029003b003c003d003e" +
            "003f004000410042004300440045004600470048" +
            "0049004a004b004c004d004e004f005000510052" +
            "0053005400a800a900aa00ab00fe"
        ).hexToByteArray()

    fun unlockCommand(): ByteArray = "5500078894001afe".hexToByteArray()

    fun configurationCommand(settings: Map<TourBoxWheel, TourBoxHapticSetting> = emptyMap()): ByteArray {
        val message = configTemplate.copyOf()
        for ((wheel, setting) in settings) {
            val value = (setting.strength.bits or setting.speed.bits).toByte()
            for (offset in hapticOffsets.getValue(wheel)) message[offset] = value
        }
        return message
    }

    fun initializationPackets(settings: Map<TourBoxWheel, TourBoxHapticSetting> = emptyMap()): List<ByteArray> =
        listOf(unlockCommand()) + hapticPackets(settings)

    fun hapticPackets(settings: Map<TourBoxWheel, TourBoxHapticSetting>): List<ByteArray> {
        val message = configurationCommand(settings)
        // Each segment fits the default ATT MTU.
        return message.indices.step(20).map { offset ->
            message.copyOfRange(offset, minOf(offset + 20, message.size))
        }
    }

    fun isUsbUnlockReply(reply: ByteArray): Boolean =
        // Elite and Neo traces share this layout. The firmware fields can differ.
        reply.size == USB_UNLOCK_REPLY_SIZE &&
            (0..12).any { reply[it] != 0.toByte() } &&
            (13..18).all { reply[it] == 0.toByte() } && reply[20] == 0.toByte() &&
            (21..23).any { reply[it] != 0.toByte() } &&
            reply[24] == 0.toByte() && reply[25] == 0.toByte()

    fun decodeBleBattery(value: ByteArray): DeviceBattery? {
        // FFF1 carries the battery byte in the unlock reply. Observed BLE replies include
        // an 18-byte Lite frame and the 26-byte Elite frame truncated to 20 bytes at the default ATT MTU.
        val validReply = when (value.size) {
            18 -> (13..15).all { value[it] == 0.toByte() }
            20 -> (13..18).all { value[it] == 0.toByte() }
            USB_UNLOCK_REPLY_SIZE -> isUsbUnlockReply(value)
            else -> false
        }
        if (!validReply || (0..11).all { value[it] == 0.toByte() }) return null
        val level = when (value[12].toInt() and 0xFF) {
            0xF0 -> DeviceBattery.TourBoxLevel.FULL
            0xF1 -> DeviceBattery.TourBoxLevel.HIGH
            0xF2 -> DeviceBattery.TourBoxLevel.MEDIUM
            0xF3 -> DeviceBattery.TourBoxLevel.LOW
            0xF4 -> DeviceBattery.TourBoxLevel.CRITICAL
            else -> return null
        }
        return DeviceBattery(tourBoxLevel = level)
    }

    fun decodeBleNotification(value: ByteArray): List<TourBoxControlEvent>? {
        if (value.isEmpty() || value.any { (it.toInt() and 0x7F) !in controlsByCode }) return null
        return decodeNotification(value)
    }

    fun decodeNotification(value: ByteArray, length: Int = value.size): List<TourBoxControlEvent> = buildList {
        // Each byte is independent. Bit 7 marks a button release or a rotary stop.
        for (index in 0 until length) {
            val code = value[index].toInt() and 0xFF
            val control = controlsByCode[code and 0x7F] ?: continue
            val pressed = (code and 0x80) == 0
            if (control.rotary) {
                if (pressed) {
                    add(TourBoxControlEvent(control, pressed = true))
                    add(TourBoxControlEvent(control, pressed = false))
                }
            } else {
                add(TourBoxControlEvent(control, pressed))
            }
        }
    }
}
