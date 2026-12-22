package com.knj.keyweave.ui

import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidDiagram
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.PhysicalControl
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule as MappingRule
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.update.AppUpdateController
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HidDiagramSelectionTest {
    @get:Rule val compose = createComposeRule()

    private val k = DeviceIdentity("q36-k", "Q36 Pro for KM Keyboard", Transport.HID, 0x29a9, 0x0402)
    private val v = DeviceIdentity("q36-v", "ShanWan Q36 Pro", Transport.HID)
    private val x = DeviceIdentity("q36-x", "Xbox Wireless Controller", Transport.HID, 0x045e, 0x02fd)

    @Test fun selectXboxDiagramThroughDevicePageThenReloadSwitchModesAndReset() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("mapper_workspace", 0)
        val previousRecent = prefs.getString("recent_device", null)
        val previousRemoved = prefs.getStringSet("removed_device_ids", null)
        val signal = InputControl.Key(29, 30)
        val original = MappingConfig(
            profiles = listOf(Profile("default", "Default", devices = listOf(k, v, x), rules = listOf(
                MappingRule("k-back", k.id, Trigger(signal), action = OutputAction.System(SystemAction.BACK)),
            ))),
            hidSettings = mapOf(k.id to HidSettings(bindings = listOf(PhysicalControl(5, signal)))),
        )
        val backend = CalibrationHost(x)
        backend.state.value = UiState(
            config = original, devices = listOf(UiDevice(x)), devicesLoaded = true,
            accessibility = AccessibilityStatus.CONNECTED, keyboardReady = true,
        )
        val scope = MainScope()
        val host = object : UiHost by backend {
            override val updates = AppUpdateController(context, scope)
        }
        val generation = mutableStateOf(0)
        fun selectedDevice(device: DeviceIdentity) = compose.onNode(
            hasText(device.name) and hasStateDescription("设备已连接"),
        )
        fun openDevices() {
            compose.onNodeWithContentDescription("打开导航").performClick()
            compose.onNodeWithText("设备与连接").performScrollTo().performClick()
        }
        fun showDeviceChoices() {
            if (compose.onAllNodesWithTag("inspectionDevicePicker").fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithTag("inspectionDevicePicker").performScrollTo().performClick()
            }
        }
        fun openDiagramPicker(label: String) {
            val picker = hasText(label) and hasAnyAncestor(hasTestTag("inspectionDiagramPicker"))
            compose.onNode(picker).performScrollTo().assertIsDisplayed().performClick()
        }
        try {
            prefs.edit().remove("removed_device_ids").putString("recent_device", encodeRecentDevice(x)).apply()
            compose.setContent { key(generation.value) { MapperApp(host, tourBoxLaunchRequest = 0) } }

            selectedDevice(x).assertIsDisplayed()
            compose.onNodeWithTag("q36ProDevice").assertDoesNotExist()
            openDevices()
            showDeviceChoices()
            compose.onNodeWithTag("inspectionDevice/${x.id}").assertIsSelected()
            compose.onNodeWithText("已连接 · 1").assertExists()
            compose.onNodeWithText("历史设备 · 2").assertExists()
            compose.onNodeWithTag("inspectionDevice/${k.id}").performScrollTo().performClick()
            compose.onNodeWithText("已离线").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("诊断与校准").assertDoesNotExist()
            showDeviceChoices()
            compose.onNodeWithTag("inspectionDevice/${x.id}").performScrollTo().performClick()
            compose.onNodeWithText("系统已识别").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("诊断与校准").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithText("校准").assertIsDisplayed()
            compose.onNodeWithText("取消").performClick()
            openDiagramPicker("设备图 · 自动识别")
            compose.onNodeWithText("Q36 Pro").performClick()
            selectedDevice(x).assertIsDisplayed()
            compose.onNodeWithTag("q36ProDevice").assertIsDisplayed()
            compose.runOnIdle {
                assertEquals(original.copy(hidDiagrams = mapOf(x.id to HidDiagram.Q36_PRO)), backend.state.value.config)
                assertEquals(1, backend.writes)
                backend.state.value = backend.state.value.copy(
                    config = ConfigStore.decode(ConfigStore.encode(backend.state.value.config)),
                )
                generation.value++
            }
            selectedDevice(x).assertIsDisplayed()
            compose.onNodeWithTag("q36ProDevice").assertIsDisplayed()

            for (device in listOf(v, k, x)) {
                compose.runOnIdle {
                    backend.state.value = backend.state.value.copy(devices = listOf(UiDevice(device)))
                }
                selectedDevice(device).assertIsDisplayed()
                compose.onNodeWithTag("q36ProDevice").assertIsDisplayed()
                compose.runOnIdle {
                    assertEquals(original.profiles, backend.state.value.config.profiles)
                    assertEquals(original.hidSettings, backend.state.value.config.hidSettings)
                    assertEquals(1, backend.writes)
                }
            }

            openDevices()
            openDiagramPicker("设备图 · Q36 Pro")
            compose.onNodeWithText("自动识别").performClick()
            selectedDevice(x).assertIsDisplayed()
            compose.onNodeWithTag("q36ProDevice").assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(original, backend.state.value.config)
                assertEquals(2, backend.writes)
            }
        } finally {
            prefs.edit().putString("recent_device", previousRecent).putStringSet("removed_device_ids", previousRemoved).apply()
            scope.cancel()
        }
    }
}
