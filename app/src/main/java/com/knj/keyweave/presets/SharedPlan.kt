package com.knj.keyweave.presets

import com.knj.keyweave.model.*
import com.knj.keyweave.tourbox.TourBoxDeviceIdentity
import java.io.InputStream
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val PLAN_FORMAT = "keyweave.plan.v1"
private const val MENU_REMINDER = "请重新录制菜单触屏动作"
private fun freshId() = UUID.randomUUID().toString()

@Serializable
internal data class PlanLayout(
    val name: String,
    val rules: List<SharedRule>,
    val reRecord: List<String> = emptyList(),
)

// Positions in the file identify the devices and active layouts. No local IDs are needed.
@Serializable
internal data class PlanScope(
    val device: Int,
    val packageName: String?,
    val active: Int,
    val layouts: List<PlanLayout>,
)

@Serializable
internal data class SharedPlan(
    private val format: String,
    val group: Boolean,
    val name: String,
    val devices: List<Transport>,
    val scopes: List<PlanScope>,
    val menus: List<ActionMenu>,
    val preferStylus: Boolean,
    val menuReminders: List<String> = emptyList(),
    val genericSlots: Set<Int> = emptySet(),
) {
    val layouts get() = scopes.flatMap { it.layouts }
    val ruleCount get() = layouts.sumOf { it.rules.size }
    val legacyReminders get() = layouts.flatMap { it.reRecord } + menuReminders
    val reminders get() = legacyReminders + layouts.flatMap { layout ->
        layout.rules.flatMap { it.pendingTouches }
    } + menus.flatMap { it.pendingTouches }

    fun defaultBindings() = devices.mapIndexed { index, transport ->
        if (index in genericSlots) TourBoxDeviceIdentity.genericDevices.first { it.transport == transport }.id else ""
    }

    fun accepts(index: Int, target: DeviceIdentity) =
        (devices[index] == Transport.HID) == (target.transport == Transport.HID) &&
            (!requiresMotionDial(index) || target.supportsMotionDial)

    private fun requiresMotionDial(index: Int) = scopes.any { scope ->
        scope.device == index && scope.layouts.any { it.rules.requiresQ36MotionDial() }
    }

    private fun remapMenus(existing: List<ActionMenu> = emptyList()): SharedPlan {
        val ids = menus.associate { it.id to freshId() }
        val names = existing.mapTo(hashSetOf()) { it.name }
        val copied = menus.map { menu ->
            val title = if (group) menu.name else uniqueName(menu.name, names)
            names.add(title)
            menu.copy(id = ids.getValue(menu.id), name = title, items = menu.items.map { it.copy(id = freshId()) })
        }
        return copy(menus = copied).mapRules { it.remapMenus(ids) }
    }

    private fun mapRules(transform: (SharedRule) -> SharedRule) = copy(
        scopes = scopes.map { scope ->
            scope.copy(layouts = scope.layouts.map { layout ->
                layout.copy(rules = layout.rules.map(transform))
            })
        },
    )

    fun portable(label: (Trigger) -> String): SharedPlan = mapRules { it.portable(label) }
        .copy(menus = menus.map { it.portable() }).remapMenus()

    fun resolved(config: MappingConfig): SharedPlan {
        if (config.shortcutOverrides.isEmpty()) return this
        return mapRules { it.mapActions(config::resolveShortcuts) }
            .copy(menus = menus.map { it.resolved(config) })
    }

    fun encode(label: (Trigger) -> String): ByteArray {
        val file = portable(label)
        file.validate()
        val bytes = Json.encodeToString(file).encodeToByteArray()
        require(bytes.size <= ConfigStore.MAX_CONFIG_BYTES) { "方案文件超过 8 MB" }
        return bytes
    }

    private fun validate() {
        require(format == PLAN_FORMAT) { "不支持此方案版本。" }
        require(name.isNotBlank() && (ruleCount > 0 || menus.isNotEmpty() || reminders.isNotEmpty())) { "方案为空。" }
        require(genericSlots.all { it in devices.indices && devices[it] != Transport.HID } &&
            genericSlots.distinctBy { devices[it] }.size == genericSlots.size) { "TourBox 通用设备范围无效。" }
        require(scopes.all { it.device in devices.indices && it.active in it.layouts.indices } &&
            scopes.distinctBy { it.device to it.packageName }.size == scopes.size &&
            scopes.map { it.device }.toSet() == devices.indices.toSet()) { "方案设备或应用范围无效。" }
        val rules = layouts.flatMap { it.rules }
        val references = rules.menuIds()
        val ids = menus.map { it.id }.toSet()
        require(ids.size == menus.size && ids.none { it.isBlank() } && ids.containsAll(references)) { "方案菜单引用无效。" }
        if (!group) {
            require(devices.size == 1 && layouts.size == 1 && ids == references) { "单方案包含多余的设备、布局或菜单。" }
        }
        require(rules.none { rule -> rule.actions.any { it is OutputAction.Touch } } &&
            menus.none { menu -> menu.items.any { it.action is OutputAction.Touch } }) { "分享文件不能包含触屏录制。" }
        val bindings = defaultBindings()
        val placeholders = devices.mapIndexed { index, transport ->
            DeviceIdentity(
                bindings[index].ifEmpty { "slot-$index" },
                if (requiresMotionDial(index)) Q36_PREVIEW_DEVICE_NAME else "",
                transport,
            )
        }
        val profile = buildProfile(placeholders, name)
        ConfigValidation.validate(MappingConfig(activeProfileId = profile.id, profiles = listOf(profile)))
    }

    private fun PlanLayout.bind(device: DeviceIdentity, scope: PlanScope) = rules.map {
        it.bind(device.id, scope.packageName)
    }

    private fun buildProfile(targets: List<DeviceIdentity>, title: String): Profile {
        val rules = mutableListOf<Rule>()
        val pending = menuReminders.map { PendingRule(it, MENU_REMINDER, "") }.toMutableList()
        val groups = scopes.map { scope ->
            val device = targets[scope.device]
            val plans = scope.layouts.mapIndexed { index, layout ->
                val id = freshId()
                val mapped = layout.bind(device, scope)
                layout.reRecord.forEach {
                    pending += PendingRule(it, "${scope.packageName ?: "全局"} · ${layout.name} · 请重新录制触屏动作",
                        "", ReRecordScope(scope.packageName, device.id, id))
                }
                if (index == scope.active) rules.addAll(mapped)
                MappingPlan(id, layout.name, if (index == scope.active) emptyList() else mapped)
            }
            ScopedPlans(device.id, scope.packageName, plans[scope.active].id, plans)
        }
        return Profile(freshId(), title, targets, rules, pending, menus, preferStylus, groups)
    }

    fun destinationName(config: MappingConfig, targets: List<DeviceIdentity>, requested: String): String {
        val names = if (group) config.profiles.map { it.name } else {
            config.activeProfile.plansFor(targets.single().id, scopes.single().packageName).plans.map { it.name }
        }
        return uniqueName(requested, names.toSet())
    }

    fun importInto(config: MappingConfig, targets: List<DeviceIdentity>, requested: String): MappingConfig {
        require(targets.size == devices.size && targets.distinctBy { it.id }.size == devices.size &&
            targets.indices.all { accepts(it, targets[it]) }) { "每台设备都需要绑定到不同的同类外设。" }
        val title = destinationName(config, targets, requested)
        val current = config.activeProfile
        val copied = resolved(config).remapMenus(if (group) emptyList() else current.menus)
        val result = if (group) {
            val profile = copied.buildProfile(targets, title)
            config.copy(profiles = config.profiles + profile, activeProfileId = profile.id)
        } else {
            val scope = copied.scopes.single()
            val target = targets.single()
            val opened = current.savePlan(target, scope.packageName, title)
            val planId = opened.plansFor(target.id, scope.packageName).activeId
            val updated = opened.copy(
                rules = opened.rules + scope.layouts.single().bind(target, scope),
                menus = opened.menus + copied.menus,
                pending = opened.pending + copied.legacyReminders.map {
                    PendingRule(it, "${scope.packageName ?: "全局"} · $title · 请重新录制触屏动作",
                        "", ReRecordScope(scope.packageName, target.id, planId))
                },
            )
            config.copy(profiles = config.profiles.map { if (it.id == current.id) updated else it })
        }
        ConfigValidation.validate(result)
        return result
    }

    companion object {
        fun from(profile: Profile, selected: ScopedPlans? = null, planId: String? = selected?.activeId): SharedPlan {
            val byScope = profile.rules.groupBy { it.deviceId to it.packageName }
            val groups = if (selected != null) listOf(selected) else profile.planGroups()
            val deviceIds = groups.map { it.deviceId }.distinct()
            val devices = profile.devices.associateBy { it.id }
            val reminders = profile.pending.filter { it.rawJson.isEmpty() }.groupBy { it.reRecordScope }
            val references = hashSetOf<String>()
            val scopes = groups.map { group ->
                val plans = if (selected == null) group.plans else listOf(group.plans.first { it.id == planId })
                val layouts = plans.map { plan ->
                    val rules = if (plan.id == group.activeId) byScope[group.deviceId to group.packageName].orEmpty() else plan.rules
                    val scope = ReRecordScope(group.packageName, group.deviceId, plan.id)
                    val pending = reminders[scope].orEmpty() +
                        if (plan.id == "default") reminders[scope.copy(planId = null)].orEmpty() else emptyList()
                    val shared = rules.map { it.shared() }
                    if (selected != null) references.addAll(shared.menuIds())
                    PlanLayout(plan.name, shared, pending.map { it.label })
                }
                PlanScope(deviceIds.indexOf(group.deviceId), group.packageName,
                    if (selected == null) plans.indexOf(group.active) else 0, layouts)
            }
            val whole = selected == null
            return SharedPlan(PLAN_FORMAT, whole, if (whole) profile.name else scopes.single().layouts.single().name,
                deviceIds.map { devices.getValue(it).transport }, scopes,
                profile.menus.filter { whole || it.id in references }, profile.preferStylus,
                if (whole) reminders[null].orEmpty().filter { it.reason == MENU_REMINDER }.map { it.label } else emptyList(),
                genericSlots = deviceIds.indices.filterTo(mutableSetOf()) { slot ->
                    TourBoxDeviceIdentity.genericDevices.any { it.id == deviceIds[slot] }
                })
        }

        fun read(input: InputStream): SharedPlan {
            val text = ConfigStore.readText(input)
            try {
                val root = Json.parseToJsonElement(text) as? JsonObject
                val format = (root?.get("format") as? JsonPrimitive)?.content
                if (format == PRESET_FORMAT) {
                    val preset = SharedPreset.decode(text)
                    val transport = if (preset.hid) Transport.HID else Transport.TOURBOX_USB
                    val layout = PlanLayout(preset.name, preset.rules, preset.reRecord)
                    return SharedPlan(PLAN_FORMAT, false, preset.name, listOf(transport),
                        listOf(PlanScope(0, preset.packageName, 0, listOf(layout))), preset.menus, preset.preferStylus)
                }
                require(format == PLAN_FORMAT) { "请选择 KeyWeave 方案文件。完整备份请在「备份与数据」中恢复。" }
                return Json.decodeFromJsonElement(serializer(), root).also { it.validate() }
            } catch (failure: SerializationException) {
                throw IllegalArgumentException("方案文件损坏或格式不受支持。", failure)
            }
        }

        private fun uniqueName(requested: String, names: Set<String>): String {
            var title = requested.trim()
            require(title.isNotEmpty()) { "请填写名称。" }
            if (title !in names) return title
            val original = title.replace(Regex(""" \(\d+\)$"""), "")
            val base = if (original in names) original else title
            var suffix = 2
            while (title in names) title = "$base (${suffix++})"
            return title
        }
    }
}
