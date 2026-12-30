package com.knj.keyweave.model

import com.knj.keyweave.bridge.service.MicroFrames
import com.knj.keyweave.runtime.RuleRouter
import org.junit.Assert.*
import org.junit.Test

class MicroTest {
    private val pad = DeviceIdentity("pad", "8BitDo Micro gamepad", Transport.HID, 0x2dc8)
    private val auto = HidSettings()
    private val a = InputControl.Key(96, 304)
    private val b = InputControl.Key(97, 305)

    private fun rule(id: String, key: InputControl.Key, prefix: InputControl.Key? = null) =
        Rule(id, pad.id, Trigger(key, prefix), action = OutputAction.KeyStroke(listOf(29)))

    private fun legacy(vararg rules: Rule) = MappingConfig(
        version = 4, profiles = listOf(Profile("default", "Keys", listOf(pad), rules.toList())),
    )

    private fun restore(config: MappingConfig) = ConfigStore.decode(ConfigStore.encode(config))

    @Test fun legacyAutoChordsMatchMicroInputsAcrossProfilesPlansAndTakeover() {
        val chord = rule("chord", b, a)
        val group = ScopedPlans(pad.id, null, plans = listOf(
            MappingPlan("default", "Active"), MappingPlan("other", "Other", listOf(chord.copy(id = "other"))),
        ))
        val profile = legacy(chord).activeProfile.copy(scopedPlans = listOf(group))
        val config = legacy().copy(
            profiles = listOf(profile, profile.copy(id = "second")),
            pockRefLink = PockRefLinkSettings(takeover = mapOf(pad.id to a)),
        )
        val restored = restore(config)
        val first = pad.resolveHidKey(auto, a)!!
        val second = pad.resolveHidKey(auto, InputControl.Key(0, b.scanCode))!!
        assertEquals(5, restored.version)
        assertTrue(restored.hidSettings.isEmpty())
        assertEquals(first, restored.pockRefLink.takeover[pad.id])
        assertEquals(List(4) { Trigger(second, first) }, restored.profiles.flatMap { it.allRules }.map { it.trigger })
        val router = RuleRouter().apply { updateProfile(restored.activeProfile) }
        assertTrue(router.down(RuleRouter.Input("pad", first), 1, false, pad.id, "paint").match.consumed)
        assertEquals("chord", router.down(RuleRouter.Input("pad", second), 2, false, pad.id, "paint").match.rule?.id)
        assertEquals(restored, restore(restored))
    }

    @Test fun missingScansUseKnownDefaultsAndPreserveUnknownSignals() {
        val codes = listOf(19, 20, 21, 22, 96, 97, 99, 100, 102, 103, 104, 105, 109, 108, 110)
        val unknown = listOf(InputControl.Key(29), InputControl.Key(30, 999), slotKey(3), axisKey(6, true))
        val keys = codes.map { InputControl.Key(it) } + InputControl.Key(0x2000 + 306) + unknown
        val rules = keys.mapIndexed { index, key -> rule("key$index", key) }
        val restored = restore(legacy(*rules.toTypedArray()).copy(version = 3))
        val expected = pad.padControls(auto).values.toList() + InputControl.Key(0x3000 + 306, 306) + unknown
        assertEquals(expected, restored.activeProfile.rules.map { it.trigger.control })
    }

    @Test fun recordedScanAndUniqueCalibrationTakePriorityOverDefaults() {
        val settings = auto.copy(bindings = listOf(
            PhysicalControl(2, InputControl.Key(96, 307)), PhysicalControl(3, InputControl.Key(0, 305)),
            PhysicalControl(4, InputControl.Key(29, 30)), PhysicalControl(5, InputControl.Key(29, 31)),
        ))
        val ambiguous = InputControl.Key(29)
        val config = legacy(rule("recorded", a.copy(scanCode = 305), InputControl.Key(29)),
            rule("missing", InputControl.Key(96))).copy(hidSettings = mapOf(pad.id to settings))
        assertEquals(listOf(Trigger(slotKey(3), ambiguous), Trigger(slotKey(2))),
            restore(config).activeProfile.rules.map { it.trigger })
        assertThrows(IllegalArgumentException::class.java) {
            config.copy(version = 5).withHidSettings(pad, settings, true)
        }
    }

    @Test fun conflictsKeepExistingRulesAndAllowUnrelatedMigrations() {
        val scanA = pad.resolveHidKey(auto, a)!!
        val scanB = pad.resolveHidKey(auto, b)!!
        val existing = rule("current", scanA.copy(scanCode = 0))
        val chord = rule("combo", InputControl.Key(99), InputControl.Key(101, 304)).copy(packageName = "com.paint")
        val config = legacy(rule("old", a), existing, chord, rule("free", b))
        val restored = restore(config)
        val migratedChord = chord.copy(trigger = chord.trigger.copy(
            control = auto.migrateMicroKey(chord.trigger.control as InputControl.Key)!!,
            prefix = auto.migrateMicroKey(chord.trigger.prefix!!)!!,
        ))
        assertEquals(config.activeProfile.rules.take(2) + migratedChord + rule("free", scanB), restored.activeProfile.rules)
        assertEquals(restored, restore(restored))
        assertThrows(IllegalArgumentException::class.java) {
            restore(legacy(rule("duplicate", a), rule("other", a.copy(scanCode = 305))))
        }
    }

