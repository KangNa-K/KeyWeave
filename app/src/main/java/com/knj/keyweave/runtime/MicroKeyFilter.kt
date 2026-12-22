package com.knj.keyweave.runtime

import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.Rule

/** Android decides passthrough synchronously. Only the separate evdev connection runs actions. */
internal class MicroKeyFilter(private val router: RuleRouter) {
    private data class Press(val input: RuleRouter.Input, val stamp: Long, val consumed: Boolean)
    private val held = mutableMapOf<Pair<String, Int>, Press>()

    fun down(
        connection: String,
        scan: Int,
        control: InputControl.Key,
        stamp: Long,
        deviceId: String,
        packageName: String?,
        blocked: String?,
        capture: Boolean,
        readerConsumed: Boolean?,
        unavailable: (Rule) -> String?,
    ): Boolean {
        // Track prefixes in Android event order, even when the reader already delivered this key.
        val input = RuleRouter.Input("mirror:$connection", control)
        val key = connection to scan
        held.remove(key)?.let { router.up(it.input, it.stamp) }
        val match = router.down(input, stamp, false, deviceId, packageName, blocked, capture,
            unavailable = unavailable).match
        val consumed = readerConsumed ?: match.consumed
        held[key] = Press(input, stamp, consumed)
        return consumed
    }

    // A null result leaves an earlier framework-only press with its original handler.
    fun continuation(connection: String, scan: Int, up: Boolean): Boolean? {
        val key = connection to scan
        val press = held[key] ?: return null
        if (up) {
            held.remove(key)
            router.up(press.input, press.stamp)
        }
        return press.consumed
    }

    fun disconnect(connection: String) {
        held.keys.removeAll { it.first == connection }
        router.removeConnection("mirror:$connection")
    }
}
