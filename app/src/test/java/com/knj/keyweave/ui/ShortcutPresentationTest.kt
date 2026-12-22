package com.knj.keyweave.ui

import android.view.KeyEvent
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.tourbox.TourBoxControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortcutPresentationTest {
    private val global = Rule(
        id = "global", deviceId = "tourbox",
        trigger = Trigger(InputControl.TourBox(1)),
        action = OutputAction.System(SystemAction.BACK),
    )
    private val local = global.copy(
        id = "local", packageName = "app",
        action = OutputAction.System(SystemAction.HOME),
    )

    @Test
    fun emptyControlHasNoPreview() {
        assertNull(emptyList<RuleRow>().bindingPreview())
    }

    @Test
    fun previewShowsPressFirstAndCountsOtherGestures() {
        fun row(gesture: TriggerGesture) = RuleRow(global.copy(trigger = global.trigger.copy(gesture = gesture)))
        val rows = listOf(row(TriggerGesture.LONG_PRESS), row(TriggerGesture.PRESS), row(TriggerGesture.DOUBLE))
        val preview = requireNotNull(rows.bindingPreview())
        assertEquals(rows[1], preview.first)
        assertEquals(2, preview.additional)
        assertEquals("按下 返回 · 双击 返回 · 长按 返回", preview.description)
    }

    @Test
    fun singleDoubleClickKeepsGestureAndKeyMode() {
        val row = RuleRow(global.copy(
            trigger = global.trigger.copy(gesture = TriggerGesture.DOUBLE),
            action = OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_ENTER), KeyMode.REPEAT),
        ))
        val preview = requireNotNull(listOf(row).bindingPreview())
        assertEquals(0, preview.additional)
        assertEquals("双击 Ctrl + Enter · 连发", preview.description)
    }

    @Test
    fun inheritedSystemActionIsLabeledOnlyInApplicationScope() {
        val profile = Profile("profile", "绘画", rules = listOf(global))
        assertEquals("返回", profile.rows(null).bindingPreview()?.description)
        assertEquals("返回 继承全局", profile.rows("app").bindingPreview()?.description)
    }

    @Test
    fun enabledOverrideDisplaysItsOwnAction() {
        val row = Profile("profile", "绘画", rules = listOf(global, local)).rows("app").single()
        assertEquals(local.action, row.displayAction)
        assertNull(row.bindingStatus)
    }

    @Test
    fun disabledOverrideShowsEffectiveActionButRetainsOriginalForEditing() {
        val disabled = local.copy(enabled = false)
        val row = Profile("profile", "绘画", rules = listOf(global, disabled)).rows("app").single()
        assertEquals(global.action, row.displayAction)
        assertEquals(disabled, row.rule)
        assertEquals("返回 已停用覆盖 · 继承全局", listOf(row).bindingPreview()?.description)
    }

    @Test
    fun disabledGlobalRuleDoesNotBecomeAFallback() {
        val profile = Profile("profile", "绘画", rules = listOf(global.copy(enabled = false), local.copy(enabled = false)))
        assertEquals("主页 已停用", profile.rows("app").bindingPreview()?.description)
    }

    @Test
    fun mappingOverviewPairsWheelDirectionsSeparatelyFromPress() {
        fun row(control: TourBoxControl) = RuleRow(global.copy(
            id = control.id, trigger = Trigger(InputControl.TourBox(control.code, control.rotary)),
        ))
        val press = row(TourBoxControl.DIAL_CLICK)
        val clockwise = row(TourBoxControl.DIAL_CW)
        val counterclockwise = row(TourBoxControl.DIAL_CCW)
        val (button, wheel) = listOf(press, clockwise, counterclockwise).mappingOverviewEntries()
        assertEquals(listOf(press), button.inputs.single().rows)
        assertEquals(TourBoxControl.DIAL_CLICK, wheel.wheel)
        assertEquals(listOf(listOf(counterclockwise), listOf(clockwise)), wheel.inputs.map { it.rows })

        val remaining = listOf(clockwise).mappingOverviewEntries().single()
        assertEquals(wheel.id, remaining.id)
        assertEquals(counterclockwise.rule.trigger, remaining.inputs.first().trigger)
        assertEquals(emptyList<RuleRow>(), remaining.inputs.first().rows)
    }

    @Test
    fun mappingOverviewGroupsNormalizedGesturesAndKeepsDevicesAndPrefixOrder() {
        val key = InputControl.Key(KeyEvent.KEYCODE_F1, 128)
        val prefix = InputControl.Key(KeyEvent.KEYCODE_F2, 129)
        val press = global.copy(id = "single-press", trigger = Trigger(key))
        val double = press.copy(id = "double-press",
            trigger = Trigger(key.copy(scanCode = 500), gesture = TriggerGesture.DOUBLE))
        val combo = press.copy(id = "combo", trigger = Trigger(key, prefix))
        val reverse = combo.copy(id = "reverse", trigger = Trigger(prefix, key))
        val otherDevice = press.copy(id = "other", deviceId = "keyboard")
        val rows = listOf(press, double, combo, reverse, otherDevice).map { RuleRow(it) }
        val entries = rows.mappingOverviewEntries()
        assertEquals(listOf(listOf(press, double), listOf(combo), listOf(reverse), listOf(otherDevice)),
            entries.map { entry -> entry.inputs.single().rows.map { it.rule } })
        assertEquals(entries.size, entries.map { it.id }.distinct().size)
        assertEquals(key, entries.first().inputs.single().trigger.control)
    }

    @Test
    fun mappingOverviewRetainsDisabledOverridesAndInheritedActions() {
        val disabled = local.copy(enabled = false)
        val other = global.copy(id = "global-double", trigger = global.trigger.copy(gesture = TriggerGesture.DOUBLE))
        val overview = Profile("profile", "绘画", rules = listOf(global, disabled, other))
            .rows("app").mappingOverviewEntries().single()
        val (override, inherited) = overview.inputs.single().rows
        assertEquals(disabled, override.rule)
        assertEquals(global.action, override.displayAction)
        assertEquals(other, inherited.rule)
        assertEquals(true, inherited.inherited)
    }
}