    @Test fun inactivePlanConflictsAndSharedDeviceIdsStayLocalToTheirProfiles() {
        val scan = pad.resolveHidKey(auto, a)!!
        val rules = listOf(rule("old", a), rule("current", scan), rule("other", b))
        val group = ScopedPlans(pad.id, null, plans = listOf(
            MappingPlan("default", "Active"), MappingPlan("other", "Other", rules),
        ))
        val gamepad = legacy().activeProfile.copy(scopedPlans = listOf(group))
        val keyboard = gamepad.copy(id = "keyboard", devices = listOf(pad.copy(productId = 0x9021)))
        val restored = restore(legacy().copy(profiles = listOf(gamepad, keyboard)))
        assertEquals(rules.take(2) + rule("other", pad.resolveHidKey(auto, b)!!), restored.activeProfile.allRules)
        assertEquals(keyboard, restored.profiles.last())
        assertEquals(restored, restore(restored))
    }

    @Test fun autoUpgradeSkipsKeyboardOtherDevicesAndExplicitModes() {
        val config = legacy(rule("button", a))
        for (device in listOf(pad.copy(productId = 0x9021), pad.copy(name = "Other"))) {
            val old = config.copy(profiles = listOf(config.activeProfile.copy(devices = listOf(device))))
            assertEquals(old.copy(version = 5), restore(old))
        }
        for (mode in listOf(HidMode.KEY_CODE, HidMode.SCAN_CODE, HidMode.USB_BUTTONS)) {
            val old = config.copy(hidSettings = mapOf(pad.id to HidSettings(mode)))
            assertEquals(old.copy(version = 5), restore(old))
        }
    }

    @Test fun manualMigrationHonorsOptOutAndRoundTripsDefaultKeys() {
        val config = legacy(rule("combo", b, a.copy(scanCode = 0))).copy(version = 5,
            pockRefLink = PockRefLinkSettings(takeover = mapOf(pad.id to a)))
        val skipped = config.withHidSettings(pad, auto, false)
        assertEquals(config.activeProfile, restore(skipped).activeProfile)
        val migrated = skipped.withHidSettings(pad, auto, true)
        assertEquals(restore(config.copy(version = 4, hidSettings = skipped.hidSettings)), migrated)
        val settings = auto.copy(bindings = listOf(PhysicalControl(5, InputControl.Key(0, 304))))
        val calibrated = migrated.withHidSettings(pad, settings, true)
        assertEquals(slotKey(5), calibrated.activeProfile.rules.single().trigger.prefix)
        assertEquals(slotKey(5), calibrated.pockRefLink.takeover[pad.id])
        val logical = calibrated.withHidSettings(pad, HidSettings(HidMode.KEY_CODE), true)
        assertEquals(Trigger(b, a), logical.activeProfile.rules.single().trigger)
        assertEquals(a, logical.pockRefLink.takeover[pad.id])
    }

    @Test fun modeAndCalibration() {
        val keyboard = pad.copy(name = "8BitDo Micro gamepad Keyboard", productId = 0x9021)
        assertTrue(keyboard.isMicro)
        assertFalse(keyboard.readMicroKeys(auto))
        assertTrue(keyboard.padControls(auto).isEmpty())
        assertFalse(pad.copy(name = "8BitDo Pro 2").isMicro)
        assertTrue(pad.readMicroKeys(auto))
        assertFalse(pad.readMicroKeys(HidSettings(HidMode.KEY_CODE)))
        assertFalse(pad.readMicroKeys(HidSettings(HidMode.USB_BUTTONS)))
        assertEquals(15, pad.padControls(auto).values.distinct().size)
        val signal = InputControl.Key(0, 305)
        val settings = auto.copy(bindings = listOf(PhysicalControl(5, signal)))
        settings.validate()
        assertEquals(settings.resolve(signal), pad.padControls(settings)[5])
        assertNull(pad.padControls(settings)[6])
    }

    @Test fun q36TakeoverDefaultsCoverAllSlotsIncludingL3AndHomeInEachInputMode() {
        val q36 = DeviceIdentity("q36-k", "Q36 Pro for KM Keyboard", Transport.HID)
        for (mode in listOf(HidMode.AUTO, HidMode.KEY_CODE, HidMode.SCAN_CODE)) {
            val settings = HidSettings(mode, q36InputEnabled = true)
            val controls = q36.padControls(settings)
            assertEquals((1..16).toSet(), controls.keys)
            assertEquals(16, controls.values.distinct().size)
            for (slot in 1..16) {
                assertEquals(settings.resolve(requireNotNull(q36ControlForSlot(slot))), controls[slot])
            }
            assertEquals(settings.resolve(InputControl.Key(106, 317)), controls[15])
            assertEquals(settings.resolve(InputControl.Key(110, 316)), controls[16])
        }
    }

