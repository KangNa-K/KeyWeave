package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import android.view.KeyEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
import com.knj.keyweave.model.AccentPalette
import com.knj.keyweave.model.AppearanceSettings
import com.knj.keyweave.model.DeviceBattery
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.PhysicalControl
import com.knj.keyweave.model.Rule as MappingRule
import com.knj.keyweave.model.ScopedPlans
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.ThemeMode
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.slotKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class Q36ProDiagramTest {
    @get:Rule val compose = createComposeRule()
    private val device = DeviceIdentity("pad", "ShanWan Q36 Pro", Transport.HID)

    private fun snapshot(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.openFileOutput(name, 0).use {
            image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun onlyExplicitProNamesUseTheStickLayout() {
        for (name in listOf("Q36Pro", "ShanWan Q36 Pro", "Q36ProXKV", "Q36ProXSP", "Q36P")) {
            assertEquals(DeviceDiagram.Q36Pro, device.copy(name = name).padDiagram)
        }
        for (name in listOf("Q36 for KM", "Xbox Wireless Controller", "Q36Plus")) {
            assertNull(device.copy(name = name).padDiagram)
        }
    }

    @Test fun stickDirectionsAndClickUseIndependentCalibrationSlots() {
        val clicks = mutableListOf<Int>()
        compose.setContent {
            KeyWeaveManagementTheme {
                Surface(Modifier.width(420.dp)) {
                    PadDeviceDiagram(DeviceDiagram.Q36Pro, null, emptySet(), emptySet(), { clicks.add(it) })
                }
            }
        }
        snapshot("q36.png")
        val labels = listOf("摇杆上", "摇杆下", "摇杆左", "摇杆右", "A", "B", "X", "Y", "L", "R", "L2", "R2", "−", "+", "L3", "Home")
        for (label in labels) compose.onNodeWithContentDescription(label).performTouchInput { click() }
        compose.runOnIdle { assertEquals((1..16).toList(), clicks) }
    }

    @Test fun mappedKeysDoNotShowBlueMarkers() {
        compose.setContent {
            KeyWeaveManagementTheme {
                Surface(Modifier.width(420.dp)) {
                    PadDeviceDiagram(DeviceDiagram.Q36Pro, null, (1..16).toSet(), emptySet(), {})
                }
            }
        }

        for (slot in 1..16) {
            val label = DeviceDiagram.Q36Pro.displayKey(slot, PadRotation.Normal).label
            val bitmap = compose.onNodeWithContentDescription(label).captureToImage().asAndroidBitmap()
            for (y in 0 until bitmap.height) {
                for (x in 0 until bitmap.width) {
                    assertFalse("Unexpected blue mapping marker on $label",
                        bitmap.getPixel(x, y) == android.graphics.Color.rgb(37, 99, 235))
                }
            }
        }
    }

    @Test fun heldPhysicalKeyChangesTheDeviceDiagramHighlight() {
        val pressed = mutableStateOf(emptySet<Int>())
        compose.setContent {
            KeyWeaveManagementTheme {
                Surface(Modifier.width(420.dp)) {
                    PadDeviceDiagram(DeviceDiagram.Q36Pro, null, emptySet(), pressed.value, {}, enabled = false)
                }
            }
        }

        val before = compose.onNodeWithContentDescription("A").captureToImage().asAndroidBitmap()
        compose.runOnIdle { pressed.value = setOf(5) }
        val after = compose.onNodeWithContentDescription("A").captureToImage().asAndroidBitmap()

        assertFalse(before.sameAs(after))
    }

    @Test fun rotatedDiagramsKeepPhysicalSlotsAndUpdateIcons() {
        val current = mutableStateOf<DeviceDiagram.Pad>(DeviceDiagram.Q36Pro)
        val clicks = mutableListOf<Int>()
        compose.setContent {
            KeyWeaveManagementTheme {
                androidx.compose.foundation.layout.Column {
                    val diagram = current.value
                    PadRotationButton(diagram)
                    PadBindingDiagram(diagram, emptyMap(), 1, emptySet(), (1..16).toSet(),
                        false, true, 480.dp, null, false, clicks::add)
                }
            }
        }
        for (diagram in listOf(DeviceDiagram.Q36Pro, DeviceDiagram.Micro)) {
            compose.runOnIdle { current.value = diagram }
            val button = compose.onNodeWithContentDescription("顺时针旋转${diagram.title}设备图")
            for ((turn, arrow) in listOf("→", "↓", "←", "↑").withIndex()) {
                button.performClick()
                compose.onNodeWithTag("${diagram.key}Label:1").assertIsSelected()
                    .assert(hasContentDescription(arrow, substring = true))
                val bounds = compose.onNodeWithTag("${diagram.key}Device").fetchSemanticsNode().boundsInRoot
                assertEquals(turn % 2 == 0, bounds.height > bounds.width)
                if (turn == 0) snapshot("${diagram.key}-vertical.png")
                for (key in diagram.keys) {
                    val label = diagram.displayKey(key.id, PadRotation.entries[(turn + 1) % 4]).label
                    compose.onNodeWithContentDescription(label).performTouchInput { click() }
                }
                compose.runOnIdle {
                    assertEquals((1..16).toList(), clicks)
                    clicks.clear()
                }
            }
        }
    }

    @Test fun uncalibratedBindingRemainsBrowsableAndEditableWithoutSearch() {
        val rule = MappingRule("back", device.id, Trigger(InputControl.Key(21, 105)),
            action = OutputAction.System(SystemAction.BACK))
        val entries = listOf(RuleRow(rule)).mappingOverviewEntries()
        val selected = mutableStateOf<String?>(null)
        var edited: RuleRow? = null
        compose.setContent {
            MappingOverview(
                entries = entries, devices = mapOf(device.id to device), selectedId = selected.value,
                ready = true, captureReady = true, capturing = false, pad = device,
                onSelect = { selected.value = it }, onCapture = {}, onBinding = { deviceId, trigger, row ->
                    assertEquals(device.id, deviceId)
                    assertEquals(rule.trigger, trigger)
                    edited = row
                },
            )
        }
        compose.onNodeWithContentDescription("搜索映射").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText(device.name).assertDoesNotExist()
        compose.onNodeWithText("全部绑定").performClick()
        compose.onNodeWithText("其他绑定").assertIsDisplayed()
        compose.onNodeWithText(device.name).assertDoesNotExist()
        compose.onNodeWithText(entries.single().title).performClick()
        compose.onNodeWithContentDescription("按下 · 编辑绑定").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(rule, edited?.rule) }
        compose.onNodeWithContentDescription("返回映射总览").performClick()
        compose.onNodeWithContentDescription("搜索映射").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithTag("q36ProDevice").assertIsDisplayed()
    }

    @Test fun pressesDuringEditingDoNotSelectAKeyAfterClosing() {
        val key = InputControl.Key(113, 29)
        val settings = HidSettings(bindings = listOf(PhysicalControl(15, key)))
        val enabled = mutableStateOf(false)
        val press = mutableStateOf<UiHidSignal?>(null)
        val selected = mutableListOf<String?>()
        compose.setContent {
            MappingOverview(
                entries = emptyList(), devices = mapOf(device.id to device), selectedId = null,
                ready = true, captureReady = true, capturing = false, pad = device, settings = settings,
                recentPress = press.value, physicalSelectionEnabled = enabled.value,
                onSelect = { selected.add(it) }, onCapture = {}, onBinding = { _, _, _ -> },
            )
        }
        compose.runOnIdle { press.value = UiHidSignal(device.id, key, true, false, sequence = 1) }
        compose.runOnIdle { enabled.value = true }
        compose.runOnIdle {
            assertTrue(selected.isEmpty())
            press.value = press.value?.copy(sequence = 2)
        }
        compose.runOnIdle { assertEquals(device.padEntry(slotKey(15)).id, selected.single()) }
    }

    @Test fun joyConPhysicalPressOpensItsSideBindingAndKeepsItAfterRelease() {
        val joyCon = DeviceIdentity("joycon", "Nintendo Switch Left Joy-Con", Transport.HID)
        val key = InputControl.Key(KeyEvent.KEYCODE_DPAD_RIGHT, 547)
        val settings = HidSettings(bindings = listOf(PhysicalControl(4, key)))
        val expectedSelection = joyCon.padEntry(slotKey(4)).id
        val selected = mutableStateOf<String?>(null)
        val recentInput = mutableStateOf<UiHidSignal?>(null)
        val recentPress = mutableStateOf<UiHidSignal?>(null)
        compose.setContent {
            KeyWeaveManagementTheme {
                MappingOverview(
                    entries = emptyList(), devices = mapOf(joyCon.id to joyCon), selectedId = selected.value,
                    ready = true, captureReady = true, capturing = false, pad = joyCon,
                    settings = settings, recentInput = recentInput.value, recentPress = recentPress.value,
                    onSelect = { selected.value = it }, onCapture = {}, onBinding = { _, _, _ -> },
                )
            }
        }

        val down = UiHidSignal(joyCon.id, key, down = true, repeat = false, sequence = 1)
        compose.runOnIdle {
            recentInput.value = down
            recentPress.value = down
        }
        compose.onNodeWithContentDescription("返回映射总览").assertIsDisplayed()
        compose.runOnIdle { assertEquals(expectedSelection, selected.value) }

        compose.runOnIdle { recentInput.value = down.copy(down = false, heldKeys = emptySet(), sequence = 2) }
        compose.onNodeWithContentDescription("返回映射总览").assertIsDisplayed()
        compose.runOnIdle { assertEquals(expectedSelection, selected.value) }
    }

    @Test fun calibratedStickClickHighlightsAndOpensItsBinding() {
        val key = InputControl.Key(113, 29)
        val settings = HidSettings(bindings = listOf(PhysicalControl(15, key)))
        val selected = mutableStateOf<String?>(null)
        compose.setContent {
            MappingOverview(
                entries = emptyList(), devices = mapOf(device.id to device), selectedId = selected.value,
                ready = true, captureReady = true, capturing = false, pad = device, settings = settings,
                recentInput = UiHidSignal(device.id, key, down = true, repeat = false),
                onSelect = { selected.value = it }, onCapture = {}, onBinding = { _, _, _ -> },
            )
        }
        snapshot("mapping.png")
        compose.onNodeWithTag("q36ProLabel:15").assertIsSelected().performClick()
        compose.onNodeWithContentDescription("返回映射总览").assertIsDisplayed()
        compose.onNodeWithContentDescription("按下 · 添加绑定").assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun releaseDetailShowsThePhysicalKeyAndOutputAcrossThemes() {
        val q36 = device.copy(name = "Q36 Pro for KM Keyboard")
        val key = slotKey(9)
        val settings = HidSettings(bindings = listOf(PhysicalControl(9, InputControl.Key(KeyEvent.KEYCODE_L, 38))))
        val rule = MappingRule(
            "brush", q36.id, Trigger(key),
            action = OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_B)), sendMode = SendMode.RELEASE,
        )
        val entries = listOf(RuleRow(rule)).mappingOverviewEntries()
        val appearance = mutableStateOf(AppearanceSettings(themeMode = ThemeMode.LIGHT))
        val fontScale = mutableStateOf(1f)
        val selected = mutableStateOf<String?>(entries.single().id)
        val battery = mutableStateOf(DeviceBattery(75, approximate = true))
        var edited: RuleRow? = null
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(1280.dp, 800.dp)) then
                    DeviceConfigurationOverride.FontScale(fontScale.value),
            ) {
                KeyWeaveManagementTheme(appearance.value) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column {
                            MappingWorkbenchToolbar(
                                state = UiState(MappingConfig(), accessibility = AccessibilityStatus.CONNECTED),
                                devices = listOf(WorkbenchChoice(q36.id, q36.name, battery = battery.value)),
                                selectedDevice = q36.id, scopes = emptyList(), selectedScope = null,
                                ready = true, width = 1280f, deviceConnected = true, onModelPicker = {},
                                onDevice = {}, onRemoveDevice = {}, plans = ScopedPlans(q36.id, null),
                                onPlan = {}, onPlanAction = {}, onScope = {}, onRemoveScope = {},
                                onChooseApp = {}, onPause = {}, onAccess = {},
                            )
                            MappingOverview(
                                entries = entries, devices = mapOf(q36.id to q36), selectedId = selected.value,
                                ready = true, captureReady = true, capturing = false, pad = q36,
                                settings = settings, onSelect = { selected.value = it }, onCapture = {},
                                onBinding = { _, _, row -> edited = row },
                            )
                        }
                    }
                }
            }
        }

        val pane = compose.onNodeWithTag("bindingDetailPane")
        val diagram = compose.onNodeWithTag("q36ProDevice")
        val heading = compose.onNodeWithContentDescription("L · 识别为 K9")
        val card = compose.onNodeWithContentDescription("单击 · 编辑绑定")
        fun assertToolbarAlignment(batteryDescription: String) {
            compose.onNode(hasStateDescription("设备已连接，电量 $batteryDescription") and hasClickAction())
                .assertIsDisplayed()
            val name = compose.onNodeWithTag("workbenchDeviceName", useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            for (label in listOf("全局", "默认方案")) {
                val neighbor = compose.onNodeWithText(label, useUnmergedTree = true)
                    .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertEquals(label, name.center.y, neighbor.center.y, 1f)
            }
            for (tag in listOf("workbenchDeviceConnection", "workbenchDeviceExpand")) {
                val part = compose.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
                    .fetchSemanticsNode().boundsInRoot
                assertEquals(tag, name.center.y, part.center.y, 1f)
            }
        }

        assertToolbarAlignment("约 75%")
        heading.assertIsDisplayed()
        compose.onNodeWithText("映射详情已在右侧打开，可直接编辑动作。").assertIsDisplayed()
        compose.onNodeWithText("点击待校准键位，再按一下设备上的对应按键。").assertDoesNotExist()
        compose.onNodeWithText("旋转").assertIsDisplayed()
        compose.onNodeWithText("热度").assertIsDisplayed()
        card.assertIsDisplayed()
        compose.onNodeWithText("编辑", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("抬起发送", useUnmergedTree = true).assertIsDisplayed()
        val labelBounds = compose.onNodeWithTag("q36ProLabel:9").getUnclippedBoundsInRoot()
        assertTrue(labelBounds.bottom - labelBounds.top >= 48.dp)
        compose.onNode(
            hasContentDescription("B") and hasAnyAncestor(hasContentDescription("单击 · 编辑绑定")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        val light = pane.getUnclippedBoundsInRoot()
        assertTrue(light.left > diagram.getUnclippedBoundsInRoot().right)
        assertTrue(light.bottom - light.top < 400.dp)
        val addLongPress = compose.onNodeWithContentDescription("长按 · 添加绑定").assertIsDisplayed()
        assertEquals(16f, (light.bottom - addLongPress.getUnclippedBoundsInRoot().bottom).value, 1f)
        snapshot("workbench-q36-light.png")

        compose.runOnIdle {
            appearance.value = appearance.value.copy(themeMode = ThemeMode.DARK, accentPalette = AccentPalette.TEAL)
            battery.value = DeviceBattery(18, chargeState = DeviceBattery.ChargeState.CHARGING)
        }
        heading.assertIsDisplayed()
        assertToolbarAlignment("18% · 充电中")
        snapshot("workbench-q36-dark-teal.png")

        compose.runOnIdle {
            appearance.value = appearance.value.copy(themeMode = ThemeMode.LIGHT, accentPalette = AccentPalette.PURPLE)
            battery.value = DeviceBattery(9)
            fontScale.value = 1.5f
        }
        heading.assertIsDisplayed()
        assertToolbarAlignment("9%")
        for (label in listOf("旋转", "热度")) {
            val bounds = compose.onNodeWithText(label).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$label should stay on one line at large text", bounds.bottom - bounds.top < 44.dp)
            assertTrue("$label should retain its full width at large text", bounds.right - bounds.left > bounds.bottom - bounds.top)
        }
        snapshot("workbench-q36-large-purple.png")
        card.performClick()
        compose.runOnIdle { assertEquals(rule, edited?.rule) }
    }

    @Test fun selectingUncalibratedButtonStartsDirectCalibration() {
        val requestedSlots = mutableListOf<Int>()
        compose.setContent {
            MappingOverview(
                entries = emptyList(), devices = mapOf(device.id to device), selectedId = null,
                ready = true, captureReady = true, capturing = false, pad = device,
                onSelect = {}, onCapture = {}, onBinding = { _, _, _ -> },
                onCalibratePad = { slot, _ -> requestedSlots.add(slot) },
            )
        }

        compose.onNodeWithText("点击设备键查看或编辑映射。").assertIsDisplayed()
        compose.onNodeWithText("点击待校准键位，再按一下设备上的对应按键。").assertDoesNotExist()
        compose.onNodeWithTag("q36ProLabel:7").performClick()
        compose.onNodeWithText("请按一下设备上的对应按键完成校准。", substring = true).assertIsDisplayed()

        compose.runOnIdle { assertEquals(listOf(7), requestedSlots) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun narrowLargeTextKeepsTheSelectedBindingAccessible() {
        val q36 = device.copy(name = "Q36 Pro for KM Keyboard")
        val key = slotKey(9)
        val settings = HidSettings(bindings = listOf(PhysicalControl(9, InputControl.Key(KeyEvent.KEYCODE_L, 38))))
        val rule = MappingRule(
            "brush", q36.id, Trigger(key), action = OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_B)),
            sendMode = SendMode.RELEASE,
        )
        val entry = listOf(RuleRow(rule)).mappingOverviewEntries().single()
        val selected = mutableStateOf<String?>(null)
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(560.dp, 1000.dp)) then
                    DeviceConfigurationOverride.FontScale(1.5f),
            ) {
                KeyWeaveManagementTheme {
                    Surface(Modifier.fillMaxSize()) {
                        MappingOverview(
                            entries = listOf(entry), devices = mapOf(q36.id to q36), selectedId = selected.value,
                            ready = true, captureReady = true, capturing = false, pad = q36, settings = settings,
                            onSelect = { selected.value = it }, onCapture = {}, onBinding = { _, _, _ -> },
                        )
                    }
                }
            }
        }

        compose.onNodeWithTag("q36ProLabel:9").performScrollTo().assertIsDisplayed().performClick()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val pane = compose.onNodeWithTag("bindingDetailPane").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(root.left.value, pane.left.value, 1f)
        assertTrue(pane.right.value - pane.left.value >= 480f)
        assertTrue(pane.top.value > root.top.value)
        compose.onNodeWithText("映射详情已在底部打开，可直接编辑动作。").assertIsDisplayed()
        compose.onNodeWithContentDescription("L · 识别为 K9").assertIsDisplayed()
        compose.onNodeWithContentDescription("单击 · 编辑绑定").performScrollTo().assertIsDisplayed()
    }
}
