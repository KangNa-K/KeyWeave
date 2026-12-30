package com.knj.keyweave.runtime

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.tourbox.TourBoxProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleRouterTest {
    private val router = RuleRouter()
    private val key = InputControl.Key(29)
    private val trigger = Trigger(key)
    private val device = "device-one"
    private val app = "com.example.editor"
    private val button = RuleRouter.Input("hid:10", key.copy(scanCode = 30))
    private val global = Rule("global", device, trigger, action = OutputAction.System(SystemAction.BACK))

    @Test fun readerHandoffLeavesOutstandingAndroidReleaseWithItsOriginalRoute() {
        val filter = MicroKeyFilter(router)
        install(global)
        assertTrue(router.down(button, 1, false, device, app).match.consumed)
        assertNull(filter.continuation(button.connection, 30, up = false))
        assertNull(filter.continuation(button.connection, 30, up = true))
        assertEquals(listOf(button.normalized()), router.up(button, 1).released)
    }

    @Test fun microFrameworkChordKeepsItsDownDecisionThroughEvdevRelease() {
        val prefix = InputControl.Key(43)
        install(global.copy(trigger = Trigger(key, prefix)))
        val filter = MicroKeyFilter(router)
        for (readerFirst in listOf(false, true)) {
            val reader = if (readerFirst) true else null
            assertTrue(filter.down("hid:1", 310, prefix, 1, device, app, null, false, reader) { null })
            assertTrue(filter.down("hid:1", 304, key, 2, device, app, null, false, reader) { null })
            assertFalse(filter.down("hid:2", 304, key, 2, device, app, null, false, null) { null })
            router.removeConnection("micro:1")
            assertEquals(true, filter.continuation("hid:1", 310, up = true))
            assertEquals(true, filter.continuation("hid:1", 304, up = false))
            assertEquals(true, filter.continuation("hid:1", 304, up = true))
            assertEquals(false, filter.continuation("hid:2", 304, up = true))
        }
    }

    @Test fun appOverrideAndExplicitPassthroughWinOverGlobal() {
        val override = global.copy(id = "app", packageName = app, action = OutputAction.Passthrough)
        install(global, override)
        val passed = router.down(button, 10, false, device, app)
        assertEquals(override, passed.match.rule)
        assertFalse(passed.match.consumed)
        assertFalse(router.up(button, 10).consumed)
        assertEquals(global, router.down(button, 11, false, device, "com.example.reader").match.rule)
        install(global, override.copy(enabled = false))
        assertEquals(global, router.down(button, 12, false, device, app).match.rule)
    }

    @Test fun consumedDownRetainsItsUpAcrossFocusAndConfigChanges() {
        install(global)
        assertTrue(router.down(button, 10, false, device, app).match.consumed)
        router.disarm()
        install()
        val repeat = router.down(button, 10, true, device, null, blockedReason = "paused")
        assertFalse(repeat.fresh)
        assertTrue(repeat.match.consumed)
        assertFalse(router.up(button, 8).released.contains(button.normalized()))
        assertTrue(router.up(button, 10).consumed)
        assertFalse(router.down(button, 11, false, device, app).match.consumed)
    }

    @Test fun comboRequiresAnArmedPrefixFromTheSameConnection() {
        val prefix = InputControl.Key(43)
        val combo = global.copy(trigger = Trigger(key, prefix))
        install(combo)
        val prefixInput = button.copy(control = prefix)
        assertTrue(router.down(prefixInput, 1, false, device, app).match.consumed)
        assertFalse(router.down(button.copy(connection = "hid:20"), 2, false, device, app).match.consumed)
        assertEquals(combo, router.down(button, 3, false, device, app).match.rule)
        assertTrue(router.up(prefixInput, 1).released.contains(button.normalized()))
        assertTrue(router.up(button, 3).consumed)
        router.down(prefixInput, 4, false, device, app)
        router.disarm()
        assertFalse(router.down(button, 5, false, device, app).match.consumed)
    }

    @Test fun singlePrefixRunsAloneAndArmsTheCombinationWhenHeld() {
        val prefix = InputControl.Key(43)
        val prefixInput = button.copy(control = prefix)
        val single = global.copy(id = "single", trigger = Trigger(prefix))
        val combo = global.copy(id = "combo", trigger = Trigger(key, prefix))
        install(single, combo)

        val alone = router.down(prefixInput, 1, false, device, app).match
        assertEquals(single, alone.rule)
        assertTrue(alone.consumed)
        assertTrue(alone.deferUntilUp)
        assertEquals(single, router.up(prefixInput, 1).match?.rule)

        router.down(prefixInput, 2, false, device, app)
        val chord = router.down(button, 3, false, device, app).match
        assertEquals(combo, chord.rule)
        assertEquals(prefixInput.normalized(), chord.prefix)
        assertTrue(chord.consumed)
        assertTrue(router.up(prefixInput, 2).released.contains(button.normalized()))
    }

    @Test fun q36MotionDialChordMatchesOnTriggerDownAndReleasesWithItsPrefix() {
        val prefix = InputControl.Key(43)
        val prefixInput = button.copy(control = prefix)
        val dial = global.copy(
            trigger = Trigger(key, prefix),
            action = OutputAction.Q36MotionDial(listOf(69), listOf(70)),
        )
        install(dial)

        assertTrue(router.down(prefixInput, 1, false, device, app).match.consumed)
        val match = router.down(button, 2, false, device, app).match
        assertEquals(dial, match.rule)
        assertEquals(prefixInput.normalized(), match.prefix)
        assertEquals(setOf(prefixInput.normalized(), button.normalized()), router.up(prefixInput, 1).released.toSet())
        assertFalse(router.isPressed(prefixInput))
        assertTrue(router.isPressed(button))
        assertTrue(router.up(button, 2).consumed)
        assertFalse(router.isPressed(button))
    }

    @Test fun previewUsesAnArmedChordBeforeCheckingTheTriggerAsASingleKey() {
        val prefix = InputControl.Key(43)
        val prefixInput = button.copy(control = prefix)
        val dial = global.copy(
            trigger = Trigger(key, prefix),
            action = OutputAction.Q36MotionDial(listOf(69), listOf(70)),
        )
        install(dial)
        assertTrue(router.down(prefixInput, 1, false, device, app).match.consumed)

        val identity = DeviceIdentity(device, "Q36 Pro for KM Keyboard", Transport.HID)
        assertEquals(listOf(dial), router.preview(identity, key, app, prefixInput.connection))
    }

    @Test fun disablingMenuOnlyRemovesItsGestureAndReenablingRestoresIt() {
        val menu = ActionMenu("tools", "工具", wheel = true, enabled = false)
        val hold = global.copy(id = "hold", trigger = trigger.copy(gesture = TriggerGesture.LONG_PRESS),
            action = OutputAction.OpenMenu(menu.id))
        val profile = Profile("test", "测试", rules = listOf(global, hold), menus = listOf(menu))
        router.updateProfile(profile)
        val match = router.down(button, 1, false, device, app) {
            if (it.action is OutputAction.OpenMenu) "菜单已停用" else null
        }.match
        assertTrue(match.consumed)
        assertEquals(mapOf(TriggerGesture.PRESS to global), match.gestureRules)
        assertTrue(router.up(button, 1).consumed)

        router.updateProfile(profile.copy(menus = listOf(menu.copy(enabled = true))))
        val restored = router.down(button, 2, false, device, app).match
        assertEquals(hold, restored.gestureRules[TriggerGesture.LONG_PRESS])
    }

    @Test fun disabledAppMenuDoesNotFireTheGlobalActionItOverrides() {
        val menu = ActionMenu("tools", "工具", wheel = false, enabled = false)
        val override = global.copy(id = "app", packageName = app, action = OutputAction.OpenMenu(menu.id))
        router.updateProfile(Profile("test", "测试", rules = listOf(global, override), menus = listOf(menu)))
        assertFalse(router.down(button, 1, false, device, app).match.consumed)
        assertFalse(router.up(button, 1).consumed)
        assertEquals(global, router.down(button, 2, false, device, "com.example.reader").match.rule)
    }

    @Test fun unavailableOutputPassesThroughAndDoesNotArmPrefix() {
        val prefix = InputControl.Key(43)
        install(global.copy(trigger = Trigger(key, prefix)), global)
        assertFalse(router.down(button.copy(control = prefix), 1, false, device, app) { "bridge down" }.match.consumed)
        val result = router.down(button, 2, false, device, app) { "bridge down" }
        assertEquals("bridge down", result.match.reason)
        assertFalse(result.match.consumed)
    }

    @Test fun availableChordArmsWhenTheSinglePrefixOutputIsUnavailable() {
        val prefix = InputControl.Key(43)
        val prefixInput = button.copy(control = prefix)
        val single = global.copy(id = "single", trigger = Trigger(prefix))
        val combo = global.copy(id = "combo", trigger = Trigger(key, prefix))
        install(single, combo)

        val reserved = router.down(prefixInput, 1, false, device, app) {
            if (it.id == single.id) "single unavailable" else null
        }.match
        assertTrue(reserved.consumed)
        assertNull(reserved.rule)

        val chord = router.down(button, 2, false, device, app) {
            if (it.id == single.id) "single unavailable" else null
        }.match
        assertEquals(combo, chord.rule)
        assertEquals(prefixInput.normalized(), chord.prefix)
    }

    @Test fun overlayConsumesUnavailableChordButLeavesUnmappedKeysAlone() {
        val prefix = InputControl.Key(43)
        install(global.copy(trigger = Trigger(key, prefix)))
        fun press(input: RuleRouter.Input, stamp: Long) =
            router.down(input, stamp, false, device, app, consumeUnavailable = true) { "unsupported" }.match
        val first = button.copy(control = prefix)
        assertTrue(press(first, 1).consumed)
        val match = press(button, 2)
        assertTrue(match.consumed)
        assertEquals(null, match.rule)
        assertTrue(router.up(button, 2).consumed)
        assertTrue(router.up(first, 1).consumed)
        assertFalse(press(button, 3).consumed)
    }

    @Test fun migratedTransportRuleCanBeOverriddenByTheSpecificTourBox() {
        val input = RuleRouter.Input("connection", InputControl.TourBox(4))
        val alias = "tourbox:usb"
        val actual = "tourbox:usb:1234"
        val migrated = global.copy(deviceId = alias, trigger = Trigger(input.control), packageName = app)
        val specific = migrated.copy(id = "specific", deviceId = actual, action = OutputAction.Passthrough)
        install(migrated, specific)
        assertEquals(specific, router.down(input, 1, false, actual, app, aliases = listOf(alias)).match.rule)
        router.up(input, 1)
        assertEquals(migrated, router.down(input, 2, false, "tourbox:usb:5678", app, aliases = listOf(alias)).match.rule)
        assertNull(router.down(input, 3, false, actual, "com.example.reader", aliases = listOf(alias)).match.rule)
    }

    @Test fun tourBoxChordRequiresPrefixFirstOnTheSameConnectionAndOwnsRelease() {
        val prefix = RuleRouter.Input("tourbox:one", InputControl.TourBox(1))
        val second = prefix.copy(control = InputControl.TourBox(2))
        val chord = global.copy(trigger = Trigger(second.control, tourBoxPrefix = InputControl.TourBox(1)))
        val single = global.copy(id = "single", trigger = Trigger(second.control))
        install(chord, single)

        assertEquals(single, router.down(second, 1, false, device, app).match.rule)
        val reserved = router.down(prefix, 2, false, device, app).match
        assertTrue(reserved.consumed)
        assertNull(reserved.rule)
        assertEquals(single, router.down(second, 1, false, device, app).match.rule)
        assertEquals(single, router.down(second.copy(connection = "tourbox:two"), 3, false, device, app).match.rule)

        router.up(second, 1)
        val matched = router.down(second, 4, false, device, app).match
        assertEquals(chord, matched.rule)
        assertEquals(prefix, matched.prefix)
        assertEquals(listOf(prefix, second), router.up(prefix, 2).released)
        assertTrue(router.up(second, 4).consumed)
        assertEquals(single, router.down(second, 5, false, device, app).match.rule)
    }

    @Test fun tourBoxChordsUseAliasAndAppPrecedenceAndLatestHeldPrefix() {
        val alias = "tourbox:ble"
        val actual = "tourbox:ble:one"
        val first = InputControl.TourBox(1)
        val latest = InputControl.TourBox(2)
        val second = RuleRouter.Input("tourbox:one", InputControl.TourBox(3))
        val firstInput = second.copy(control = first)
        val latestInput = second.copy(control = latest)
        val aliased = global.copy(deviceId = alias, trigger = Trigger(second.control, tourBoxPrefix = first))
        val specific = aliased.copy(id = "specific", deviceId = actual, packageName = app)
        val other = specific.copy(id = "other", trigger = Trigger(second.control, tourBoxPrefix = latest))
        install(aliased, specific, other)

        assertTrue(router.down(firstInput, 1, false, actual, app, aliases = listOf(alias)).match.consumed)
        assertTrue(router.down(latestInput, 2, false, actual, app, aliases = listOf(alias)).match.consumed)
        assertEquals(other, router.down(second, 3, false, actual, app, aliases = listOf(alias)).match.rule)
        router.up(second, 3)
        router.up(latestInput, 2)
        assertEquals(specific, router.down(second, 4, false, actual, app, aliases = listOf(alias)).match.rule)
        router.up(second, 4)
        assertEquals(aliased, router.down(second, 5, false, actual, "com.example.reader", aliases = listOf(alias)).match.rule)

        router.removeConnection(second.connection)
        assertNull(router.down(second, 6, false, actual, app, aliases = listOf(alias)).match.rule)
    }

    @Test fun consecutiveTourBoxRotaryPulsesEachMatchWhilePrefixIsHeld() {
        val prefix = InputControl.TourBox(1)
        val rotary = InputControl.TourBox(0x44, rotary = true)
        val combo = global.copy(trigger = Trigger(rotary, tourBoxPrefix = prefix), action = OutputAction.KeyStroke(listOf(29)))
        install(combo)

        var stamp = 0L
        val presses = mutableMapOf<RuleRouter.Input, Long>()
        val matched = mutableListOf<Rule?>()
        val releases = mutableListOf<Boolean>()
        for ((control, pressed) in TourBoxProtocol.decodeNotification(byteArrayOf(1, 0x44, 0x44, 0x81.toByte(), 0x44))) {
            val input = RuleRouter.Input("tourbox:one", InputControl.TourBox(control.code, control.rotary))
            if (pressed) {
                presses[input] = ++stamp
                val down = router.down(input, stamp, false, device, app)
                assertTrue(down.fresh)
                if (control.rotary) matched += down.match.rule
            } else {
                releases += router.up(input, presses.remove(input)!!).consumed
            }
        }
        assertEquals(listOf(combo, combo, null), matched)
        assertEquals(listOf(true, true, true, false), releases)
    }

    @Test fun pressAndDoubleClickRulesShareOnePhysicalTrigger() {
        val double = global.copy(
            id = "double",
            trigger = trigger.copy(gesture = TriggerGesture.DOUBLE),
            action = OutputAction.System(SystemAction.HOME),
        )
        install(global, double)
        val match = router.down(button, 30, false, device, app).match
        assertTrue(match.consumed)
        assertEquals(global, match.gestureRules[TriggerGesture.PRESS])
        assertEquals(double, match.gestureRules[TriggerGesture.DOUBLE])
        router.up(button, 30)
    }

    @Test fun appDoubleClickOverrideKeepsTheInheritedSinglePressRule() {
        val globalDouble = global.copy(id = "global-double", trigger = trigger.copy(gesture = TriggerGesture.DOUBLE))
        val appDouble = globalDouble.copy(id = "app-double", packageName = app)
        install(global, globalDouble, appDouble)
        val match = router.down(button, 31, false, device, app).match
        assertEquals(global, match.gestureRules[TriggerGesture.PRESS])
        assertEquals(appDouble, match.gestureRules[TriggerGesture.DOUBLE])
    }

    @Test fun previewUsesScopeAndNormalizationWithoutConsumingInput() {
        val identity = DeviceIdentity(device, "Keyboard", Transport.HID)
        val override = global.copy(id = "local", packageName = app, action = OutputAction.Passthrough)
        install(global, override)
        assertEquals(listOf(global), router.preview(identity, button.control, null))
        assertEquals(listOf(override), router.preview(identity, button.control, app))
        assertFalse(router.up(button, 6).consumed)
        assertTrue(router.down(button, 7, false, device, app, capture = true).match.consumed)
        assertTrue(router.up(button, 7).consumed)
        assertFalse(router.down(button, 8, false, device, app).match.consumed)
    }

    @Test fun previewDoesNotArmChordOrExposeDisabledMenu() {
        val identity = DeviceIdentity(device, "Keyboard", Transport.HID)
        val prefix = InputControl.Key(43)
        val combo = global.copy(trigger = Trigger(key, prefix))
        install(combo, global.copy(action = OutputAction.OpenMenu("missing")))
        assertEquals(listOf(combo), router.preview(identity, prefix, app))
        assertTrue(router.preview(identity, key, app).isEmpty())
        assertNull(router.down(button, 10, false, device, app).match.rule)
    }

    @Test fun prefixPreviewAndReservationRespectOverridesAndCurrentAvailability() {
        val identity = DeviceIdentity(device, "Keyboard", Transport.HID)
        val prefix = InputControl.Key(43, 24)
        val first = global.copy(trigger = Trigger(key, prefix))
        val second = global.copy(id = "second", trigger = Trigger(InputControl.Key(30), prefix))
        val passthrough = first.copy(id = "pass", packageName = app, action = OutputAction.Passthrough)
        val disabled = second.copy(id = "menu", packageName = app, action = OutputAction.OpenMenu("missing"))
        install(first, second, passthrough, disabled)

        val input = button.copy(control = prefix.copy(scanCode = 0))
        assertTrue(router.preview(identity, prefix, app).isEmpty())
        assertFalse(router.down(input, 1, false, device, app).match.consumed)
        router.up(input, 1)

        val other = "com.example.reader"
        assertEquals(listOf(first, second), router.preview(identity, prefix, other))
        assertFalse(router.down(input, 2, false, device, other) { "offline" }.match.consumed)
        router.up(input, 2)
        assertTrue(router.down(input, 3, false, device, other) { if (it == first) "offline" else null }.match.consumed)
    }

    private fun install(vararg rules: Rule) { router.updateProfile(Profile("test", "测试", rules = rules.toList())) }
}
