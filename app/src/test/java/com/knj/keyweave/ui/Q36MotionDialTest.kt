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
    fun actionAvailabilityAndValidationMatchForButtonDeviceAndGesture() {
        assertTrue(MappingDraft.from("default", rule).canUseQ36MotionDial(device))
        val unsupported = listOf(
            device.copy(name = "Generic Keyboard") to trigger,
            device.copy(name = "ShanWan Q36 Pro XInput Controller") to trigger,
            device.copy(name = "ShanWan Q36 Pro") to trigger,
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
