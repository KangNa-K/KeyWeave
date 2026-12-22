package com.knj.keyweave.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Transport
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
internal class FloatingDeviceDiagramButtonTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectedDiagramCanBeShownAndClosedAndRequestsAccessibilityWhenNeeded() {
        val device = DeviceIdentity("floating-q36", "ShanWan Q36 Pro", Transport.HID)
        val profile = Profile("default", "默认方案", devices = listOf(device))
        val state = mutableStateOf(
            UiState(
                config = MappingConfig(profiles = listOf(profile)),
                devices = listOf(UiDevice(device)),
                accessibility = AccessibilityStatus.CONNECTED,
                devicesLoaded = true,
            ),
        )
        val toggledKeys = mutableListOf<String>()
        var accessibilityRequests = 0

        compose.setContent {
            KeyWeaveManagementTheme {
                Surface(Modifier.fillMaxSize()) {
                    DevicesPage(
                        capturing = false,
                        captureDeviceId = null,
                        state = state.value,
                        profile = profile,
                        tourBoxModel = TourBoxDiagramModel.ELITE_PLUS,
                        onTourBoxModelPicker = {},
                        ready = true,
                        onAccess = { accessibilityRequests++ },
                        onDeviceAction = { _, _ -> },
                        onLearn = { _, _ -> },
                        onToggleDeviceDiagram = { diagram, _ ->
                            toggledKeys += diagram.key
                            state.value = state.value.copy(
                                visibleDiagramKey = if (state.value.visibleDiagramKey == diagram.key) null else diagram.key,
                                visibleDiagramDeviceId = if (state.value.visibleDiagramDeviceId == device.id) null else device.id,
                            )
                        },
                        quickStart = {},
                        onConfigureTourBox = {},
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("显示悬浮设备图")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose.onNodeWithContentDescription("关闭悬浮设备图").performScrollTo().assertIsDisplayed()
        assertEquals(listOf(DeviceDiagram.Q36Pro.key), toggledKeys)

        compose.onNodeWithContentDescription("关闭悬浮设备图").performClick()
        compose.onNodeWithContentDescription("显示悬浮设备图").assertIsDisplayed()
        assertEquals(listOf(DeviceDiagram.Q36Pro.key, DeviceDiagram.Q36Pro.key), toggledKeys)

        compose.runOnIdle {
            state.value = state.value.copy(accessibility = AccessibilityStatus.OFF)
        }
        compose.onNodeWithContentDescription("打开无障碍设置以显示悬浮设备图")
            .performScrollTo()
            .performClick()
        compose.runOnIdle { assertEquals(1, accessibilityRequests) }
        assertEquals(2, toggledKeys.size)
    }
}
