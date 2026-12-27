package com.knj.keyweave.ui

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.*
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

class UsageHeatDeviceCompatibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test fun microHeatSelectionKeepsItsColorAndCountCallout() = checkPad("8BitDo Micro", "micro")
    @Test fun q36HeatSelectionKeepsItsColorAndCountCallout() = checkPad("Q36 Pro for KM Keyboard", "q36Pro")

    @Test fun customWheelAggregatesDirectionsAndKeepsSeparateCallouts() {
        val device = DeviceIdentity("heat-custom", "自定义面板", Transport.HID)
        val wheel = CustomDeviceControl(
            id = "wheel", kind = CustomControlKind.WHEEL, label = "滚轮",
            x = .2f, y = .25f, width = .10f, height = .45f,
            press = InputControl.Key(29), positive = InputControl.Key(30), negative = InputControl.Key(31),
        )
        val knob = CustomDeviceControl(
            id = "knob", kind = CustomControlKind.KNOB, label = "旋钮",
            x = .65f, y = .3f, width = .22f, height = .4f,
            press = InputControl.Key(32), positive = InputControl.Key(33), negative = InputControl.Key(34),
        )
        val template = CustomDeviceTemplate("custom", "自定义面板", controls = listOf(wheel, knob), boundDeviceIds = listOf(device.id))
        val settings = HidSettings()
        fun resolved(signal: InputControl.Key) = requireNotNull(device.resolveCustomSignal(settings, signal))
        val counts = listOf(resolved(wheel.press!!) to 7L, resolved(wheel.positive!!) to 9L,
            resolved(wheel.negative!!) to 10L, resolved(knob.positive!!) to 4L)
        withWorkbench(device, MappingConfig(customDevices = listOf(template)), counts) {
            compose.onNodeWithText("最多 26 次").assertIsDisplayed()
            val before = color("滚轮")
            compose.onNodeWithContentDescription("滚轮 · 向上，9 次").performClick()
            compose.onNodeWithContentDescription("滚轮").assertIsSelected()
            assertEquals(before, color("滚轮"))
            val rowId = usageControlId(device.id, resolved(wheel.negative))
            compose.onNodeWithTag("usageHeatRow:$rowId").performClick()
            compose.onNodeWithContentDescription("滚轮 · 向下，10 次").assertIsSelected()
            assertEquals(before, color("滚轮"))
        }
    }

    private fun checkPad(name: String, diagramKey: String) {
        val device = DeviceIdentity("heat-pad", name, Transport.HID)
        val settings = if (diagramKey == "q36Pro") HidSettings(bindings = listOf(
            PhysicalControl(5, InputControl.Key(29)), PhysicalControl(6, InputControl.Key(30)),
        )) else HidSettings()
        val controls = device.padControls(settings)
        val low = controls.getValue(5)
        val high = controls.getValue(6)
        withWorkbench(device, MappingConfig(hidSettings = mapOf(device.id to settings)), listOf(low to 1L, high to 100L)) {
            val before = color("A")
            assertNotEquals(before, color("B"))
            compose.onNodeWithTag("${diagramKey}Label:5").performClick()
            compose.onNodeWithTag("usageHeatRow:${usageControlId(device.id, low)}").assertIsSelected()
            assertEquals(before, color("A"))
            compose.onNodeWithContentDescription("X").performClick()
            compose.onNodeWithTag("usageHeatRow:${usageControlId(device.id, low)}").assertIsSelected()
        }
    }

    private fun color(label: String): Int {
        val bitmap = compose.onNodeWithContentDescription(label).captureToImage().asAndroidBitmap()
        return bitmap.getPixel(bitmap.width / 2, bitmap.height / 4)
    }

    private fun withWorkbench(device: DeviceIdentity, config: MappingConfig, counts: List<Pair<InputControl, Long>>, check: () -> Unit) {
        val backend = CalibrationHost(device)
        val profile = Profile("heat", "默认", devices = listOf(device))
        val state = UiState(
            config.copy(
                profiles = listOf(profile),
                appearance = config.appearance.copy(usageLabelMode = UsageLabelMode.COUNT),
            ),
            listOf(UiDevice(device)), devicesLoaded = true,
        )
        backend.state.value = state
        backend.usageRows = counts.map { (control, count) ->
            UsageAggregate(java.time.LocalDate.now().toString(), device.id, device.name, usageControlId(device.id, control),
                "旧名称", "按下", "画笔", null, profile.id, null, count, 0)
        }
        val scope = MainScope()
        val host = object : UiHost by backend {
            override val updates = com.knj.keyweave.update.AppUpdateController(
                InstrumentationRegistry.getInstrumentation().targetContext, scope,
            )
        }
        try {
            compose.setContent {
                KeyWeaveManagementTheme(state.config.appearance) {
                    UsageHeatWorkbench(host, state, profile, listOf(device), device.id, null)
                }
            }
            compose.waitForIdle()
            check()
        } finally {
            scope.cancel()
        }
    }
}
