package com.knj.keyweave.ui

import android.view.KeyEvent
import androidx.compose.runtime.saveable.SaverScope
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.MenuEntry
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Q36MotionAxis
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.model.axisKey
import com.knj.keyweave.model.slotKey
import com.knj.keyweave.model.stickKey
import com.knj.keyweave.runtime.RuleRouter
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class Q36MotionDialTest {
    private val device = DeviceIdentity("q36", "ShanWan Q36 Pro Keyboard", Transport.HID)
    private val trigger = Trigger(InputControl.Key(KeyEvent.KEYCODE_BUTTON_A, 304))
    private val action = OutputAction.Q36MotionDial(
        leftKeys = listOf(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_MINUS),
        rightKeys = listOf(KeyEvent.KEYCODE_EQUALS),
    )
    private val rule = Rule("dial", device.id, trigger, "example.paint", action)

    @Test
    fun joyConButtonsAndStickDirectionsRoundTripAndRouteOnPressAndRelease() {
        val left = DeviceIdentity("left", "Nintendo Switch Left Joy-Con", Transport.HID, 0x057e, 0x2006)
        val right = DeviceIdentity("right", "Nintendo Switch Right Joy-Con", Transport.HID, 0x057e, 0x2007)
        val pair = DeviceIdentity("pair", "Joy-Con 2 (L/R)", Transport.HID)
        val inputs = mapOf(
            left to listOf(slotKey(4), InputControl.Key(0x2000 + 547, 547), InputControl.Key(106, 317)) +
                (17..20).map(::stickKey),
            right to listOf(InputControl.Key(107, 318), slotKey(25)) + (21..24).map(::stickKey),
            pair to listOf(stickKey(20), stickKey(22)),
        )
        for ((pad, controls) in inputs) {
            var saved = config(pad)
            for ((index, key) in controls.withIndex()) {
                val draft = MappingDraft("default", null, id = "dial-$index", deviceId = pad.id, control = key,
                    kind = ActionKind.Q36_MOTION_DIAL, leftKeys = action.leftKeys, rightKeys = action.rightKeys,
                    axis = Q36MotionAxis.entries[index % 2])
                assertTrue(draft.canUseQ36MotionDial(pad))
                assertNull(draft.issue(saved))
                saved = ConfigStore.decode(ConfigStore.encode(draft.saveTo(saved)))
                val rule = saved.activeProfile.rules.single { it.id == draft.id }
                assertEquals(draft.action(), MappingDraft.from("default", rule).action())
                val router = RuleRouter().apply { updateProfile(saved.activeProfile) }
                val input = RuleRouter.Input("hid:170", key)
                val down = router.down(input, 1L, false, pad.id, "example.paint", null, false) { null }
                assertEquals(rule, down.match.rule)
                assertTrue(down.match.consumed)
                assertEquals(listOf(input.normalized()), router.up(input, 1L).released)
            }
        }
    }

    @Test
    fun independentChordsRoundTripThroughDraftAndConfigBackup() {
        val before = config()
        val draft = MappingDraft("default", rule.packageName, id = rule.id, deviceId = device.id, control = trigger.control)
            .copy(kind = ActionKind.Q36_MOTION_DIAL)
        assertNull(draft.copy(leftKeys = action.leftKeys, rightKeys = action.rightKeys).issue(before))
        assertNotNull(draft.copy(leftKeys = action.leftKeys).issue(before))
        assertNotNull(draft.copy(rightKeys = action.rightKeys).issue(before))

        val saved = draft.copy(leftKeys = action.leftKeys, rightKeys = action.rightKeys).saveTo(before)
        val json = ConfigStore.encode(saved)
        assertTrue(json.contains("\"type\": \"q36MotionDial\""))
        val restored = ConfigStore.decode(json)
        assertEquals(rule, restored.activeProfile.rules.single())

        val reopened = MappingDraft.from("default", restored.activeProfile.rules.single())
        val newLeftKeys = listOf(KeyEvent.KEYCODE_F1)
        val edited = reopened.copy(leftKeys = newLeftKeys)
        val rotatedDraft = Json.decodeFromString<MappingDraft>(Json.encodeToString(edited))
        assertEquals(action.copy(leftKeys = newLeftKeys), rotatedDraft.action())
        val savedDraft = with(MappingDraftSaver) { SaverScope { true }.save(edited) }
        assertEquals(edited, MappingDraftSaver.restore(requireNotNull(savedDraft)))
        assertEquals(rule.copy(action = action.copy(leftKeys = newLeftKeys)), rotatedDraft.saveTo(restored).activeProfile.rules.single())

        val vertical = action.copy(axis = Q36MotionAxis.VERTICAL)
        val verticalRule = rule.copy(action = vertical)
        val verticalConfig = ConfigStore.decode(ConfigStore.encode(config(rules = listOf(verticalRule))))
        assertEquals(verticalRule, verticalConfig.activeProfile.rules.single())
        assertEquals(Q36MotionAxis.VERTICAL, MappingDraft.from("default", verticalRule).axis)
        assertEquals(vertical, MappingDraft.from("default", verticalRule).action())
    }

    @Test
    fun earlierKeyboardDraftsRetainDefaultsAndAllowSwitchingActions() {
        val json = """{"profileId":"default","packageName":null,"deviceId":"q36","control":{"type":"key","keyCode":96,"scanCode":304},"keys":[29]}"""
        val oldDraft = Json.decodeFromString<MappingDraft>(json)
        assertEquals(emptyList<Int>(), oldDraft.leftKeys)
        assertEquals(emptyList<Int>(), oldDraft.rightKeys)
        assertEquals(OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_A), KeyMode.KEYBOARD), oldDraft.action())
        val dial = oldDraft.copy(kind = ActionKind.Q36_MOTION_DIAL, leftKeys = action.leftKeys, rightKeys = action.rightKeys)
        assertEquals(action, dial.action())
        assertEquals(oldDraft.action(), dial.copy(kind = ActionKind.KEYS).action())
        assertEquals(action, dial.withMode(SendMode.ROTATION).selectOutput(1).selectOutput(0).withMode(SendMode.STANDARD).action())
    }

    @Test
    fun oldMotionDialConfigurationsDefaultToHorizontal() {
        val oldAction = Json.decodeFromString<OutputAction>(
            """{"type":"q36MotionDial","leftKeys":[113,69],"rightKeys":[70]}""",
        ) as OutputAction.Q36MotionDial

        assertEquals(Q36MotionAxis.HORIZONTAL, oldAction.axis)
    }

    @Test
    fun actionAvailabilityAndValidationMatchForHidButtonAndGesture() {
        assertTrue(MappingDraft.from("default", rule).canUseQ36MotionDial(device))
        for (target in listOf(
            device.copy(name = "Generic Gyro Keyboard"),
            device.copy(name = "ShanWan Q36 Pro XInput Controller"),
            device.copy(name = "ShanWan Q36 Pro"),
        )) {
            val candidate = rule.copy(deviceId = target.id)
            val draft = MappingDraft.from("default", candidate)
            val before = config(target)
            assertTrue(draft.canUseQ36MotionDial(target))
            assertNull(draft.issue(before))
            assertEquals(candidate, ConfigStore.decode(ConfigStore.encode(config(target, listOf(candidate)))).activeProfile.rules.single())
        }
        val unsupported = listOf(
            device.copy(transport = Transport.TOURBOX_USB) to Trigger(InputControl.TourBox(1)),
            device to trigger.copy(control = axisKey(7, positive = true)),
            device to trigger.copy(prefix = InputControl.Key(KeyEvent.KEYCODE_BUTTON_B, 305),
                tourBoxPrefix = InputControl.TourBox(1)),
            device to trigger.copy(gesture = TriggerGesture.DOUBLE),
            device to trigger.copy(gesture = TriggerGesture.LONG_PRESS),
        )
        for ((target, input) in unsupported) {
            val candidate = rule.copy(trigger = input)
            val draft = MappingDraft.from("default", candidate)
            val before = config(target)
            assertFalse(draft.canUseQ36MotionDial(target))
            assertNotNull(draft.issue(before))
            assertThrows(IllegalArgumentException::class.java) {
                ConfigStore.decode(ConfigStore.encode(config(target, listOf(candidate))))
            }
        }
    }

    @Test
    fun physicalButtonChordCanUseMotionDialAndRoundTripThroughConfig() {
        val chord = trigger.copy(prefix = InputControl.Key(KeyEvent.KEYCODE_BUTTON_B, 305))
        val chordRule = rule.copy(trigger = chord)
        val before = config(rules = listOf(chordRule))
        val draft = MappingDraft.from("default", chordRule)

        assertTrue(draft.canUseQ36MotionDial(device))
        assertNull(draft.issue(before))
        assertEquals(chordRule, ConfigStore.decode(ConfigStore.encode(before)).activeProfile.rules.single())
    }

    @Test
    fun rejectsNonstandardSendModesAndAdditionalOutputs() {
        val stroke = OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_A))
        val before = config()
        val draft = MappingDraft.from("default", rule)
        assertEquals(listOf(SendMode.STANDARD), SendMode.entries.filter(draft::supportsMode))
        assertEquals(listOf(TriggerGesture.PRESS), TriggerGesture.entries.filter(draft::supportsGesture))
        val invalid = listOf(
            rule.copy(sendMode = SendMode.RELEASE),
            rule.copy(sendMode = SendMode.AB, extraActions = listOf(stroke)),
            rule.copy(action = stroke, sendMode = SendMode.ROTATION, extraActions = listOf(action)),
            rule.copy(extraActions = listOf(stroke)),
        )
        for (candidate in invalid) {
            assertThrows(IllegalArgumentException::class.java) {
                ConfigStore.decode(ConfigStore.encode(config(rules = listOf(candidate))))
            }
        }
        for (mode in SendMode.entries - SendMode.STANDARD) {
            val withMode = draft.withMode(mode)
            assertFalse(withMode.canUseQ36MotionDial(device))
            assertNotNull(withMode.issue(before))
            assertEquals(action, withMode.withMode(SendMode.STANDARD).action())
        }
    }

    @Test
    fun rejectsMalformedChordsInEitherDirection() {
        val invalidChords = listOf(
            emptyList(), listOf(0), listOf(1025), listOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_A),
            (KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_I).toList(),
        )
        for (invalid in invalidChords) {
            for (malformed in listOf(action.copy(leftKeys = invalid), action.copy(rightKeys = invalid))) {
                val invalidRule = rule.copy(action = malformed)
                assertNotNull(MappingDraft.from("default", invalidRule).issue(config()))
                assertThrows(IllegalArgumentException::class.java) {
                    ConfigStore.decode(ConfigStore.encode(config(rules = listOf(invalidRule))))
                }
            }
        }
    }

    @Test
    fun rejectsMenuEntriesAndPreservesExistingKeyboardActions() {
        val menu = ActionMenu("menu", "菜单", wheel = false, items = listOf(MenuEntry("entry", "体感旋钮", action = action)))
        assertThrows(IllegalArgumentException::class.java) {
            ConfigStore.decode(ConfigStore.encode(config().changeProfile("default") { it.copy(menus = listOf(menu)) }))
        }
        val stroke = OutputAction.KeyStroke(action.leftKeys)
        val existing = config(rules = listOf(rule.copy(action = stroke, sendMode = SendMode.RELEASE)))
        assertEquals(existing, ConfigStore.decode(ConfigStore.encode(existing)))
    }

    private fun config(target: DeviceIdentity = device, rules: List<Rule> = emptyList()) =
        MappingConfig(profiles = listOf(Profile("default", "绘图", devices = listOf(target), rules = rules)))
}
