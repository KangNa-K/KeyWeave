package com.knj.keyweave.ui

import android.view.KeyEvent
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.ConfigValidation
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MacroStep
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.MappingPlan
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.ScopedPlans
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.ShortcutSource
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.tourbox.TourBoxControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardConversionTest {
    private val device = DeviceIdentity("tourbox", "TourBox", Transport.TOURBOX_USB)
    private val tap = OutputAction.KeyStroke(
        listOf(KeyEvent.KEYCODE_SPACE),
        KeyMode.TAP,
        source = ShortcutSource("paint", "pan", 1, "平移"),
    )
    private val hold = OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_ALT_LEFT), KeyMode.HOLD)
    private val repeat = OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_H), KeyMode.REPEAT)
    private val keyboard = OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_BACK), KeyMode.KEYBOARD)

    private fun control(value: TourBoxControl) = InputControl.TourBox(value.code, value.rotary)

    private fun rule(
        id: String,
        value: TourBoxControl,
        action: OutputAction,
        gesture: TriggerGesture = TriggerGesture.PRESS,
        packageName: String? = null,
        sendMode: SendMode = SendMode.STANDARD,
        extra: List<OutputAction> = emptyList(),
    ) = Rule(
        id = id,
        deviceId = device.id,
        trigger = Trigger(control(value), gesture = gesture),
        packageName = packageName,
        action = action,
        sendMode = sendMode,
        extraActions = extra,
    )

    private val rules = listOf(
        rule("side", TourBoxControl.SIDE, tap),
        rule("top", TourBoxControl.TOP, hold),
        rule("c1", TourBoxControl.C1, repeat),
        rule("c2", TourBoxControl.C2, keyboard),
        rule("menu", TourBoxControl.SHORT, OutputAction.OpenMenu("menu")),
        rule("ab", TourBoxControl.TALL, tap, sendMode = SendMode.AB, extra = listOf(tap)),
        rule("release", TourBoxControl.DPAD_UP, tap, sendMode = SendMode.RELEASE),
        rule("rotation", TourBoxControl.DPAD_LEFT, tap, sendMode = SendMode.ROTATION, extra = listOf(tap)),
        rule("macro", TourBoxControl.DPAD_DOWN, OutputAction.Macro(listOf(MacroStep.Keys(listOf(KeyEvent.KEYCODE_A))))),
        rule("passthrough", TourBoxControl.DPAD_RIGHT, OutputAction.Passthrough),
        rule("knob", TourBoxControl.KNOB_CW, OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_EQUALS), KeyMode.TAP)),
        rule("multi-press", TourBoxControl.TOUR, tap),
        rule("multi-double", TourBoxControl.TOUR, hold, gesture = TriggerGesture.DOUBLE),
    )
    private val base = MappingConfig(profiles = listOf(Profile(
        id = "default",
        name = "绘图",
        devices = listOf(device),
        rules = rules,
        menus = listOf(ActionMenu("menu", "工具", wheel = false)),
    )))

    @Test
    fun candidatesIncludeOnlySinglePressTapHoldAndRepeatPhysicalKeys() {
        ConfigValidation.validate(base)
        val candidates = base.activeProfile.keyboardConversionCandidates(device, null)
        assertEquals(listOf("side", "top", "c1"), candidates.map { it.rule.id })
        assertTrue(candidates.none { it.inherited })
        assertEquals(linkedSetOf("side", "top"), candidates.defaultKeyboardConversionSelection())
    }

    @Test
    fun disabledAppGestureStillBlocksConversionWhenGlobalGestureIsInherited() {
        val globalLong = rule("side-long", TourBoxControl.SIDE, hold, gesture = TriggerGesture.LONG_PRESS)
        val disabledAppLong = globalLong.copy(id = "app-side-long", packageName = "com.paint", enabled = false)
        val profile = base.activeProfile.copy(rules = base.activeProfile.rules + globalLong + disabledAppLong)
        val config = base.copy(profiles = listOf(profile))

        val candidates = profile.keyboardConversionCandidates(device, "com.paint")

        assertTrue(candidates.none { it.rule.id == "side" })
        assertTrue(candidates.none { it.rule.id == "side-long" })
        ConfigValidation.validate(config)
    }

    @Test
    fun conversionChangesOnlySelectedRulesAndKeepsSourceAndTiming() {
        val converted = base.convertKeyboardMappings(base.activeProfile, device, null, setOf("side", "c1"))
        ConfigValidation.validate(converted)
        val before = base.activeProfile.rules.associateBy { it.id }
        val after = converted.activeProfile.rules.associateBy { it.id }
        assertEquals(before.keys, after.keys)
        val side = after.getValue("side").action as OutputAction.KeyStroke
        assertEquals((before.getValue("side").action as OutputAction.KeyStroke).copy(mode = KeyMode.KEYBOARD), side)
        assertEquals(KeyMode.KEYBOARD, (after.getValue("c1").action as OutputAction.KeyStroke).mode)
        assertEquals(KeyMode.HOLD, (after.getValue("top").action as OutputAction.KeyStroke).mode)
        listOf("top", "c2", "menu", "ab", "release", "rotation", "macro", "passthrough", "knob",
            "multi-press", "multi-double").forEach { id ->
            assertEquals("Rule $id must stay untouched", before.getValue(id), after.getValue(id))
        }
        val repeated = after.getValue("c1").action as OutputAction.KeyStroke
        assertEquals(repeat.copy(mode = KeyMode.KEYBOARD), repeated)
    }

    @Test
    fun appScopeConvertsInheritedGlobalRuleIntoLocalOverride() {
        val global = rule("side", TourBoxControl.SIDE, tap)
        val local = rule("top", TourBoxControl.TOP, hold, packageName = "com.paint")
        val before = MappingConfig(profiles = listOf(Profile(
            id = "default", name = "绘图", devices = listOf(device), rules = listOf(global, local),
        )))
        val candidates = before.activeProfile.keyboardConversionCandidates(device, "com.paint")
        assertEquals(setOf("side", "top"), candidates.map { it.rule.id }.toSet())
        assertEquals(mapOf("side" to true, "top" to false), candidates.associate { it.rule.id to it.inherited })

        val converted = before.convertKeyboardMappings(
            before.activeProfile, device, "com.paint", setOf("side", "top"),
        )
        ConfigValidation.validate(converted)
        val result = converted.activeProfile.rules
        assertEquals(global, result.single { it.id == "side" })
        assertEquals(KeyMode.KEYBOARD, (result.single { it.id == "top" }.action as OutputAction.KeyStroke).mode)
        val override = result.single { it.packageName == "com.paint" && it.id != "top" }
        assertEquals(global.copy(
            id = override.id,
            packageName = "com.paint",
            action = tap.copy(mode = KeyMode.KEYBOARD),
        ), override)
        assertEquals(3, result.size)
        assertNotEquals(override.id, global.id)
        assertTrue(result.single { it.id == override.id } != global)
    }

    @Test
    fun conversionRejectsStaleRulesOrActivePlanWithoutPartialWrites() {
        val expected = base.activeProfile
        val changedRules = MappingConfig(profiles = listOf(expected.copy(
            rules = expected.rules.map { if (it.id == "top") it.copy(enabled = false) else it },
        )))
        val ruleFailure = assertThrows(IllegalStateException::class.java) {
            changedRules.convertKeyboardMappings(expected, device, null, setOf("side"))
        }
        assertEquals("方案或规则已变化，请重新打开后再转换。", ruleFailure.message)

        val plans = listOf(ScopedPlans(
            deviceId = device.id,
            packageName = null,
            activeId = "other",
            plans = listOf(MappingPlan("default", "默认方案"), MappingPlan("other", "备用方案")),
        ))
        val changedPlans = MappingConfig(profiles = listOf(expected.copy(scopedPlans = plans)))
        val planFailure = assertThrows(IllegalStateException::class.java) {
            changedPlans.convertKeyboardMappings(expected, device, null, setOf("side"))
        }
        assertEquals("方案或规则已变化，请重新打开后再转换。", planFailure.message)
    }

    @Test
    fun conversionRejectsEmptyOrUnknownSelection() {
        assertThrows(IllegalArgumentException::class.java) {
            base.convertKeyboardMappings(base.activeProfile, device, null, emptySet())
        }
        assertThrows(IllegalArgumentException::class.java) {
            base.convertKeyboardMappings(base.activeProfile, device, null, setOf("ab"))
        }
    }
}
