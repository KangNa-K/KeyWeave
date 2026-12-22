package com.knj.keyweave.bridge.service

import kotlin.math.abs
import kotlin.math.max

/** Reads relative X/Y reports and exposes their direction as a normalized stick sample. */
internal class RelativeStickFrames(private val emit: (String) -> Unit) {
    private var x = 0
    private var y = 0
    private var dropped = false

    fun accept(line: String): Boolean {
        val fields = relativeStickEvent.matchEntire(line)?.groupValues ?: return true
        val type = fields[1].toInt(16)
        val code = fields[2].toInt(16)
        val value = fields[3].toLong(16).toInt()
        when {
            type == 0 && code == 3 -> {
                dropped = true
                x = 0
                y = 0
            }
            type == 0 && code == 0 -> {
                if (!dropped && (x != 0 || y != 0)) {
                    val scale = max(abs(x.toFloat()), abs(y.toFloat()))
                    emit("STICK:${x / scale}:${y / scale}")
                }
                dropped = false
                x = 0
                y = 0
            }
            !dropped && type == 2 && code == 0 -> x += value
            !dropped && type == 2 && code == 1 -> y += value
        }
        return true
    }

    private companion object {
        val relativeStickEvent = Regex("000([02]) ([0-9a-f]{4}) ([0-9a-f]{8})")
    }
}
