package com.knj.keyweave.migration

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.Strictness
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.GestureSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MacroStep
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.PendingRule
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.runtime.isPhysicalKeyCode
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxDeviceIdentity

/** Counts refer to source records, before expanding app scopes, wheel directions, or transports. */
data class LegacyPreview(val config: MappingConfig, val converted: Int, val pending: Int, val notices: List<String> = emptyList()) {
    fun asGlobal(): MappingConfig = config.copy(profiles = config.profiles.map { profile ->
        profile.copy(rules = profile.rules.map { it.copy(packageName = null) }
            .distinctBy { it.copy(id = "") })
    })
}

object LegacyMigration {
    private val gson = GsonBuilder().setStrictness(Strictness.STRICT).create()

    fun preview(json: String): LegacyPreview {
        val root = try {
            gson.fromJson(json, JsonElement::class.java)?.record("CSPDeck 配置")
                ?: throw IllegalArgumentException("CSPDeck 配置为空")
        } catch (failure: JsonParseException) {
            throw IllegalArgumentException("CSPDeck 配置不是有效的 JSON", failure)
        }
        val version = root.int("schemaVersion") ?: root.int("version")
            ?: throw IllegalArgumentException("CSPDeck 配置缺少 schemaVersion")
        require(version in 30..51) { "不支持 CSPDeck 配置版本 $version，支持 30 至 51" }

        val profiles = mutableListOf<Profile>()
        var converted = 0
        val actions = LegacyActions(root)
        val menus = LegacyMenus(root, actions)
        val notices = menus.notices.toMutableList()
        val rawOptions = root.value("hardwareKeyboardProfiles")
        val options = rawOptions?.takeIf { it.isJsonObject }?.asJsonObject
        val activeId = options?.value("activeId")?.nonBlankString()
        val activeName = options?.value("activeName")?.nonBlankString()
        val active = LegacyProfile(
            activeId ?: "hardware-profile.default",
            activeName ?: "默认配置",
            actions,
            version,
            menus,
        )
        val keyboard = root.value("hardwareKeyboard")
        active.readKeyboard(keyboard)
        if (rawOptions != null && options == null) {
            active.retain("硬件方案", "hardwareKeyboardProfiles 应为 JSON 对象", rawOptions)
        }

        if (options != null) {
            for (field in listOf("activeId", "activeName")) {
                val rawValue = options.value(field) ?: continue
                if (rawValue.nonBlankString() == null) {
                    active.retain("活动硬件方案", "$field 应为非空字符串", JsonObject().apply { add(field, rawValue) })
                }
            }
            val inactive = options.value("inactive")
            if (inactive != null && !inactive.isJsonArray) {
                active.retain("其他硬件方案", "inactive 应为 JSON 数组", inactive)
            }
            val usedIds = mutableSetOf(active.id)
            val otherProfiles = inactive?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()
            for ((index, raw) in otherProfiles.withIndex()) {
                try {
                    val profile = raw.record("硬件方案")
                    val id = profile.id("id")
                    val name = profile.id("name")
                    if (!usedIds.add(id)) unsupported("硬件方案 ID $id 重复")
                    val other = LegacyProfile(id, name, actions, version, menus)
                    other.readKeyboard(profile.value("keyboard") ?: unsupported("硬件方案缺少 keyboard"), savedProfile = true)
                    if (other.doubleClickIntervalMs != active.doubleClickIntervalMs ||
                        other.longPressThresholdMs != active.longPressThresholdMs) {
                        notices += "「$name」将沿用活动方案的双击间隔和长按阈值"
                    }
                    profiles += other.build()
                    converted += other.converted
                } catch (failure: LegacyRecordException) {
                    active.retain("硬件方案 ${index + 1}", failure.message.orEmpty(), raw)
                }
            }
        }
        profiles.add(0, active.build(menus.pending))
        val config = MappingConfig(
            paused = active.paused,
            activeProfileId = active.id,
            profiles = profiles,
            gestureSettings = GestureSettings(
                doubleClickIntervalMs = active.doubleClickIntervalMs,
                longPressThresholdMs = active.longPressThresholdMs,
            ),
        )
        return LegacyPreview(config, converted + active.converted, profiles.sumOf { it.pending.size }, notices)
    }
}

