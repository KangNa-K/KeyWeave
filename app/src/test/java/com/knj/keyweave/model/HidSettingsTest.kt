package com.knj.keyweave.model

import com.knj.keyweave.runtime.RuleRouter
import org.junit.Assert.*
import org.junit.Test

class HidSettingsTest {
    private val pad = DeviceIdentity("pad", "Pad", Transport.HID)
    private val a = InputControl.Key(29, 30)
    private val b = InputControl.Key(30, 48)
    private val slots = HidSettings(bindings = listOf(PhysicalControl(1, a), PhysicalControl(2, b)))

    @Test fun q36KModeNamesExposeFirmwareMotionSettings() {
        assertTrue(DeviceIdentity("q36-k", "Q36 Pro for KM Keyboard", Transport.HID).isQ36ProKMode())
        assertFalse(DeviceIdentity("q36-shanwan", "ShanWan Q36 Pro", Transport.HID).isQ36ProKMode())
        assertFalse(DeviceIdentity("q36-x", "ShanWan Q36 Pro XInput", Transport.HID).isQ36ProKMode())
        assertFalse(DeviceIdentity("q36-mouse", "Q36 Pro for KM Mouse", Transport.HID).isQ36ProKMode())
        assertFalse(DeviceIdentity("q36-xbox", "Q36 Pro Xbox Controller", Transport.HID).isQ36ProKMode())
        assertFalse(DeviceIdentity("q36-switch", "Q36 Pro Switch Controller", Transport.HID).isQ36ProKMode())
    }

    @Test fun q36XModeRequiresAnExplicitQ36Identity() {
        assertFalse(DeviceIdentity("ordinary", "Xbox Wireless Controller", Transport.HID, 0x045e, 0x02fd).isQ36ProXMode())
        assertTrue(DeviceIdentity("q36-x", "ShanWan Q36 Pro XInput", Transport.HID).isQ36ProXMode())
        assertTrue(DeviceIdentity("q36-x", "ShanWan Q36 Pro Xbox360Gamepad", Transport.HID, 0x045e, 0x028e).isQ36ProXMode())
        assertFalse(DeviceIdentity("ordinary", "Xbox Wireless Controller", Transport.HID, 0x045e, 0x02fe).isQ36ProXMode())
    }

    @Test fun q36StickMotionUsesRoutingFlagsAndPreservesTheActivationKey() {
        val settings = Q36MotionSettings.fromPayload(byteArrayOf(0x05, 0x00, 0x17, 0x07, 0x0A, 0x00))
        assertFalse(settings.mapsMotionToStick)
        assertFalse(settings.withFlags(0x04).mapsMotionToStick)
        assertTrue(settings.withFlags(0x01).mapsMotionToStick)
        val right = settings.withFlags(0x02)
        assertTrue(right.mapsMotionToStick)
        assertTrue(right.rightJoystick)
        assertFalse(right.leftJoystick)
        assertEquals(0x17, right.mappingTarget)
        assertFalse(Q36MotionSettings.fromPayload(byteArrayOf(5, 0, 0x18, 7, 10, 0)).mapsMotionToStick)
    }

    @Test fun q36InputDefaultsToEnabledForNewAndLegacySettings() {
        assertTrue(HidSettings().q36InputEnabled)
        for (version in listOf(4, 5)) {
            val old = ConfigStore.decode("""{"version":$version,"hidSettings":{"pad":{"mode":"SCAN_CODE"}}}""")
            assertEquals(HidSettings(HidMode.SCAN_CODE), old.hidSettings.getValue(pad.id))
            assertTrue(old.hidSettings.getValue(pad.id).q36InputEnabled)
        }
    }

    @Test fun joyConSleepIsOptInAndPersistsPerDevice() {
        val old = ConfigStore.decode("""{"version":5,"hidSettings":{"left":{"mode":"SCAN_CODE"}}}""")
        assertEquals(JoyConSleepSettings(enabled = false, idleMinutes = 10), old.hidSettings.getValue("left").joyConSleep)
        val left = HidSettings(joyConSleep = JoyConSleepSettings(enabled = true, idleMinutes = 5))
        val right = HidSettings(joyConSleep = JoyConSleepSettings(enabled = true, idleMinutes = 30))
        val updated = old.copy(hidSettings = mapOf("left" to left, "right" to right))
        assertEquals(updated.hidSettings, ConfigStore.decode(ConfigStore.encode(updated)).hidSettings)
        assertThrows(IllegalArgumentException::class.java) {
            HidSettings(joyConSleep = JoyConSleepSettings(enabled = true, idleMinutes = 1)).validate()
        }
    }

