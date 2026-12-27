package com.knj.keyweave.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.AppearanceSettings
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputUsageAggregate
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.MappingPlan
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.ScopedPlans
import com.knj.keyweave.model.Rule as MappingRule
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.UsageAggregate
import com.knj.keyweave.model.UsageLabelMode
import com.knj.keyweave.model.padControls
import com.knj.keyweave.model.usageControlId
import com.knj.keyweave.update.AppUpdateController
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Rule
import org.junit.Test

class UsageHeatPageTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun showsFiltersHeatListAndBindingDetails() = checkUsagePage("绘画快捷键盘")

    @Test
    fun inactivePlanStatisticsKeepTheirDetailsWithoutOfferingAnUnavailableEditor() =
        checkUsagePage("绘画快捷键盘", inactive = true)

    @Test
    fun keepsExistingMappingHistoryVisibleBeforeInputStatisticsExist() =
        checkUsagePage("绘画快捷键盘", mappingHistoryOnly = true)

    @Test
    fun planFilterSeparatesDefaultIdsAndRestoresSelectionAfterEditing() = checkScopedStatistics(false)

    @Test
    fun shortcutOpensCurrentAppAndDeviceWithTheSameDetailsAndEditor() = checkScopedStatistics(true)

    @Test
    fun unmappedInputOffersDeviceAndAppScopedMappingCreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val device = DeviceIdentity("micro", "8BitDo Micro", Transport.HID)
        val control = device.padControls(HidSettings()).getValue(6)
        val profile = Profile(
            "default", "个人", devices = listOf(device),
            scopedPlans = listOf(ScopedPlans(device.id, "com.paint")),
        )
        val state = UiState(
            config = MappingConfig(
                profiles = listOf(profile),
                appearance = AppearanceSettings(usageLabelMode = UsageLabelMode.COUNT),
            ),
            devices = listOf(UiDevice(device)),
        )
        val backend = CalibrationHost(device)
        backend.state.value = state
        val record = InputUsageAggregate(
            day = java.time.LocalDate.now().toString(), hour = 12,
            deviceId = device.id, deviceName = device.name,
            controlId = usageControlId(device.id, control), control = "B", kind = "PRESS",
            packageName = "com.paint", profileId = profile.id, planId = "default",
            count = 9, mappedCount = 2,
        )
        backend.inputUsageRows = listOf(record)
        val created = mutableStateOf<InputUsageAggregate?>(null)
        val scope = MainScope()
        val host = object : UiHost by backend {
            override val updates = AppUpdateController(context, scope)
        }
        try {
            compose.setContent {
                KeyWeaveManagementTheme(state.config.appearance) {
                    androidx.compose.foundation.layout.Column {
                        WorkbenchBackBar("使用热力", true) {}
                        UsageHeatPage(
                            host, state, profile, emptyList(), listOf(device), onEditMapping = {},
                            onCreateMapping = { created.value = it },
                        )
                    }
                }
            }

            compose.onNodeWithText("B · 使用明细").assertIsDisplayed()
            compose.onNodeWithText("com.paint · 默认方案 · 7 次").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("新建映射").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(record, created.value) }
        } finally {
            scope.cancel()
        }
    }

    private fun checkScopedStatistics(shortcut: Boolean) {
        val device = DeviceIdentity("micro", "8BitDo Micro", Transport.HID)
        val controls = device.padControls(HidSettings())
        val keyA = controls.getValue(5)
        val keyB = controls.getValue(6)
        val rule = MappingRule(
            id = "paint-brush",
            deviceId = device.id,
            trigger = Trigger(keyA),
            packageName = "com.paint",
            action = OutputAction.KeyStroke(listOf(29)),
        )
        val profile = Profile(
            "default", "个人", devices = listOf(device), rules = listOf(rule),
            scopedPlans = listOf(
                ScopedPlans(device.id, null, plans = listOf(MappingPlan("default", "通用方案"))),
                ScopedPlans(device.id, rule.packageName, plans = listOf(MappingPlan("default", "绘画方案"))),
            ),
        )
        val state = UiState(
            config = MappingConfig(
                profiles = listOf(profile),
                appearance = AppearanceSettings(usageLabelMode = UsageLabelMode.COUNT),
            ),
            devices = listOf(UiDevice(device)),
        )
        val host = CalibrationHost(device)
        host.state.value = state
        val paint = UsageAggregate(
            day = java.time.LocalDate.now().toString(),
            deviceId = device.id, deviceName = device.name,
            controlId = usageControlId(device.id, keyA), control = "旧名称",
            gesture = "单击", action = "画笔", packageName = rule.packageName,
            profileId = profile.id, planId = "default", successCount = 2, failureCount = 1, ruleId = rule.id,
        )
        host.usageRows = listOf(
            paint,
            paint.copy(gesture = "双击", action = "撤销", ruleId = null, successCount = 1, failureCount = 0),
            paint.copy(controlId = usageControlId(device.id, keyB), action = "保存", ruleId = null,
                successCount = 6, failureCount = 0),
            paint.copy(packageName = null, action = "全局动作", ruleId = null, successCount = 31, failureCount = 0),
        )
        host.inputUsageRows = listOf(
            InputUsageAggregate(
                day = java.time.LocalDate.now().toString(), hour = 12,
                deviceId = device.id, deviceName = device.name,
                controlId = usageControlId(device.id, keyA), control = "A", kind = "PRESS",
                packageName = rule.packageName, profileId = profile.id, planId = "default",
                count = 4, mappedCount = 4,
            ),
            InputUsageAggregate(
                day = java.time.LocalDate.now().toString(), hour = 13,
                deviceId = device.id, deviceName = device.name,
                controlId = usageControlId(device.id, keyB), control = "B", kind = "PRESS",
                packageName = rule.packageName, profileId = profile.id, planId = "default",
                count = 6, mappedCount = 6,
            ),
        )
        val edited = mutableStateOf<UsageAggregate?>(null)
        val edit: (UsageAggregate) -> Unit = { edited.value = it }
        compose.setContent {
            KeyWeaveManagementTheme(state.config.appearance) {
                val pages = rememberSaveableStateHolder()
                if (edited.value == null) pages.SaveableStateProvider("usage") {
                    if (shortcut) {
                        UsageHeatWorkbench(
                            host, state, profile, profile.devices, device.id, rule.packageName,
                            apps = host.apps, onEditMapping = edit,
                        )
                    } else {
                        UsageHeatPage(host, state, profile, host.apps, profile.devices, onEditMapping = edit)
                    }
                }
            }
        }
        compose.onNodeWithText("视图").assertDoesNotExist()
        compose.onNodeWithText("映射效果").assertDoesNotExist()
        if (!shortcut) {
            compose.onNodeWithText("最多 6 次").assertIsDisplayed()
            compose.onNodeWithText("筛选").performClick()
            compose.onNodeWithText("全部方案").performScrollTo().performClick()
            compose.onNodeWithText("8BitDo Micro · 绘画软件 · 绘画方案").performClick()
            compose.onNodeWithText("收起筛选").performClick()
        }
        compose.onNodeWithText("最多 6 次").assertIsDisplayed()
        compose.onNodeWithContentDescription("B").assertIsSelected()
        compose.onNodeWithContentDescription("A").performClick()
        compose.onNodeWithTag("usageHeatRow:${paint.controlId}").assertIsSelected()
        compose.onNodeWithText("触发 4 次 · 失败 1 次").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("画笔 · 3 次").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("双击 · 1 次").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("编辑「画笔」映射").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(paint, edited.value)
            edited.value = null
        }
        compose.onNodeWithText("最多 6 次").assertIsDisplayed()
        compose.onNodeWithContentDescription("A").assertIsSelected()
        compose.onNodeWithText("A · 使用明细").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun rotatedQ36FitsInsideHeatPanel() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("device_diagrams", 0)
        val key = "q36Pro.rotation"
        val previous = prefs.all[key] as? Int
        try {
            prefs.edit().putInt(key, PadRotation.Right.ordinal).apply()
            checkUsagePage("Q36 Pro for KM Keyboard", rotated = true)
        } finally {
            if (previous == null) prefs.edit().remove(key).apply()
            else prefs.edit().putInt(key, previous).apply()
        }
    }

    @Test
    fun microDiagramUsesDifferentColorsForDifferentTriggerCounts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val device = DeviceIdentity("heat-micro", "8BitDo Micro", Transport.HID)
        val controls = device.padControls(HidSettings())
        val lowControl = requireNotNull(controls[5])
        val highControl = requireNotNull(controls[6])
        val rule = MappingRule(
            id = "paint-brush",
            deviceId = device.id,
            trigger = Trigger(lowControl),
            packageName = "com.paint",
            action = OutputAction.KeyStroke(listOf(29)),
        )
        val profile = Profile("default", "默认", devices = listOf(device), rules = listOf(rule))
        val backend = CalibrationHost(device)
        val state = UiState(
            config = MappingConfig(
                profiles = listOf(profile),
                appearance = AppearanceSettings(usageLabelMode = UsageLabelMode.COUNT),
            ),
            devices = listOf(UiDevice(device)),
            devicesLoaded = true,
        )
        backend.state.value = state
        fun aggregate(control: InputControl, count: Long, label: String) = UsageAggregate(
            day = java.time.LocalDate.now().toString(),
            deviceId = device.id,
            deviceName = device.name,
            controlId = usageControlId(device.id, control),
            control = label,
            gesture = "单击",
            action = "画笔",
            packageName = rule.packageName,
            profileId = profile.id,
            planId = "default",
            successCount = count,
            failureCount = 0,
            ruleId = rule.id,
        )
        backend.usageRows = listOf(aggregate(lowControl, 1, "A"), aggregate(highControl, 100, "B"))
        backend.inputUsageRows = listOf(
            InputUsageAggregate(
                day = java.time.LocalDate.now().toString(), hour = 9,
                deviceId = device.id, deviceName = device.name,
                controlId = usageControlId(device.id, lowControl), control = "A", kind = "PRESS",
                packageName = rule.packageName, profileId = profile.id, planId = "default",
                count = 1, mappedCount = 1,
            ),
            InputUsageAggregate(
                day = java.time.LocalDate.now().toString(), hour = 10,
                deviceId = device.id, deviceName = device.name,
                controlId = usageControlId(device.id, highControl), control = "B", kind = "PRESS",
                packageName = rule.packageName, profileId = profile.id, planId = "default",
                count = 100, mappedCount = 100,
            ),
        )
        val scope = MainScope()
        val host = object : UiHost by backend {
            override val updates = AppUpdateController(context, scope)
        }
        try {
            compose.setContent {
                KeyWeaveManagementTheme(backend.state.value.config.appearance) {
                    androidx.compose.foundation.layout.Column {
                        WorkbenchBackBar("使用热力", true) {}
                        UsageHeatPage(host, backend.state.replayCache.first(), profile, emptyList(), listOf(device)) { }
                    }
                }
            }
            compose.onNodeWithText("使用热力").assertIsDisplayed()
            compose.waitForIdle()

            fun centerColor(label: String): Int = compose.onNodeWithContentDescription(label)
                .captureToImage().asAndroidBitmap().let { image -> image.getPixel(image.width / 2, image.height / 2) }

            val lowColor = centerColor("A")
            val highColor = centerColor("B")
            val unusedColor = centerColor("X")
            assertNotEquals("A low-use key must differ from a high-use key", lowColor, highColor)
            assertNotEquals("An unused key must keep its base color", lowColor, unusedColor)
            assertNotEquals("An unused key must keep its base color", highColor, unusedColor)

            compose.onNodeWithContentDescription("A").performClick()
            compose.onNodeWithText("A · 使用明细").performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("X").performClick()
            compose.onNodeWithText("A · 使用明细").assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }

    private fun checkUsagePage(
        name: String,
        rotated: Boolean = false,
        inactive: Boolean = false,
        mappingHistoryOnly: Boolean = false,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val device = DeviceIdentity("heat-device", name, Transport.HID)
        val rule = MappingRule(
            id = "paint-brush",
            deviceId = device.id,
            trigger = Trigger(InputControl.Key(29)),
            packageName = "com.paint",
            action = OutputAction.KeyStroke(listOf(29)),
        )
        val profile = if (inactive) Profile(
            "default", "默认", devices = listOf(device), scopedPlans = listOf(
                ScopedPlans(device.id, rule.packageName, plans = listOf(
                    MappingPlan("default", "当前方案"), MappingPlan("other", "历史方案", listOf(rule)),
                )),
            ),
        ) else Profile("default", "默认", devices = listOf(device), rules = listOf(rule))
        val backend = CalibrationHost(device)
        backend.state.value = UiState(
            config = MappingConfig(
                profiles = listOf(profile),
                appearance = AppearanceSettings(usageLabelMode = UsageLabelMode.COUNT),
            ),
            devices = listOf(UiDevice(device)),
            devicesLoaded = true,
        )
        backend.usageRows = listOf(
            UsageAggregate(
                day = java.time.LocalDate.now().toString(),
                deviceId = device.id,
                deviceName = device.name,
                controlId = usageControlId(device.id, rule.trigger.control),
                control = "按键 A",
                gesture = "单击",
                action = "画笔",
                packageName = rule.packageName,
                profileId = profile.id,
                planId = if (inactive) "other" else "default",
                successCount = 4,
                failureCount = 1,
                ruleId = rule.id,
            ),
        )
        backend.inputUsageRows = if (mappingHistoryOnly) emptyList() else listOf(
            InputUsageAggregate(
                day = java.time.LocalDate.now().toString(), hour = 12,
                deviceId = device.id, deviceName = device.name,
                controlId = usageControlId(device.id, rule.trigger.control), control = "按键 A",
                kind = "PRESS", packageName = rule.packageName, profileId = profile.id,
                planId = if (inactive) "other" else "default", count = 5, mappedCount = 5,
            ),
        )
        val scope = MainScope()
        val host = object : UiHost by backend {
            override val updates = AppUpdateController(context, scope)
        }
        try {
            compose.setContent {
                KeyWeaveManagementTheme(backend.state.value.config.appearance) {
                    androidx.compose.foundation.layout.Column {
                        WorkbenchBackBar("使用热力", true) {}
                        UsageHeatPage(host, backend.state.replayCache.first(), profile, emptyList(), listOf(device)) { }
                    }
                }
            }
            compose.onNodeWithText("使用热力").assertIsDisplayed()
            compose.onNodeWithText("视图").assertDoesNotExist()
            compose.onNodeWithText("映射效果").assertDoesNotExist()
            compose.onNodeWithText("今天").assertIsDisplayed()
            if (mappingHistoryOnly) {
                compose.onNodeWithText("历史映射统计").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("按键 A").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("画笔 · 5 次").performScrollTo().assertIsDisplayed()
                return
            }
            if (rotated) {
                val top = compose.onNodeWithContentDescription("L").fetchSemanticsNode().boundsInRoot
                val bottom = compose.onNodeWithContentDescription("A").fetchSemanticsNode().boundsInRoot
                assertTrue("Both ends must be visible: $top, $bottom", !top.isEmpty && !bottom.isEmpty)
            }
            compose.onNodeWithText("按键 A").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("动作排行").performScrollTo().assertIsDisplayed()
            compose.onAllNodesWithText("编辑「画笔」映射").assertCountEquals(if (inactive) 0 else 1)
        } finally {
            scope.cancel()
        }
    }
}
