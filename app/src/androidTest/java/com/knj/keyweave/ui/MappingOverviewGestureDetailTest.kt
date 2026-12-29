package com.knj.keyweave.ui

import android.view.KeyEvent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Rule as MappingRule
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.TriggerGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class MappingOverviewGestureDetailTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun ordinaryBindingHidesEmptyGestureSlotsAndAddsDoubleClickExplicitly() {
        val device = DeviceIdentity("pad", "测试键盘", Transport.HID)
        val rule = MappingRule(
            id = "return",
            deviceId = device.id,
            trigger = Trigger(InputControl.Key(KeyEvent.KEYCODE_F1)),
            action = OutputAction.System(SystemAction.BACK),
            feedbackLabel = "返回画布",
        )
        val selected = mutableStateOf<String?>(null)
        var requested: Pair<Trigger, RuleRow?>? = null
        compose.setContent {
            KeyWeaveManagementTheme {
                MappingOverview(
                    entries = listOf(RuleRow(rule)).mappingOverviewEntries(),
                    devices = mapOf(device.id to device),
                    selectedId = selected.value,
                    ready = true,
                    captureReady = false,
                    capturing = false,
                    pad = null,
                    onSelect = { selected.value = it },
                    onCapture = {},
                    onBinding = { deviceId, trigger, row ->
                        assertEquals(device.id, deviceId)
                        requested = trigger to row
                    },
                )
            }
        }

        compose.onNodeWithText("F1").performClick()
        compose.onNodeWithContentDescription("按下 · 编辑绑定").assertIsDisplayed()
        compose.onNodeWithText("返回画布").assertIsDisplayed()
        compose.onNodeWithText("添加双击动作").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("添加长按动作").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(TriggerGesture.DOUBLE, requested?.first?.gesture)
            assertNull(requested?.second)
        }
    }
}
