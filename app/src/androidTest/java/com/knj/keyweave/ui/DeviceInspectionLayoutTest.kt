package com.knj.keyweave.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.DeviceBattery
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule as MappingRule
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@OptIn(ExperimentalTestApi::class)
@RunWith(Parameterized::class)
internal class DeviceInspectionLayoutTest(
    private val name: String,
    private val viewportWidth: Int,
    private val viewportHeight: Int,
    private val fontScale: Float,
    private val rotation: PadRotation,
    private val customRatio: Float?,
    private val pad: DeviceDiagram.Pad?,
) {
    @get:Rule val compose = createComposeRule()
    private val viewport get() = DpSize(viewportWidth.dp, viewportHeight.dp)

    @Test fun diagramFitsBetweenHeadingAndDescriptionAndReceivesTouch() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("device_diagrams", 0)
        val rotationKey = pad?.let { "${it.key}.rotation" }
        val previousRotation = rotationKey?.let { preferences.all[it] as? Int }
        val device = DeviceIdentity("inspection-pad", pad?.title ?: "HID 键盘", Transport.HID)
        val profile = Profile("default", "默认方案", devices = listOf(device))
        val template = customRatio?.let {
            CustomDeviceTemplate("inspection-custom", "自定义设备", width = it, height = 1f,
                boundDeviceIds = listOf(device.id))
        }
        val config = MappingConfig(profiles = listOf(profile), customDevices = listOfNotNull(template))
        val state = UiState(config, devices = listOf(UiDevice(device)), devicesLoaded = true,
            accessibility = AccessibilityStatus.CONNECTED, keyboardReady = true,
            deviceBatteries = mapOf(device.id to DeviceBattery(64, DeviceBattery.ChargeState.CHARGING)),
            hidSignal = if (pad == null) UiHidSignal(device.id, InputControl.Key(29, 30), true, false) else null)
        var learnRequests = 0
        try {
            if (rotationKey != null) preferences.edit().putInt(rotationKey, rotation.ordinal).commit()
            compose.setContent {
                DeviceConfigurationOverride(
                    DeviceConfigurationOverride.ForcedSize(viewport) then
                        DeviceConfigurationOverride.FontScale(fontScale),
                ) {
                    KeyWeaveManagementTheme {
                        Surface(Modifier.fillMaxSize().testTag("inspectionPage"),
                            color = MaterialTheme.colorScheme.background) {
                            Column {
                                Text("设备与连接", Modifier.padding(24.dp),
                                    style = MaterialTheme.typography.titleLarge)
                                DevicesPage(
                                    capturing = false, captureDeviceId = null, state = state, profile = profile,
                                    tourBoxModel = TourBoxDiagramModel.ELITE_PLUS, onTourBoxModelPicker = {},
                                    ready = true, onAccess = {}, onDeviceAction = { _, _ -> },
                                    onLearn = { _, _ -> learnRequests++ },
                                    customDevices = config.customDevices,
                                    quickStart = {
                                        QuickStart(state, profile, emptyList(), null, null, true,
                                            {}, {}, {}, {}, {})
                                    },
                                    onConfigureTourBox = {},
                                )
                            }
                        }
                    }
                }
            }
            val diagram = compose.onNodeWithTag("inspectionDiagram")
            val descriptionLabel = if (pad == null) device.transport.label() else "当前设备的按键位置"
            val descriptionNode = compose.onNodeWithText("${device.name} · $descriptionLabel")
            if (viewport.width < 840.dp) descriptionNode.performScrollTo()
            val bounds = diagram.assertIsDisplayed().getUnclippedBoundsInRoot()
            val title = if (pad == null) "普通 HID 设备" else "设备图"
            val heading = compose.onAllNodesWithText(title)[0].assertIsDisplayed().getUnclippedBoundsInRoot()
            val description = descriptionNode.assertIsDisplayed().getUnclippedBoundsInRoot()
            val page = compose.onNodeWithTag("inspectionPage").getUnclippedBoundsInRoot()
            val width = bounds.right - bounds.left
            val height = bounds.bottom - bounds.top
            if (pad != null) {
                val expectedRatio = customRatio ?: rotation.ratio(legendViewport)
                assertEquals(expectedRatio, width / height, .01f)
                assertTrue("$name width $width", width <= 421.dp)
            }
            assertTrue("$name height $height", height <= 461.dp)
            assertTrue("$name heading overlaps diagram", heading.bottom <= bounds.top)
            if (name == "q36-short") {
                val picker = compose.onNodeWithText("设备图 · 自动识别").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue("$name diagram picker takes a separate row", picker.bottom <= bounds.top)
            }
            assertTrue("$name description overlaps diagram", bounds.bottom <= description.top)
            assertTrue("$name description outside page", description.bottom <= page.bottom)
            assertEquals((heading.left + page.right - 16.dp).value / 2f,
                (bounds.left + bounds.right).value / 2f, 2f)
            if (pad == null) {
                compose.onNodeWithText("从此设备录入").performScrollTo().assertIsDisplayed().performClick()
                compose.runOnIdle { assertEquals(1, learnRequests) }
            } else if (customRatio == null) {
                for (slot in listOf(5, 16)) {
                    val key = pad.displayKey(slot, rotation)
                    compose.onNodeWithContentDescription(key.label).assertIsDisplayed()
                        .performTouchInput { click() }
                    compose.onNodeWithText("${key.title} · K$slot").assertIsDisplayed()
                }
            }
            context.openFileOutput("inspection-$name.png", 0).use {
                compose.onNodeWithTag("inspectionPage").captureToImage().asAndroidBitmap()
                    .compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            if (name == "q36-normal") {
                compose.onNodeWithTag("deviceBattery/${device.id}").performScrollTo()
                    .assertTextEquals("设备电量 · 64% · 充电中")
                    .assertIsDisplayed()
            }
        } finally {
            if (rotationKey != null) {
                val editor = preferences.edit()
                if (previousRotation == null) editor.remove(rotationKey) else editor.putInt(rotationKey, previousRotation)
                editor.commit()
            }
        }
    }

    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun cases(): List<Array<Any?>> = listOf(
            arrayOf("q36-normal", 1280, 640, 1f, PadRotation.Normal, null, DeviceDiagram.Q36Pro),
            arrayOf("q36-right", 1280, 640, 1f, PadRotation.Right, null, DeviceDiagram.Q36Pro),
            arrayOf("q36-left", 1280, 640, 1f, PadRotation.Left, null, DeviceDiagram.Q36Pro),
            arrayOf("q36-inverted", 1280, 640, 1f, PadRotation.Inverted, null, DeviceDiagram.Q36Pro),
            arrayOf("q36-short", 1280, 360, 1.5f, PadRotation.Right, null, DeviceDiagram.Q36Pro),
            arrayOf("q36-phone", 420, 800, 1f, PadRotation.Right, null, DeviceDiagram.Q36Pro),
            arrayOf("custom-tall", 1280, 640, 1f, PadRotation.Normal, .5f, DeviceDiagram.Q36Pro),
            arrayOf("custom-wide", 1280, 640, 1f, PadRotation.Normal, 4f, DeviceDiagram.Q36Pro),
            arrayOf("micro-right", 1280, 640, 1f, PadRotation.Right, null, DeviceDiagram.Micro),
            arrayOf("generic-short", 1280, 360, 1.5f, PadRotation.Normal, null, null),
        )
    }
}