    @Test fun q36CalibrationOverridesDefaultL3AndHomeSignalsInEachInputMode() {
        val q36 = DeviceIdentity("q36-k", "Q36 Pro for KM Keyboard", Transport.HID)
        val l3 = InputControl.Key(29, 30)
        val home = InputControl.Key(30, 48)
        for (mode in listOf(HidMode.AUTO, HidMode.KEY_CODE, HidMode.SCAN_CODE)) {
            val settings = HidSettings(mode, q36InputEnabled = true, bindings = listOf(
                PhysicalControl(15, l3), PhysicalControl(16, home),
            ))
            val controls = q36.padControls(settings)
            assertEquals(16, controls.size)
            assertEquals(settings.resolve(l3), controls[15])
            assertEquals(settings.resolve(home), controls[16])
            assertEquals(settings.resolve(requireNotNull(q36ControlForSlot(5))), controls[5])
        }
    }

    @Test fun q36DefaultsSkipSignalsAlreadyAssignedToAnotherCalibratedSlot() {
        val q36 = DeviceIdentity("q36-k", "Q36 Pro for KM Keyboard", Transport.HID)
        val settings = HidSettings(q36InputEnabled = true, bindings = listOf(
            PhysicalControl(5, InputControl.Key(106, 317)),
        ))
        val controls = q36.padControls(settings)
        assertEquals(15, controls.size)
        assertEquals(slotKey(5), controls[5])
        assertFalse(controls.containsKey(15))
        assertEquals(InputControl.Key(110, 316), controls[16])
    }

    @Test fun q36TakeoverCanBeDisabledAndUsbModeKeepsItsOwnControls() {
        val q36 = DeviceIdentity("q36-k", "Q36 Pro for KM Keyboard", Transport.HID)
        assertEquals(16, q36.padControls(auto).size)
        val settings = HidSettings(q36InputEnabled = true, bindings = listOf(
            PhysicalControl(15, InputControl.Key(29, 30)),
        ))
        assertEquals(16, q36.padControls(settings).size)
        assertEquals(mapOf(15 to slotKey(15)), q36.padControls(settings.copy(q36InputEnabled = false)))
        assertTrue(q36.padControls(settings.copy(mode = HidMode.USB_BUTTONS)).isEmpty())
    }

    @Test fun q36TakeoverDefaultsAreLimitedToKModeAndPreserveMicroControls() {
        val settings = HidSettings(q36InputEnabled = true)
        for (name in listOf("ShanWan Q36 Pro", "Q36 Pro XInput", "Q36 Pro for KM Mouse", "Other Keyboard")) {
            val device = DeviceIdentity("other", name, Transport.HID)
            assertTrue(device.padControls(settings).isEmpty())
        }
        assertEquals(pad.padControls(auto), pad.padControls(settings))
    }

    @Test fun physicalDModeReplay() {
        val events = mutableListOf<String>()
        val reader = MicroFrames(events::add)
        for (axis in listOf("0001", "0000")) {
            for (edge in listOf("00000000", "000000ff")) {
                reader.accept("0003 $axis $edge")
                reader.accept("0003 $axis 0000007f")
            }
        }
        for (button in listOf("0130", "0131", "0133", "0134", "0136", "0137", "0138", "0139", "013a", "013b", "013c")) {
            if (button == "0138") reader.accept("0003 000a 000000ff")
            if (button == "0139") reader.accept("0003 0009 000000ff")
            reader.accept("0001 $button 00000001")
            reader.accept("0001 $button 00000000")
        }
        val expected = ((1..14) + 16).flatMap { slot ->
            val scan = pad.padControls(auto).getValue(slot).keyCode.hidScan()
            listOf("MICRO:$scan:1", "MICRO:$scan:0")
        }
        assertEquals(expected, events)
    }

    @Test fun diagonalAndFastReversal() {
        val events = mutableListOf<String>()
        val reader = MicroFrames(events::add)
        reader.accept("0003 0010 ffffffff")
        reader.accept("0003 0011 00000001")
        reader.accept("0003 0010 00000001")
        reader.accept("0003 0010 00000001")
        reader.accept("0003 0011 00000000")
        reader.accept("0003 0010 00000000")
        assertEquals(listOf("546:1", "545:1", "546:0", "547:1", "545:0", "547:0").map { "MICRO:$it" }, events)
    }

    @Test fun repeatAndDroppedReports() {
        val events = mutableListOf<String>()
        val reader = MicroFrames(events::add)
        reader.accept("0001 0130 00000001")
        reader.accept("0001 0130 00000002")
        reader.accept("0001 0130 00000000")
        reader.accept("0000 0003 00000000")
        reader.accept("0001 0131 00000001")
        reader.accept("0000 0000 00000000")
        reader.accept("0001 0132 00000001")
        assertEquals(listOf("MICRO:304:1", "MICRO:304:0", "MICRO:RESET", "MICRO:306:1"), events)
    }
}
