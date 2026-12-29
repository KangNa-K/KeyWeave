package com.knj.keyweave.model

import com.knj.keyweave.tourbox.TourBoxHapticSpeed
import com.knj.keyweave.tourbox.TourBoxHapticStrength
import com.knj.keyweave.tourbox.TourBoxWheel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ConfigStoreTest {
    @Test fun deletingHiddenPlanCleansOnlyItsOwnBar() {
        val device = DeviceIdentity("pad", "Pad", Transport.HID)
        val plans = listOf(MappingPlan("default", "One"), MappingPlan("two", "Two"), MappingPlan("three", "Three"))
        val group = ScopedPlans(device.id, "com.paint", "two", plans)
        val bar = PlanBarSettings("com.paint", device.id, true,
            order = listOf("three", "two", "default"), hidden = setOf("two", "three"))
        val other = bar.copy(packageName = "com.other")
        val profile = Profile("default", "Keys", listOf(device), emptyList(),
            scopedPlans = listOf(group, group.copy(packageName = other.packageName)), planBars = listOf(bar, other))
        val updated = profile.selectPlan(group, "default", deleteCurrent = true)
        val restored = ConfigStore.decode(ConfigStore.encode(MappingConfig(profiles = listOf(updated))))
        assertEquals(listOf(bar.copy(order = listOf("three", "default"), hidden = setOf("three")), other),
            restored.activeProfile.planBars)
    }

    @Test fun skipsConnectedDevicesWithoutDisplayablePlans() {
        val first = PlanBarSettings("com.paint", "one", true)
        val second = first.copy(deviceId = "two")
        val plans = listOf(MappingPlan("default", "One"), MappingPlan("two", "Two"))
        val group = ScopedPlans("two", first.packageName, plans = plans)
        val profile = Profile("default", "Keys", emptyList(), emptyList(),
            scopedPlans = listOf(group), planBars = listOf(first, second))
        assertEquals(second, profile.visiblePlanBarFor(first.packageName) { true })
        val hidden = profile.copy(scopedPlans = listOf(group, group.copy(deviceId = "one")),
            planBars = listOf(first.copy(hidden = setOf("default", "two")), second))
        assertEquals(second, hidden.visiblePlanBarFor(first.packageName) { true })
        assertEquals(null, hidden.visiblePlanBarFor(first.packageName) { it.deviceId == "one" })
    }

    @Test fun hoverDefaultsApplyOnlyWhenLinkSettingsAreMissing() {
        assertEquals(true, ConfigStore.decode("{}").pockRefLink.enabled)
        val disabled = MappingConfig(pockRefLink = PockRefLinkSettings(enabled = false))
        assertEquals(disabled, ConfigStore.decode(ConfigStore.encode(disabled)))
    }

    @Test fun unknownFieldsInsideHidSettingsDoNotBlockConfigRestore() {
        val contents = """
            {
              "version": 5,
              "hidSettings": {
                "left": {
                  "mode": "SCAN_CODE",
                  "futureHidSetting": { "enabled": true }
                }
              },
              "futureRootSetting": "ignored"
            }
        """.trimIndent()

        val restored = ConfigStore.decode(contents)

        assertEquals(HidSettings(HidMode.SCAN_CODE), restored.hidSettings.getValue("left"))
    }

    @Test fun backupImportRejectsJsonWithoutConfigProfiles() {
        assertThrows(IllegalArgumentException::class.java) {
            ConfigStore.decodeBackup("{\"unrelated\":true}")
        }
    }

    @Test fun backupImportAcceptsOlderConfigWithProfilesAndUnknownFields() {
        val backup = """
            {
              "version": 1,
              "profiles": [{ "id": "default", "name": "默认方案", "devices": [], "rules": [], "pending": [] }],
              "futureRootSetting": true
            }
        """.trimIndent()

        assertEquals(5, ConfigStore.decodeBackup(backup).version)
    }

    @Test
    fun versionOneConfigsWithoutGestureOrHapticSettingsKeepTheNewDefaults() {
        val oldConfig = """
            {
              "version": 1,
              "paused": false,
              "activeProfileId": "default",
              "profiles": [{ "id": "default", "name": "默认方案", "devices": [], "rules": [], "pending": [] }]
            }
        """.trimIndent()

        val restored = ConfigStore.decode(oldConfig)

        assertEquals(5, restored.version)
        assertEquals(emptyList<ActionMenu>(), restored.activeProfile.menus)
        assertEquals(250L, restored.gestureSettings.doubleClickIntervalMs)
        assertEquals(400L, restored.gestureSettings.longPressThresholdMs)
        assertEquals(
            TourBoxHapticSettingExpected,
            restored.tourBoxHaptics[TourBoxWheel.DIAL],
        )
        assertEquals(ActionFeedbackSettings(), restored.feedbackSettings)
        assertEquals(AppearanceSettings(), restored.appearance)
    }

    @Test fun appearanceSettingsRoundTripAndOldConfigUsesCurrentDefaults() {
        val appearance = AppearanceSettings(
            themeMode = ThemeMode.DARK,
            accentPalette = AccentPalette.PURPLE,
            customAccentArgb = 0xFF4A78D0L,
            heatPalette = HeatPalette.ORANGE,
            heatSensitivity = HeatSensitivity.SENSITIVE,
            usageLabelMode = UsageLabelMode.PERCENTAGE,
            cornerStyle = CornerStyle.SOFT,
            density = UiDensity.COMPACT,
            defaultUsageView = UsageViewMode.MAPPING_EFFECT,
            defaultUsageRange = UsageRange.YEAR_1,
            heatNormalization = HeatNormalization.ALL_HISTORY,
            usageDetailsExpanded = false,
        )
        val config = MappingConfig(appearance = appearance)

        assertEquals(appearance, ConfigStore.decode(ConfigStore.encode(config)).appearance)
        assertEquals(AppearanceSettings(), ConfigStore.decode("{}").appearance)
    }

    @Test fun feedbackSettingsRoundTripWithoutChangingMappingData() {
        val config = MappingConfig(
            feedbackSettings = ActionFeedbackSettings(
                enabled = false,
                showActionName = false,
                showShortcut = true,
                durationMs = 2_400,
                statisticsEnabled = true,
            ),
        )
        val restored = ConfigStore.decode(ConfigStore.encode(config))
        assertEquals(config, restored)
    }

    @Test fun ruleFeedbackLabelRoundTripsAndMissingLabelsRemainUnset() {
        val device = DeviceIdentity("pad", "Keyboard", Transport.HID)
        val rule = Rule(
            "space", device.id, Trigger(InputControl.Key(62)), action = OutputAction.KeyStroke(listOf(62)),
            feedbackLabel = "画布平移",
        )
        val config = MappingConfig(profiles = listOf(Profile(
            "default", "Keys", devices = listOf(device), rules = listOf(rule),
        )))

        assertEquals(rule, ConfigStore.decode(ConfigStore.encode(config)).activeProfile.rules.single())

        val oldRule = rule.copy(feedbackLabel = null)
        val oldConfig = config.copy(profiles = listOf(config.activeProfile.copy(rules = listOf(oldRule))))
        assertEquals(oldRule, ConfigStore.decode(ConfigStore.encode(oldConfig)).activeProfile.rules.single())
    }

    @Test fun menuRoundTripAndValidation() {
        val entry = MenuEntry("entry", "末格", action = OutputAction.System(SystemAction.BACK), slot = 23)
        fun config(vararg items: MenuEntry) = MappingConfig(profiles = listOf(Profile(
            "default", "测试", menus = listOf(ActionMenu("tools", "工具", true, items = items.toList())),
            devices = listOf(DeviceIdentity("device", "键盘", Transport.HID)),
            rules = listOf(Rule("trigger", "device", Trigger(InputControl.Key(29)), action = OutputAction.OpenMenu("tools"))),
        )))
        assertEquals(config(entry), ConfigStore.decode(ConfigStore.encode(config(entry))))
        listOf(entry.copy(slot = 24), entry.copy(action = OutputAction.OpenMenu("tools")),
            entry.copy(action = OutputAction.KeyStroke(listOf(29), KeyMode.REPEAT))).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { ConfigValidation.validate(config(invalid)) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConfigValidation.validate(config(entry, entry.copy(id = "other")))
        }
    }

    @Test fun allSystemActionsRoundTripInBindingsAndMenus() {
        val device = DeviceIdentity("device", "键盘", Transport.HID)
        val binding = Rule(
            "binding", device.id, Trigger(InputControl.Key(29)),
            action = OutputAction.System(SystemAction.LOCK_SCREEN),
        )
        val menu = ActionMenu(
            "system-actions", "系统动作", wheel = false, items = SystemAction.entries.map { action ->
                MenuEntry("action-${action.name}", action.displayName, action = OutputAction.System(action))
            },
        )
        val config = MappingConfig(profiles = listOf(Profile(
            "default", "测试", devices = listOf(device), rules = listOf(binding), menus = listOf(menu),
        )))

        val restored = ConfigStore.decode(ConfigStore.encode(config))

        assertEquals(config, restored)
        assertEquals(SystemAction.entries, restored.activeProfile.menus.single().items.map {
            (it.action as OutputAction.System).action
        })
    }

    private val TourBoxHapticSettingExpected = com.knj.keyweave.tourbox.TourBoxHapticSetting(
        TourBoxHapticStrength.OFF,
        TourBoxHapticSpeed.FAST,
    )
}
