package com.knj.keyweave.presets

import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.ConfigValidation
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.PendingRule
import com.knj.keyweave.model.PresetOrigin
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.ReRecordScope
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.supportsMotionDial
import com.knj.keyweave.model.plansFor
import com.knj.keyweave.model.pendingTouches
import java.io.InputStream
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

internal const val PRESET_FORMAT = "keyweave.preset.v1"
private const val TEMPLATE_PREFIX = "template:"
private fun freshId() = UUID.randomUUID().toString()
private fun reRecordReason(packageName: String) = "$packageName · 请重新录制触屏动作"

internal val Profile.isSavedTemplate get() = id.startsWith(TEMPLATE_PREFIX)

// The package is shared by all rules. Device and rule identifiers never enter the file.
@Serializable
internal data class SharedRule(
    val trigger: Trigger,
    val action: OutputAction,
    val enabled: Boolean,
    val preset: PresetOrigin? = null,
    val sendMode: SendMode = SendMode.STANDARD,
    val extraActions: List<OutputAction> = emptyList(),
    val feedbackLabel: String? = null,
) {
    val actions get() = listOf(action) + extraActions
    val pendingTouches get() = actions.mapNotNull { (it as? OutputAction.PendingTouch)?.label }

    fun bind(deviceId: String, packageName: String?) =
        Rule(freshId(), deviceId, trigger, packageName, action, enabled, preset, sendMode, extraActions, feedbackLabel)

    fun mapActions(transform: (OutputAction) -> OutputAction) =
        copy(action = transform(action), extraActions = extraActions.map(transform))

    fun remapMenus(ids: Map<String, String>) = mapActions { output ->
        if (output is OutputAction.OpenMenu) output.copy(menuId = ids.getValue(output.menuId)) else output
    }

    fun touchLabel(index: Int, label: (Trigger) -> String): String {
        val name = label(trigger)
        return when (sendMode) {
            SendMode.AB -> if (index == 0) "$name · A" else "$name · B"
            SendMode.ROTATION -> "$name · 轮换 ${index + 1}"
            else -> name
        }
    }

    fun portable(label: (Trigger) -> String): SharedRule {
        fun convert(output: OutputAction, index: Int) =
            if (output is OutputAction.Touch) OutputAction.PendingTouch(touchLabel(index, label)) else output
        return copy(action = convert(action, 0), extraActions = extraActions.mapIndexed { index, output ->
            convert(output, index + 1)
        })
    }
}

internal fun Rule.shared() = SharedRule(trigger, action, enabled, preset, sendMode, extraActions, feedbackLabel)

internal fun List<SharedRule>.menuIds() = flatMap { it.actions }
    .mapNotNull { (it as? OutputAction.OpenMenu)?.menuId }.toSet()

internal const val Q36_PREVIEW_DEVICE_NAME = "Q36 Pro for KM Keyboard"

internal fun List<SharedRule>.requiresQ36MotionDial() =
    any { rule -> rule.actions.any { it is OutputAction.Q36MotionDial || it is OutputAction.GyroMouseDrag } }

internal fun ActionMenu.portable() = copy(items = items.map { item ->
    if (item.action is OutputAction.Touch) item.copy(action = OutputAction.PendingTouch()) else item
})

