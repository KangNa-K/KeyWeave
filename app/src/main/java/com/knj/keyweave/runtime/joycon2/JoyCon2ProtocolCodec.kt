package com.knj.keyweave.runtime.joycon2

import com.knj.keyweave.model.InputControl

internal enum class JoyCon2Side {
    LEFT,
    RIGHT,
}

internal data class JoyCon2Stick(val x: Int, val y: Int)

internal data class JoyCon2InputReport(
    val buttons: Long,
    val leftStick: JoyCon2Stick,
    val rightStick: JoyCon2Stick,
)

internal object JoyCon2ProtocolCodec {
    const val NINTENDO_COMPANY_ID = 0x0553
    const val NINTENDO_VENDOR_ID = 0x057e
    const val LEFT_PRODUCT_ID = 0x2067
    const val RIGHT_PRODUCT_ID = 0x2066

    const val INPUT_SERVICE_UUID = "ab7de9be-89fe-49ad-828f-118f09df7fd0"
    const val INPUT_NOTIFY_UUID = "ab7de9be-89fe-49ad-828f-118f09df7fd2"
    const val COMMAND_UUID = "649d4ac9-8eb7-4e6c-af44-1ea54fe5f005"
    const val COMMAND_RESPONSE_UUID = "c765a961-d9d8-4d36-a20a-5315b111836a"
    const val LEFT_RUMBLE_UUID = "289326cb-a471-485d-a8f4-240c14f18241"
    const val RIGHT_RUMBLE_UUID = "fa19b0fb-cd1f-46a7-84a1-bbb09e00c149"

    const val HIGH_RUMBLE_FREQUENCY_CODE = 0x187
    const val LOW_RUMBLE_FREQUENCY_CODE = 0x112
    const val MAX_RUMBLE_AMPLITUDE = 0x3ff
    const val HD_RUMBLE_CAP = 0x1c4
    const val HD_RUMBLE_PACKET_SIZE = 42

    private const val PRODUCT_ID_OFFSET = 5
    private const val MIN_INPUT_REPORT_SIZE = 62
    private const val MAX_INPUT_REPORT_SIZE = 64
    private const val BUTTONS_OFFSET = 4
    private const val LEFT_STICK_OFFSET = 0x0a
    private const val RIGHT_STICK_OFFSET = 0x0d
    private const val SYNC_HOST_ADDRESS_OFFSET = 10
    private const val SYNC_HOST_ADDRESS_SIZE = 6

    fun initializationCommands(): List<ByteArray> = listOf(
        command(0x0c, 0x02, byteArrayOf(JOYCON_FEATURE_MASK.toByte(), 0, 0, 0)),
        command(0x0c, 0x04, byteArrayOf(JOYCON_FEATURE_MASK.toByte(), 0, 0, 0)),
        command(0x07, 0x01, byteArrayOf()),
        enableHdRumbleCommand(),
    )

    fun sleepCommand(): ByteArray = command(0x06, 0x02, ByteArray(12))

    fun extractProductId(companyId: Int, manufacturerData: ByteArray): Int? {
        if (companyId != NINTENDO_COMPANY_ID || manufacturerData.size <= PRODUCT_ID_OFFSET + 1) return null
        val vendorId = unsigned(manufacturerData[3]) or (unsigned(manufacturerData[4]) shl 8)
        if (vendorId != NINTENDO_VENDOR_ID) return null
        return unsigned(manufacturerData[PRODUCT_ID_OFFSET]) or
            (unsigned(manufacturerData[PRODUCT_ID_OFFSET + 1]) shl 8)
    }

    fun classifySide(companyId: Int, manufacturerData: ByteArray): JoyCon2Side? =
        when (extractProductId(companyId, manufacturerData)) {
            LEFT_PRODUCT_ID -> JoyCon2Side.LEFT
            RIGHT_PRODUCT_ID -> JoyCon2Side.RIGHT
            else -> null
        }

    fun isSyncAdvertisement(manufacturerData: ByteArray): Boolean {
        val hostAddressStart = SYNC_HOST_ADDRESS_OFFSET
        val hostAddressEnd = hostAddressStart + SYNC_HOST_ADDRESS_SIZE
        if (manufacturerData.size < hostAddressEnd) return false
        return (hostAddressStart until hostAddressEnd).all { manufacturerData[it] == 0.toByte() }
    }

    fun parseInputReport(report: ByteArray): JoyCon2InputReport? {
        if (report.size !in MIN_INPUT_REPORT_SIZE..MAX_INPUT_REPORT_SIZE) return null
        return JoyCon2InputReport(
            buttons = readUnsignedLittleEndian(report, BUTTONS_OFFSET, 4),
            leftStick = readStick(report, LEFT_STICK_OFFSET),
            rightStick = readStick(report, RIGHT_STICK_OFFSET),
        )
    }