private class LegacyProfile(
    val id: String,
    private val name: String,
    private val actions: LegacyActions,
    private val version: Int,
    private val menus: LegacyMenus,
) {
    private val devices = linkedMapOf<String, DeviceIdentity>()
    private val rules = mutableListOf<Rule>()
    private val pending = mutableListOf<PendingRule>()
    private val usedPresses = mutableSetOf<PhysicalPress>()
    var converted = 0
        private set
    var paused = false
        private set
    var doubleClickIntervalMs = 250L
        private set
    var longPressThresholdMs = 400L
        private set

    fun build(sharedPending: List<PendingRule> = emptyList()): Profile =
        Profile(id, name, devices.values.toList(), rules.toList(), pending + sharedPending, menus.menus)

    fun retain(label: String, reason: String, raw: JsonElement) {
        pending += PendingRule(label, reason, raw.toString())
    }

    fun readKeyboard(raw: JsonElement?, savedProfile: Boolean = false) {
        if (raw == null) return
        if (!raw.isJsonObject) {
            retain("硬件键盘配置", "hardwareKeyboard 应为 JSON 对象", raw)
            return
        }
        val keyboard = raw.asJsonObject
        // Inactive profiles are saved with enabled=false. CSPDeck carries the global switch across profile changes.
        readOption(keyboard, "enabled", "硬件映射开关") {
            if (savedProfile && !keyboard.flag("enabled", true)) {
                unsupported("旧配置的硬件启停状态为全局状态，无法还原到单个保存方案")
            }
            paused = !keyboard.flag("enabled", true)
        }
        readOption(keyboard, "menuNavigationEnabled", "硬件菜单导航") {
            if (keyboard.flag("menuNavigationEnabled")) unsupported("硬件菜单导航依赖 CSPDeck 悬浮界面")
        }
        readOption(keyboard, "doubleClickIntervalMillis", "双击间隔") {
            val interval = keyboard.number("doubleClickIntervalMillis")
                ?: unsupported("双击间隔不是整数")
            if (interval !in 150L..500L) unsupported("双击间隔超出旧版范围 150–500 毫秒")
            doubleClickIntervalMs = interval
        }
        readOption(keyboard, "longPressThresholdMillis", "长按阈值") {
            val threshold = keyboard.number("longPressThresholdMillis") ?: unsupported("长按阈值不是整数")
            if (threshold !in 200L..1_200L) unsupported("长按阈值超出旧版范围 200–1200 毫秒")
            longPressThresholdMs = threshold
        }
        val keyRows = readRows(keyboard, "bindings", "实体键绑定")
        val wheelRows = readRows(keyboard, "wheelBindings", "轮盘绑定")
        val layouts = readRows(keyboard, "deviceLayouts", "硬件设备图")
        val rows = keyRows.mapIndexed { index, binding -> HardwareRow(index, binding, wheel = false) } +
            wheelRows.mapIndexed { index, binding -> HardwareRow(index, binding, wheel = true) }
        val groups = linkedMapOf<Pair<PhysicalPress, Boolean>, MutableList<HardwareRow>>()
        val keyUses = mutableMapOf<PhysicalKey, Int>()
        fun reserve(key: PhysicalKey) {
            keyUses[key] = (keyUses[key] ?: 0) + 1
        }
        // Count chord members too, even when the chord itself cannot be migrated.
        for (source in rows) {
            try {
                val row = source.raw.record("硬件绑定")
                if (source.wheel) {
                    for (field in listOf("negativeKey", "positiveKey")) {
                        row.child(field)?.let { reserve(physicalKey(row, keySpec(it))) }
                    }
                } else {
                    val keys = keySpecs(row)
                    keys.forEach { reserve(physicalKey(row, it)) }
                    val key = keys.singleOrNull() ?: continue
                    val press = PhysicalPress(physicalKey(row, key), gesture(row))
                    groups.getOrPut(press to source.enabled) { mutableListOf() } += source
                }
            } catch (_: LegacyRecordException) {
                // The import pass below reports malformed records individually.
            }
        }
        for (layout in layouts) {
            try {
                val deviceLayout = layout.record("硬件设备图")
                for (mapping in deviceLayout.records("mappings") ?: continue) {
                    val entry = mapping.record("键位标注")
                    if ((entry.records("controlIds")?.size() ?: 0) > 1) {
                        keySpecs(entry).singleOrNull()?.let { reserve(physicalKey(deviceLayout, it)) }
                    }
                }
            } catch (_: LegacyRecordException) {
                // Device layouts are retained in full below.
            }
        }
        val keyGroups = groups.values.associateBy { it.first().index }
        val groupedMembers = groups.values.flatMap { it.drop(1) }.map { it.index }.toSet()
        for (source in rows.sortedByDescending { it.enabled }) {
            val (index, binding, wheel) = source
            if (wheel) {
                readRow(binding, "轮盘绑定 ${index + 1}") { row, device -> readWheel(row, index, device) }
                continue
            }
            if (index in groupedMembers) continue
            val group = keyGroups[index] ?: listOf(source)
            readRow(binding, "实体键绑定 ${index + 1}", group) { row, device ->
                val key = keySpecs(row).singleOrNull()
                    ?: unsupported("CSPDeck 旧组合键没有固定顺序，请重新录入前缀与主键")
                val gesture = gesture(row)
                val enabled = row.flag("enabled", true)
                val triggers = controls(device, key).map { Trigger(it, gesture = gesture) }
                val mode = sendMode(row)
                if (mode == SendMode.AB && keyUses[physicalKey(row, key)] != 1) unsupported("AB 模式必须独占一个实体键")
                val outputs = keyOutputs(group, device, triggers.first(), mode)
                addRules("legacy-key-${index + 1}", device, triggers.map { it to outputs.first() }, enabled,
                    mode, outputs.drop(1), group.size)
            }
        }
        layouts.forEachIndexed { index, layout ->
            readRow(layout, "硬件设备图 ${index + 1}") { _, _ ->
                unsupported("设备图、键位标注和菜单导航需要在 CSPDeck 中使用")
            }
        }
        for ((field, value) in keyboard.entrySet()) {
            if (field !in KEYBOARD_FIELDS) {
                retain(field, "新应用不识别此硬件键盘选项", JsonObject().apply { add(field, value) })
            }
        }
    }

    private fun sendMode(row: JsonObject): SendMode {
        val mode = when (val name = row.text("sendMode") ?: "STANDARD") {
            "STANDARD" -> SendMode.STANDARD
            "RELEASE" -> SendMode.RELEASE
            "AB" -> SendMode.AB
            else -> unsupported("未知发送模式 $name")
        }
        if (mode != SendMode.AB && row.value("releaseAction") != null) unsupported("仅 AB 模式支持独立抬起动作")
        if (!row.flag("rotateOptions")) return mode
        if (mode != SendMode.STANDARD) unsupported("轮换与其他发送模式冲突")
        return SendMode.ROTATION
    }

    private fun keyOutputs(
        group: List<HardwareRow>,
        device: List<DeviceIdentity>,
        trigger: Trigger,
        mode: SendMode,
    ): List<OutputAction> {
        val first = group.first().raw.asJsonObject
        val triggerMode = first.text("triggerMode") ?: "SINGLE"
        val rotary = (trigger.control as? InputControl.TourBox)?.rotary == true
        if (rotary && trigger.gesture == TriggerGesture.LONG_PRESS) unsupported("TourBox 轮盘方向不能长按")
        if (mode == SendMode.ROTATION) {
            if (group.size < 2) unsupported("轮换至少需要两个动作")
            return group.mapIndexed { index, member ->
                try {
                    val row = member.raw.asJsonObject
                    val identity = identities(row.child("device") ?: unsupported("缺少设备信息")).first()
                    if (sendMode(row) != mode || (row.text("triggerMode") ?: "SINGLE") != triggerMode ||
                        row.flag("enabled", true) != member.enabled ||
                        identity.copy(name = device.first().name) != device.first()) {
                        unsupported("轮换项的设备、触发或发送模式不一致")
                    }
                    keyAction(row, trigger, mode)
                } catch (failure: LegacyRecordException) {
                    unsupported("轮换第 ${index + 1} 项 ${failure.message}")
                }
            }
        }
        if (group.size > 1) unsupported("同一实体键有相同手势的多条旧绑定")
        if (mode == SendMode.AB) {
            if (triggerMode != "SINGLE" || rotary) unsupported("AB 模式仅支持单个非旋转实体键按下")
            val release = first.child("releaseAction") ?: unsupported("AB 模式缺少抬起动作")
            return listOf(keyAction(first, trigger, mode), keyAction(release, trigger, mode))
        }
        if (mode == SendMode.RELEASE && triggerMode !in listOf("SINGLE", "DOUBLE")) {
            unsupported("抬起发送仅支持单击或双击")
        }
        return listOf(keyAction(first, trigger, mode))
    }

    private fun keyAction(row: JsonObject, trigger: Trigger, sendMode: SendMode): OutputAction {
        val triggerMode = row.text("triggerMode") ?: "SINGLE"
        val rotary = (trigger.control as? InputControl.TourBox)?.rotary == true
        val direct = row.value("action")
        val target = row.child("target")
        if (direct != null && target != null) unsupported("实体键绑定同时含有 action 和 target")
        val restore = row.flag("restoreToolOnRelease")
        // Older files omit the override and CSPDeck can infer tool restoration for these targets.
        if (restore || (sendMode == SendMode.STANDARD && row.value("restoreToolOnRelease") == null && target != null &&
                triggerMode == "SINGLE" && actions.mayRestoreTool(target))) {
            unsupported("此绑定使用或可能自动启用松键恢复画笔工具")
        }
        val tapOnly = sendMode == SendMode.AB || sendMode == SendMode.RELEASE
        if (target?.text("type") == "customMenu") {
            val id = target.id("menuId")
            if (menus.menus.none { it.id == id }) unsupported("找不到菜单 $id")
            if (triggerMode == "REPEAT") unsupported("菜单不能按住连发")
            return OutputAction.OpenMenu(id)
        }
        val rawAction = direct ?: target?.let(actions::target) ?: unsupported("实体键绑定缺少动作")
        if (direct != null && direct.record("action").text("type") == "multiChannel") {
            unsupported("实体键的独立动作类型 multiChannel 不兼容")
        }
        val action = actions.output(rawAction)
        if (action !is OutputAction.KeyStroke) {
            if (triggerMode == "REPEAT") unsupported("新应用的宏不支持按住连发")
            return action
        }
        val mode = when {
            rotary && triggerMode == "REPEAT" -> unsupported("TourBox 轮盘方向没有可用于连发的按住状态")
            tapOnly || trigger.gesture != TriggerGesture.PRESS -> KeyMode.TAP
            direct != null && !rotary -> KeyMode.HOLD
            triggerMode == "REPEAT" -> KeyMode.REPEAT
            else -> KeyMode.TAP
        }
        val holdDelay = row.number("holdDelayMillis") ?: 400L
        val interval = row.number("repeatIntervalMillis") ?: 100L
        if (holdDelay !in 100L..2_000L || interval !in 50L..1_000L) unsupported("按住延时或连发间隔超出旧版范围")
        return action.copy(mode = mode, holdDelayMs = holdDelay, intervalMs = interval)
    }

    private fun readWheel(row: JsonObject, index: Int, device: List<DeviceIdentity>) {
        if (row.value("modifierKeyCode") != null || row.value("modifierTarget") != null ||
            row.flag("accelerationEnabled") || (row.text("colorAction") ?: "NONE") != "NONE") {
            unsupported("轮盘修饰键、加速或拾色器上下文行为需要手动重配")
        }
        if (row.flag("customDirections")) {
            unsupported("该轮盘记录用于配对和显示，独立方向动作来自实体键绑定")
        }
        val target = row.text("target") ?: "BRUSH_SIZE"
        val slider = when (target) {
            "BRUSH_SIZE" -> "slider"
            "OPACITY" -> "opacitySlider"
            else -> unsupported("轮盘目标 $target 依赖 CSPDeck 的绘画控制")
        }
        val reversed = row.flag("reverseDirection")
        val detents = row.int("stepsPerDetent") ?: 1
        if (detents !in 1..8) unsupported("轮盘每格步数超出旧版范围")
        val directions = listOf("negativeKey" to false, "positiveKey" to true).flatMap { (field, positive) ->
            val key = row.child(field) ?: unsupported("轮盘缺少 $field")
            val controls = controls(device, keySpec(key))
            val tourBox = controls.first() as? InputControl.TourBox
            if (tourBox != null && !tourBox.rotary) {
                unsupported("$field 不是 TourBox 轮盘方向")
            }
            val action = try {
                actions.output(actions.sliderAction(slider, positive != reversed))
            } catch (failure: LegacyRecordException) {
                unsupported("轮盘${if (positive) "正向" else "反向"} ${failure.message}")
            }
            if (action !is OutputAction.KeyStroke) unsupported("旧版轮盘方向要求单个可连发的快捷键")
            val output = if (detents == 1) action else OutputAction.Macro(List(detents) { MacroStep.Keys(action.keys) })
            controls.map { Trigger(it) to output }
        }
        addRules("legacy-wheel-${index + 1}", device, directions, row.flag("enabled", true))
    }

    private fun addRules(
        id: String,
        device: List<DeviceIdentity>,
        mappings: List<Pair<Trigger, OutputAction>>,
        enabled: Boolean,
        sendMode: SendMode = SendMode.STANDARD,
        extraActions: List<OutputAction> = emptyList(),
        sourceCount: Int = 1,
    ) {
        val presses = device.flatMap { identity ->
            mappings.map { (trigger, _) -> PhysicalPress(PhysicalKey(identity.id, controlCode(trigger.control)), trigger.gesture) }
        }
        if (presses.distinct().size != presses.size || presses.any { it in usedPresses }) {
            unsupported("同一设备上的实体键或轮盘方向与其他规则冲突")
        }
        val expanded = device.flatMapIndexed { deviceIndex, identity ->
            mappings.flatMapIndexed { directionIndex, (trigger, action) ->
                CSP_PACKAGES.mapIndexed { packageIndex, packageName ->
                    Rule("$id-$deviceIndex-$directionIndex-$packageIndex", identity.id, trigger, packageName, action, enabled,
                        sendMode = sendMode, extraActions = extraActions)
                }
            }
        }
        rules += expanded
        usedPresses += presses
        converted += sourceCount
    }

    private fun readRows(keyboard: JsonObject, field: String, label: String): List<JsonElement> {
        val raw = keyboard.value(field) ?: return emptyList()
        if (raw.isJsonArray) return raw.asJsonArray.toList()
        retain(label, "$field 应为 JSON 数组", raw)
        return emptyList()
    }

    private fun readOption(keyboard: JsonObject, field: String, label: String, read: () -> Unit) {
        val raw = keyboard.value(field) ?: return
        try {
            read()
        } catch (failure: LegacyRecordException) {
            retain(label, failure.message.orEmpty(), JsonObject().apply { add(field, raw) })
        }
    }

    private fun readRow(
        raw: JsonElement,
        label: String,
        group: List<HardwareRow> = emptyList(),
        read: (JsonObject, List<DeviceIdentity>) -> Unit,
    ) {
        try {
            val row = raw.record(label)
            val device = identities(row.child("device") ?: unsupported("缺少设备信息"))
            device.forEach { incoming ->
                val existing = devices[incoming.id]
                if (existing != null && (existing.transport != incoming.transport ||
                        existing.vendorId != incoming.vendorId || existing.productId != incoming.productId)) {
                    unsupported("同一设备描述符有不同的厂商、产品或连接标识，需要重新关联")
                }
            }
            device.forEach { devices.putIfAbsent(it.id, it) }
            read(row, device)
        } catch (failure: LegacyRecordException) {
            retain(rowLabel(raw, label), failure.message.orEmpty(), raw)
            for (member in group.drop(1)) {
                retain(rowLabel(member.raw, "实体键绑定 ${member.index + 1}"), failure.message.orEmpty(), member.raw)
            }
        }
    }

    private fun rowLabel(raw: JsonElement, fallback: String): String {
        val row = raw.takeIf { it.isJsonObject }?.asJsonObject ?: return fallback
        return row.value("name")?.nonBlankString() ?: row.value("id")?.nonBlankString() ?: fallback
    }

    private fun keySpecs(row: JsonObject): List<KeySpec> {
        if (version == 30 && row.value("keyCode") != null) return listOf(keySpec(row))
        val keys = row.records("keys") ?: return listOf(keySpec(row))
        if (keys.size() == 0) unsupported("实体键绑定缺少键码")
        return keys.map { keySpec(it.record("keys")) }
    }
}

