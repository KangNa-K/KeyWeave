package com.knj.keyweave.runtime

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.model.normalized
import com.knj.keyweave.tourbox.TourBoxDeviceIdentity

/** Accessed on the input thread. A consumed down continues to own its corresponding up. */
internal class RuleRouter {
    data class Input(val connection: String, val control: InputControl) {
        fun normalized(): Input =
            if (control is InputControl.Key && control.scanCode != 0) copy(control = control.normalized()) else this
    }

    data class Match(
        val rule: Rule?,
        val prefix: Input? = null,
        val consumed: Boolean,
        val reason: String,
        val gestureRules: Map<TriggerGesture, Rule> = emptyMap(),
        val deferUntilUp: Boolean = false,
    )
    data class Down(val match: Match, val fresh: Boolean, val replaced: Input? = null)
    data class Up(val consumed: Boolean, val released: List<Input>, val match: Match? = null)
    private data class Press(val stamp: Long, val match: Match, val reservedPrefix: Boolean)
    private val pressed = mutableMapOf<Input, Press>()
    private var index = RuleIndex(null)

    fun updateProfile(profile: Profile) { index = RuleIndex(profile) }

    fun isPressed(input: Input): Boolean = input.normalized() in pressed
    fun pressedStamp(input: Input): Long? = pressed[input.normalized()]?.stamp

    /** Inspect the same effective rules as down(), without arming or consuming a prefix. */
    fun preview(
        device: DeviceIdentity,
        control: InputControl,
        scope: String?,
        connection: String? = null,
    ): List<Rule> {
        val key = control.normalized()
        val rules = index.effective(device.id, scope.orEmpty(), device.ruleAliases())
        val prefix = activePrefix(connection, key, rules)
        val candidates = rules.byTrigger[trigger(key, prefix)] ?: return rules.byPrefix[key].orEmpty().toList()
        val press = candidates[TriggerGesture.PRESS]
        if (press?.action == OutputAction.Passthrough) return listOf(press)
        return candidates.values.filter { it.action != OutputAction.Passthrough }
    }

    private fun trigger(key: InputControl, prefix: Input?): Trigger = when (val control = prefix?.control) {
        is InputControl.Key -> Trigger(key, control)
        is InputControl.TourBox -> Trigger(key, tourBoxPrefix = control)
        null -> Trigger(key)
    }

    private fun activePrefix(connection: String?, key: InputControl, rules: EffectiveRules): Input? {
        if (connection == null || pressed.isEmpty()) return null
        return pressed.asSequence().filter { (candidate, press) ->
            press.reservedPrefix && candidate.connection == connection && candidate.control != key &&
                trigger(key, candidate) in rules.byTrigger
        }.maxByOrNull { (_, press) -> press.stamp }?.key
    }

    fun hasMenu(device: DeviceIdentity, packageName: String): Boolean =
        index.effective(device.id, packageName, device.ruleAliases()).byTrigger.values.any { candidates ->
            candidates[TriggerGesture.PRESS]?.action != OutputAction.Passthrough &&
                candidates.values.any { rule -> rule.actions.any { it is OutputAction.OpenMenu } }
        }

    fun down(
        raw: Input,
        stamp: Long,
        repeat: Boolean,
        deviceId: String,
        packageName: String?,
        blockedReason: String? = null,
        capture: Boolean = false,
        aliases: List<String> = emptyList(),
        consumeUnavailable: Boolean = false,
        unavailable: (Rule) -> String? = { null },
    ): Down {
        val input = raw.normalized()
        val existing = pressed[input]
        if (repeat || existing?.stamp == stamp) {
            val match = existing?.match ?: Match(null, consumed = false, reason = "未捕获首次按下")
            return Down(match, fresh = false)
        }
        val replaced = if (existing != null) input else null
        val (match, reserved) = when {
            capture -> Match(null, consumed = true, reason = "已录入") to false
            packageName == null || blockedReason != null -> Match(
                null, consumed = false, reason = blockedReason ?: "未确认前台应用",
            ) to false
            else -> select(input, deviceId, packageName, aliases, consumeUnavailable, unavailable)
        }
        pressed[input] = Press(stamp, match, reserved)
        return Down(match, fresh = true, replaced = replaced)
    }

    fun up(raw: Input, stamp: Long): Up {
        val input = raw.normalized()
        val existing = pressed[input] ?: return Up(false, emptyList())
        if (existing.stamp != stamp) return Up(existing.match.consumed, emptyList())
        pressed.remove(input)
        val released = buildList {
            add(input)
            for ((candidate, press) in pressed) {
                if (press.match.prefix == input) add(candidate)
            }
        }
        return Up(existing.match.consumed, released, existing.match)
    }

    fun disarm() {
        pressed.replaceAll { _, press -> press.copy(reservedPrefix = false) }
    }

    fun removeConnection(connection: String) {
        pressed.keys.removeAll { it.connection == connection }
    }

