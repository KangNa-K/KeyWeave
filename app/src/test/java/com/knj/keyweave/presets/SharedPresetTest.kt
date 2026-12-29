package com.knj.keyweave.presets

import com.knj.keyweave.model.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SharedPresetTest {
    private val app = "com.example.paint"
    private val device = DeviceIdentity("unit-private", "private keyboard", Transport.HID, 1234, 5678)
    private val other = DeviceIdentity("other-private", "second keyboard", Transport.HID)
    private val source = ShortcutSource("paint", "undo", 2, "撤销")
    private val stroke = OutputAction.KeyStroke(listOf(113, 54), source = source)
    private val macro = OutputAction.Macro(listOf(MacroStep.Keys(stroke.keys, source), MacroStep.Wait(20)))
    private val touch = OutputAction.Touch(listOf(TouchVariant(
        app, TouchLayout.PORTRAIT, listOf(TouchStep(listOf(TouchPoint(0.2f, 0.5f)), 40)), 1080, 1920,
    )))
    private val menu = ActionMenu("original-menu", "常用", wheel = true, items = listOf(
        MenuEntry("original-item", "撤销", action = stroke, slot = 0),
        MenuEntry("original-touch", "面板", action = touch, slot = 3),
    ))

    private fun rule(code: Int, action: OutputAction) =
        Rule("original-rule-$code", device.id, Trigger(InputControl.Key(code)), app, action)

    private val profile = Profile(
        "original-profile", "绘画", devices = listOf(device, other),
        rules = listOf(
            rule(29, OutputAction.OpenMenu(menu.id)),
            rule(30, OutputAction.OpenMenu(menu.id)).copy(enabled = false),
            rule(31, macro),
            rule(32, stroke).copy(preset = PresetOrigin("paint", "standard", "常用", 2)),
            rule(33, touch),
            rule(34, stroke).copy(packageName = null),
            rule(35, stroke).copy(packageName = "com.example.other"),
            rule(36, stroke).copy(deviceId = other.id),
        ),
        menus = listOf(menu, ActionMenu("unused", "无关菜单", false)),
        pending = listOf(PendingRule("legacy", "旧数据", "private raw data")),
        preferStylus = false,
    )
    private val config = MappingConfig(activeProfileId = profile.id, profiles = listOf(profile), paused = true)
    private val preset = SharedPreset.from(profile, app, device.id)

    @Test fun secondaryActionsSurviveTemplateAndBothFileReaders() {
        val rules = listOf(
            rule(29, stroke).copy(sendMode = SendMode.AB, extraActions = listOf(touch)),
            rule(30, macro).copy(sendMode = SendMode.ROTATION, extraActions = listOf(OutputAction.OpenMenu(menu.id), stroke)),
        )
        val original = profile.copy(rules = rules, menus = listOf(menu.copy(items = menu.items.take(1))))
        val shared = SharedPreset.from(original, app, device.id)
        assertEquals(listOf("键 · B"), shared.touchLabels { "键" })
        val template = shared.appendTo(config, other, true).profiles.last()
        assertEquals(touch, template.rules.first().extraActions.single())
        assertThrows(IllegalArgumentException::class.java) { SharedPreset.decode(Json.encodeToString(shared)) }
        val bytes = shared.encode { "键" }
        val file = SharedPreset.read(bytes.inputStream())
        assertEquals(listOf("键 · B"), file.reminders)
        assertThrows(IllegalArgumentException::class.java) {
            SharedPreset.decode(Json.encodeToString(file.copy(menus = emptyList())))
        }
        val keys = listOf(42)
        val receiver = MappingConfig(shortcutOverrides = mapOf(source.appId to mapOf(source.actionId to keys)))
        val plan = SharedPlan.read(bytes.inputStream())
        for (result in listOf(file.appendTo(receiver, other, false), plan.importInto(receiver, listOf(other), plan.name))) {
            ConfigValidation.validate(result)
            val copy = result.activeProfile
            assertEquals(rules.map { it.sendMode }, copy.rules.map { it.sendMode })
            assertEquals(file.reminders, copy.pendingTasks.map { it.label })
            assertEquals(listOf(OutputAction.OpenMenu(copy.menus.single().id), stroke.copy(keys = keys)),
                copy.rules.last().extraActions)
        }
    }

    @Test fun localTemplateCopiesOnlySelectedScopeAndCanBeUsedRepeatedly() {
        val saved = preset.appendTo(config, device, template = true)
        assertEquals(config.activeProfile, saved.activeProfile)
        val template = saved.profiles.last()
        assertTrue(template.isSavedTemplate)
        assertEquals("绘画 (2)", template.name)
        assertEquals(listOf(device), template.devices)
        assertEquals(5, template.rules.size)
        assertTrue(template.rules.all { it.packageName == app })
        assertEquals(touch, template.rules.last().action)
        assertEquals(touch, template.menus.single().items.last().action)
        assertTrue(template.pending.isEmpty())
        assertFalse(template.preferStylus)
        val restored = ConfigStore.decode(ConfigStore.encode(saved))
        val reusable = SharedPreset.from(restored.profiles.last(), app, device.id)
        val first = reusable.appendTo(restored, other, template = false)
        val second = reusable.appendTo(first, other, template = false)
        ConfigValidation.validate(second)
        assertEquals(first.profiles, second.profiles.dropLast(1))
        assertTrue(second.paused)
        assertFalse(second.activeProfile.isSavedTemplate)
        assertEquals(4, second.profiles.map { it.name }.distinct().size)
        assertEquals(4, second.profiles.map { it.menus.first().id }.distinct().size)
        assertEquals(4, second.profiles.map { it.rules.first().id }.distinct().size)
        assertEquals(4, second.profiles.map { it.menus.first().items.first().id }.distinct().size)
    }

    @Test fun fileRoundTripRebindsReferencesPreservesSourcesAndReportsTouch() {
        val bytes = preset.encode { "按键 ${it.control}" }
        val text = bytes.decodeToString()
        for (privateValue in listOf(device.id, device.name, "deviceId", "vendorId", "productId", "original-",
            "com.example.other", "private raw data", "无关菜单", "referenceWidthPx", "points")) {
            assertFalse(privateValue, text.contains(privateValue))
        }
        val imported = SharedPreset.read(bytes.inputStream())
        val next = imported.appendTo(config, other, template = false)
        ConfigValidation.validate(next)
        assertEquals(config.profiles, next.profiles.dropLast(1))
        val applied = next.activeProfile
        assertEquals(listOf(other), applied.devices)
        assertEquals(5, applied.rules.size)
        assertTrue(applied.rules.last().action is OutputAction.PendingTouch)
        assertTrue(applied.rules.all { it.deviceId == other.id && it.packageName == app })
        assertFalse(applied.rules[1].enabled)
        val copied = applied.menus.single()
        assertNotEquals(imported.menus.single().id, copied.id)
        assertTrue(applied.rules.take(2).all { it.action == OutputAction.OpenMenu(copied.id) })
        assertEquals(stroke, copied.items.first().action)
        assertEquals(macro, applied.rules[2].action)
        assertEquals(profile.rules[3].preset, applied.rules[3].preset)
        assertEquals(stroke, applied.rules[3].action)
        assertTrue(copied.items.last().action is OutputAction.PendingTouch)
        assertEquals(3, copied.items.last().slot)
        assertEquals(2, applied.pendingTasks.size)
        assertTrue(applied.pendingTasks.first().label.contains("33"))
        assertEquals("常用 · 面板", applied.pendingTasks.last().label)
    }

    @Test fun importedRemindersSurviveSavingTemplateAndRepeatedFileRoundTrips() {
        val imported = SharedPreset.read(preset.encode { "按键 ${it.control}" }.inputStream())
        val applied = imported.appendTo(config, other, template = false)
        val restored = ConfigStore.decode(ConfigStore.encode(applied))
        assertEquals(ReRecordScope(app, other.id, "default"), restored.activeProfile.pendingTasks.first().reRecordScope)
        val reusable = SharedPreset.from(restored.activeProfile, app, other.id)
        assertEquals(imported.reminders, reusable.reminders)

        val saved = reusable.appendTo(restored, device, template = true)
        val restoredTemplate = ConfigStore.decode(ConfigStore.encode(saved)).profiles.last()
        assertTrue(restoredTemplate.isSavedTemplate)
        assertEquals(ReRecordScope(app, device.id, "default"), restoredTemplate.pendingTasks.first().reRecordScope)
        val exported = SharedPreset.from(restoredTemplate, app, device.id).encode { "新增录制" }
        assertFalse(exported.decodeToString().contains("reRecordScope"))
        assertFalse(exported.decodeToString().contains(device.id))
        assertFalse(exported.decodeToString().contains(other.id))
        val reimported = SharedPreset.read(exported.inputStream())
        assertEquals(imported.reminders, reimported.reminders)
        val reapplied = reimported.appendTo(saved, other, template = false)
        val next = SharedPreset.from(reapplied.activeProfile, app, other.id)
        assertEquals(imported.reminders, next.reminders)
        assertEquals(imported.reminders, SharedPreset.read(next.encode { "新增录制" }.inputStream()).reminders)
        assertEquals(imported.reminders, reapplied.activeProfile.pendingTasks.map { it.label })
        ConfigValidation.validate(reapplied)
    }

    @Test fun remindersAreIsolatedByAppAndDeviceAndExcludeUnrelatedPendingData() {
        val otherApp = "com.example.other"
        val reason = "$app · 请重新录制触屏动作"
        val scoped = profile.copy(pending = profile.pending + listOf(
            PendingRule("本应用本设备", reason, "", ReRecordScope(app, device.id)),
            PendingRule("其他应用", "$otherApp · 请重新录制触屏动作", "", ReRecordScope(otherApp, device.id)),
            PendingRule("其他设备", reason, "", ReRecordScope(app, other.id)),
            PendingRule("无法确定设备的旧提示", reason, ""),
            PendingRule("旧迁移原始记录", reason, "private raw data"),
        ))
        assertEquals(listOf("本应用本设备"), SharedPreset.from(scoped, app, device.id).reRecord)
        assertEquals(listOf("其他应用"), SharedPreset.from(scoped, otherApp, device.id).reRecord)
        assertEquals(listOf("其他设备"), SharedPreset.from(scoped, app, other.id).reRecord)
        val exported = SharedPreset.from(scoped, app, device.id).encode { "当前触屏" }.decodeToString()
        for (excluded in listOf("其他应用", "其他设备", "无法确定设备的旧提示", "旧迁移原始记录", "private raw data")) {
            assertFalse(excluded, exported.contains(excluded))
        }
    }

    @Test fun legacyRemindersRecoverOnlyForAnUnambiguousDeviceAndExactImportMarker() {
        val reason = "$app · 请重新录制触屏动作"
        val legacy = Json.decodeFromString<PendingRule>(
            """{"label":"旧录制","reason":"$reason","rawJson":""}""",
        )
        assertNull(legacy.reRecordScope)
        val original = profile.copy(
            devices = listOf(device),
            rules = profile.rules.filter { it.deviceId == device.id },
            pending = listOf(
                legacy,
                legacy.copy(label = "旧原始记录", rawJson = "private raw data"),
                legacy.copy(label = "其他应用", reason = "com.example.other · 请重新录制触屏动作"),
                legacy.copy(label = "其他待处理", reason = "请重新录制触屏动作"),
            ),
        )
        val recovered = SharedPreset.from(original, app, device.id)
        assertEquals(listOf("旧录制"), recovered.reRecord)
        assertEquals(listOf("其他应用"), SharedPreset.from(original, "com.example.other", device.id).reRecord)
        val saved = recovered.appendTo(config, other, template = true)
        val template = ConfigStore.decode(ConfigStore.encode(saved)).profiles.last()
        assertEquals(listOf(ReRecordScope(app, other.id)), template.pending.map { it.reRecordScope })
        val reimported = SharedPreset.read(SharedPreset.from(template, app, other.id).encode { "当前触屏" }.inputStream())
        assertEquals(listOf("旧录制", "当前触屏", "常用 · 面板"), reimported.reminders)
        assertTrue(SharedPreset.from(original.copy(devices = listOf(device, other)), app, device.id).reRecord.isEmpty())
        assertTrue(SharedPreset.from(original.copy(devices = emptyList()), app, device.id).reRecord.isEmpty())
        val explicitlyOtherDevice = original.copy(pending = listOf(
            legacy.copy(reRecordScope = ReRecordScope(app, other.id)),
        ))
        assertTrue(SharedPreset.from(explicitlyOtherDevice, app, device.id).reRecord.isEmpty())
    }

    @Test fun tourBoxSupportsUsbToBleButRejectsHid() {
        val usb = DeviceIdentity("usb", "TourBox", Transport.TOURBOX_USB)
        val ble = DeviceIdentity("ble", "TourBox", Transport.TOURBOX_BLE)
        val trigger = Trigger(InputControl.TourBox(3), tourBoxPrefix = InputControl.TourBox(1))
        val rule = rule(29, stroke).copy(deviceId = usb.id, trigger = trigger)
        val original = Profile("box", "旋钮", listOf(usb), listOf(rule))
        val bytes = SharedPreset.from(original, app, usb.id).encode { "" }
        val portable = SharedPreset.read(bytes.inputStream())
        val applied = portable.appendTo(config, ble, template = false)
        ConfigValidation.validate(applied)
        assertEquals(trigger, applied.activeProfile.rules.single().trigger)
        assertThrows(IllegalArgumentException::class.java) { portable.appendTo(config, device, false) }
        assertThrows(IllegalArgumentException::class.java) { preset.appendTo(config, usb, false) }
    }

    @Test fun badFilesCannotEnterPreviewOrReplaceExistingData() {
        val portable = SharedPreset.read(preset.encode { "触屏" }.inputStream())
        fun reject(text: String) {
            assertThrows(IllegalArgumentException::class.java) { SharedPreset.read(text.byteInputStream()) }
        }
        reject(ConfigStore.encode(config))
        reject(Json.encodeToString(preset))
        reject(Json.encodeToString(portable.copy(packageName = "")))
        reject(Json.encodeToString(portable.copy(menus = emptyList())))
        reject(Json.encodeToString(portable.copy(menus = portable.menus + portable.menus)))
        reject(Json.encodeToString(portable.copy(rules = portable.rules + portable.rules.first())))
        reject(Json.encodeToString(portable).replace("keyweave.preset.v1", "keyweave.preset.v2"))
        assertThrows(IllegalArgumentException::class.java) {
            SharedPreset.read(ByteArray(ConfigStore.MAX_CONFIG_BYTES + 1).inputStream())
        }
    }

    @Test fun feedbackLabelSurvivesPresetExportAndImport() {
        val namedRule = rule(29, stroke).copy(feedbackLabel = "画布平移")
        val sourceProfile = profile.copy(rules = listOf(namedRule))
        val shared = SharedPreset.from(sourceProfile, app, device.id)
        val restored = SharedPreset.decode(shared.encode { "Space" }.decodeToString())
            .appendTo(MappingConfig(), device, template = false)

        assertEquals("画布平移", restored.activeProfile.rules.single().feedbackLabel)
    }
}
