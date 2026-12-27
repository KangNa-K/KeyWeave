package com.knj.keyweave.bridge

import android.view.KeyEvent

internal class KeyboardKeyState(
    private val uptimeMillis: () -> Long,
    private val inject: (PlannedKeyEvent, Int) -> Boolean,
) {
    private data class HeldKey(
        val downTime: Long,
        val targetUid: Int,
        val owners: MutableSet<Long> = linkedSetOf(),
        var repeatOwner: Long? = null,
        var repeatCount: Int = 0,
    )

    private val held = linkedMapOf<Int, HeldKey>()
    private val owners = mutableMapOf<Long, List<Int>>()

    @Synchronized
    fun press(owner: Long, keyCodes: IntArray, targetUid: Int): Boolean {
        if (owner in owners || keyCodes.isEmpty() || held.values.any { it.targetUid != targetUid }) return false
        val ordered = keyCodes.sortedBy { if (modifierMask(it) != 0) 0 else 1 }
        val applied = mutableListOf<Int>()
        owners[owner] = applied
        for (code in ordered) {
            val existing = held[code]
            if (existing != null) {
                existing.owners.add(owner)
            } else {
                val downTime = uptimeMillis()
                val meta = metaState() or modifierMask(code)
                if (!inject(PlannedKeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, code, meta), targetUid)) {
                    release(owner, sendKeyUps = true)
                    return false
                }
                held[code] = HeldKey(downTime, targetUid, linkedSetOf(owner))
            }
            applied += code
        }
        return true
    }

    @Synchronized
    fun repeat(owner: Long, repeatCount: Int, flags: Int): Boolean {
        if (repeatCount <= 0) return false
        val keys = owners[owner] ?: return false
        val code = keys.lastOrNull { modifierMask(it) == 0 } ?: return false
        val heldKey = held[code] ?: return false
        if (heldKey.repeatOwner == null || heldKey.repeatOwner !in heldKey.owners) {
            heldKey.repeatOwner = owner
        }
        if (heldKey.repeatOwner != owner) return true
        val nextRepeatCount = heldKey.repeatCount + 1
        val injected = inject(
            PlannedKeyEvent(
                downTime = heldKey.downTime,
                eventTime = uptimeMillis(),
                action = KeyEvent.ACTION_DOWN,
                keyCode = code,
                metaState = metaState(),
                repeatCount = nextRepeatCount,
                flags = if (nextRepeatCount == 1) flags else 0,
            ),
            heldKey.targetUid,
        )
        if (injected) heldKey.repeatCount = nextRepeatCount
        return injected
    }

    @Synchronized
    fun tap(owner: Long, keyCodes: IntArray, targetUid: Int, hold: () -> Unit): Boolean {
        if (!press(owner, keyCodes, targetUid)) return false
        val released: Boolean
        try {
            hold()
        } finally {
            released = release(owner, sendKeyUps = true)
        }
        return released
    }

    @Synchronized
    fun release(owner: Long, sendKeyUps: Boolean): Boolean {
        val keys = owners.remove(owner) ?: return true
        var ok = true
        for (code in keys.asReversed()) {
            val key = held[code] ?: continue
            key.owners.remove(owner)
            if (key.repeatOwner == owner) key.repeatOwner = key.owners.firstOrNull()
            if (key.owners.isNotEmpty()) continue
            held.remove(code)
            if (sendKeyUps && !inject(
                    PlannedKeyEvent(
                        downTime = key.downTime,
                        eventTime = uptimeMillis(),
                        action = KeyEvent.ACTION_UP,
                        keyCode = code,
                        metaState = metaState(),
                    ),
                    key.targetUid,
                )
            ) ok = false
        }
        return ok
    }

    @Synchronized
    fun releaseAll(): Boolean {
        var ok = true
        for (owner in owners.keys.toList().asReversed()) {
            if (!release(owner, sendKeyUps = true)) ok = false
        }
        return ok
    }

    @Synchronized
    fun isHeld(code: Int): Boolean = code in held

    private fun metaState(): Int = held.keys.fold(0) { state, key -> state or modifierMask(key) }
}

internal fun modifierMask(key: Int): Int = when (key) {
    KeyEvent.KEYCODE_CTRL_LEFT -> KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    KeyEvent.KEYCODE_CTRL_RIGHT -> KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_RIGHT_ON
    KeyEvent.KEYCODE_SHIFT_LEFT -> KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
    KeyEvent.KEYCODE_SHIFT_RIGHT -> KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_RIGHT_ON
    KeyEvent.KEYCODE_ALT_LEFT -> KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
    KeyEvent.KEYCODE_ALT_RIGHT -> KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON
    KeyEvent.KEYCODE_META_LEFT -> KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON
    KeyEvent.KEYCODE_META_RIGHT -> KeyEvent.META_META_ON or KeyEvent.META_META_RIGHT_ON
    KeyEvent.KEYCODE_FUNCTION -> KeyEvent.META_FUNCTION_ON
    else -> 0
}