    private fun select(
        input: Input,
        deviceId: String,
        packageName: String,
        aliases: List<String>,
        consumeUnavailable: Boolean,
        unavailable: (Rule) -> String?,
    ): Pair<Match, Boolean> {
        val key = input.control
        val rules = index.effective(deviceId, packageName, aliases)
        val prefix = activePrefix(input.connection, key, rules)
        val chordCandidates = rules.byPrefix[key].orEmpty()
        val canStartChord = prefix == null && chordCandidates.any {
            consumeUnavailable || unavailable(it) == null
        }
        val candidates = rules.byTrigger[trigger(key, prefix)]
        if (candidates != null) {
            val passthrough = candidates[TriggerGesture.PRESS]
                ?.takeIf { it.action == OutputAction.Passthrough }
            if (passthrough != null) return Match(passthrough, prefix, consumed = false, reason = "规则指定透传") to false
            val failure = candidates.values.firstNotNullOfOrNull { unavailable(it) }
            if (failure != null) {
                if (canStartChord) return Match(null, prefix, consumed = true, reason = "等待组合键") to true
                if (consumeUnavailable) return Match(null, prefix, consumed = true, reason = failure) to false
                return Match(candidates.values.first(), prefix, consumed = false, reason = failure) to false
            }
            val gestureRules = candidates.filterValues { it.action != OutputAction.Passthrough }
            if (gestureRules.isNotEmpty()) {
                val rule = gestureRules[TriggerGesture.PRESS] ?: gestureRules.values.first()
                return Match(
                    rule = rule,
                    prefix = prefix,
                    consumed = true,
                    reason = if (canStartChord) "等待单键或组合键" else "已命中",
                    gestureRules = gestureRules,
                    deferUntilUp = canStartChord,
                ) to canStartChord
            }
        }
        return Match(null, consumed = canStartChord, reason = if (canStartChord) "等待组合键" else "未匹配规则") to canStartChord
    }

    private class EffectiveRules(
        val byTrigger: Map<Trigger, Map<TriggerGesture, Rule>>,
        val byPrefix: Map<InputControl, List<Rule>>,
    )

    private class RuleIndex(profile: Profile?) {
        private val enabledMenus = profile?.menus.orEmpty().filter { it.enabled }.mapTo(hashSetOf()) { it.id }
        private val byDevice = profile?.rules.orEmpty().filter { it.enabled }.groupBy { it.deviceId }
            .mapValues { (_, rules) ->
                rules.groupBy { it.packageName }.mapValues { (_, scoped) ->
                    val byTrigger = mutableMapOf<Trigger, MutableMap<TriggerGesture, Rule>>()
                    for (rule in scoped) {
                        val trigger = rule.trigger.physical().normalized()
                        byTrigger.getOrPut(trigger) { mutableMapOf() }[rule.trigger.gesture] = rule
                    }
                    byTrigger
                }
            }
        private val cache = mutableMapOf<Pair<List<String>, String>, EffectiveRules>()
        private val empty = EffectiveRules(emptyMap(), emptyMap())

        fun effective(device: String, packageName: String, aliases: List<String>): EffectiveRules {
            if (aliases.isEmpty()) {
                val scopes = byDevice[device] ?: return empty
                val global = scopes[null].orEmpty()
                val overrides = scopes[packageName] ?: return cache.getOrPut(listOf(device) to "") {
                    activeGestures(global)
                }
                return cache.getOrPut(listOf(device) to packageName) { activeGestures(merge(global, overrides)) }
            }
            val ids = aliases + device
            return cache.getOrPut(ids to packageName) {
                activeGestures(buildMap {
                    ids.forEach { putAllNested(byDevice[it]?.get(null).orEmpty()) }
                    ids.forEach { putAllNested(byDevice[it]?.get(packageName).orEmpty()) }
                })
            }
        }

        // Resolve overrides first so disabling an app menu cannot expose a hidden global action.
        private fun activeGestures(rules: Map<Trigger, Map<TriggerGesture, Rule>>): EffectiveRules {
            val byTrigger = mutableMapOf<Trigger, Map<TriggerGesture, Rule>>()
            val byPrefix = mutableMapOf<InputControl, MutableList<Rule>>()
            for ((trigger, gestures) in rules) {
                val active = gestures.filterValues { rule ->
                    menuEnabled(rule.action) && rule.extraActions.all(::menuEnabled)
                }
                if (active.isEmpty()) continue
                byTrigger[trigger] = active
                val prefix = trigger.prefixControl ?: continue
                active.values.filterTo(byPrefix.getOrPut(prefix) { mutableListOf() }) {
                    it.action != OutputAction.Passthrough
                }
            }
            return EffectiveRules(byTrigger, byPrefix)
        }

        private fun menuEnabled(action: OutputAction): Boolean =
            action !is OutputAction.OpenMenu || action.menuId in enabledMenus

        private fun merge(
            global: Map<Trigger, Map<TriggerGesture, Rule>>,
            overrides: Map<Trigger, Map<TriggerGesture, Rule>>,
        ): Map<Trigger, Map<TriggerGesture, Rule>> = buildMap {
            putAllNested(global)
            putAllNested(overrides)
        }

        private fun MutableMap<Trigger, Map<TriggerGesture, Rule>>.putAllNested(
            source: Map<Trigger, Map<TriggerGesture, Rule>>,
        ) {
            source.forEach { (trigger, rules) ->
                put(trigger, get(trigger).orEmpty() + rules)
            }
        }
    }
}

internal fun DeviceIdentity.ruleAliases(): List<String> {
    val alias = when (transport) {
        Transport.HID -> null
        Transport.TOURBOX_USB -> TourBoxDeviceIdentity.USB_ID
        Transport.TOURBOX_BLE -> TourBoxDeviceIdentity.BLE_ID
    }
    return if (alias != null && alias != id) listOf(alias) else emptyList()
}