    @Test fun joyConRumbleDefaultsForLegacySettingsAndPersistsPerDevice() {
        val old = ConfigStore.decode("""{"version":5,"hidSettings":{"pad":{"mode":"SCAN_CODE"}}}""")
        assertEquals(JoyConRumbleSettings(), old.hidSettings.getValue(pad.id).joyConRumble)
        val legacy = ConfigStore.decode(
            """{"version":5,"hidSettings":{"pad":{"joyConRumble":{"enabled":false,"intensity":"STRONG","durationMs":67}}}}""",
        ).hidSettings.getValue(pad.id).joyConRumble
        assertEquals(JoyConRumbleSettings(false, JoyConRumbleIntensity.STRONG, 67, JoyConRumbleMode.CRISP), legacy)

        val left = DeviceIdentity("joycon-left", "Left Joy-Con", Transport.HID)
        val right = DeviceIdentity("joycon-right", "Right Joy-Con", Transport.HID)
        val leftRumble = JoyConRumbleSettings(
            enabled = true,
            intensity = JoyConRumbleIntensity.LIGHT,
            durationMs = JoyConRumbleSettings.MIN_DURATION_MS,
            mode = JoyConRumbleMode.CUSTOM,
        )
        val rightRumble = JoyConRumbleSettings(
            enabled = false,
            intensity = JoyConRumbleIntensity.STRONG,
            durationMs = JoyConRumbleSettings.MAX_DURATION_MS,
        )
        val config = MappingConfig(hidSettings = mapOf(
            left.id to HidSettings(joyConRumble = leftRumble),
            right.id to HidSettings(joyConRumble = rightRumble),
        ))

        val restored = ConfigStore.decode(ConfigStore.encode(config))
        assertEquals(leftRumble, restored.hidSettings.getValue(left.id).joyConRumble)
        assertEquals(rightRumble, restored.hidSettings.getValue(right.id).joyConRumble)
    }

    @Test fun joyConRumbleDurationValidatesItsSupportedRange() {
        JoyConRumbleSettings(durationMs = JoyConRumbleSettings.MIN_DURATION_MS).validate()
        JoyConRumbleSettings(durationMs = JoyConRumbleSettings.MAX_DURATION_MS).validate()
        assertThrows(IllegalArgumentException::class.java) {
            HidSettings(joyConRumble = JoyConRumbleSettings(durationMs = JoyConRumbleSettings.MIN_DURATION_MS - 1)).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            HidSettings(joyConRumble = JoyConRumbleSettings(durationMs = JoyConRumbleSettings.MAX_DURATION_MS + 1)).validate()
        }
    }

    @Test fun joyConRumbleLeavesAGapBetweenFastRepeats() {
        val custom = JoyConRumbleSettings(durationMs = 80, mode = JoyConRumbleMode.CUSTOM)
        assertEquals(80, custom.pulse(first = true).durationMs)
        assertEquals(30, custom.pulse(first = false, intervalMs = 50).durationMs)
        assertEquals(80, custom.pulse(first = false, intervalMs = 110).durationMs)
        assertEquals(15, custom.copy(durationMs = 15).pulse(first = false, intervalMs = 50).durationMs)
    }

    @Test fun crispRumbleAccentsFirstOutputAndLeavesSpaceAtBothRepeatRates() {
        val durations = listOf(16 to 15, 18 to 15, 20 to 16)
        for ((intensity, duration) in JoyConRumbleIntensity.entries.zip(durations)) {
            val settings = JoyConRumbleSettings(intensity = intensity, durationMs = 80)
            val first = settings.pulse(first = true)
            val tick = settings.pulse(first = false, intervalMs = 50)
            assertEquals(duration.first, first.durationMs)
            assertEquals(duration.second, tick.durationMs)
            assertEquals(first, settings.pulse(first = true, intervalMs = 110))
            assertEquals(tick, settings.pulse(first = false, intervalMs = 110))
            assertTrue(tick.lowAmplitudeCode < first.lowAmplitudeCode)
            assertTrue(tick.highAmplitudeCode < first.highAmplitudeCode)
            assertTrue(tick.systemAmplitude < first.systemAmplitude)
            assertTrue(first.durationMs + JoyConRumbleSettings.MIN_PULSE_GAP_MS < 50)
        }
    }

