package com.knj.keyweave.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidDiagram
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Transport
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class SelectedHidDiagramTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyConnectedDeviceCanSelectAndResetItsDiagram() = checkDiagramSelection(DpSize(420.dp, 800.dp))

    @Test fun wideLayoutKeepsTheSelectedDevicePickerAccessible() = checkDiagramSelection(DpSize(1280.dp, 800.dp))

    private fun checkDiagramSelection(viewport: DpSize) {
        val device = DeviceIdentity("only-hid", "Xbox Wireless Controller", Transport.HID)
        val profile = Profile("default", "Test", devices = listOf(device))
        val config = mutableStateOf(MappingConfig(profiles = listOf(profile)))
        var writes = 0
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(viewport)) {
                KeyWeaveManagementTheme {
                    Surface(Modifier.fillMaxSize()) {
                        DevicesPage(
                            capturing = false, captureDeviceId = null,
                            state = UiState(config.value, devices = listOf(UiDevice(device)), devicesLoaded = true),
                            profile = profile, tourBoxModel = TourBoxDiagramModel.ELITE_PLUS,
                            onTourBoxModelPicker = {}, ready = true, onAccess = {},
                            onDeviceAction = { _, _ -> }, onLearn = { _, _ -> },
                            onHidDiagram = { selectedDevice, diagram ->
                                assertEquals(device, selectedDevice)
                                val diagrams = config.value.hidDiagrams.toMutableMap()
                                if (diagram == null) diagrams.remove(device.id) else diagrams[device.id] = diagram
                                config.value = config.value.copy(hidDiagrams = diagrams)
                                writes++
                            },
                            quickStart = {}, onConfigureTourBox = {},
                        )
                    }
                }
            }
        }
        openDiagramPicker("设备图 · 自动识别")
        compose.onNodeWithText("Q36 Pro").performClick()
        compose.runOnIdle {
            assertEquals(mapOf(device.id to HidDiagram.Q36_PRO), config.value.hidDiagrams)
            assertEquals(1, writes)
        }
        openDiagramPicker("设备图 · Q36 Pro")
        compose.onNodeWithText("自动识别").performClick()
        compose.runOnIdle {
            assertEquals(emptyMap<String, HidDiagram>(), config.value.hidDiagrams)
            assertEquals(2, writes)
        }
        var previous = "自动识别"
        for (diagram in listOf(
            HidDiagram.JOY_CON_LEFT, HidDiagram.JOY_CON_RIGHT, HidDiagram.JOY_CON_PAIR,
            HidDiagram.JOY_CON_2_LEFT, HidDiagram.JOY_CON_2_RIGHT, HidDiagram.JOY_CON_2_PAIR,
        )) {
            openDiagramPicker("设备图 · $previous")
            compose.onNodeWithText(diagram.label).performScrollTo().performClick()
            compose.onNodeWithContentDescription("${diagram.label} 设备图").assertIsDisplayed()
            compose.runOnIdle { assertEquals(diagram, config.value.hidDiagrams[device.id]) }
            previous = diagram.label
        }
        openDiagramPicker("设备图 · $previous")
        compose.onNodeWithText("自动识别").performClick()
        compose.onNodeWithText("普通 HID 设备").assertIsDisplayed()
    }

    private fun openDiagramPicker(label: String) {
        val picker = hasText(label) and hasAnyAncestor(hasTestTag("inspectionDiagramPicker"))
        if (!compose.onNode(picker).isDisplayed()) {
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(picker)
        }
        compose.onNode(picker).assertIsDisplayed().performClick()
    }
}