internal class DeviceConnectionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun joyConDiagramTracksConnectedSidesAndRespectsManualSelection() {
        val left = DeviceIdentity("joycon-left", "Joy-Con (L)", Transport.HID, 0x057E, 0x2006)
        val right = DeviceIdentity("joycon-right", "Joy-Con (R)", Transport.HID, 0x057E, 0x2007)
        val profile = Profile("default", "默认方案", devices = listOf(left, right))
        val state = mutableStateOf(UiState(
            config = MappingConfig(profiles = listOf(profile)),
            devices = listOf(UiDevice(left)),
            devicesLoaded = true,
            accessibility = AccessibilityStatus.CONNECTED,
            keyboardReady = true,
        ))
        var floating: DeviceDiagram? = null
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1000.dp, 800.dp))) {
                KeyWeaveManagementTheme {
                    DevicesPage(
                        capturing = false,
                        captureDeviceId = null,
                        state = state.value,
                        profile = profile,
                        tourBoxModel = TourBoxDiagramModel.ELITE,
                        onTourBoxModelPicker = {},
                        ready = true,
                        onAccess = {},
                        onDeviceAction = { _, _ -> },
                        onLearn = { _, _ -> },
                        onHidDiagram = { device, diagram ->
                            state.value = state.value.copy(config = state.value.config.withHidDiagram(device, diagram))
                        },
                        onToggleDeviceDiagram = { diagram, _ -> floating = diagram },
                        quickStart = {},
                        onConfigureTourBox = {},
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("左 Joy-Con 设备图").assertIsDisplayed()
        compose.onNodeWithText("设备图 · 自动识别").performClick()
        compose.onNodeWithText("左右 Joy-Con").performClick()
        compose.onNodeWithContentDescription("左右 Joy-Con 设备图").assertIsDisplayed()
        compose.onNodeWithContentDescription("显示悬浮设备图").performClick()
        compose.runOnIdle {
            assertEquals(DeviceDiagram.JoyCon.Pair, floating)
            state.value = state.value.copy(devices = listOf(UiDevice(right)))
        }
        compose.onNodeWithContentDescription("右 Joy-Con 设备图").assertIsDisplayed()
        compose.onNodeWithContentDescription("Home").performTouchInput { click() }
        compose.onNodeWithText("Home 主页 · K16").assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(devices = listOf(UiDevice(left), UiDevice(right))) }
        compose.onNodeWithContentDescription("左右 Joy-Con 设备图").assertIsDisplayed()
        compose.onNodeWithText("设备图 · 左右 Joy-Con").performClick()
        compose.onNodeWithText("自动识别").performClick()
        compose.onNodeWithContentDescription("左 Joy-Con 设备图").assertIsDisplayed()
        compose.onNodeWithContentDescription("截图").performTouchInput { click() }
        compose.onNodeWithText("截图 · K26").assertIsDisplayed()
    }

    @Test fun wideDeviceListRequiresConfirmationAndProbeShowsOnlyExpectedAction() = checkDeviceSelection(1100)

    @Test fun narrowDevicePickerRequiresConfirmationAndProbeShowsOnlyExpectedAction() = checkDeviceSelection(390)

    @OptIn(ExperimentalTestApi::class)
    private fun checkDeviceSelection(width: Int) {
        val keyboard = DeviceIdentity("keyboard", "测试键盘", Transport.HID)
        val pending = DeviceIdentity("pending", "待确认键盘", Transport.HID)
        val input = UiLearnedInput(keyboard, InputControl.Key(29, 30))
        val rule = MappingRule("back", keyboard.id, Trigger(input.control), action = OutputAction.System(SystemAction.BACK))
        val profile = Profile("default", "测试", devices = listOf(keyboard), rules = listOf(rule))
        val state = UiState(
            config = MappingConfig(profiles = listOf(profile), activeProfileId = profile.id),
            devices = listOf(UiDevice(keyboard), UiDevice(pending, needsConfirmation = true)),
            devicesLoaded = true, accessibility = AccessibilityStatus.CONNECTED, keyboardReady = true,
            diagnostic = UiDiagnostic(result = "上一次执行失败"),
        )
        var confirmed: DeviceIdentity? = null
        var edited: UiLearnedInput? = null
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 720.dp))) {
                KeyWeaveManagementTheme {
                    DevicesPage(
                        capturing = false, captureDeviceId = null, state = state, profile = profile,
                        tourBoxModel = TourBoxDiagramModel.ELITE, onTourBoxModelPicker = {},
                        ready = true, onAccess = {}, onDeviceAction = { _, _ -> },
                        onLearn = { device, confirm ->
                            assertTrue(confirm)
                            confirmed = device
                        },
                        quickStart = {
                            QuickStart(state, profile, listOf(WorkbenchChoice(null, "全局")), null, input,
                                true, {}, {}, { edited = it }, {}, {})
                        },
                        onConfigureTourBox = {},
                    )
                }
            }
        }
        val picker = compose.onNodeWithTag("inspectionDevicePicker")
        if (width < 840) {
            compose.onNodeWithTag("inspectionDevice/pending").assertDoesNotExist()
            picker.assertIsDisplayed().assertTextContains("待确认 · 1").performClick()
        } else {
            picker.assertDoesNotExist()
        }
        compose.onNodeWithText("已连接 · 1").assertExists()
        compose.onNodeWithTag("inspectionDevice/pending").performScrollTo().performClick()
        if (width < 840) {
            picker.assertTextContains(pending.name)
            compose.onNodeWithTag("inspectionDevice/pending").assertDoesNotExist()
        }
        compose.onNodeWithText("从此设备录入").assertDoesNotExist()
        compose.onNodeWithText("确认设备").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(pending, confirmed) }
        compose.onNodeWithText("预计动作").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("返回 · 全局", substring = true).assertIsDisplayed()
        compose.onNodeWithText("执行结果").assertDoesNotExist()
        compose.onNodeWithText("上一次执行失败").assertDoesNotExist()
        compose.onNodeWithText("配置此键").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(input, edited) }
    }
}
