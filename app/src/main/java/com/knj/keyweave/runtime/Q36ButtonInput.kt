package com.knj.keyweave.runtime

import com.knj.keyweave.protocol.Q36VendorInputCodec
import com.knj.keyweave.model.JoyConDirections

internal data class Q36ButtonChange(
    val rawKey: Int,
    val slot: Int?,
    val down: Boolean,
)

internal fun q36SlotForRawKey(key: Int): Int? = when (key) {
    // Negative IDs are synthesized stick directions, separate from vendor key bytes.
    -1 -> 1 // Up
    -2 -> 2 // Down
    -3 -> 3 // Left
    -4 -> 4 // Right
    0xA6 -> 5 // A
    0xA4 -> 6 // B
    0xA2 -> 7 // X
    0xA0 -> 8 // Y
    0x9E -> 9 // L
    0x9A -> 10 // R
    0x9C -> 11 // L2
    0x98 -> 12 // R2
    0x88 -> 13 // Minus
    0x8A -> 14 // Plus
    0x96 -> 15 // L3
    0x86 -> 16 // Home
    else -> null
}

/** Maps Q36 K-mode vendor reports to calibrated positions while retaining unknown keys. */
internal class Q36ButtonInput {
    private var pressedKeys = emptySet<Int>()
    private var buttonKeys = emptyList<Int>()
    private var stickKeys = emptyList<Int>()
    private val stickDirections = JoyConDirections()

    fun sample(frame: ByteArray): List<Q36ButtonChange>? {
        val keys = Q36VendorInputCodec.decodeKeyList(frame)
        val stick = Q36VendorInputCodec.decodeStick(frame)
        if (keys == null && stick == null) return null
        if (keys != null) buttonKeys = keys
        stick?.let { (x, y) ->
            // Captured K-mode stick reports use positive Y for physical up.
            // Compact keyboard-only reports must preserve the last stick state.
            val next = stickKeys.toMutableSet()
            stickDirections.update(right = false, x = x, y = -y) { slot, down ->
                val key = -(slot - 16)
                if (down) next += key else next -= key
            }
            stickKeys = next.toList().sorted()
        }
        val currentKeys = (buttonKeys + stickKeys).distinct()
        val changes = buildList {
            (pressedKeys - currentKeys).sorted().forEach { rawKey ->
                add(Q36ButtonChange(rawKey, q36SlotForRawKey(rawKey), false))
            }
            (stickKeys.sorted() + buttonKeys).distinct().filterNot { it in pressedKeys }.forEach { rawKey ->
                add(Q36ButtonChange(rawKey, q36SlotForRawKey(rawKey), true))
            }
        }
        pressedKeys = currentKeys.toSet()
        return changes
    }

    fun reset(): List<Int> = pressedKeys.toList().sorted().also {
        pressedKeys = emptySet()
        buttonKeys = emptyList()
        stickKeys = emptyList()
        stickDirections.reset()
    }
}
