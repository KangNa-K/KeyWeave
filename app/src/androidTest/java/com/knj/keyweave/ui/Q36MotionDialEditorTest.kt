package com.knj.keyweave.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Q36MotionAxis
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class Q36MotionDialEditorTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun selectingVerticalAxisUpdatesBothShortcutDirections() {
        val initialDraft = MappingDraft("default", null).copy(kind = ActionKind.Q36_MOTION_DIAL)
        val selectedDraft = mutableStateOf(initialDraft)

        compose.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Q36MotionDialEditor(selectedDraft.value, ready = true) { selectedDraft.value = it }
                }
            }
        }

        compose.onNodeWithText("倾斜方向").assertIsDisplayed()
        compose.onNodeWithText("判定方向").assertDoesNotExist()
        compose.onNodeWithText("向左倾斜").assertIsDisplayed()
        compose.onNodeWithText("向右倾斜").assertIsDisplayed()
        compose.onNodeWithText("上下").performClick()
        compose.onNodeWithText("上下").assertIsSelected()
        compose.onNodeWithText("向上倾斜").assertIsDisplayed()
        compose.onNodeWithText("向下倾斜").assertIsDisplayed()
        compose.runOnIdle { assertEquals(Q36MotionAxis.VERTICAL, selectedDraft.value.axis) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun compactBindingEditorKeepsTiltControlsAndFooterActionsAccessible() {
        val device = DeviceIdentity("q36", "Q36 Pro for KM Keyboard", Transport.HID)
        val rule = com.knj.keyweave.model.Rule(
            "dial", device.id, Trigger(InputControl.Key(KeyEvent.KEYCODE_BUTTON_A, 304)),
            action = OutputAction.Q36MotionDial(listOf(KeyEvent.KEYCODE_MINUS), listOf(KeyEvent.KEYCODE_EQUALS)),
        )
        val draft = mutableStateOf(MappingDraft.from("default", rule).copy(learnedDevice = device))
        val learned = mutableListOf<Boolean>()
        var saved = 0
        var deleted = 0
        var cancelled = 0
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(400.dp, 560.dp))) {
                KeyWeaveManagementTheme {
                    EditorPanel(
                        modifier = Modifier.fillMaxSize(), draft = draft.value, scopeName = "全局",
                        device = device, fallback = null, ready = true,
                        accessibility = AccessibilityStatus.CONNECTED, keyboardReady = true,
                        fixedTourBoxModel = null, padLabel = "A", availableGestures = emptySet(), apps = emptyList(),
                        onChange = { draft.value = it }, onBack = { cancelled++ }, onAccess = {},
                        onLearn = { learned.add(it) }, onSelectApp = {}, onRecord = { _, _ -> }, onTestTouch = {},
                        onSave = { saved++ }, onDelete = { deleted++ },
                    )
                }
            }
        }

        compose.onNodeWithText("编辑绑定").assertIsDisplayed()
        compose.onNodeWithContentDescription("触发设置").assertDoesNotExist()
        compose.onNodeWithText("添加组合前缀").assertIsDisplayed().performClick()
        compose.onNodeWithText("重新录入").performClick()
        compose.onNodeWithText("倾斜方向").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("上下").performClick()
        compose.onNodeWithText("向上倾斜").assertIsDisplayed()
        compose.onNodeWithText("向下倾斜").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("删除映射").assertIsDisplayed().performClick()
        compose.onNodeWithText("取消").assertIsDisplayed().performClick()
        compose.onNodeWithText("保存").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(listOf(true, false), learned)
            assertEquals(Q36MotionAxis.VERTICAL, draft.value.axis)
            assertEquals(1, saved)
            assertEquals(1, deleted)
            assertEquals(1, cancelled)
        }
    }

    @Test
    fun tappingKeycapEditsOnlyItsDirectionAndCancelPreservesTheOther() {
        val initial = MappingDraft("default", null).copy(
            kind = ActionKind.Q36_MOTION_DIAL,
            leftKeys = listOf(KeyEvent.KEYCODE_MINUS),
            rightKeys = listOf(KeyEvent.KEYCODE_SEMICOLON),
        )
        val draft = mutableStateOf(initial)
        compose.setContent {
            KeyWeaveManagementTheme {
                Column { Q36MotionDialEditor(draft.value, ready = true) { draft.value = it } }
            }
        }

        compose.onNodeWithContentDescription("-", useUnmergedTree = true).performTouchInput { click() }
        compose.onNodeWithText("向左倾斜 · 设置快捷键").assertIsDisplayed()
        compose.onNodeWithText("清除快捷键").performClick()
        compose.onNodeWithContentDescription("Ctrl").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Z").performScrollTo().performClick()
        compose.onNodeWithText("应用").performClick()

        compose.onNodeWithText("向右倾斜").performClick()
        compose.onNodeWithText("向右倾斜 · 设置快捷键").assertIsDisplayed()
        compose.onNodeWithText("清除快捷键").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle {
            val chord = listOf(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_Z)
            assertEquals(initial.copy(leftKeys = chord), draft.value)
        }
    }
}
