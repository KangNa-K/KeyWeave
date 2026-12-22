package com.knj.keyweave.presets

import com.knj.keyweave.model.hidLabel
import com.knj.keyweave.model.*
import com.knj.keyweave.runtime.ruleAliases
import com.knj.keyweave.tourbox.TourBoxControl
import java.util.UUID

internal fun PresetApp.stroke(action: AppShortcut, config: MappingConfig) = OutputAction.KeyStroke(
    keys = config.shortcutOverrides[id]?.get(action.id) ?: action.keys,
    mode = action.mode,
    source = ShortcutSource(id, action.id, version, action.name),
)

internal enum class ApplyMode(val label: String) {
    FILL("仅填充空键"), REPLACE("替换当前软件预设"), COPY("创建新方案"),
}

internal data class PresetChange(val before: Rule?, val after: Rule?, val reason: String = "")

internal data class PresetPreview(
    val original: MappingConfig,
    val result: MappingConfig,
    val changes: List<PresetChange>,
    val skipped: List<String>,
    val conflicts: List<String>,
    val problem: String?,
) {
    val canApply get() = problem == null && changes.any { it.after != null }
    fun apply(current: MappingConfig): MappingConfig {
        check(current == original) { "配置已更新，请重新确认预览。" }
        check(canApply) { problem ?: "没有可应用的映射。" }
        return result
    }
}

private fun newId() = UUID.randomUUID().toString()

internal fun PresetApp.wheel(layout: PresetLayout, config: MappingConfig): ActionMenu? {
    if (layout.wheel.isEmpty()) return null
    val items = layout.wheel.mapIndexed { index, actionId ->
        val action = actions.first { it.id == actionId }
        MenuEntry("slot-$index", action.name, action = stroke(action, config).copy(mode = KeyMode.TAP), slot = index)
    }
    val name = "${aliases.firstOrNull() ?: this.name} · ${layout.name}"
    val existing = config.activeProfile.menus.firstOrNull { it.enabled && it.wheel && it.name == name && it.items == items }
    return existing ?: ActionMenu(newId(), name, wheel = true, groups = listOf("常用", "工具", "编辑"), items = items)
}

/** Resolve against a single snapshot. Commit checks it again inside ConfigStore.update. */
internal fun resolvePreset(
    config: MappingConfig,
    app: PresetApp,
    layout: PresetLayout,
    target: String,
    device: DeviceIdentity,
    bindings: Map<String, String>,
    controls: Map<String, InputControl>,
    menu: ActionMenu?,
    mode: ApplyMode,
): PresetPreview {
    require(target in app.packages && layout.hid == (device.transport == Transport.HID))
    val active = config.activeProfile
    val aliases = device.ruleAliases()
    val local = active.rules.filter { it.packageName == target && it.deviceId == device.id }
    val related = active.rules.filter { it.deviceId == device.id || it.deviceId in aliases }
    val inherited = related.filter { it.enabled && it.packageName == null }
    val kept = if (mode == ApplyMode.FILL) active.rules else active.rules - local.toSet()
    val remaining = related.filter { it in kept && (it.packageName == null || it.packageName == target) }
    val effective = buildMap {
        for (scope in listOf(null, target)) {
            for (id in aliases + device.id) {
                remaining.filter { it.enabled && it.deviceId == id && it.packageName == scope }.forEach {
                    put(it.trigger.normalized(), it)
                }
            }
        }
    }
    val origin = PresetOrigin(app.id, layout.id, "${app.name} · ${layout.name}", app.version)
    val changes = mutableListOf<PresetChange>()
    val skipped = mutableListOf<String>()
    val conflicts = mutableListOf<String>()
    val assigned = mutableSetOf<Trigger>()
    for ((slot, actionId) in bindings) {
        val action = app.actions.firstOrNull { it.id == actionId }
        val label = action?.name ?: if (actionId == "@wheel") "工具轮" else actionId
        val name = "$slot · $label"
        val binding = layout.bindings.firstOrNull { it.slot == slot } ?: continue
        val control = controls[binding.control]
        val prefix = binding.prefix?.let { controls[it] }
        if (control == null || (binding.prefix != null && prefix == null)) {
            skipped += "$name · ${if (layout.hid) "待录入按键" else "当前型号缺少此控件"}"
            continue
        }
        val trigger = Trigger(control, prefix as? InputControl.Key, prefix as? InputControl.TourBox)
        val key = trigger.normalized()
        if (prefix != null && (key.prefixControl == key.control || (effective.keys + assigned).any {
                it.prefixControl == null && it.control == key.prefixControl
            })) {
            conflicts += "$name · 组合前缀已绑定单键，请为组合键保留独立前缀"
            continue
        }
        if (!assigned.add(key)) {
            conflicts += "$name · 与其他动作使用同一个按键"
            continue
        }
        if (mode == ApplyMode.FILL && remaining.any { it.packageName == target && it.trigger.normalized() == key }) {
            skipped += "$name · 已有应用专属绑定"
            continue
        }
        if (prefix == null && effective.any { (trigger, rule) -> trigger.prefixControl == key.control && rule.actions.any { it != OutputAction.Passthrough } }) {
            conflicts += "$name · 此按键已用作组合前缀"
            continue
        }
        val output = when {
            actionId == "@wheel" && menu != null -> OutputAction.OpenMenu(menu.id)
            action == null -> {
                skipped += "$name · 动作不可用"
                continue
            }
            control is InputControl.TourBox && control.rotary -> app.stroke(action, config).copy(mode = KeyMode.TAP)
            else -> app.stroke(action, config)
        }
        val old = local.firstOrNull { it.trigger.normalized() == key }
        val rule = Rule(if (mode == ApplyMode.COPY) newId() else old?.id ?: newId(), device.id, trigger, target, output, preset = origin)
        val reason = when {
            remaining.any { it.deviceId in aliases && it.packageName == target && it.trigger.normalized() == key } -> "覆盖连接方式映射"
            inherited.any { it.trigger.normalized() == key } -> "覆盖全局动作"
            else -> ""
        }
        changes += PresetChange(old, rule, reason)
    }
    val added = changes.mapNotNull { it.after }
    if (mode != ApplyMode.FILL) local.filter { old -> added.none { it.id == old.id } }.forEach {
        changes += PresetChange(it, null, "移除")
    }
    val addMenu = menu != null && added.any { OutputAction.OpenMenu(menu.id) in it.actions } && active.menus.none { it.id == menu.id }
    val destination = if (mode == ApplyMode.COPY) {
        val base = "${app.name} · ${layout.name}"
        val names = active.plansFor(device.id, target).plans.map { it.name }.toSet()
        val name = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base ($it)" }.first { it !in names }
        active.savePlan(device, target, name)
    } else active
    val updated = destination.copy(
        devices = active.devices.filterNot { it.id == device.id } + device,
        rules = kept + added,
        menus = if (addMenu) active.menus + requireNotNull(menu) else active.menus,
    )
    val result = config.copy(profiles = config.profiles.map { if (it.id == active.id) updated else it })
    val problem = try {
        require(mode == ApplyMode.FILL || conflicts.isEmpty()) { "请先解决冲突，或使用仅填充空键。" }
        ConfigValidation.validate(result)
        null
    } catch (failure: IllegalArgumentException) {
        failure.message ?: "预设与已有规则冲突"
    }
    return PresetPreview(config, result, changes, skipped, conflicts, problem)
}

