package com.knj.keyweave.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Rule as MappingRule
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.hidScan
import com.knj.keyweave.update.AppUpdateController
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MicroDiagramTest {
    @get:Rule val compose = createComposeRule()

    private fun showMicroWithBoundA(
        recentInput: UiHidSignal? = null,
        onBinding: (String, Trigger, RuleRow?) -> Unit = { _, _, _ -> error("Unexpected binding") },
    ) {
        val device = DeviceIdentity("pad", "8BitDo Micro gamepad", Transport.HID, 0x2dc8, 0x9020)
        val key = requireNotNull(HidSettings().resolve(InputControl.Key(0, 304)))
        val rule = MappingRule("back", device.id, Trigger(key), action = OutputAction.System(SystemAction.BACK))
        val entries = listOf(RuleRow(rule)).mappingOverviewEntries()
        val selected = mutableStateOf<String?>(null)
        compose.setContent {
            MappingOverview(
                entries = entries, devices = mapOf(device.id to device), selectedId = selected.value,
                ready = true, captureReady = true, capturing = false, pad = device,
                recentInput = recentInput,
                onSelect = { id -> selected.value = id },
                onCapture = {}, onBinding = onBinding,
            )
        }
    }

    @Test fun androidGamepadSignalUsesMicroScanCodeForHighlight() {
        val key = InputControl.Key(KeyEvent.KEYCODE_BUTTON_A, 304)
        showMicroWithBoundA(UiHidSignal("pad", key, down = true, repeat = false))
        compose.onNodeWithTag("microLabel:5").assertIsSelected()
        compose.onNodeWithText("最近输入 · A · 扫描码 304").assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun physicalChordOpensRightPaneAndAddsBothKeysToBinding() {
        val device = DeviceIdentity("pad", "8BitDo Micro gamepad", Transport.HID, 0x2dc8, 0x9020)
        val y = InputControl.Key(0, 308)
        val x = InputControl.Key(0, 307)
        val selected = mutableStateOf<String?>(null)
        val recentInput = mutableStateOf<UiHidSignal?>(null)
        val recentPress = mutableStateOf<UiHidSignal?>(null)
        var chosen: Trigger? = null
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1280.dp, 800.dp))) {
                KeyWeaveManagementTheme {
                    MappingOverview(
                        entries = emptyList(), devices = mapOf(device.id to device), selectedId = selected.value,
                        ready = true, captureReady = true, capturing = false, pad = device,
                        recentInput = recentInput.value, recentPress = recentPress.value,
                        onSelect = { selected.value = it }, onCapture = {}, onBinding = { _, trigger, _ ->
                            chosen = trigger
                        },
                    )
                }
            }
        }

        val first = UiHidSignal(device.id, y, down = true, repeat = false, sequence = 1)
        compose.runOnIdle {
            recentInput.value = first
            recentPress.value = first
        }
        compose.onNodeWithTag("microLabel:8").assertIsSelected()
        compose.onNodeWithContentDescription("返回映射总览").assertDoesNotExist()

        val chord = first.copy(key = x, sequence = 2, heldScans = setOf(307, 308), heldKeys = setOf(y, x))
        compose.runOnIdle {
            recentInput.value = chord.copy(down = false, sequence = 3, heldScans = emptySet(), heldKeys = emptySet())
            recentPress.value = chord
        }
        val diagram = compose.onNodeWithTag("microDevice").assertIsDisplayed().getUnclippedBoundsInRoot()
        val detail = compose.onNodeWithContentDescription("Y → X").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Combination detail should open to the right of the device diagram", detail.left > diagram.right)
        compose.onNodeWithContentDescription("按下 · 添加绑定").performClick()
        compose.runOnIdle {
            assertEquals(308, chosen?.prefix?.scanCode)
            assertEquals(307, (chosen?.control as? InputControl.Key)?.scanCode)
        }
    }

    @Test fun sidebarPreviewsBoundKeyAndOpensDetails() {
        showMicroWithBoundA()
        for (slot in 1..16) compose.onNodeWithTag("microLabel:$slot").assertHasClickAction()
        compose.onNodeWithContentDescription("A").assertHasClickAction()
        compose.onNodeWithTag("microLabel:5")
            .assert(hasContentDescription("A，", substring = true))
            .assert(hasContentDescription("返回", substring = true))
            .performScrollTo().performClick()
        compose.onNodeWithContentDescription("返回映射总览").assertIsDisplayed()
        compose.onNodeWithContentDescription("按下 · 编辑绑定").assertIsDisplayed()
        compose.onNodeWithContentDescription("双击 · 添加绑定").performScrollTo().assertIsDisplayed()
    }

    @Test fun sidebarAddsUnboundBAndSkipsUnreportedStar() {
        val scans = mutableListOf<Int?>()
        showMicroWithBoundA { deviceId, trigger, row ->
            assertEquals("pad", deviceId)
            assertNull(row)
            scans.add((trigger.control as InputControl.Key).keyCode.hidScan())
        }
        compose.onNodeWithTag("microLabel:15")
            .assert(hasContentDescription("未上报", substring = true))
            .performScrollTo().performClick()
        compose.runOnIdle { assertEquals(0, scans.size) }
        compose.onNodeWithTag("microLabel:6").assertContentDescriptionEquals("B，未绑定")
            .performScrollTo().performClick()
        compose.onNodeWithContentDescription("B · 识别为 扫描码 305").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, scans.size) }
        compose.onNodeWithContentDescription("按下 · 添加绑定").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(305), scans) }
    }

    @Test fun bindingBrowserFiltersOnlyAvailableEmptyKeysAndSwipesAway() {
        showMicroWithBoundA()
        compose.onNodeWithText("录入按钮").assertDoesNotExist()
        compose.onNodeWithText("全部绑定").performClick()
        compose.onNodeWithText("只看空键").assertIsDisplayed()
        compose.onNodeWithText("14").assertIsDisplayed()
        compose.onNodeWithText("扫描码 304").assertIsDisplayed()
        compose.onNodeWithText("只看空键").performClick()
        compose.onNodeWithText("扫描码 304").assertDoesNotExist()
        compose.onNodeWithText("扫描码 305").performClick()
        compose.onNodeWithContentDescription("B · 识别为 扫描码 305").assertIsDisplayed()
        compose.onNodeWithContentDescription("按下 · 添加绑定").performTouchInput { swipeRight() }
        compose.onNodeWithContentDescription("B · 识别为 扫描码 305").assertDoesNotExist()
        compose.onNodeWithText("全部绑定").performClick()
        compose.onNodeWithText("扫描码 304").assertIsDisplayed().performTouchInput { swipeRight() }
        compose.onNodeWithText("全部绑定").assertIsDisplayed()
        compose.onNodeWithTag("microLabel:6").assertIsNotSelected()
    }

    @Test fun deviceOverviewHidesSearchAndKeepsDiagram() {
        showMicroWithBoundA()
        compose.onNodeWithContentDescription("搜索映射").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithTag("microDevice").assertIsDisplayed()
        compose.onNodeWithTag("microLabel:5")
            .assert(hasContentDescription("返回", substring = true)).assertHasClickAction()
    }

    @Test fun overviewCreatesPhysicalBindingWithoutExistingRules() {
        val device = DeviceIdentity("pad", "8BitDo Micro gamepad", Transport.HID, 0x2dc8, 0x9020)
        val scans = mutableListOf<Int?>()
        val selected = mutableStateOf<String?>(null)
        compose.setContent {
            MappingOverview(
                entries = emptyList(), devices = mapOf(device.id to device), selectedId = selected.value,
                ready = true, captureReady = true, capturing = false, pad = device,
                onSelect = { selected.value = it }, onCapture = {}, onBinding = { _, trigger, _ ->
                    scans.add((trigger.control as InputControl.Key).keyCode.hidScan())
                },
            )
        }
        for (key in listOf("A", "心", "星", "上")) {
            compose.onNodeWithContentDescription(key).performScrollTo().performClick()
            val add = compose.onNodeWithContentDescription("按下 · 添加绑定")
            if (key == "星") add.assertDoesNotExist() else add.performScrollTo().performClick()
        }
        compose.runOnIdle { assertEquals(listOf(304, 316, 544), scans) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun workspaceOpensAndSavesBindingsInRightPane() {
        val device = DeviceIdentity("pad", "8BitDo Micro gamepad", Transport.HID, 0x2dc8, 0x9020)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("mapper_workspace", 0)
        val previous = prefs.getString("recent_device", null)
        val scope = MainScope()
        val backend = CalibrationHost(device)
        backend.state.value = backend.state.value.copy(devicesLoaded = true, accessibility = AccessibilityStatus.CONNECTED)
        val host = object : UiHost by backend {
            override val updates = AppUpdateController(context, scope)
            override suspend fun learnInput(deviceId: String?) =
                UiLearnedInput(device, requireNotNull(HidSettings().resolve(InputControl.Key(0, 305))))
        }
        fun assertRightPane(title: String) {
            compose.onNode(isDialog()).assertDoesNotExist()
            val left = compose.onNodeWithTag("microLabel:5").assertIsDisplayed().getUnclippedBoundsInRoot()
            val heading = if ("扫描码" in title) compose.onNodeWithContentDescription(title)
                else compose.onNodeWithText(title)
            if (!heading.isDisplayed()) heading.performScrollTo()
            val right = heading.assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("Expected $title to the right of the diagram", right.left > left.right)
        }
        try {
            prefs.edit().putString("recent_device", encodeRecentDevice(device)).apply()
            compose.setContent {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1280.dp, 800.dp))) {
                    MapperApp(host, tourBoxLaunchRequest = 0)
                }
            }
            val diagram = compose.onNodeWithTag("microDevice")
            val original = diagram.fetchSemanticsNode().size
            compose.onNodeWithTag("microLabel:5").performClick()
            assertRightPane("A · 识别为 扫描码 304")
            val pane = compose.onNodeWithTag("bindingDetailPane")
            val detail = pane.getUnclippedBoundsInRoot()
            assertEquals(original, diagram.fetchSemanticsNode().size)
            compose.onNodeWithContentDescription("按下 · 添加绑定").performClick()
            assertRightPane("新增绑定")
            val editor = pane.getUnclippedBoundsInRoot()
            assertTrue("Editor should use more height than the short detail", editor.bottom - editor.top > detail.bottom - detail.top)
            compose.onNodeWithText("选择按键").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Ctrl").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Z").performScrollTo().performClick()
            compose.onNodeWithText("应用").performClick()
            compose.onNodeWithTag("bindingDetailPane").performTouchInput {
                swipeRight(startX = width * .12f, endX = width * .85f)
            }
            compose.onNodeWithText("留在此处").performClick()
            assertRightPane("新增绑定")
            compose.onNodeWithContentDescription("打开导航").performClick()
            compose.onNodeWithText("设置与更新").performScrollTo().performClick()
            compose.onNodeWithText("留在此处").performClick()
            assertRightPane("新增绑定")
            compose.onNodeWithTag("microLabel:6").performClick()
            compose.onNodeWithText("留在此处").performClick()
            compose.onNodeWithTag("microLabel:5").assertIsSelected()
            compose.onNodeWithText("保存").performClick()
            assertRightPane("A · 识别为 扫描码 304")
            compose.runOnIdle {
                val rule = backend.state.value.config.activeProfile.rules.single()
                assertEquals(304, (rule.trigger.control as InputControl.Key).scanCode)
                assertEquals(listOf(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_Z), (rule.action as OutputAction.KeyStroke).keys)
            }
            compose.onNodeWithContentDescription("按下 · 编辑绑定").performClick()
            assertRightPane("编辑绑定")
            compose.onNodeWithContentDescription("返回按键设置").performClick()
            compose.onNodeWithContentDescription("返回映射总览").performClick()
            assertEquals(original, diagram.fetchSemanticsNode().size)
            compose.onNodeWithText("全部绑定").performClick()
            assertEquals(original, diagram.fetchSemanticsNode().size)
            compose.onNodeWithText("录入按钮").performClick()
            assertRightPane("B · 识别为 扫描码 305")
            compose.onNodeWithContentDescription("双击 · 添加绑定").performTouchInput { swipeRight() }
            compose.onNodeWithContentDescription("B · 识别为 扫描码 305").assertDoesNotExist()
        } finally {
            prefs.edit().putString("recent_device", previous).apply()
            scope.cancel()
        }
    }

    @Test fun physicalButtons() {
        val clicks = mutableListOf<Int>()
        compose.setContent {
            Surface(Modifier.width(420.dp)) {
                PadDeviceDiagram(DeviceDiagram.Micro, null, setOf(6, 11), setOf(5), { clicks.add(it) })
            }
        }
        for (label in listOf("上", "下", "左", "右", "A", "B", "X", "Y", "L", "R", "L2", "R2", "−", "+", "星", "心")) {
            compose.onNodeWithContentDescription(label).performTouchInput { click() }
        }
        compose.runOnIdle { assertEquals((1..16).toList(), clicks) }
    }
}