private data class HardwareRow(val index: Int, val raw: JsonElement, val wheel: Boolean) {
    val enabled: Boolean
        get() {
            val enabled = raw.takeIf { it.isJsonObject }?.asJsonObject?.value("enabled")
            return enabled == null || !enabled.isJsonPrimitive || !enabled.asJsonPrimitive.isBoolean || enabled.asBoolean
        }
}

private data class PhysicalKey(val deviceId: String, val code: Int)
private data class PhysicalPress(val key: PhysicalKey, val gesture: TriggerGesture)
private data class KeySpec(val code: Int, val scan: Int)

private fun JsonElement.nonBlankString(): String? =
    takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf { it.isNotBlank() }

private fun physicalKey(row: JsonObject, key: KeySpec): PhysicalKey {
    val descriptor = row.child("device")?.id("descriptor") ?: unsupported("缺少设备描述符")
    return PhysicalKey(descriptor, LEFT_MODIFIERS[key.code] ?: key.code)
}

private fun gesture(row: JsonObject): TriggerGesture = when (row.text("triggerMode") ?: "SINGLE") {
    "SINGLE", "REPEAT" -> TriggerGesture.PRESS
    "DOUBLE" -> TriggerGesture.DOUBLE
    "LONG_PRESS" -> TriggerGesture.LONG_PRESS
    else -> unsupported("不支持的触发模式 ${row.text("triggerMode")}")
}

