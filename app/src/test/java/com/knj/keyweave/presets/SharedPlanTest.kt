package com.knj.keyweave.presets

import com.knj.keyweave.model.*
import com.knj.keyweave.runtime.RuleRouter
import com.knj.keyweave.tourbox.TourBoxDeviceIdentity
import com.knj.keyweave.ui.ActionKind
import com.knj.keyweave.ui.MappingDraft
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SharedPlanTest {
    private val keyboard = DeviceIdentity("private-keyboard", "private-name", Transport.HID, 1234, 5678)
    private val usb = DeviceIdentity("private-usb", "private-box", Transport.TOURBOX_USB)
    private val ble = DeviceIdentity("replacement", "Box", Transport.TOURBOX_BLE)
    private val app = "org.krita"
    private val source = ShortcutSource("krita", "edit.undo", 1, "撤销")
    private val undo = OutputAction.KeyStroke(listOf(113, 54), source = source)
    private val macro = OutputAction.Macro(listOf(MacroStep.Keys(undo.keys, source), MacroStep.Wait(20)))
    private val touch = OutputAction.Touch(listOf(TouchVariant(
        app, TouchLayout.PORTRAIT, listOf(TouchStep(listOf(TouchPoint(.3f, .6f)), 25)), 1080, 1920,
    )))
    private val wheel = ActionMenu("private-wheel", "画笔", true, items = listOf(
        MenuEntry("private-action", "撤销", action = macro, slot = 1),
        MenuEntry("private-touch", "展开", action = touch, slot = 9),
    ))
    private val global = Rule("private-global", keyboard.id, Trigger(InputControl.Key(29)), action = undo)
    private val local = Rule("private-local", keyboard.id, Trigger(InputControl.Key(30)), app,
        OutputAction.OpenMenu(wheel.id), preset = PresetOrigin("krita", "basic", "绘画", 1))
    private val rotary = Rule("private-knob", usb.id, Trigger(InputControl.TourBox(12, rotary = true)),
        app, OutputAction.OpenMenu(wheel.id))
    private val alternate = local.copy(id = "private-disabled", enabled = false, action = macro)
    private val group = ScopedPlans(keyboard.id, app, "private-line", listOf(
        MappingPlan("private-color", "上色", listOf(alternate)),
        MappingPlan("private-line", "线稿"),
    ))
    private val profile = Profile("default", "我的配置", listOf(keyboard, usb), listOf(global, local, rotary),
        listOf(PendingRule("旧记录", "旧数据", "private-raw")),
        listOf(wheel, ActionMenu("private-unused", "其他菜单", false)), false, listOf(group))
    private val config = MappingConfig(profiles = listOf(profile), paused = true, showPresetSwitch = true,
        shortcutOverrides = mapOf("other" to mapOf("redo" to listOf(40))))

    private fun roundTrip(plan: SharedPlan): SharedPlan {
        val bytes = plan.encode { "按键 ${it.control}" }
        val text = bytes.decodeToString()
        for (field in listOf("private-", "vendorId", "productId", "deviceId", "referenceWidthPx", "points",
            "rawJson", "shortcutOverrides", "showPresetSwitch", "paused")) assertFalse(field, field in text)
        return SharedPlan.read(bytes.inputStream())
    }

    private fun reload(value: MappingConfig) = ConfigStore.decode(ConfigStore.encode(value))

    @Test fun motionDialRoundTripsAndBindsToQ36KModeAndJoyCon() {
        val q36 = keyboard.copy(name = "Q36 Pro for KM Keyboard")
        val dial = OutputAction.Q36MotionDial(listOf(69), listOf(70), Q36MotionAxis.VERTICAL)
        val origin = profile.copy(devices = listOf(q36), rules = listOf(local.copy(action = dial)),
            menus = emptyList(), scopedPlans = emptyList())
        val plan = roundTrip(SharedPlan.from(origin))
        val presetBytes = SharedPreset.from(origin, app, q36.id).encode { "体感旋钮" }
        val preset = SharedPreset.read(presetBytes.inputStream())
        val planFromPreset = SharedPlan.read(presetBytes.inputStream())
        assertTrue(plan.accepts(0, keyboard))
        assertTrue(preset.accepts(keyboard))
        assertTrue(planFromPreset.accepts(0, keyboard))
        assertFalse(plan.accepts(0, usb))
        assertFalse(preset.accepts(usb))
        assertFalse(planFromPreset.accepts(0, usb))
        val joyCon = keyboard.copy(name = "Nintendo Switch Left Joy-Con")
        assertTrue(plan.accepts(0, joyCon))
        assertTrue(preset.accepts(joyCon))
        assertEquals(dial, reload(plan.importInto(MappingConfig(), listOf(joyCon), "导入")).activeProfile.rules.single().action)
        assertTrue(plan.accepts(0, q36))
        assertTrue(preset.accepts(q36))
        assertEquals(dial, plan.importInto(MappingConfig(), listOf(q36), "导入").activeProfile.rules.single().action)
        assertEquals(dial, preset.appendTo(MappingConfig(), q36, false).activeProfile.rules.single().action)
    }

    @Test fun rotationSharesExtraMenuAndResolvesExtraMacroInPreviewAndImport() {
        val rule = local.copy(action = undo.copy(source = null), sendMode = SendMode.ROTATION,
            extraActions = listOf(local.action, macro, touch))
        val menu = wheel.copy(items = wheel.items.take(1))
        val original = profile.copy(rules = listOf(rule), menus = listOf(menu, profile.menus.last()))
        val plan = SharedPlan.from(original, group)
        assertEquals(listOf(menu), plan.menus)
        assertThrows(IllegalArgumentException::class.java) {
            SharedPlan.read(Json.encodeToString(plan).byteInputStream())
        }
        val file = roundTrip(plan)
        assertThrows(IllegalArgumentException::class.java) {
            SharedPlan.read(Json.encodeToString(file.copy(menus = emptyList())).byteInputStream())
        }
        val keys = listOf(113, 40)
        val receiver = MappingConfig(shortcutOverrides = mapOf(source.appId to mapOf(source.actionId to keys)))
        val expected = macro.copy(steps = listOf(MacroStep.Keys(keys, source), MacroStep.Wait(20)))
        val preview = file.resolved(receiver).layouts.single().rules.single()
        assertEquals(expected, preview.extraActions[1])
        assertEquals(OutputAction.OpenMenu(file.menus.single().id), preview.extraActions.first())
        val imported = reload(file.importInto(receiver, listOf(keyboard), file.name)).activeProfile
        val bound = imported.rules.single()
        assertEquals(SendMode.ROTATION, bound.sendMode)
        assertEquals(rule.action, bound.action)
        assertNotEquals(file.menus.single().id, imported.menus.single().id)
        assertEquals(OutputAction.OpenMenu(imported.menus.single().id), bound.extraActions.first())
        assertEquals(expected, bound.extraActions[1])
        assertTrue(imported.pendingTasks.single().label.endsWith("轮换 4"))
        assertEquals(file.reminders, roundTrip(SharedPlan.from(imported)).reminders)
    }

    @Test fun feedbackLabelSurvivesSharedPlanRoundTripAndImport() {
        val named = local.copy(feedbackLabel = "画布平移")
        val original = profile.copy(
            devices = listOf(keyboard),
            rules = listOf(named),
            menus = listOf(wheel),
            scopedPlans = emptyList(),
        )
        val file = roundTrip(SharedPlan.from(original))
        val imported = file.importInto(MappingConfig(), listOf(keyboard), "导入方案")

        assertEquals("画布平移", imported.activeProfile.rules.single().feedbackLabel)
    }

    @Test fun inactiveAbTouchesKeepSeparateTasksUntilEachSlotIsReplaced() {
        val ab = alternate.copy(action = touch, sendMode = SendMode.AB, extraActions = listOf(touch))
        val inactive = group.plans.first().copy(rules = listOf(ab))
        val plans = group.copy(plans = listOf(inactive, group.active))
        val original = profile.copy(devices = listOf(keyboard), rules = listOf(local.copy(action = undo,
            sendMode = SendMode.RELEASE)), scopedPlans = listOf(plans), menus = emptyList())
        val file = roundTrip(SharedPlan.from(original))
        val copy = reload(file.importInto(MappingConfig(), listOf(keyboard), file.name)).activeProfile
        assertEquals(SendMode.RELEASE, copy.rules.single().sendMode)
        val scope = copy.plansFor(keyboard.id, app)
        val id = scope.plans.first().id
        assertEquals(listOf("A", "B"), copy.pendingTasks.map { it.label.substringAfterLast(" · ") })
        assertTrue(copy.pendingTasks.all { it.reRecordScope == ReRecordScope(app, keyboard.id, id) })
        val active = copy.selectPlan(scope, id)
        val rule = active.rules.single()
        assertEquals(SendMode.AB, rule.sendMode)
        val fixed = active.copy(rules = listOf(rule.copy(action = touch)))
        assertEquals(file.reminders.last(), fixed.pendingTasks.single().label)
        assertTrue(active.copy(rules = listOf(rule.mapActions { touch })).pendingTasks.isEmpty())
    }

    @Test fun groupRoundTripRemapsMenusAcrossDevicesAndPreservesInactiveRulesAndInheritance() {
        val file = roundTrip(SharedPlan.from(profile))
        assertEquals(listOf(Transport.HID, Transport.TOURBOX_USB), file.devices)
        val newPad = keyboard.copy(id = "new-pad")
        val imported = reload(file.importInto(config, listOf(newPad, ble), file.name))
        assertEquals(config, imported.copy(activeProfileId = profile.id, profiles = imported.profiles.dropLast(1)))
        val copy = imported.activeProfile
        assertEquals("我的配置 (2)", copy.name)
        assertEquals("我的配置 (3)", file.destinationName(imported, copy.devices, copy.name))
        assertFalse(copy.preferStylus)
        assertEquals(2, copy.menus.size)
        val menu = copy.menus.first()
        assertNotEquals(file.menus.first().id, menu.id)
        assertEquals(macro, menu.items.first().action)
        assertTrue(menu.items.last().action is OutputAction.PendingTouch)
        assertEquals(9, menu.items.last().slot)
        assertEquals("画笔 · 展开", copy.pendingTasks.single().label)
        assertEquals(2, copy.rules.count { it.action == OutputAction.OpenMenu(menu.id) })
        assertEquals(rotary.trigger, copy.rules.single { it.deviceId == ble.id }.trigger)
        val plans = copy.plansFor(newPad.id, app)
        assertEquals("线稿", plans.active.name)
        val inactive = plans.plans.first().rules.single()
        assertFalse(inactive.enabled)
        assertEquals(macro, inactive.action)
        val router = RuleRouter()
        router.updateProfile(copy)
        assertEquals(undo, router.preview(newPad, global.trigger.control, app).single().action)
        assertEquals(local.preset, router.preview(newPad, local.trigger.control, app).single().preset)
        assertTrue(router.preview(keyboard, global.trigger.control, app).isEmpty())
        assertEquals(file.reminders, roundTrip(SharedPlan.from(copy)).reminders)
    }

    @Test fun singlePlanCreatesIndependentCopyAndSwitchingBackRestoresOriginalBindings() {
        val file = roundTrip(SharedPlan.from(profile, group))
        assertEquals(1, file.ruleCount)
        assertEquals(1, file.menus.size)
        val next = reload(file.importInto(config, listOf(keyboard), file.name))
        assertEquals(1, next.profiles.size)
        val copy = next.activeProfile
        assertEquals(profile.menus, copy.menus.dropLast(1))
        assertEquals("画笔 (2)", copy.menus.last().name)
        val plans = copy.plansFor(keyboard.id, app)
        assertEquals("线稿 (2)", plans.active.name)
        assertEquals(OutputAction.OpenMenu(copy.menus.last().id), copy.rules.single(plans::owns).action)
        assertEquals(listOf("画笔 (2) · 展开"), roundTrip(SharedPlan.from(copy, plans)).reminders)
        val restored = copy.selectPlan(plans, group.activeId, deleteCurrent = true)
        assertEquals(profile.rules.toSet(), restored.rules.toSet())
        assertEquals(profile.pending, restored.pending)
        assertEquals(group, restored.plansFor(keyboard.id, app))
    }

    @Test fun globalAndInactiveLayoutsExportWithoutSwitchingOrLeakingOtherScopes() {
        val globalFile = roundTrip(SharedPlan.from(profile, profile.plansFor(keyboard.id, null)))
        val other = keyboard.copy(id = "second")
        val result = globalFile.importInto(config, listOf(other), "新的全局").activeProfile
        assertEquals(profile.rules, result.rules.dropLast(1))
        assertNull(result.rules.last().packageName)
        assertEquals(undo, result.rules.last().action)
        val inactive = roundTrip(SharedPlan.from(profile, group, group.plans.first().id))
        assertTrue(inactive.menus.isEmpty())
        assertEquals("上色", inactive.name)
        assertEquals(macro, inactive.layouts.single().rules.single().action)
        assertFalse(inactive.layouts.single().rules.single().enabled)
        assertEquals("线稿", profile.plansFor(keyboard.id, app).active.name)
    }

    @Test fun localRebindKeepsTouchWhileFileOnlyCarriesPlanSpecificReminders() {
        val original = profile.copy(rules = profile.rules + local.copy(id = "touch", trigger = Trigger(InputControl.Key(36)), action = touch))
        val plan = SharedPlan.from(original, group)
        val target = keyboard.copy(id = "second")
        val localCopy = plan.importInto(config, listOf(target), "副本").activeProfile
        assertEquals(touch, localCopy.rules.last().action)
        assertEquals(touch, localCopy.menus.last().items.last().action)
        val file = roundTrip(plan)
        val added = reload(file.importInto(config, listOf(target), file.name)).activeProfile
        val plans = added.plansFor(target.id, app)
        assertEquals(2, file.reminders.size)
        val exported = roundTrip(SharedPlan.from(added, plans))
        assertEquals(listOf(file.reminders.first(), "画笔 (2) · 展开"), exported.reminders)
        assertTrue(SharedPlan.from(added, group).reminders.isEmpty())
        assertEquals(ReRecordScope(app, target.id, plans.activeId), added.pendingTasks.single { it.reRecordScope != null }.reRecordScope)
    }

    @Test fun missingTouchMasksGlobalOnSingleAndGroupImportUntilReRecorded() {
        val home = global.copy(action = OutputAction.System(SystemAction.HOME))
        val single = profile.copy(devices = listOf(keyboard), rules = listOf(home), scopedPlans = emptyList(), menus = emptyList())
        val original = single.copy(rules = listOf(home, home.copy(id = "touch", packageName = app, action = touch)))
        val receiver = MappingConfig(profiles = listOf(single))
        for (scope in listOf(null, original.plansFor(keyboard.id, app))) {
            val plan = roundTrip(SharedPlan.from(original, scope))
            val imported = reload(plan.importInto(receiver, listOf(keyboard), plan.name))
            val active = imported.activeProfile
            val router = RuleRouter()
            router.updateProfile(active)
            val input = RuleRouter.Input("pad", home.trigger.control)
            val rule = router.preview(keyboard, input.control, app).single()
            assertTrue(rule.action is OutputAction.PendingTouch)
            val hit = router.down(input, 1, false, keyboard.id, app).match
            assertTrue(hit.consumed)
            assertEquals(rule, hit.rule)
            assertTrue(router.up(input, 1).consumed)
            assertEquals(home.action, router.down(input, 2, false, keyboard.id, "other.app").match.rule?.action)
            val draft = MappingDraft.from(active.id, rule)
            assertEquals(ActionKind.TOUCH, draft.kind)
            assertNotNull(draft.actionIssue())
            val edited = reload(draft.copy(variants = touch.variants).saveTo(imported)).activeProfile
            router.updateProfile(edited)
            assertEquals(touch, router.preview(keyboard, input.control, app).single().action)
            assertEquals(active.pending, edited.pendingTasks)
            assertEquals(1, roundTrip(SharedPlan.from(edited)).reminders.size)
        }
    }

    @Test fun pendingGesturesRetainPrefixAndEnabledStateWithoutHidingOtherGestures() {
        val prefix = InputControl.Key(34)
        val rules = TriggerGesture.entries.flatMap { gesture ->
            val base = global.copy(id = gesture.name, trigger = Trigger(global.trigger.control, prefix, gesture = gesture))
            listOf(base, base.copy(id = "app-$gesture", packageName = app, action = touch, enabled = gesture != TriggerGesture.PRESS))
        }
        val original = Profile("default", "组合手势", listOf(keyboard), rules)
        val file = roundTrip(SharedPlan.from(original))
        val imported = reload(file.importInto(MappingConfig(), listOf(keyboard), file.name)).activeProfile
        assertFalse(imported.rules.single { it.packageName == app && it.trigger.gesture == TriggerGesture.PRESS }.enabled)
        val router = RuleRouter()
        router.updateProfile(imported)
        val first = RuleRouter.Input("pad", prefix)
        assertTrue(router.down(first, 1, false, keyboard.id, app).match.consumed)
        val hit = router.down(first.copy(control = global.trigger.control), 2, false, keyboard.id, app).match
        assertEquals(first, hit.prefix)
        assertEquals(undo, hit.gestureRules.getValue(TriggerGesture.PRESS).action)
        assertTrue(hit.gestureRules.getValue(TriggerGesture.DOUBLE).action is OutputAction.PendingTouch)
        assertTrue(hit.gestureRules.getValue(TriggerGesture.LONG_PRESS).action is OutputAction.PendingTouch)
    }

    @Test fun remindersFollowInactiveRulesAndMenuEntriesThroughReplacementAndDeletion() {
        val original = profile.copy(rules = profile.rules + global.copy(id = "touch", packageName = app, action = touch))
        val file = roundTrip(SharedPlan.from(original))
        val imported = file.importInto(MappingConfig(), listOf(keyboard, usb), file.name)
        val active = imported.activeProfile
        val scoped = active.plansFor(keyboard.id, app)
        val switched = active.selectPlan(scoped, scoped.plans.first().id)
        assertEquals(2, switched.pendingTasks.size)
        assertEquals(scoped.activeId, switched.pendingTasks.first().reRecordScope?.planId)
        val menu = active.menus.first()
        val fixed = menu.copy(items = menu.items.map {
            if (it.action is OutputAction.PendingTouch) it.copy(action = touch) else it
        })
        val edited = switched.copy(menus = listOf(fixed))
        val restored = reload(imported.copy(profiles = listOf(edited))).activeProfile
        assertEquals(1, restored.pendingTasks.size)
        assertEquals(2, roundTrip(SharedPlan.from(restored)).reminders.size)
        val current = restored.selectPlan(restored.plansFor(keyboard.id, app), scoped.activeId)
        assertTrue(current.selectPlan(scoped, scoped.plans.first().id, deleteCurrent = true).pendingTasks.isEmpty())
        assertEquals(1, switched.copy(menus = listOf(menu.copy(items = menu.items.take(1)))).pendingTasks.size)
    }

    @Test fun receiverOverridesResolveInPreviewAndImportedActiveInactiveAndMenuActions() {
        val keys = listOf(113, 40)
        val receiver = MappingConfig(shortcutOverrides = mapOf(source.appId to mapOf(source.actionId to keys)))
        val mixed = macro.copy(steps = macro.steps + MacroStep.Keys(undo.keys))
        val expected = OutputAction.Macro(listOf(MacroStep.Keys(keys, source), MacroStep.Wait(20), MacroStep.Keys(undo.keys)))
        val menu = wheel.copy(items = listOf(wheel.items.first().copy(action = mixed)))
        val original = profile.copy(menus = listOf(menu), rules = profile.rules + listOf(
            global.copy(id = "hold", packageName = app, action = undo.copy(mode = KeyMode.HOLD)),
            global.copy(id = "manual", packageName = app, trigger = Trigger(InputControl.Key(31)), action = undo.copy(source = null)),
        ))
        for (scope in listOf(null, group)) {
            val file = roundTrip(SharedPlan.from(original, scope))
            val preview = file.resolved(receiver)
            val targets = if (scope == null) listOf(keyboard, usb) else listOf(keyboard)
            val copy = reload(file.importInto(receiver, targets, file.name)).activeProfile
            val router = RuleRouter()
            router.updateProfile(copy)
            val hold = undo.copy(keys = keys, mode = KeyMode.HOLD)
            assertEquals(hold, router.preview(keyboard, global.trigger.control, app).single().action)
            assertTrue(preview.layouts.any { layout -> layout.rules.any { it.action == hold } })
            assertEquals(undo.copy(source = null), router.preview(keyboard, InputControl.Key(31), app).single().action)
            assertEquals(expected, preview.menus.single().items.single().action)
            assertEquals(expected, copy.menus.single().items.single().action)
            if (scope == null) {
                assertEquals(undo.copy(keys = keys), router.preview(keyboard, global.trigger.control, null).single().action)
                assertEquals(expected.copy(steps = expected.steps.take(2)), copy.plansFor(keyboard.id, app).plans.first().rules.single().action)
            }
            assertEquals(file, file.resolved(config))
        }
    }

    @Test fun genericTourBoxSlotsImportOnAnEmptyInstallationAndRouteBothTransports() {
        val aliases = TourBoxDeviceIdentity.genericDevices
        val original = Profile("default", "通用", aliases, aliases.map { device ->
            rotary.copy(id = device.id, deviceId = device.id, action = undo)
        })
        val file = roundTrip(SharedPlan.from(original))
        assertEquals(aliases.map { it.id }, file.defaultBindings())
        val targets = file.defaultBindings().map { id -> aliases.single { it.id == id } }
        val imported = reload(file.importInto(MappingConfig(), targets, file.name))
        val router = RuleRouter()
        router.updateProfile(imported.activeProfile)
        for (connected in listOf(usb, ble)) {
            assertEquals(undo, router.preview(connected, rotary.trigger.control, app).single().action)
        }
        val legacy = roundTrip(file.copy(genericSlots = emptySet()))
        assertEquals(listOf("", ""), legacy.defaultBindings())
        assertEquals(2, legacy.importInto(MappingConfig(), targets, file.name).activeProfile.rules.size)
    }

    @Test fun legacyPresetOpensAsSinglePlanWithoutReplacingProfile() {
        val legacy = SharedPreset.from(profile, app, keyboard.id).copy(
            menus = listOf(wheel.copy(items = listOf(wheel.items.first(), wheel.items.last().copy(action = null)))),
            reRecord = listOf("画笔 · 展开"),
        )
        val bytes = legacy.encode { "触屏" }
        val file = SharedPlan.read(bytes.inputStream())
        assertFalse(file.group)
        assertEquals(legacy.reRecord, file.legacyReminders)
        val same = reload(file.importInto(config, listOf(keyboard), "旧预设"))
        assertEquals(1, same.profiles.size)
        assertEquals("旧预设", same.activeProfile.plansFor(keyboard.id, app).active.name)
        assertEquals(1, same.activeProfile.pending.count { it.reRecordScope != null })
    }

    @Test fun importsAlongsideExistingGlobalPrefixAndRejectsIncompatibleDevice() {
        val file = roundTrip(SharedPlan.from(profile, group))
        val combo = global.copy(trigger = Trigger(InputControl.Key(37), prefix = InputControl.Key(30)))
        val existing = config.copy(profiles = listOf(profile.copy(rules = listOf(combo), scopedPlans = emptyList())))
        ConfigValidation.validate(existing)
        val imported = file.importInto(existing, listOf(keyboard), file.name)
        assertEquals(combo, imported.activeProfile.rules.first())
        assertEquals(2, imported.activeProfile.rules.size)
        assertThrows(IllegalArgumentException::class.java) { file.importInto(config, listOf(usb), file.name) }
        val multi = roundTrip(SharedPlan.from(profile))
        assertThrows(IllegalArgumentException::class.java) { multi.importInto(config, listOf(keyboard), "缺少设备") }
        assertThrows(IllegalArgumentException::class.java) {
            multi.importInto(config, listOf(keyboard, ble.copy(id = keyboard.id)), "重复设备")
        }
        assertEquals(listOf(combo), existing.activeProfile.rules)
    }

    @Test fun invalidFilesAreRejectedBeforeBinding() {
        val file = roundTrip(SharedPlan.from(profile, group))
        val scope = file.scopes.single()
        fun reject(text: String) {
            assertThrows(IllegalArgumentException::class.java) { SharedPlan.read(text.byteInputStream()) }
        }
        reject(ConfigStore.encode(config))
        reject(Json.encodeToString(SharedPlan.from(profile)))
        reject(Json.encodeToString(file).replace("keyweave.plan.v1", "keyweave.plan.v2"))
        reject(Json.encodeToString(file.copy(menus = emptyList())))
        reject(Json.encodeToString(file.copy(scopes = listOf(scope.copy(active = 90)))))
        reject(Json.encodeToString(file.copy(scopes = listOf(scope.copy(device = -1)))))
        reject(Json.encodeToString(file.copy(scopes = listOf(scope.copy(packageName = "bad package")))))
        reject(Json.encodeToString(file.copy(scopes = listOf(scope.copy(layouts = scope.layouts + scope.layouts)))))
        reject(Json.encodeToString(file.copy(devices = listOf(Transport.TOURBOX_BLE))))
        reject(Json.encodeToString(file.copy(genericSlots = setOf(0))))
        reject(Json.encodeToString(file.copy(genericSlots = setOf(-1))))
        assertThrows(IllegalArgumentException::class.java) {
            SharedPlan.read(ByteArray(ConfigStore.MAX_CONFIG_BYTES + 1).inputStream())
        }
    }
}
