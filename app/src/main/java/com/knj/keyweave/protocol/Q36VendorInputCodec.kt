package com.knj.keyweave.protocol

internal object Q36VendorInputCodec {
    fun decodeKeys(frame: ByteArray): Set<Int>? = decodeKeyList(frame)?.toSet()

    /**
     * Keep the order used by the vendor report. Q36 can report several newly
     * pressed keys in one frame, and the mapper uses that order to preserve a
     * prefix-before-trigger chord.
     */
    fun decodeKeyList(frame: ByteArray): List<Int>? {
        if (frame.size < 20) return null
        if (frame[0].toInt() != 0x11 || frame[2].toInt() != 0x0F) return null
        val declaredLength = frame[1].toInt() and 0xFF
        // This firmware also sends compact keyboard reports with 0x20 in the
        // length byte while transmitting exactly 20 bytes.
        val compactKeyboardReport = declaredLength == 0x20 && frame.size == 20
        if (!compactKeyboardReport && (declaredLength < 20 || declaredLength > frame.size)) return null

        val keys = mutableListOf<Int>()
        for (offset in 9..14) {
            val key = frame[offset].toInt() and 0xFF
            // Keyboard error reports cannot safely replace the current pressed keys.
            if (key in 1..3) return null
            if (key != 0 && key !in keys) keys += key
        }
        return keys
    }

    fun decodeStick(frame: ByteArray, rightStick: Boolean = false): Pair<Float, Float>? {
        if (frame.size < 7) return null
        if (frame[0].toInt() != 0x11 || frame[2].toInt() != 0x0F) return null
        val declaredLength = frame[1].toInt() and 0xFF
        if (declaredLength < 7 || declaredLength > frame.size) return null

        val offset = if (rightStick) 5 else 3
        return normalizeAxis(frame[offset]) to normalizeAxis(frame[offset + 1])
    }

    private fun normalizeAxis(value: Byte): Float {
        val centered = (value.toInt() and 0xFF) - 128
        val divisor = if (centered < 0) 128f else 127f
        return centered / divisor
    }
}