@Serializable
internal data class SharedPreset(
    private val format: String,
    val name: String,
    val packageName: String,
    val rules: List<SharedRule>,
    val menus: List<ActionMenu>,
    val preferStylus: Boolean,
    val reRecord: List<String> = emptyList(),
) {
    val hid get() = rules.first().trigger.control is InputControl.Key
    val reminders get() = reRecord + rules.flatMap { it.pendingTouches } +
        menus.flatMap { it.pendingTouches }

    fun accepts(device: DeviceIdentity) = hid == (device.transport == Transport.HID) &&
        (!rules.requiresQ36MotionDial() || device.supportsMotionDial)

    fun touchLabels(label: (Trigger) -> String): List<String> = buildList {
        rules.forEach { rule ->
            rule.actions.forEachIndexed { index, output ->
                if (output is OutputAction.Touch) add(rule.touchLabel(index, label))
            }
        }
        menus.forEach { menu ->
            menu.items.forEach { if (it.action is OutputAction.Touch) add("${menu.name} · ${it.name}") }
        }
    }

    private fun remapMenus(): SharedPreset {
        val ids = menus.associate { it.id to freshId() }
        return copy(
            rules = rules.map { it.remapMenus(ids) },
            menus = menus.map { menu ->
                menu.copy(id = ids.getValue(menu.id), items = menu.items.map { it.copy(id = freshId()) })
            },
        )
    }

    fun encode(label: (Trigger) -> String): ByteArray {
        val portable = copy(
            rules = rules.map { it.portable(label) },
            menus = menus.map { it.portable() },
        ).remapMenus()
        require(portable.rules.isNotEmpty()) { "预设映射为空。" }
        val bytes = Json.encodeToString(portable).encodeToByteArray()
        require(bytes.size <= ConfigStore.MAX_CONFIG_BYTES) { "预设文件超过 8 MB" }
        return bytes
    }

    private fun bind(device: DeviceIdentity, profileName: String, template: Boolean, config: MappingConfig): Profile {
        require(accepts(device)) { "请选择与预设匹配的 HID 或 TourBox 设备。" }
        val copied = remapMenus()
        return Profile(
            id = if (template) TEMPLATE_PREFIX + freshId() else freshId(),
            name = profileName,
            devices = listOf(device),
            rules = copied.rules.map {
                it.bind(device.id, packageName).mapActions(config::resolveShortcuts)
            },
            menus = copied.menus.map { it.resolved(config) },
            pending = reRecord.map {
                PendingRule(it, reRecordReason(packageName), "", ReRecordScope(packageName, device.id))
            },
            preferStylus = preferStylus,
        )
    }

    fun appendTo(config: MappingConfig, device: DeviceIdentity, template: Boolean): MappingConfig {
        val base = name.trim()
        require(base.isNotEmpty()) { "请填写方案名称。" }
        val names = config.profiles.mapTo(hashSetOf()) { it.name }
        var unique = base
        var suffix = 2
        while (unique in names) unique = "$base (${suffix++})"
        val profile = bind(device, unique, template, config)
        return config.copy(
            profiles = config.profiles + profile,
            activeProfileId = if (template) config.activeProfileId else profile.id,
        )
    }

    companion object {
        fun from(profile: Profile, packageName: String, deviceId: String): SharedPreset {
            val rules = profile.rules.filter { it.packageName == packageName && it.deviceId == deviceId }.map { it.shared() }
            require(rules.isNotEmpty()) { "该应用和设备没有专属映射。" }
            val referenced = rules.menuIds()
            return SharedPreset(
                PRESET_FORMAT, profile.name, packageName,
                rules,
                profile.menus.filter { it.id in referenced },
                profile.preferStylus,
                profile.pending.filter { pending ->
                    val scope = pending.reRecordScope
                    if (scope != null) {
                        scope.packageName == packageName && scope.deviceId == deviceId &&
                            (scope.planId ?: "default") == profile.plansFor(deviceId, packageName).activeId
                    } else {
                        // Older imports recorded the app in the reason but had no device identity.
                        pending.rawJson.isEmpty() && pending.reason == reRecordReason(packageName) &&
                            profile.devices.singleOrNull()?.id == deviceId
                    }
                }.map { it.label },
            )
        }

        fun read(input: InputStream): SharedPreset = decode(ConfigStore.readText(input))

        fun decode(text: String): SharedPreset {
            val preset = try {
                Json.decodeFromString<SharedPreset>(text)
            } catch (failure: SerializationException) {
                throw IllegalArgumentException("请选择有效的 KeyWeave 软件预设文件。", failure)
            }
            require(preset.format == PRESET_FORMAT && preset.rules.isNotEmpty()) { "预设版本不受支持或映射为空。" }
            require(preset.touchLabels { "" }.isEmpty()) { "预设文件不能包含触屏录制。" }
            val referenced = preset.rules.menuIds()
            require(referenced == preset.menus.map { it.id }.toSet() && referenced.size == preset.menus.size &&
                referenced.none(String::isBlank)) { "预设菜单与映射不匹配。" }
            // Validate before presenting the file, even if there is no compatible device yet.
            val transport = if (preset.hid) Transport.HID else Transport.TOURBOX_USB
            val previewName = if (preset.rules.requiresQ36MotionDial()) Q36_PREVIEW_DEVICE_NAME else ""
            val profile = preset.bind(DeviceIdentity("preview", previewName, transport), preset.name, false, MappingConfig())
            ConfigValidation.validate(MappingConfig(activeProfileId = profile.id, profiles = listOf(profile)))
            return preset
        }
    }
}
