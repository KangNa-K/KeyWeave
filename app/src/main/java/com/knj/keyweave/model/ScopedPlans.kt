package com.knj.keyweave.model

import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
data class MappingPlan(val id: String, val name: String, val rules: List<Rule> = emptyList())

// Active bindings live in Profile.rules so all editors and the router see the same selection.
@Serializable
data class ScopedPlans(
    val deviceId: String,
    val packageName: String?,
    val activeId: String = "default",
    val plans: List<MappingPlan> = listOf(MappingPlan("default", "默认方案")),
) {
    val active get() = plans.first { it.id == activeId }
    fun owns(rule: Rule) = rule.deviceId == deviceId && rule.packageName == packageName
}

fun Profile.plansFor(deviceId: String, packageName: String?) =
    scopedPlans.firstOrNull { it.deviceId == deviceId && it.packageName == packageName }
        ?: ScopedPlans(deviceId, packageName)

// Kept for callers that only know the target application. New code should use
// the device-qualified overload because a profile may have one bar per device.
fun Profile.planBarFor(packageName: String): PlanBarSettings? =
    planBars.firstOrNull { it.packageName == packageName }

fun Profile.planBarFor(deviceId: String, packageName: String): PlanBarSettings? =
    planBars.firstOrNull { it.deviceId == deviceId && it.packageName == packageName }

internal fun Profile.visiblePlanBarFor(
    packageName: String,
    connected: (PlanBarSettings) -> Boolean,
): PlanBarSettings? = planBars.firstOrNull { bar ->
    if (!bar.enabled || bar.packageName != packageName || !connected(bar)) return@firstOrNull false
    val plans = plansFor(bar.deviceId, packageName).plans
    plans.size >= 2 && plans.any { it.id !in bar.hidden }
}

fun Profile.normalizedPlanBar(packageName: String, deviceId: String): PlanBarSettings {
    val existing = planBarFor(deviceId, packageName)
    val group = plansFor(deviceId, packageName)
    val ids = group.plans.map { it.id }
    val order = (existing?.order.orEmpty() + ids).distinct().filter { it in ids }
    return (existing ?: PlanBarSettings(packageName, deviceId)).copy(
        deviceId = deviceId,
        order = order,
        hidden = existing?.hidden.orEmpty().filter { it in ids }.toSet(),
    )
}

val Profile.allRules: List<Rule> get() = rules + scopedPlans.flatMap { group -> group.plans.flatMap { it.rules } }

val ActionMenu.pendingTouches: List<String> get() = items.mapNotNull { entry ->
    if (entry.action is OutputAction.PendingTouch) "$name · ${entry.name}" else null
}

// Derive tasks from the current bindings so edits, copies and deletions cannot leave stale reminders.
val Profile.pendingTasks: List<PendingRule> get() = buildList {
    addAll(pending)
    fun collect(rule: Rule, plan: MappingPlan? = null) {
        for (action in rule.actions) {
            if (action !is OutputAction.PendingTouch) continue
            val layout = plan ?: plansFor(rule.deviceId, rule.packageName).active
            val scope = ReRecordScope(rule.packageName, rule.deviceId, layout.id)
            add(PendingRule(action.label, "${rule.packageName} · ${layout.name} · 请重新录制触屏动作", "", scope))
        }
    }
    rules.forEach { collect(it) }
    scopedPlans.forEach { group ->
        group.plans.forEach { plan -> plan.rules.forEach { collect(it, plan) } }
    }
    menus.forEach { menu ->
        menu.pendingTouches.forEach { add(PendingRule(it, "请重新录制菜单触屏动作", "")) }
    }
}

// Scopes with a single default layout may only have entries in Profile.rules.
fun Profile.planGroups(): List<ScopedPlans> {
    val explicit = scopedPlans.associateBy { it.deviceId to it.packageName }
    val keys = rules.map { it.deviceId to it.packageName }
    return (explicit.keys + keys).map { explicit[it] ?: ScopedPlans(it.first, it.second) }
}

private fun Profile.withPlans(group: ScopedPlans): Profile = copy(
    scopedPlans = scopedPlans.filterNot { it.deviceId == group.deviceId && it.packageName == group.packageName } + group,
)

fun Profile.selectPlan(group: ScopedPlans, id: String, deleteCurrent: Boolean = false): Profile {
    require(group == plansFor(group.deviceId, group.packageName)) { "方案已变化，请重新选择。" }
    if (id == group.activeId) return this
    val next = requireNotNull(group.plans.find { it.id == id }) { "方案已不存在。" }
    val (current, other) = rules.partition(group::owns)
    val plans = group.plans.mapNotNull { plan ->
        when (plan.id) {
            group.activeId -> if (deleteCurrent) null else plan.copy(rules = current)
            id -> plan.copy(rules = emptyList())
            else -> plan
        }
    }
    val remaining = if (!deleteCurrent) pending else pending.filterNot {
        val scope = it.reRecordScope
        scope != null && scope.deviceId == group.deviceId && scope.packageName == group.packageName &&
            (scope.planId ?: "default") == group.activeId
    }
    val updated = withPlans(group.copy(activeId = id, plans = plans)).copy(rules = other + next.rules, pending = remaining)
    if (!deleteCurrent || group.packageName == null) return updated
    val bar = planBarFor(group.deviceId, group.packageName) ?: return updated
    val normalized = updated.normalizedPlanBar(group.packageName, group.deviceId)
    return updated.copy(planBars = planBars.map { if (it == bar) normalized else it })
}

fun Profile.savePlan(device: DeviceIdentity, target: String?, name: String, duplicate: Boolean = false, rename: Boolean = false): Profile {
    val group = plansFor(device.id, target)
    val title = name.trim()
    require(title.isNotEmpty() && group.plans.none { it.name == title }) { "方案名称为空或已存在。" }
    val registered = copy(devices = (devices + device).distinctBy { it.id })
    if (rename) return registered.withPlans(group.copy(plans = group.plans.map {
        if (it.id == group.activeId) it.copy(name = title) else it
    }))
    val bindings = if (duplicate) rules.filter(group::owns).map { it.copy(id = UUID.randomUUID().toString()) } else emptyList()
    val plan = MappingPlan(UUID.randomUUID().toString(), title, bindings)
    val expanded = group.copy(plans = group.plans + plan)
    val updated = registered.withPlans(expanded)
    return updated.selectPlan(expanded, plan.id)
}