internal data class ShortcutUpdate(val result: MappingConfig, val affected: List<String>)

private fun OutputAction.mapShortcuts(resolve: (ShortcutSource) -> List<Int>?): OutputAction = when (this) {
    is OutputAction.KeyStroke -> source?.let(resolve)?.let { copy(keys = it) } ?: this
    is OutputAction.Macro -> copy(steps = steps.map { step ->
        if (step !is MacroStep.Keys) return@map step
        step.source?.let(resolve)?.let { step.copy(keys = it) } ?: step
    })
    else -> this
}

internal fun MappingConfig.resolveShortcuts(action: OutputAction): OutputAction =
    action.mapShortcuts { shortcutOverrides[it.appId]?.get(it.actionId) }

internal fun ActionMenu.resolved(config: MappingConfig) = copy(items = items.map {
    it.copy(action = it.action?.let(config::resolveShortcuts))
})

internal fun MappingConfig.changeShortcut(app: PresetApp, shortcut: AppShortcut, keys: List<Int>): ShortcutUpdate {
    val affected = mutableListOf<String>()
    val personal = shortcutOverrides[app.id].orEmpty().toMutableMap()
    if (keys == shortcut.keys) personal.remove(shortcut.id) else personal[shortcut.id] = keys
    val overrides = if (personal.isEmpty()) shortcutOverrides - app.id else shortcutOverrides + (app.id to personal)
    fun update(action: OutputAction) = action.mapShortcuts { source ->
        keys.takeIf { source.appId == app.id && source.actionId == shortcut.id }
    }
    val changed = profiles.map { profile ->
        fun updateRules(rules: List<Rule>, name: String) = rules.map { rule ->
            val updated = rule.mapActions(::update)
            if (updated != rule) {
                val device = profile.devices.first { it.id == rule.deviceId }
                val control = when (val input = rule.trigger.control) {
                    is InputControl.Key -> input.keyCode.hidLabel() ?: "键码 ${input.keyCode}"
                    is InputControl.TourBox -> TourBoxControl.entries.find { it.code == input.code }?.name ?: "按键 ${input.code}"
                }
                affected += "$name · ${device.name} · $control"
            }
            updated
        }
        val groups = profile.scopedPlans.map { group ->
            group.copy(plans = group.plans.map { plan -> plan.copy(rules = updateRules(plan.rules, plan.name)) })
        }
        profile.copy(rules = updateRules(profile.rules, profile.name), scopedPlans = groups, menus = profile.menus.map { menu ->
            menu.copy(items = menu.items.map { entry ->
                val action = entry.action?.let(::update)
                if (action != entry.action) affected += "${profile.name} · ${menu.name} · ${entry.name}"
                entry.copy(action = action)
            })
        })
    }
    return ShortcutUpdate(copy(profiles = changed, shortcutOverrides = overrides), affected)
}
