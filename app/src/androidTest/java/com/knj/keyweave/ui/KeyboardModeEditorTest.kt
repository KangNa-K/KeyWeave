package com.knj.keyweave.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.presets.AppShortcut
import com.knj.keyweave.presets.PresetApp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class KeyboardModeEditorTest {
    @get:Rule val compose = createComposeRule()

    private val device = DeviceIdentity("pad", "测试键盘", Transport.HID)
    private val app = PresetApp(
        id = "paint", name = "绘画软件", aliases = emptyList(), category = "绘图",
        packages = listOf("com.paint"), version = 1,
        actions = listOf(AppShortcut("pan", "平移画布", "画布", listOf(KeyEvent.KEYCODE_SPACE), KeyMode.HOLD)),
        pairs = emptyList(), layouts = emptyList(), hint = "",
    )

    private fun showEditor(
        initial: MappingDraft,
        occupied: Set<TriggerGesture> = emptySet(),
        added: MutableList<TriggerGesture> = mutableListOf(),
    ): androidx.compose.runtime.MutableState<MappingDraft> {
        val draft = mutableStateOf(initial)
        compose.setContent {
            CompositionLocalProvider(
                LocalPresetApps provides listOf(app),
                LocalPresetConfig provides MappingConfig(),
            ) {
                KeyWeaveManagementTheme {
                    DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(900.dp, 800.dp))) {
                        EditorPanel(
                            modifier = Modifier.fillMaxSize(),
                            draft = draft.value,
                            scopeName = "全局",
                            device = device,
                            fallback = null,
                            ready = true,
                            accessibility = AccessibilityStatus.CONNECTED,
                            keyboardReady = true,
                            fixedTourBoxModel = null,
                            padLabel = null,
                            availableGestures = TriggerGesture.entries.toSet(),
                            apps = emptyList(),
                            onChange = { draft.value = it },
                            onBack = {},
                            onAccess = {},
                            onLearn = {},
                            occupiedGestures = occupied,
                            onAddGesture = { added += it },
                            onSelectApp = {},
                            onRecord = { _, _ -> },
                            onTestTouch = {},
                            onSave = {},
                            onDelete = null,
                        )
                    }
                }
            }
        }
        return draft
    }

    private fun newDraft() = MappingDraft(
        profileId = "default",
        packageName = null,
        deviceId = device.id,
        learnedDevice = device,
        control = InputControl.Key(KeyEvent.KEYCODE_BUTTON_A, 304),
        keys = listOf(KeyEvent.KEYCODE_SPACE),
    )

    @Test
    fun ordinaryKeyboardHidesOutputChoicesUntilAdvancedIsOpened() {
        val added = mutableListOf<TriggerGesture>()
        val draft = showEditor(newDraft(), added = added)

        compose.onNodeWithText("高级设置").assertIsDisplayed()
        compose.onNodeWithText("键盘录入").assertIsDisplayed()
        compose.onNodeWithText("软件动作").assertIsDisplayed()
        listOf("特殊输出", "仅执行一次", "禁用自动重复", "自定义连发", "触发方式", "标准",
            "添加双击动作", "添加长按动作").forEach {
            compose.onNodeWithText(it).assertDoesNotExist()
        }
        compose.runOnIdle { assertEquals(KeyMode.KEYBOARD, draft.value.keyMode) }

        compose.onNodeWithText("高级设置").performClick()
        compose.onNodeWithText("特殊输出").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("specialOutputValue", useUnmergedTree = true).assertTextEquals("关闭")
        compose.onNodeWithText("触发方式").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("标准").assertIsDisplayed()
        compose.onNodeWithText("添加双击动作").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("添加长按动作").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(TriggerGesture.LONG_PRESS), added) }

        compose.onNodeWithTag("specialOutputToggle").performScrollTo().performClick()
        compose.onNodeWithText("仅执行一次").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("禁用自动重复").assertIsDisplayed()
        compose.onNodeWithText("自定义连发").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(KeyMode.REPEAT, draft.value.keyMode) }
        compose.onNodeWithText("起始延迟（毫秒）").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("连发间隔（毫秒）").assertIsDisplayed()
    }

    @Test
    fun configuredExtraGestureShowsWaitingNoticeAndOnlyMissingAddActions() {
        showEditor(newDraft(), occupied = setOf(TriggerGesture.DOUBLE))
        compose.onNodeWithText("已启用多手势识别，普通动作需要等待手势判定。").assertIsDisplayed()
        compose.onNodeWithText("高级设置").performClick()
        compose.onNodeWithText("添加双击动作").assertDoesNotExist()
        compose.onNodeWithText("添加长按动作").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun existingSpecialOutputRemainsCollapsedWithItsSummary() {
        showEditor(newDraft().copy(keyMode = KeyMode.REPEAT))
        compose.onNodeWithText("高级设置").assertIsDisplayed()
        compose.onNodeWithText("起始延迟（毫秒）").assertDoesNotExist()
        compose.onNodeWithText("自定义连发").assertDoesNotExist()

        compose.onNodeWithText("高级设置").performClick()
        compose.onNodeWithText("自定义连发").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("起始延迟（毫秒）").assertDoesNotExist()
        compose.onNodeWithTag("specialOutputToggle").performClick()
        compose.onNodeWithText("起始延迟（毫秒）").performScrollTo().assertIsDisplayed()
    }
}