    @Test fun q36InputToggleRoundTripsWithExistingCalibrationAndMotionSettings() {
        val settings = slots.copy(
            gyro = GyroSettings(enabled = true, wheelButtonCode = 106),
            q36Motion = Q36MotionSettings(
                rawPayload = listOf(5, 0, 23, 7, 10, 0),
                manufacturerName = "ShanWan", firmwareRevision = "1.0",
            ),
        )
        var config = MappingConfig(hidSettings = mapOf(pad.id to settings))
        for (enabled in listOf(false, true)) {
            val updated = settings.copy(q36InputEnabled = enabled)
            config = config.withHidSettings(pad, updated, migrate = false)
            val encoded = ConfigStore.encode(config)
            assertTrue(encoded.contains("\"q36InputEnabled\": $enabled"))
            config = ConfigStore.decode(encoded)
            assertEquals(updated, config.hidSettings.getValue(pad.id))
        }
    }

    @Test fun wheelsKeepDirectionsAcrossCalibrationBackupAndRouting() {
        val keys = (6..8).flatMap { listOf(axisKey(it, false), axisKey(it, true)) }
        assertEquals(6, keys.map { it.keyCode.hidLabel() }.toSet().size)
        val settings = HidSettings(bindings = keys.mapIndexed { i, key -> PhysicalControl(130 + i / 2 * 3 + i % 2, key) })
        settings.validate()
        val rules = keys.mapIndexed { i, key ->
            assertTrue(key.isRotation)
            assertEquals(settings.bindings[i].key(), settings.resolve(key))
            assertEquals(key, HidSettings(HidMode.SCAN_CODE).resolve(key))
            Rule("wheel$i", pad.id, Trigger(key), action = OutputAction.KeyStroke(listOf(29), KeyMode.TAP))
        }
        val profile = Profile("default", "Keys", listOf(pad), rules)
        val config = MappingConfig(profiles = listOf(profile))
        val router = RuleRouter().apply { updateProfile(ConfigStore.decode(ConfigStore.encode(config)).activeProfile) }
        keys.forEachIndexed { i, key ->
            val input = RuleRouter.Input("connection", key)
            assertEquals(rules[i], router.down(input, 1, false, pad.id, "paint").match.rule)
            assertTrue(router.up(input, 1).consumed)
        }
        val migrated = config.withHidSettings(pad, settings, true)
        assertEquals(settings.bindings.map { it.key() }, migrated.activeProfile.rules.map { it.trigger.control })
    }

    @Test fun oldBackupsRemainLogicalUntilMigrated() {
        val old = ConfigStore.decode("""{"version":3}""")
        assertEquals(5, old.version)
        assertTrue(old.hidSettings.isEmpty())
        assertEquals(a, HidSettings().resolve(a))
        assertEquals(a, slots.copy(mode = HidMode.KEY_CODE).resolve(a))
        assertEquals(30, HidSettings().resolve(InputControl.Key(0,30))!!.keyCode.hidScan())
        assertNull(slots.copy(mode = HidMode.USB_BUTTONS).resolve(a))
    }

    @Test fun scanModeDisambiguatesIdenticalKeyCodesAndRetainsPrefix() {
        val settings = HidSettings(HidMode.SCAN_CODE)
        val first = settings.resolve(a)!!
        val second = settings.resolve(a.copy(scanCode = 48))!!
        val rule = Rule("chord", pad.id, Trigger(second, first), action = OutputAction.KeyStroke(listOf(29)))
        val profile = Profile("default", "Keys", listOf(pad), listOf(rule))
        ConfigValidation.validate(MappingConfig(profiles = listOf(profile)))
        val router = RuleRouter().apply { updateProfile(profile) }
        val prefix = RuleRouter.Input("connection", first)
        val trigger = RuleRouter.Input("connection", second)
        assertTrue(router.down(prefix, 1, false, pad.id, "paint").match.consumed)
        assertEquals(rule, router.down(trigger, 2, false, pad.id, "paint").match.rule)
        assertFalse(router.down(trigger, 2, true, pad.id, "paint").fresh)
        assertEquals(2, router.up(prefix, 1).released.size)
    }