private fun keySpec(row: JsonObject): KeySpec {
    val code = row.int("keyCode") ?: unsupported("缺少 keyCode")
    val scan = row.int("scanCode") ?: 0
    if (code <= 0 || scan < 0) unsupported("无效的实体键码或扫描码")
    return KeySpec(code, scan)
}

private fun controls(device: List<DeviceIdentity>, key: KeySpec): List<InputControl> {
    if (device.first().transport == Transport.HID) {
        if (!isPhysicalKeyCode(key.code)) unsupported("新应用不支持实体键码 ${key.code}")
        return buildList {
            add(InputControl.Key(key.code, key.scan))
            // CSPDeck normalizes both sides before matching. The new runtime matches the side explicitly.
            MODIFIER_PAIRS[key.code]?.let { add(InputControl.Key(it)) }
        }
    }
    val control = TourBoxControl.entries.firstOrNull { it.code == key.code - TOURBOX_CODE_BASE }
        ?: unsupported("未知 TourBox 控件编码 ${key.code}")
    return listOf(InputControl.TourBox(control.code, control.rotary))
}

private fun controlCode(control: InputControl): Int = when (control) {
    is InputControl.Key -> control.keyCode
    is InputControl.TourBox -> control.code
}

private fun identities(row: JsonObject): List<DeviceIdentity> {
    val descriptor = row.id("descriptor")
    val name = row.text("name")?.trim().orEmpty()
    val vendorId = row.int("vendorId") ?: 0
    val productId = row.int("productId") ?: 0
    if (vendorId < 0 || productId < 0) unsupported("设备厂商 ID 或产品 ID 为负数")
    if (descriptor == TOURBOX_DESCRIPTOR && vendorId == 0 && productId == 0) {
        // CSPDeck exports one synthetic identity for both transports and all supported models.
        return listOf(
            DeviceIdentity(TourBoxDeviceIdentity.USB_ID, name.ifEmpty { "TourBox" }, Transport.TOURBOX_USB),
            DeviceIdentity(TourBoxDeviceIdentity.BLE_ID, name.ifEmpty { "TourBox" }, Transport.TOURBOX_BLE),
        )
    }
    return listOf(DeviceIdentity(descriptor, name.ifEmpty { "外接键盘" }, Transport.HID, vendorId, productId))
}

private const val TOURBOX_DESCRIPTOR = "cspdeck:tourbox-elite:ble"
private const val TOURBOX_CODE_BASE = 0x1000
private val LEFT_MODIFIERS = mapOf(58 to 57, 60 to 59, 114 to 113, 118 to 117)
private val MODIFIER_PAIRS = LEFT_MODIFIERS + LEFT_MODIFIERS.entries.associate { (right, left) -> left to right }
private val CSP_PACKAGES = listOf(
    "jp.co.celsys.clipstudiopaint.galaxystore",
    "jp.co.celsys.clipstudiopaint.googleplay",
)
private val KEYBOARD_FIELDS = setOf(
    "enabled", "bindings", "wheelBindings", "deviceLayouts", "doubleClickIntervalMillis",
    "longPressThresholdMillis", "menuNavigationEnabled",
)
