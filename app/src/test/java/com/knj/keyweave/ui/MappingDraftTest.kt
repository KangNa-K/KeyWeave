package com.knj.keyweave.ui

import android.view.KeyEvent
import com.knj.keyweave.model.ConfigValidation
import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.InputUsageAggregate
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MacroStep
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.PhysicalControl
import com.knj.keyweave.model.PresetOrigin
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.ShortcutSource
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.model.axisKey
import com.knj.keyweave.model.slotKey
import com.knj.keyweave.presets.AppShortcut
import com.knj.keyweave.presets.PresetApp
import com.knj.keyweave.presets.stroke
import com.knj.keyweave.tourbox.TourBoxControl
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MappingDraftTest {
    private val device = DeviceIdentity("unit", "TourBox", Transport.TOURBOX_USB)
    private val config = MappingConfig(profiles = listOf(Profile("default", "绘图", devices = listOf(device))))
    private val negative = OutputAction.KeyStroke(
        listOf(KeyEvent.KEYCODE_MINUS), source = ShortcutSource("paint", "out", 2, "缩小"),
    )
    private val positive = OutputAction.KeyStroke(
        listOf(KeyEvent.KEYCODE_EQUALS), source = ShortcutSource("paint", "in", 2, "放大"),
    )
    private val origin = PresetOrigin("paint", "layout", "绘图", 2)
    private val trigger = Trigger(
        InputControl.TourBox(TourBoxControl.KNOB_CW.code, true),
        tourBoxPrefix = InputControl.TourBox(TourBoxControl.SIDE.code),
        gesture = TriggerGesture.DOUBLE,
    )
    private val rule = Rule("cw", device.id, trigger, "example.paint", positive, preset = origin)

    @Test
    fun gyroWheelBindingStoresItsOwnSelectionButton() {
        val joyCon = DeviceIdentity("joycon-left", "Nintendo Switch Left Joy-Con", Transport.HID)
        val wheel = ActionMenu("paint-wheel", "画笔工具轮", wheel = true)
        val signal = InputControl.Key(0x2000 + 547, 547)
        val hidSettings = HidSettings(bindings = listOf(PhysicalControl(4, signal)))
        val before = MappingConfig(
            profiles = listOf(Profile("default", "Joy-Con", devices = listOf(joyCon), menus = listOf(wheel))),
            hidSettings = mapOf(joyCon.id to hidSettings),
        )
        val key = slotKey(4)
        val draft = MappingDraft(
            profileId = "default",
            packageName = null,
            deviceId = joyCon.id,
            learnedDevice = joyCon,
            control = key,
            kind = ActionKind.GYRO_WHEEL,
            menuId = wheel.id,
            wheelSelectionButtonCode = KeyEvent.KEYCODE_BUTTON_L1,
        )

        assertNull(draft.issue(before))
        val saved = draft.saveTo(before)
        ConfigValidation.validate(saved)
        val settings = saved.hidSettings.getValue(joyCon.id).gyro
        assertFalse(settings.enabled)
        val action = OutputAction.OpenMenu(wheel.id, gyroWheel = true,
            wheelSelectionButtonCode = KeyEvent.KEYCODE_BUTTON_L1)
        assertEquals(action, saved.activeProfile.rules.single().action)
        assertEquals(action, ConfigStore.decode(ConfigStore.encode(saved)).activeProfile.rules.single().action)

        val reopened = MappingDraft.from("default", saved.activeProfile.rules.single(),
            menus = saved.activeProfile.menus, hidSettings = saved.hidSettings.getValue(joyCon.id))
        assertEquals(ActionKind.GYRO_WHEEL, reopened.kind)
        assertEquals(wheel.id, reopened.menuId)
        assertEquals(KeyEvent.KEYCODE_BUTTON_L1, reopened.wheelSelectionButtonCode)

        val scoped = reopened.copy(id = "app-dial", original = null, packageName = "org.krita",
            kind = ActionKind.Q36_MOTION_DIAL, menuId = null,
            leftKeys = listOf(69), rightKeys = listOf(70)).saveTo(saved)
        assertEquals(settings, scoped.hidSettings.getValue(joyCon.id).gyro)
        val dial = reopened.copy(kind = ActionKind.Q36_MOTION_DIAL, menuId = null,
            leftKeys = listOf(69), rightKeys = listOf(70)).saveTo(saved)
        ConfigValidation.validate(dial)
        assertFalse(dial.hidSettings.getValue(joyCon.id).gyro.enabled)
        assertEquals(OutputAction.Q36MotionDial(listOf(69), listOf(70)), dial.activeProfile.rules.single().action)

        val ordinaryWheel = reopened.copy(kind = ActionKind.WHEEL).saveTo(saved)
        assertEquals(OutputAction.OpenMenu(wheel.id), ordinaryWheel.activeProfile.rules.single().action)
        assertFalse(ordinaryWheel.hidSettings.getValue(joyCon.id).gyro.enabled)
        assertEquals(0, ordinaryWheel.hidSettings.getValue(joyCon.id).gyro.wheelButtonCode)
    }

    @Test
    fun ordinaryWheelBindingDoesNotEnableGyro() {
        val joyCon = DeviceIdentity("joycon-left", "Nintendo Switch Left Joy-Con", Transport.HID)
        val wheel = ActionMenu("paint-wheel", "画笔工具轮", wheel = true)
        val before = MappingConfig(
            profiles = listOf(Profile("default", "Joy-Con", devices = listOf(joyCon), menus = listOf(wheel))),
        )
        val draft = MappingDraft(
            profileId = "default", packageName = null, deviceId = joyCon.id,
            learnedDevice = joyCon, control = slotKey(4), kind = ActionKind.WHEEL, menuId = wheel.id,
        )

        val saved = draft.saveTo(before)

        assertEquals(OutputAction.OpenMenu(wheel.id), saved.activeProfile.rules.single().action)
        assertTrue(saved.hidSettings.isEmpty())
    }

    @Test
    fun unmappedUsageStartsDraftWithItsDeviceAndAppScope() {
        val record = InputUsageAggregate(
            day = java.time.LocalDate.now().toString(), hour = 14, deviceId = device.id, deviceName = device.name,
            controlId = "opaque-control-id", control = "未命名按键", kind = "PRESS",
            packageName = "example.paint", profileId = "default", planId = "default",
            count = 12, mappedCount = 0,
        )

        val draft = MappingDraft.forUnmappedInput(record)

        assertEquals(record.profileId, draft.profileId)
        assertEquals(record.deviceId, draft.deviceId)
        assertEquals(record.packageName, draft.packageName)
        assertNull(draft.control)
        assertEquals("请先录入触发键。", draft.issue())
    }

    @Test
    fun hidSelectionUsesOverrideAndRetainsDraftAndSourceThroughSave() {
        val hid = DeviceIdentity("pad", "Keyboard", Transport.HID)
        val action = AppShortcut("pan", "平移", "画布", listOf(KeyEvent.KEYCODE_SPACE), KeyMode.HOLD)
        val app = PresetApp("paint", "Paint", emptyList(), "绘图", listOf("example.paint"), 3,
            listOf(action), emptyList(), emptyList(), "")
        val keys = listOf(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_SPACE)
        val before = config.copy(shortcutOverrides = mapOf(app.id to mapOf(action.id to keys)))
        val draft = MappingDraft("default", "example.paint", learnedDevice = hid, deviceId = hid.id,
            control = InputControl.Key(KeyEvent.KEYCODE_F1), macro = listOf(DraftStep.Wait("20")))
        val selected = MappingDraft.withAction(draft, app.stroke(action, before))
        assertEquals(draft.macro, selected.macro)
        val after = selected.saveTo(before)
        ConfigValidation.validate(after)
        val saved = after.activeProfile.rules.single()
        assertEquals(draft.trigger, saved.trigger)
        assertEquals(draft.packageName, saved.packageName)
        val restored = MappingDraft.from("default", saved)
        assertEquals(keys, restored.keys)
        assertEquals(KeyMode.HOLD, restored.keyMode)
        assertEquals(ShortcutSource(app.id, action.id, app.version, action.name), restored.source)
    }

    @Test
    fun sourceSurvivesModeAndMacroEditsUntilKeysChange() {
        val draft = MappingDraft.from("default", rule)
        assertEquals(positive, draft.editKeys(positive.keys).action())
        assertEquals(positive.copy(mode = KeyMode.HOLD), draft.copy(keyMode = KeyMode.HOLD).action())
        assertNull(draft.editKeys(negative.keys).source)
        val step = MacroStep.Keys(positive.keys, positive.source)
        val macro = OutputAction.Macro(listOf(step, MacroStep.Wait(80)))
        val edited = MappingDraft.withAction(draft, macro)
        assertEquals(macro, edited.action())
        val keys = edited.macro.first() as DraftStep.Keys
        assertEquals(keys, keys.editKeys(keys.keys))
        assertNull(keys.editKeys(negative.keys).source)
        assertEquals("放大 · =", positive.label())
    }

    @Test
    fun saveAllowsSingleKeyThatIsAlsoUsedAsACombinationPrefix() {
        val hid = DeviceIdentity("keyboard", "Keyboard", Transport.HID)
        val before = MappingConfig(profiles = listOf(Profile("default", "键盘", devices = listOf(hid))))
        val prefix = InputControl.Key(KeyEvent.KEYCODE_SPACE)
        val combo = MappingDraft(
            profileId = "default", packageName = null, id = "combo", deviceId = hid.id,
            control = InputControl.Key(KeyEvent.KEYCODE_A), prefix = prefix,
            keys = listOf(KeyEvent.KEYCODE_B), keyMode = KeyMode.TAP,
        ).saveTo(before)

        val saved = MappingDraft(
            profileId = "default", packageName = null, id = "single", deviceId = hid.id,
            control = prefix, keys = listOf(KeyEvent.KEYCODE_SPACE), keyMode = KeyMode.TAP,
        ).saveTo(combo)

        ConfigValidation.validate(saved)
        assertEquals(2, saved.activeProfile.rules.size)
    }

    @Test
    fun pairRoundTripsAndReversesWithinSameScopePrefixAndGesture() {
        val other = rule.copy(id = "ccw", preset = origin.copy(layoutId = "second"),
            trigger = trigger.copy(control = InputControl.TourBox(TourBoxControl.KNOB_CCW.code, true)), action = negative)
        val global = other.copy(id = "global", packageName = null)
        val before = config.changeProfile("default") { it.copy(rules = listOf(rule, other, global)) }
        val draft = MappingDraft.from("default", rule).withPair("缩放", negative, positive, before)
        val restored = Json.decodeFromString<MappingDraft>(Json.encodeToString(draft))
        assertEquals(draft, restored.reversePair().reversePair())
        val after = restored.reversePair().saveTo(before)
        ConfigValidation.validate(after)
        assertEquals(listOf(rule.copy(action = negative), other.copy(action = positive), global), after.activeProfile.rules)
        assertNull(restored.editKeys(negative.keys).paired)
        assertThrows(IllegalStateException::class.java) {
            restored.saveTo(before.changeProfile("default") { it.copy(rules = listOf(rule, global)) })
        }
    }

    @Test
    fun newPairFromEitherDirectionUsesTapAndRejectsConcurrentInsertion() {
        val directions = listOf(
            TourBoxControl.KNOB_CCW to TourBoxControl.KNOB_CW,
            TourBoxControl.DIAL_CCW to TourBoxControl.DIAL_CW,
            TourBoxControl.SCROLL_DOWN to TourBoxControl.SCROLL_UP,
        )
        for ((minus, plus) in directions) for (start in listOf(minus, plus)) {
            val draft = MappingDraft("default", null, deviceId = device.id, control = InputControl.TourBox(start.code, true))
                .withPair("缩放", negative.copy(mode = KeyMode.REPEAT), positive.copy(mode = KeyMode.HOLD), config)
            val after = draft.saveTo(config)
            ConfigValidation.validate(after)
            val actions = after.activeProfile.rules.associate { it.trigger.control to it.action }
            assertEquals(mapOf(InputControl.TourBox(minus.code, true) to negative,
                InputControl.TourBox(plus.code, true) to positive), actions)
            val concurrent = config.changeProfile("default") { profile ->
                profile.copy(rules = after.activeProfile.rules.filterNot { it.id == draft.id })
            }
            assertThrows(IllegalStateException::class.java) { draft.saveTo(concurrent) }
        }
    }

    @Test
    fun pairReplacesOppositeRotationEvenWhenFirstStrokeMatches() {
        val opposite = rule.copy(
            id = "ccw",
            trigger = trigger.copy(control = InputControl.TourBox(TourBoxControl.KNOB_CCW.code, true)),
            action = negative,
            sendMode = SendMode.ROTATION,
            extraActions = listOf(positive),
        )
        val before = config.changeProfile("default") { it.copy(rules = listOf(rule, opposite)) }
        val paired = MappingDraft.from("default", rule).withPair("缩放", negative, positive, before)
        val after = paired.saveTo(before)
        ConfigValidation.validate(after)
        assertEquals(opposite.copy(sendMode = SendMode.STANDARD, extraActions = emptyList()),
            after.activeProfile.rules.single { it.id == opposite.id })
    }

    @Test
    fun abRetainsBothSlotsWhileEditingReleaseAndRejectsConflictingBindings() {
        val button = InputControl.TourBox(TourBoxControl.TOP.code)
        val first = MappingDraft("default", null, deviceId = device.id, control = button)
        val draft = MappingDraft.withAction(first, positive.copy(mode = KeyMode.HOLD)).withMode(SendMode.AB)
        assertNotNull(draft.issue())
        val second = MappingDraft.withAction(draft.selectOutput(1), negative)
        val restored = Json.decodeFromString<MappingDraft>(Json.encodeToString(second))
        val saved = restored.saveTo(config)
        ConfigValidation.validate(saved)
        val ab = saved.activeProfile.rules.single()
        assertEquals(SendMode.AB, ab.sendMode)
        assertEquals(listOf(positive, negative), ab.actions)
        assertEquals(ab, MappingDraft.from("default", ab).saveTo(saved).activeProfile.rules.single())
        assertNotNull(second.copy(keyMode = KeyMode.HOLD).issue())
        assertNotNull(second.copy(kind = ActionKind.PASS).issue())
        assertNotNull(second.copy(gesture = TriggerGesture.DOUBLE).issue())
        assertNotNull(second.copy(tourBoxPrefix = InputControl.TourBox(TourBoxControl.SIDE.code)).issue())
        assertNotNull(second.copy(control = trigger.control).issue())
        val conflict = rule.copy(trigger = Trigger(button, gesture = TriggerGesture.DOUBLE))
        val before = config.changeProfile("default") { it.copy(rules = listOf(conflict)) }
        assertThrows(IllegalStateException::class.java) { second.saveTo(before) }
        assertNotNull(MappingDraft.from("default", conflict).issue(saved))
    }

    @Test
    fun hidRotationPreservesHoldRepeatAndOrderAndReleaseSavesOnlyFirstTap() {
        val hid = DeviceIdentity("pad", "Keyboard", Transport.HID)
        val first = MappingDraft("default", null, deviceId = hid.id, learnedDevice = hid,
            control = InputControl.Key(KeyEvent.KEYCODE_F1))
        val hold = positive.copy(mode = KeyMode.HOLD)
        val repeat = negative.copy(mode = KeyMode.REPEAT)
        val rotation = MappingDraft.withAction(first, hold).withMode(SendMode.ROTATION)
        assertNotNull(rotation.copy(otherOutputs = emptyList()).issue())
        val second = MappingDraft.withAction(rotation.selectOutput(1), repeat)
        val saved = second.saveTo(config)
        ConfigValidation.validate(saved)
        val result = saved.activeProfile.rules.single()
        assertEquals(listOf(hold, repeat), result.actions)
        val restored = MappingDraft.from("default", result)
        assertEquals(repeat, restored.selectOutput(1).action())
        val reversed = restored.selectOutput(1, restored.outputs.reversed())
        assertEquals(listOf(repeat, hold), reversed.saveTo(saved).activeProfile.rules.single().actions)
        val release = second.withMode(SendMode.RELEASE)
        assertNotNull(release.copy(gesture = TriggerGesture.LONG_PRESS).issue())
        assertNotNull(release.copy(keyMode = KeyMode.REPEAT).issue())
        assertEquals(listOf(positive), release.saveTo(config).activeProfile.rules.single().actions)
        assertEquals(listOf(hold), second.withMode(SendMode.STANDARD).saveTo(config).activeProfile.rules.single().actions)
    }

    @Test
    fun newKeyMappingsDefaultToKeyboardWhileLegacyActionsKeepTheirModes() {
        val hid = DeviceIdentity("pad", "Keyboard", Transport.HID)
        val draft = MappingDraft("default", null, deviceId = hid.id, learnedDevice = hid,
            control = InputControl.Key(KeyEvent.KEYCODE_F1), keys = listOf(KeyEvent.KEYCODE_SPACE))
        assertEquals(KeyMode.KEYBOARD, draft.keyMode)
        assertEquals(KeyMode.KEYBOARD, DraftOutput().keyMode)
        val freshRotary = MappingDraft("default", null, deviceId = hid.id, learnedDevice = hid,
            control = axisKey(7, positive = true), keys = listOf(KeyEvent.KEYCODE_EQUALS))
        assertEquals(KeyMode.TAP, freshRotary.keyMode)
        assertNull(freshRotary.issue())
        val restoredRotary = Json.decodeFromString<MappingDraft>(
            """{"profileId":"default","packageName":null,"deviceId":"pad","control":{"type":"key","keyCode":${axisKey(7, true).keyCode}},"keys":[70],"kind":"KEYS"}""",
        )
        assertEquals(KeyMode.TAP, restoredRotary.keyMode)
        assertNull(restoredRotary.issue())
        assertNull(draft.issue())
        val saved = draft.saveTo(config)
        ConfigValidation.validate(saved)
        assertEquals(OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_SPACE), KeyMode.KEYBOARD),
            saved.activeProfile.rules.single().action)

        val legacyStroke = Json.decodeFromString<OutputAction>(
            """{"keys":[29],"type":"keys"}""",
        ) as OutputAction.KeyStroke
        assertEquals(KeyMode.TAP, legacyStroke.mode)
        val legacyDraft = Json.decodeFromString<MappingDraft>(
            """{"profileId":"default","packageName":null,"deviceId":"pad","keys":[29],"kind":"KEYS"}""",
        )
        assertEquals(KeyMode.KEYBOARD, legacyDraft.keyMode)

        val legacyConfig = ConfigStore.decode(
            """
            {
              "version": 5,
              "activeProfileId": "default",
              "profiles": [{
                "id": "default", "name": "旧配置",
                "devices": [{"id": "pad", "name": "Keyboard", "transport": "HID"}],
                "rules": [{
                  "id": "legacy", "deviceId": "pad",
                  "trigger": {"control": {"type": "key", "keyCode": 29}},
                  "action": {"type": "keys", "keys": [29]}
                }]
              }]
            }
            """.trimIndent(),
        )
        assertEquals(
            OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_A), KeyMode.TAP),
            legacyConfig.activeProfile.rules.single().action,
        )
    }

    @Test
    fun keyboardModeIsLimitedToStandardPhysicalKeyActions() {
        val hid = DeviceIdentity("pad", "Keyboard", Transport.HID)
        val initial = MappingDraft("default", null, deviceId = hid.id, learnedDevice = hid,
            control = InputControl.Key(KeyEvent.KEYCODE_F1), keys = listOf(KeyEvent.KEYCODE_SPACE))
        assertNull(initial.issue())
        assertNull(initial.copy(gesture = TriggerGesture.LONG_PRESS).issue())

        assertEquals(KeyMode.TAP, initial.withMode(SendMode.AB).keyMode)
        assertEquals(KeyMode.TAP, initial.withMode(SendMode.RELEASE).keyMode)
        val rotation = initial.withMode(SendMode.ROTATION)
        assertEquals(KeyMode.TAP, rotation.keyMode)
        assertNotNull(initial.copy(sendMode = SendMode.ROTATION).issue())
        assertNotNull(initial.copy(sendMode = SendMode.AB).issue())
        assertNotNull(initial.copy(sendMode = SendMode.RELEASE).issue())

        val rotary = initial.copy(control = InputControl.TourBox(TourBoxControl.KNOB_CW.code, true))
        assertNotNull(rotary.issue())

        val keyboardRule = Rule("keyboard", hid.id, Trigger(initial.control!!), action = initial.action())
        val bad = config.copy(profiles = listOf(Profile("default", "绘图", devices = listOf(hid), rules = listOf(
            keyboardRule.copy(sendMode = SendMode.ROTATION, extraActions = listOf(positive.copy(mode = KeyMode.TAP))),
        ))))
        assertThrows(IllegalArgumentException::class.java) { ConfigValidation.validate(bad) }
        val oldHoldRule = keyboardRule.copy(id = "hold", action = positive.copy(mode = KeyMode.HOLD))
        val oldRotation = config.copy(profiles = listOf(Profile("default", "绘图", devices = listOf(hid), rules = listOf(
            oldHoldRule.copy(sendMode = SendMode.ROTATION, extraActions = listOf(negative.copy(mode = KeyMode.REPEAT))),
        ))))
        ConfigValidation.validate(oldRotation)
    }

    @Test
    fun feedbackLabelSurvivesEditingAndBlankInputClearsIt() {
        val original = rule.copy(feedbackLabel = "画布平移")
        val before = config.copy(profiles = listOf(config.activeProfile.copy(
            devices = listOf(device),
            rules = listOf(original),
        )))
        val draft = MappingDraft.from("default", original)

        assertEquals("画布平移", draft.feedbackLabel)
        val saved = draft.copy(feedbackLabel = "  平移画布  ").saveTo(before)
        assertEquals("平移画布", saved.activeProfile.rules.single().feedbackLabel)

        val reopened = MappingDraft.from("default", saved.activeProfile.rules.single())
        val cleared = reopened.copy(feedbackLabel = "   ").saveTo(saved)
        assertNull(cleared.activeProfile.rules.single().feedbackLabel)
    }
}