    @Test fun calibrationMigratesProfilesInactivePlansAndTakeoverOnce() {
        val rule = Rule("rule", pad.id, Trigger(b, a), action = OutputAction.KeyStroke(listOf(29)))
        val group = ScopedPlans(pad.id, null, plans = listOf(MappingPlan("default", "Active"),
            MappingPlan("other", "Other", listOf(rule.copy(id = "other")))))
        val profile = Profile("default", "Keys", listOf(pad), listOf(rule), scopedPlans = listOf(group))
        val config = MappingConfig(profiles = listOf(profile), pockRefLink = PockRefLinkSettings(takeover = mapOf(pad.id to a)))
        assertEquals(profile, config.withHidSettings(pad, slots, false).activeProfile)
        val saved = ConfigStore.decode(ConfigStore.encode(config.withHidSettings(pad, slots, true)))
        assertEquals(slotKey(1), saved.pockRefLink.takeover[pad.id])
        assertEquals(listOf(Trigger(slotKey(2), slotKey(1)), Trigger(slotKey(2), slotKey(1))),
            saved.activeProfile.allRules.map { it.trigger })
        for (mode in listOf(HidMode.KEY_CODE, HidMode.SCAN_CODE)) {
            val target = slots.copy(mode = mode)
            val migrated = saved.withHidSettings(pad, target, true)
            assertEquals(target.resolve(a), migrated.pockRefLink.takeover[pad.id])
            val expected = Trigger(target.resolve(b)!!, target.resolve(a))
            assertEquals(listOf(expected, expected), migrated.activeProfile.allRules.map { it.trigger })
            assertEquals(saved, migrated.withHidSettings(pad, slots, true))
        }
        assertThrows(IllegalArgumentException::class.java) {
            saved.copy(hidSettings = emptyMap()).withHidSettings(pad, HidSettings(HidMode.KEY_CODE), true)
        }
        val swapped = slots.copy(bindings = listOf(PhysicalControl(1,b), PhysicalControl(2,a)))
        assertEquals(slotKey(1), swapped.resolve(b))
        assertEquals(saved.activeProfile, saved.withHidSettings(pad, swapped, true).activeProfile)
    }

    @Test fun quickPadCalibrationMigratesTheCapturedSignalAndRejectsDuplicates() {
        val q36 = DeviceIdentity("q36", "ShanWan Q36 Pro", Transport.HID)
        val signal = InputControl.Key(113, 29)
        val rule = Rule("q36-back", q36.id, Trigger(signal), action = OutputAction.System(SystemAction.BACK))
        val config = MappingConfig(profiles = listOf(Profile("default", "Keys", listOf(q36), listOf(rule))))

        val calibrated = config.calibratePadControl(q36, 5, signal)

        assertEquals(HidMode.AUTO, calibrated.hidSettings.getValue(q36.id).mode)
        assertEquals(PhysicalControl(5, signal), calibrated.hidSettings.getValue(q36.id).bindings.single())
        assertEquals(slotKey(5), calibrated.activeProfile.rules.single().trigger.control)
        assertThrows(IllegalArgumentException::class.java) {
            calibrated.calibratePadControl(q36, 6, signal)
        }
    }

