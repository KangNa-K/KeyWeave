package com.knj.keyweave.ui

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MacroStep
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule as MappingRule
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class KeyboardConversionDialogTest {
    @get:Rule val compose = createComposeRule()

    private val device = DeviceIdentity("pad", "测试键盘", Transport.HID)

    private fun rule(id: String, keyCode: Int, action: OutputAction): MappingRule {
        val trigger = InputControl.Key(keyCode, keyCode + 100)
        return MappingRule(id, device.id, Trigger(trigger), action = action)
    }

    private val rules = listOf(
        rule("tap", KeyEvent.KEYCODE_F1, OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_SPACE), KeyMode.TAP)),
        rule("hold", KeyEvent.KEYCODE_F2, OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_ALT_LEFT), KeyMode.HOLD)),
        rule("repeat", KeyEvent.KEYCODE_F3, OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_H), KeyMode.REPEAT)),
        rule("keyboard", KeyEvent.KEYCODE_F4, OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_BACK), KeyMode.KEYBOARD)),
        rule("macro", KeyEvent.KEYCODE_F5, OutputAction.Macro(listOf(MacroStep.Keys(listOf(KeyEvent.KEYCODE_A))))),
    )
    private val profile = Profile(id = "default", name = "绘图", devices = listOf(device), rules = rules)
    private val session = KeyboardConversionSession(
        expectedProfile = profile,
        device = device,
        scope = null,
        planName = "默认方案",
        scopeName = "全局",
    )

    @Test
    fun repeatStartsUncheckedAndCanBeSelectedBeforeConfirming() {
        var confirmed: Set<String>? = null
        compose.setContent {
            KeyWeaveManagementTheme {
                KeyboardConversionDialog(session, busy = false, error = null, onDismiss = {}, onConfirm = { confirmed = it })
            }
        }

        compose.onNodeWithText("批量转换为普通键盘").assertIsDisplayed()
        compose.onNodeWithText("测试键盘 · 全局 · 默认方案").assertIsDisplayed()
        compose.onNodeWithText("已选择 2 项").assertIsDisplayed()
        compose.onNodeWithText("转换预览").assertIsDisplayed()
        compose.onNodeWithTag("conversionOption:keyboard").assertDoesNotExist()
        compose.onNodeWithTag("conversionOption:macro").assertDoesNotExist()
        compose.onNodeWithTag("conversionOption:repeat").performClick()
        compose.onNodeWithText("已选择 3 项").assertIsDisplayed()
        compose.onNodeWithText("连发 → 普通键盘").assertExists()
        compose.onNodeWithText("确认转换").performClick()
        compose.runOnIdle { assertEquals(setOf("tap", "hold", "repeat"), confirmed) }
    }

    @Test
    fun selectAllAndIndividualToggleControlConfirmation() {
        var confirmed: Set<String>? = null
        compose.setContent {
            KeyWeaveManagementTheme {
                KeyboardConversionDialog(session, busy = false, error = null, onDismiss = {}, onConfirm = { confirmed = it })
            }
        }
        compose.onNodeWithTag("conversionSelectAll").performClick()
        compose.onNodeWithText("已选择 3 项").assertIsDisplayed()
        compose.onNodeWithTag("conversionOption:tap").performClick()
        compose.onNodeWithText("已选择 2 项").assertIsDisplayed()
        compose.onNodeWithText("确认转换").performClick()
        compose.runOnIdle { assertEquals(setOf("hold", "repeat"), confirmed) }

        compose.onNodeWithTag("conversionSelectAll").performClick()
        compose.onNodeWithText("已选择 3 项").assertIsDisplayed()
        compose.onNodeWithTag("conversionSelectAll").performClick()
        compose.onNodeWithText("已选择 0 项").assertIsDisplayed()
        compose.onNodeWithText("确认转换").assertIsNotEnabled()
    }

    @Test
    fun noEligibleRulesDisablesConfirmation() {
        val empty = profile.copy(rules = rules.filter { it.id == "keyboard" || it.id == "macro" })
        compose.setContent {
            KeyWeaveManagementTheme {
                KeyboardConversionDialog(session.copy(expectedProfile = empty), busy = false, error = null, onDismiss = {}, onConfirm = {})
            }
        }
        compose.onNodeWithText("当前范围内没有可转换的按键映射。").assertIsDisplayed()
        compose.onNodeWithText("确认转换").assertIsNotEnabled()
        compose.onNodeWithText("取消").assertIsDisplayed()
        assertTrue(empty.rules.size == 2)
    }
}
