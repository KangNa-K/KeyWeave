package com.knj.keyweave.runtime

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MacroStep
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.PockRefLinkSettings
import com.knj.keyweave.model.PockRefMode
import com.knj.keyweave.model.ShortcutSource
import com.knj.keyweave.model.normalized

internal const val POCKREF_PACKAGE = "com.pockref.app"

private val mainWindowActions = setOf(
    "file.open", "file.import", "edit.paste", "file.export", "file.exportImages",
    "window.settings", "window.help",
)

internal fun requiresPockRefMainWindow(actionId: String) = actionId in mainWindowActions

private fun ShortcutSource?.isOverlayOnly() =
    this?.appId == "pockref" && actionId == "window.toggle_minimal"

internal fun OutputAction.requiresPockRefOverlay() = when (this) {
    is OutputAction.KeyStroke -> source.isOverlayOnly()
    is OutputAction.Macro -> steps.any { it is MacroStep.Keys && it.source.isOverlayOnly() }
    else -> false
}

internal fun PockRefLinkSettings.inheritedKey(device: DeviceIdentity): InputControl? =
    device.ruleAliases().firstNotNullOfOrNull { takeover[it] }

internal fun PockRefLinkSettings.needsManualKey(control: InputControl?) =
    enabled && mode == PockRefMode.MANUAL && control == null

/** A session is fixed from the first key down through the last up, including chord prefixes. */
internal class PockRefRouting {
    private class Group {
        val held = mutableSetOf<RuleRouter.Input>()
        var session = 0
        var rotaryUntil = 0L
        var manual: RuleRouter.Input? = null
    }

    private val groups = mutableMapOf<String, Group>()
    private val takeoverPresses = mutableMapOf<RuleRouter.Input, Long>()
    private var automatic = false
    private var switchingAt = Long.MAX_VALUE
    private var session = 0
    var settings = PockRefLinkSettings()
        private set

    fun configure(value: PockRefLinkSettings) {
        settings = value
        event(0, "close", 0)
        reset()
    }

    fun event(id: Int, event: String, now: Long, lastTouchInside: Boolean? = null) {
        advance(now)
        if (session != id || id == 0) {
            session = id
            automatic = false
            switchingAt = Long.MAX_VALUE
            groups.values.forEach {
                it.manual = null
                it.rotaryUntil = 0
            }
        }
        if (id == 0 || settings.mode == PockRefMode.MANUAL) return
        if (settings.mode == PockRefMode.RECENT && lastTouchInside != null) {
            automatic = lastTouchInside
            return
        }
        when (event) {
            "touch", "outside" -> {
                automatic = event == "touch"
                switchingAt = Long.MAX_VALUE
            }
            "enter", "exit" -> if (settings.mode == PockRefMode.HOVER) {
                val entering = event == "enter"
                if (entering == automatic) {
                    switchingAt = Long.MAX_VALUE
                } else if (switchingAt == Long.MAX_VALUE) {
                    switchingAt = now + (if (entering) settings.enterMs else settings.exitMs)
                }
            }
        }
    }

    private fun advance(now: Long) {
        if (now >= switchingAt) {
            automatic = !automatic
            switchingAt = Long.MAX_VALUE
        }
    }

    fun nextChange(now: Long): Long {
        advance(now)
        return groups.values.filter { it.rotaryUntil > now }.minOfOrNull { it.rotaryUntil }
            ?.coerceAtMost(switchingAt) ?: switchingAt
    }

    fun highlighted(now: Long): Boolean {
        advance(now)
        if (session == 0 || !settings.highlight) return false
        val locked = groups.values.filter { it.held.isNotEmpty() || it.rotaryUntil > now }
        if (locked.isNotEmpty()) return locked.any { it.session == session }
        return automatic || groups.values.any { it.manual != null }
    }

    fun takeover(input: RuleRouter.Input, stamp: Long, device: DeviceIdentity, aliases: List<String>): Boolean {
        if (session == 0) return false
        val key = settings.takeover[device.id] ?: aliases.firstNotNullOfOrNull { settings.takeover[it] }
        if (key?.normalized() != input.control) return false
        takeoverPresses[input] = stamp
        groups.getOrPut(input.connection, ::Group).apply {
            manual = input
            rotaryUntil = 0
        }
        return true
    }

    fun isTakeover(input: RuleRouter.Input) = input in takeoverPresses

    fun down(input: RuleRouter.Input, now: Long): Int {
        advance(now)
        val group = groups.getOrPut(input.connection, ::Group)
        val rotary = (input.control as? InputControl.TourBox)?.rotary == true
        if (group.held.isEmpty() && (!rotary || now >= group.rotaryUntil)) {
            group.session = if (automatic || group.manual != null) session else 0
        }
        // A held chord can outlive its window. Never extend that stale session past key-up.
        group.rotaryUntil = if (rotary && (group.session == 0 || group.session == session)) now + 150 else 0
        group.held.add(input)
        return group.session
    }

    fun up(input: RuleRouter.Input, stamp: Long): Boolean {
        val group = groups[input.connection]
        if (input in takeoverPresses) {
            if (takeoverPresses.remove(input, stamp) && group?.manual == input) {
                group.manual = null
                group.rotaryUntil = 0
            }
            return true
        }
        group?.held?.remove(input)
        return false
    }

    fun reset() = groups.clear()

    fun disconnect(connection: String) {
        groups.remove(connection)
        takeoverPresses.keys.removeAll { it.connection == connection }
    }
}