    fun buttonsForSide(side: JoyCon2Side, buttons: Long): Long =
        buttons and if (side == JoyCon2Side.LEFT) LEFT_BUTTON_MASK else RIGHT_BUTTON_MASK

    fun buttonSignals(side: JoyCon2Side): List<Pair<Long, InputControl.Key>> = if (side == JoyCon2Side.LEFT) {
        listOf(
            0x00010000L to InputControl.Key(20, 545),
            0x00020000L to InputControl.Key(19, 544),
            0x00040000L to InputControl.Key(22, 547),
            0x00080000L to InputControl.Key(21, 546),
            0x00100000L to InputControl.Key(105, 313),
            0x00200000L to InputControl.Key(103, 311),
            0x00400000L to InputControl.Key(102, 310),
            0x00800000L to InputControl.Key(104, 312),
            0x00000100L to InputControl.Key(109, 314),
            0x00000800L to InputControl.Key(106, 317),
            0x00002000L to InputControl.Key(188),
            0x02000000L to InputControl.Key(191),
        )
    } else {
        listOf(
            0x00000001L to InputControl.Key(100, 308),
            0x00000002L to InputControl.Key(99, 307),
            0x00000004L to InputControl.Key(97, 305),
            0x00000008L to InputControl.Key(96, 304),
            0x00000010L to InputControl.Key(104, 312),
            0x00000020L to InputControl.Key(102, 310),
            0x00000040L to InputControl.Key(103, 311),
            0x00000080L to InputControl.Key(105, 313),
            0x00000200L to InputControl.Key(108, 315),
            0x00000400L to InputControl.Key(107, 318),
            0x00001000L to InputControl.Key(110, 316),
            0x00004000L to InputControl.Key(189),
            0x01000000L to InputControl.Key(190),
        )
    }

    fun encodeHdRumble(counter: Int, highAmplitude: Int, lowAmplitude: Int): ByteArray {
        require(counter in 0..0x0f) { "counter must be in 0..15" }
        require(highAmplitude in 0..MAX_RUMBLE_AMPLITUDE) { "highAmplitude must be in 0..1023" }
        require(lowAmplitude in 0..MAX_RUMBLE_AMPLITUDE) { "lowAmplitude must be in 0..1023" }

        val packet = ByteArray(HD_RUMBLE_PACKET_SIZE)
        val isActive = highAmplitude > 0 || lowAmplitude > 0
        val group = ByteArray(16)
        group[0] = ((if (isActive) 0x50 else 0x10) or counter).toByte()
        if (!isActive) {
            group.copyInto(packet, destinationOffset = 1)
            return packet
        }

        val packedSample = HIGH_RUMBLE_FREQUENCY_CODE.toLong() or
            (highAmplitude.toLong() shl 10) or
            (LOW_RUMBLE_FREQUENCY_CODE.toLong() shl 20) or
            (lowAmplitude.toLong() shl 30)
        val sample = ByteArray(5) { index -> (packedSample ushr (index * 8)).toByte() }
        repeat(3) { index -> sample.copyInto(group, destinationOffset = 1 + index * sample.size) }
        group.copyInto(packet, destinationOffset = 1)
        return packet
    }

    private fun command(id: Int, subcommand: Int, payload: ByteArray): ByteArray =
        ByteArray(8 + payload.size).also { command ->
            command[0] = id.toByte()
            command[1] = 0x91.toByte()
            command[2] = 0x01
            command[3] = subcommand.toByte()
            command[5] = payload.size.toByte()
            payload.copyInto(command, destinationOffset = 8)
        }

    private fun enableHdRumbleCommand(): ByteArray = command(
        id = 0x0a,
        subcommand = 0x08,
        payload = byteArrayOf(
            0x01,
            0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte(),
            0xff.toByte(), 0xff.toByte(), 0xff.toByte(),
            0x35, 0x00, 0x46, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        ),
    )

    private fun readStick(report: ByteArray, offset: Int): JoyCon2Stick {
        val packed = readUnsignedLittleEndian(report, offset, 3)
        return JoyCon2Stick(
            x = (packed and 0x0fff).toInt(),
            y = ((packed ushr 12) and 0x0fff).toInt(),
        )
    }

    private fun readUnsignedLittleEndian(bytes: ByteArray, offset: Int, count: Int): Long {
        var value = 0L
        repeat(count) { index ->
            value = value or (unsigned(bytes[offset + index]).toLong() shl (index * 8))
        }
        return value
    }

    private fun unsigned(value: Byte): Int = value.toInt() and 0xff

    private const val LEFT_BUTTON_MASK = 0x02ff2900L
    private const val RIGHT_BUTTON_MASK = 0x010056ffL
    private const val JOYCON_FEATURE_MASK = 0xb7
}