    @Test fun quickPadCalibrationPreservesScanRulesAcrossProfilesPlansAndTakeover() {
        val settings = HidSettings(HidMode.SCAN_CODE)
        val first = requireNotNull(settings.resolve(a))
        val second = requireNotNull(settings.resolve(b))
        val rule = Rule("scan-rule", pad.id, Trigger(second, first), action = OutputAction.System(SystemAction.BACK))
        val group = ScopedPlans(pad.id, null, plans = listOf(
            MappingPlan("default", "Active"), MappingPlan("other", "Other", listOf(rule.copy(id = "inactive"))),
        ))
        val profile = Profile("default", "Keys", listOf(pad), listOf(rule), scopedPlans = listOf(group))
        val config = MappingConfig(
            profiles = listOf(profile, profile.copy(id = "other", name = "Other")),
            hidSettings = mapOf(pad.id to settings),
            pockRefLink = PockRefLinkSettings(takeover = mapOf(pad.id to second)),
        )

        val calibrated = ConfigStore.decode(ConfigStore.encode(config.calibratePadControl(pad, 5, a)))
        val updatedSettings = calibrated.hidSettings.getValue(pad.id)

        assertEquals(HidMode.SCAN_CODE, updatedSettings.mode)
        assertEquals(config.profiles, calibrated.profiles)
        assertEquals(second, calibrated.pockRefLink.takeover[pad.id])
        assertEquals(first, pad.padControls(updatedSettings)[5])
        assertEquals(second, pad.resolveHidKey(updatedSettings, b))
        val router = RuleRouter().apply { updateProfile(calibrated.activeProfile) }
        router.down(RuleRouter.Input("connection", first), 1, false, pad.id, "paint")
        assertEquals(rule, router.down(RuleRouter.Input("connection", second), 2, false, pad.id, "paint").match.rule)
    }

    @Test fun quickPadCalibrationPreservesKeyCodeModeAndExposesItsDiagramControl() {
        val settings = HidSettings(HidMode.KEY_CODE)
        val rule = Rule("key-rule", pad.id, Trigger(b), action = OutputAction.System(SystemAction.BACK))
        val config = MappingConfig(
            profiles = listOf(Profile("default", "Keys", listOf(pad), listOf(rule))),
            hidSettings = mapOf(pad.id to settings),
        )

        val calibrated = config.calibratePadControl(pad, 5, a)
        val updatedSettings = calibrated.hidSettings.getValue(pad.id)

        assertEquals(HidMode.KEY_CODE, updatedSettings.mode)
        assertEquals(config.profiles, calibrated.profiles)
        assertEquals(a, pad.padControls(updatedSettings)[5])
        assertEquals(b, pad.resolveHidKey(updatedSettings, b))
    }

    @Test fun invalidAndAmbiguousSignalsRejected() {
        for (binding in listOf(PhysicalControl(1,b), PhysicalControl(0,b), PhysicalControl(177,b),
            PhysicalControl(2, a.copy(scanCode = 0)), PhysicalControl(2, b.copy(scanCode = 30)))) {
            assertThrows(IllegalArgumentException::class.java) {
                HidSettings(bindings = listOf(PhysicalControl(1,a),binding)).validate()
            }
        }
    }

    @Test fun gyroConfigurationRoundTripsAndOldConfigUsesDisabledDefaults() {
        val old = ConfigStore.decode("""{"version":3}""")
        assertFalse(HidSettings().gyro.enabled)
        assertTrue(old.hidSettings.isEmpty())
        val gyro = GyroSettings(
            enabled = true, wheelButtonCode = 101, legacyCanvasButtonCode = 102,
            wheelMenuId = "paint-wheel", sensitivity = 1.4f,
            legacyCanvasShortcutsByPackage = mapOf("com.example.paint" to GyroCanvasShortcuts(20, 21, 22, 23)),
        )
        val config = MappingConfig(hidSettings = mapOf(pad.id to HidSettings(gyro = gyro)))
        val encoded = ConfigStore.encode(config)
        assertTrue(encoded.contains("\"canvasButtonCode\""))
        assertTrue(encoded.contains("\"shortcutsByPackage\""))
        assertEquals(gyro, ConfigStore.decode(encoded).hidSettings.getValue(pad.id).gyro)
        gyro.copy(legacyCanvasButtonCode = gyro.wheelButtonCode).validate()
    }

    @Test fun gyroButtonAcceptsPhysicalHidCodes() {
        val joyConButton = 0x2000 + 305
        assertEquals(305, com.knj.keyweave.runtime.gamepadScanCode(joyConButton))
        GyroSettings(wheelButtonCode = joyConButton).validate()
        GyroSettings(wheelButtonCode = slotKey(4).keyCode).validate()
        GyroSettings(wheelButtonCode = 0x3001).validate()
        assertThrows(IllegalArgumentException::class.java) {
            GyroSettings(wheelButtonCode = slotKey(129).keyCode).validate()
        }
    }
}
