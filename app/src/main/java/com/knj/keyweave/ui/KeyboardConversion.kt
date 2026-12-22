package com.knj.keyweave.ui

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.model.isRotation
import com.knj.keyweave.runtime.ruleAliases
import java.util.UUID

internal data class KeyboardConversionSession(
    val expectedProfile: Profile,
    val device: DeviceIdentity,
    val scope: String?,
    val planName: String,
    val scopeName: String,
)

internal data class KeyboardConversionCandidate(
    val rule: Rule,
    val inherited: Boolean,
)

internal fun List<KeyboardConversionCandidate>.defaultKeyboardConversionSelection(): Set<String> =
    filter {
        val mode = (it.rule.action as OutputAction.KeyStroke).mode
        mode == KeyMode.TAP || mode == KeyMode.HOLD
    }.mapTo(linkedSetOf()) { it.rule.id }

internal fun Profile.keyboardConversionCandidates(
    device: DeviceIdentity,
    scope: String?,
): List<KeyboardConversionCandidate> {
    val effective = mappingRows(scope, device).mapNotNull { row ->
        val rule = row.displayRule
        rule.takeIf { it.enabled }?.let { it to (row.inherited || !row.rule.enabled) }
    }
    val byPhysical = effective.groupBy { (rule, _) -> rule.trigger.physical().normalized() }
    return effective.mapNotNull { (rule, inherited) ->
        val action = rule.action as? OutputAction.KeyStroke ?: return@mapNotNull null
        val group = byPhysical[rule.trigger.physical().normalized()].orEmpty()
        val convertible = group.size == 1 &&
            rule.trigger.gesture == TriggerGesture.PRESS &&
            !rule.trigger.control.isRotation &&
            rule.sendMode == SendMode.STANDARD &&
            rule.extraActions.isEmpty() &&
            action.mode in setOf(KeyMode.TAP, KeyMode.HOLD, KeyMode.REPEAT) &&
            action.keys.isNotEmpty()
        if (!convertible) null else KeyboardConversionCandidate(rule, inherited)
    }
}

internal fun MappingConfig.convertKeyboardMappings(
    expectedProfile: Profile,
    device: DeviceIdentity,
    scope: String?,
    selectedIds: Set<String>,
): MappingConfig {
    val current = activeProfile
    check(
        activeProfileId == expectedProfile.id &&
            current.id == expectedProfile.id &&
            current.rules == expectedProfile.rules &&
            current.scopedPlans == expectedProfile.scopedPlans &&
            current.planForConversion(device, scope) == expectedProfile.planForConversion(device, scope),
    ) { "方案或规则已变化，请重新打开后再转换。" }
    require(selectedIds.isNotEmpty()) { "请选择要转换的映射。" }
    val candidates = current.keyboardConversionCandidates(device, scope).associateBy { it.rule.id }
    val selected = selectedIds.map { id -> requireNotNull(candidates[id]) { "映射已变化，请重新打开后再转换。" } }
    var rules = current.rules
    val overrides = mutableListOf<Rule>()
    selected.forEach { candidate ->
        val action = candidate.rule.action as OutputAction.KeyStroke
        val converted = candidate.rule.copy(action = action.copy(mode = KeyMode.KEYBOARD))
        if (candidate.inherited) {
            overrides += converted.copy(id = UUID.randomUUID().toString(), packageName = scope)
        } else {
            rules = rules.map { existing -> if (existing.id == candidate.rule.id) converted else existing }
        }
    }
    val updated = current.copy(rules = rules + overrides)
    return changeProfile(current.id) { updated }
}

private fun Profile.planForConversion(device: DeviceIdentity, scope: String?): Pair<String, String>? {
    val ids = device.ruleAliases() + device.id
    val group = scopedPlans.firstOrNull { it.deviceId in ids && it.packageName == scope }
    return group?.active?.let { it.id to it.name }
}
