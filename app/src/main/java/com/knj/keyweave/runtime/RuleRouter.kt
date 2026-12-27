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
        fun normalized() = copy(control = control.normalized())
    }

    data class Match(
        val rule: Rule?,
        val prefix: Input? = null,
        val consumed: Boolean,
        val reason: String,
        val gestureRules: Map<TriggerGesture, Rule> = emptyMap(),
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
        val effective = index.effective(device.id, scope.orEmpty(), device.ruleAliases())
        val activePrefix = connection?.let { activeConnection ->
            pressed.asSequence().filter { (candidate, press) ->
                if (candidate.connection != activeConnection || candidate.control == key || !press.reservedPrefix) {
                    return@filter false
                }
                val trigger = when (val prefix = candidate.control) {
                    is InputControl.Key -> Trigger(key, prefix)
                    is InputControl.TourBox -> Trigger(key, tourBoxPrefix = prefix)
                }
                trigger in effective
            }.maxByOrNull { (_, press) -> press.stamp }?.key
        }
        if (activePrefix != null) {
            val trigger = when (val prefix = activePrefix.control) {
                is InputControl.Key -> Trigger(key, prefix)
                is InputControl.TourBox -> Trigger(key, tourBoxPrefix = prefix)
            }
            val candidates = effective[trigger].orEmpty()
            val passthrough = candidates[TriggerGesture.PRESS]
                ?.takeIf { it.action == OutputAction.Passthrough }
            if (passthrough != null) return listOf(passthrough)
            return candidates.values.filter { it.action != OutputAction.Passthrough }
        }
        val direct = effective[Trigger(key)]
        if (direct != null) {
            val press = direct[TriggerGesture.PRESS]
            if (press?.action == OutputAction.Passthrough) return listOf(press)
            return direct.values.filter { it.action != OutputAction.Passthrough }
        }
        return effective.filterKeys { it.prefixControl == key }.values.flatMap { gestures ->
            gestures.values.filter { it.action != OutputAction.Passthrough }
        }
    }

    fun hasMenu(device: DeviceIdentity, packageName: String): Boolean =
        index.effective(device.id, packageName, device.ruleAliases()).values.any { candidates ->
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
        val linked = pressed.filterValues { it.match.prefix == input }.keys
        return Up(existing.match.consumed, listOf(input) + linked, existing.match)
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
        fun chordWith(prefix: InputControl): Trigger = when (prefix) {
            is InputControl.Key -> Trigger(key, prefix)
            is InputControl.TourBox -> Trigger(key, tourBoxPrefix = prefix)
        }
        val prefix = pressed.asSequence().filter { (candidate, press) ->
            candidate.connection == input.connection && candidate != input && press.reservedPrefix &&
                chordWith(candidate.control) in rules
        }.maxByOrNull { (_, press) -> press.stamp }?.key
        val candidates = prefix?.let { rules[chordWith(it.control)] } ?: rules[Trigger(key)]
        if (candidates != null) {
            val passthrough = candidates[TriggerGesture.PRESS]
                ?.takeIf { it.action == OutputAction.Passthrough }
            if (passthrough != null) return Match(passthrough, prefix, consumed = false, reason = "规则指定透传") to false
            val failure = candidates.values.firstNotNullOfOrNull { unavailable(it) }
            if (failure != null) {
                if (consumeUnavailable) return Match(null, prefix, consumed = true, reason = failure) to false
                return Match(candidates.values.first(), prefix, consumed = false, reason = failure) to false
            }
            val gestureRules = candidates.filterValues { it.action != OutputAction.Passthrough }
            if (gestureRules.isNotEmpty()) {
                val rule = gestureRules[TriggerGesture.PRESS] ?: gestureRules.values.first()
                return Match(rule, prefix, consumed = true, reason = "已命中", gestureRules = gestureRules) to false
            }
        }
        val reserves = rules.any { (trigger, candidates) -> trigger.prefixControl == key &&
            candidates.values.any { it.action != OutputAction.Passthrough && (consumeUnavailable || unavailable(it) == null) } }
        return Match(null, consumed = reserves, reason = if (reserves) "等待组合键" else "未匹配规则") to reserves
    }

    private class RuleIndex(profile: Profile?) {
        private val enabledMenus = profile?.menus.orEmpty().filter { it.enabled }.mapTo(hashSetOf()) { it.id }
        private val byDevice = profile?.rules.orEmpty().filter { it.enabled }.groupBy { it.deviceId }
            .mapValues { (_, rules) ->
                rules.groupBy { it.packageName }.mapValues { (_, scoped) ->
                    scoped.groupBy { it.trigger.copy(gesture = TriggerGesture.PRESS).normalized() }
                        .mapValues { (_, matching) -> matching.associateBy { it.trigger.gesture } }
                }
            }
        private val cache = mutableMapOf<Pair<List<String>, String>, Map<Trigger, Map<TriggerGesture, Rule>>>()

        fun effective(device: String, packageName: String, aliases: List<String>): Map<Trigger, Map<TriggerGesture, Rule>> {
            if (aliases.isEmpty()) {
                val scopes = byDevice[device] ?: return emptyMap()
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
        private fun activeGestures(rules: Map<Trigger, Map<TriggerGesture, Rule>>) =
            rules.mapValues { (_, gestures) ->
                gestures.filterValues { rule ->
                    rule.actions.all { action ->
                        action !is OutputAction.OpenMenu || action.menuId in enabledMenus
                    }
                }
            }.filterValues { it.isNotEmpty() }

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
