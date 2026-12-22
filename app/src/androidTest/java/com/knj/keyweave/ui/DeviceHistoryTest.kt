package com.knj.keyweave.ui

import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import com.knj.keyweave.update.AppUpdateController
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class DeviceHistoryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun swipeRemovesOnlySelectedHistoryUntilReconnect() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("mapper_workspace", 0)
        val previous = prefs.getString("recent_device", null)
        val removed = prefs.getStringSet("removed_device_ids", null)
        val device = DeviceIdentity("old-pad", "Q36 Pro for KM Keyboard", Transport.HID, 1, 2)
        val other = device.copy(id = "other-pad")
        val backend = CalibrationHost(device)
        val scope = MainScope()
        val host = object : UiHost by backend {
            override val updates = AppUpdateController(context, scope)
        }
        fun updateDevices(connected: Boolean) {
            backend.state.value = backend.state.value.copy(
                devicesLoaded = true,
                devices = listOf(UiDevice(device, connected = connected), UiDevice(other, connected = false)),
            )
        }
        val generation = mutableStateOf(0)
        val menuDevice = hasText(device.name) and hasAnyAncestor(isPopup())
        try {
            prefs.edit().remove("removed_device_ids").putString("recent_device", encodeRecentDevice(device)).apply()
            updateDevices(false)
            compose.setContent { key(generation.value) { MapperApp(host, tourBoxLaunchRequest = 0) } }
            compose.onNode(hasStateDescription("设备未连接") and hasText(device.name)).performClick()
            compose.onAllNodes(menuDevice).assertCountEquals(2)[0].performTouchInput { swipeLeft() }
            compose.onNodeWithText("移除").assertIsDisplayed().performClick()
            compose.onNodeWithText("所有设备").assertIsDisplayed()
            assertNull(prefs.getString("recent_device", null))
            assertEquals(setOf(device.id), prefs.getStringSet("removed_device_ids", null))
            compose.runOnIdle { generation.value++ }
            compose.onNodeWithText("所有设备").performClick()
            compose.onAllNodes(menuDevice).assertCountEquals(1)
            compose.runOnIdle { updateDevices(true) }
            compose.onAllNodes(menuDevice).assertCountEquals(2)[0]
                .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CustomActions))
            compose.runOnIdle { updateDevices(false) }
            compose.onAllNodes(menuDevice).assertCountEquals(2)[0]
                .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
        } finally {
            prefs.edit().putString("recent_device", previous).putStringSet("removed_device_ids", removed).apply()
            scope.cancel()
        }
    }
}
