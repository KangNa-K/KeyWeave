package com.knj.keyweave.presets

import com.knj.keyweave.model.*
import com.knj.keyweave.runtime.RuleRouter
import com.knj.keyweave.runtime.ruleAliases
import com.knj.keyweave.tourbox.TourBoxControl
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PresetResolverTest {
    private val apps = PresetRepository.load { File("src/main/assets", it).readText() }
    private val csp = apps.first()
    private val krita = apps.single { it.id == "krita" }
    private val device = DeviceIdentity("tourbox:usb", "TourBox", Transport.TOURBOX_USB)
    private val inputs = TourBoxControl.entries.associate { it.name to InputControl.TourBox(it.code, it.rotary) }
    private val tall = inputs.getValue("TALL")
    private val manual = OutputAction.KeyStroke(listOf(30))
    private val global = Rule("global", device.id, Trigger(tall), action = manual)
    private val base = MappingConfig(profiles = listOf(Profile("default", "原方案", listOf(device), listOf(global))))

    private fun preview(config: MappingConfig, app: PresetApp = csp, mode: ApplyMode = ApplyMode.FILL,
                        layout: PresetLayout = app.layouts.first { !it.hid }) =
        resolvePreset(config, app, layout, app.packages.first(), device,
            layout.defaults, inputs, app.wheel(layout, config), mode)

    @Test fun pockrefSideChordsRouteAndReleaseWithoutFiringSingles() {
        val app = apps.single { it.id == "pockref" }
        val config = preview(base, app).apply(base)
        val router = RuleRouter()
        router.updateProfile(ConfigStore.decode(ConfigStore.encode(config)).activeProfile)
        fun input(key: String) = RuleRouter.Input("usb", inputs.getValue(key))
        fun down(key: String, stamp: Long) = router.down(input(key), stamp, false, device.id, app.packages.single()).match
        fun action(key: String, stamp: Long): String? {
            val rule = down(key, stamp).rule
            router.up(input(key), stamp)
            return (rule?.action as? OutputAction.KeyStroke)?.source?.actionId
        }
        assertEquals("image.gray", action("C1", 1))
        val side = down("SIDE", 2)
        assertTrue(side.consumed)
        assertNull(side.rule)
        assertEquals("selection.group", action("C1", 3))
        assertEquals("align.left", action("DPAD_LEFT", 4))
        assertEquals("align.width", action("KNOB_CW", 5))
        router.up(input("SIDE"), 2)
        assertEquals("selection.deselect", action("DPAD_LEFT", 6))
        assertEquals("image.next", action("KNOB_CW", 7))
        assertFalse(preview(config, app).canApply)
    }

    @Test fun pockrefHidRequiresLearnedPrefixAndReusesSevenKeys() {
        val app = apps.single { it.id == "pockref" }
        val layout = app.layouts.single { it.hid }
        val hid = DeviceIdentity("hid", "Keyboard", Transport.HID)
        fun resolve(count: Int) = resolvePreset(base, app, layout, app.packages.single(), hid,
            layout.defaults, (1..count).associate { "slot$it" to InputControl.Key(28 + it) },
            app.wheel(layout, base), ApplyMode.FILL)
        assertEquals(7, resolve(7).skipped.size)
        val rules = resolve(8).apply(base).activeProfile.rules.filter { it.deviceId == hid.id }
        assertEquals(14, rules.size)
        assertEquals(7, rules.count { it.trigger.prefix?.keyCode == 36 })
    }

    @Test fun appSwitchUsesFocusAndOnlyFreshDownReevaluatesRules() {
        val first = preview(base)
        assertEquals("覆盖全局动作", first.changes.single { it.after?.trigger == global.trigger }.reason)
        val config = preview(first.apply(base), krita).result
        val router = RuleRouter()
        router.updateProfile(config.activeProfile)
        val connected = device.copy(id = "tourbox:usb:unit")
        val input = RuleRouter.Input("connection", tall)
        fun down(pkg: String, stamp: Long, repeat: Boolean = false) =
            router.down(input, stamp, repeat, connected.id, pkg, aliases = connected.ruleAliases())
        repeat(25) { index ->
            val stamp = index * 3L + 1
            val press = down(csp.packages.first(), stamp)
            assertEquals(listOf(113, 53), (press.match.rule!!.action as OutputAction.KeyStroke).keys)
            router.disarm()
            assertFalse(down(krita.packages.first(), stamp, repeat = true).fresh)
            assertTrue(router.up(input, stamp).consumed)
            val next = down(krita.packages.first(), stamp + 1)
            assertEquals(listOf(113, 59, 54), (next.match.rule!!.action as OutputAction.KeyStroke).keys)
            router.up(input, stamp + 1)
            assertEquals(global, down("org.other", stamp + 2).match.rule)
            router.up(input, stamp + 2)
        }
    }

    @Test fun fillLeavesCustomBindingsAndDoesNotDuplicateMenusOrRules() {
        val custom = global.copy(id = "custom", packageName = csp.packages.first())
        val config = base.copy(profiles = listOf(base.activeProfile.copy(rules = listOf(global, custom))))
        val first = preview(config)
        assertTrue(first.canApply)
        assertEquals(1, first.skipped.size)
        val stored = first.apply(config)
        assertTrue(custom in stored.activeProfile.rules)
        assertEquals(24, stored.activeProfile.menus.single().items.size)
        val second = preview(stored)
        assertFalse(second.canApply)
        assertEquals(stored, second.result)
        assertThrows(IllegalStateException::class.java) { first.apply(config.copy(paused = true)) }
    }

    @Test fun replacementIsScopedAndCopyKeepsOriginalProfile() {
        val config = preview(preview(base).result, krita).result
        val other = device.copy(id = "second")
        val rule = global.copy(id = "other", deviceId = other.id, packageName = csp.packages.first())
        val original = config.activeProfile.copy(devices = listOf(device, other), rules = config.activeProfile.rules + rule)
        val before = config.copy(profiles = listOf(original))
        val layout = csp.layouts.last { !it.hid }
        listOf(ApplyMode.REPLACE, ApplyMode.COPY).forEach { mode ->
            val changed = preview(before, mode = mode, layout = layout).apply(before)
            assertTrue(rule in changed.activeProfile.rules && global in changed.activeProfile.rules)
            assertTrue(changed.activeProfile.rules.containsAll(original.rules.filter { it.packageName in krita.packages }))
            assertEquals(20, changed.activeProfile.rules.count { it.preset?.layoutId == layout.id })
            assertEquals(1, changed.profiles.size)
            if (mode == ApplyMode.COPY) {
                val plans = changed.activeProfile.plansFor(device.id, csp.packages.first())
                assertEquals(2, plans.plans.size)
                val restored = changed.activeProfile.selectPlan(plans, "default")
                assertEquals(original.rules.toSet(), restored.rules.toSet())
            }
        }
    }

    @Test fun allowsSharedPrefixAndHonorsAppPassthroughOverride() {
        val chord = global.copy(trigger = Trigger(tall, tourBoxPrefix = inputs.getValue("SHORT")))
        val config = base.copy(profiles = listOf(base.activeProfile.copy(rules = listOf(chord))))
        val filled = preview(config)
        assertEquals(0, filled.conflicts.size)
        assertTrue(filled.canApply)
        assertTrue(preview(config, mode = ApplyMode.REPLACE).canApply)
        val bypass = chord.copy(id = "pass", packageName = csp.packages.first(), action = OutputAction.Passthrough)
        val allowed = preview(config.copy(profiles = listOf(config.activeProfile.copy(rules = listOf(chord, bypass)))))
        assertTrue(allowed.conflicts.isEmpty() && allowed.canApply)
    }

    @Test fun allowsPresetBindingsToShareAKeyWithAnExistingSingleOrPrefix() {
        val app = apps.single { it.id == "pockref" }
        val target = app.packages.single()
        val side = inputs.getValue("SIDE")
        val single = Rule("single", device.id, Trigger(side), target, manual)
        val singleConfig = MappingConfig(profiles = listOf(Profile("default", "原方案", listOf(device), listOf(single))))
        val singlePreview = preview(singleConfig, app)
        assertTrue(singlePreview.conflicts.isEmpty())
        assertTrue(singlePreview.canApply)

        val existingCombo = Rule(
            "combo", device.id, Trigger(inputs.getValue("TOP"), tourBoxPrefix = tall), target, manual,
        )
        val comboConfig = MappingConfig(profiles = listOf(Profile("default", "原方案", listOf(device), listOf(existingCombo))))
        val comboPreview = preview(comboConfig, app)
        assertTrue(comboPreview.conflicts.isEmpty())
        assertTrue(comboPreview.canApply)
    }

    @Test fun hidDetectsSameKeyDespiteDifferentScanCodesAndSkipsUnlearnedSlots() {
        val layout = csp.layouts.first { it.hid }
        val hid = DeviceIdentity("hid", "Keyboard", Transport.HID)
        val result = resolvePreset(base, csp, layout, csp.packages.first(), hid,
            layout.defaults,
            mapOf("slot1" to InputControl.Key(29, 9), "slot2" to InputControl.Key(29, 11)),
            csp.wheel(layout, base), ApplyMode.FILL)
        assertEquals(1, result.changes.size)
        assertEquals(1, result.conflicts.size)
        assertEquals(layout.bindings.size - 2, result.skipped.size)
        assertTrue(result.result.activeProfile.menus.isEmpty())
    }

    @Test fun overridesUpdateReferencesAcrossProfilesMenusAndMacrosAndSurviveBackup() {
        val undo = csp.actions.first { it.id == "edit.undo" }
        val original = csp.stroke(undo, base)
        val macro = OutputAction.Macro(listOf(MacroStep.Keys(original.keys, original.source), MacroStep.Keys(original.keys)))
        val rule = global.copy(action = macro)
        val menu = ActionMenu("wheel", "工具轮", true, items = listOf(MenuEntry("item", "撤销", action = original, slot = 0)))
        val other = base.activeProfile.copy(id = "two", rules = listOf(rule), menus = listOf(menu))
        val first = preview(preview(base).result, krita).result
        val config = first.copy(profiles = first.profiles + other, showPresetSwitch = true)
        val update = config.changeShortcut(csp, undo, listOf(29))
        assertEquals(3, update.affected.size)
        val stored = ConfigStore.decode(ConfigStore.encode(update.result))
        assertEquals(stored, update.result)
        assertEquals(listOf(29), csp.stroke(undo, stored).keys)
        val steps = (stored.profiles.last().rules.single().action as OutputAction.Macro).steps
        assertEquals(MacroStep.Keys(listOf(29), original.source), steps.first())
        assertEquals(MacroStep.Keys(original.keys), steps.last())
        assertEquals(config, stored.changeShortcut(csp, undo, undo.keys).result)
    }

    @Test fun shortcutChangesUpdateAllSlotsOncePerActiveAndInactiveRule() {
        val undo = csp.actions.first { it.id == "edit.undo" }
        val stroke = csp.stroke(undo, base).copy(mode = KeyMode.TAP)
        val macro = OutputAction.Macro(listOf(MacroStep.Keys(stroke.keys, stroke.source), MacroStep.Wait(20)))
        val rotation = global.copy(sendMode = SendMode.ROTATION, extraActions = listOf(stroke, macro))
        val saved = base.activeProfile.copy(rules = listOf(rotation)).savePlan(device, null, "第二套")
        val ab = global.copy(id = "ab", sendMode = SendMode.AB, extraActions = listOf(stroke))
        val config = base.copy(profiles = listOf(saved.copy(rules = listOf(ab))))
        val keys = listOf(29)
        val update = config.changeShortcut(csp, undo, keys)
        assertEquals(2, update.affected.size)
        val copy = ConfigStore.decode(ConfigStore.encode(update.result)).activeProfile
        val changed = stroke.copy(keys = keys)
        assertEquals(listOf(manual, changed), copy.rules.single().actions)
        val inactive = copy.plansFor(device.id, null).plans.first().rules.single()
        val changedMacro = macro.copy(steps = listOf(MacroStep.Keys(keys, stroke.source), MacroStep.Wait(20)))
        assertEquals(listOf(manual, changed, changedMacro), inactive.actions)
        assertEquals(config, update.result.changeShortcut(csp, undo, undo.keys).result)
    }

    @Test fun restoresV2WithoutPresetFields() {
        val backup = """{"version":2,"profiles":[{"id":"default","name":"旧方案","devices":[{"id":"hid","name":"PAD","transport":"HID"}],"rules":[{"id":"one","deviceId":"hid","trigger":{"control":{"type":"key","keyCode":29}},"action":{"type":"keys","keys":[113,54]}}]}]}"""
        val restored = ConfigStore.decode(backup)
        assertEquals(5, restored.version)
        assertFalse(restored.showPresetSwitch)
        assertEquals(OutputAction.KeyStroke(listOf(113, 54)), restored.activeProfile.rules.single().action)
    }
}
