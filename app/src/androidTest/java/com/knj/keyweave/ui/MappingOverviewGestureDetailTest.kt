package com.knj.keyweave.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Rule as MappingRule
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.TriggerGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MappingOverviewGestureDetailTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun ordinaryBindingOffersGroupedAddRowsAndAddsDoubleClick() {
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
        compose.onNodeWithContentDescription("双击 · 添加绑定").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("长按 · 添加绑定").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(TriggerGesture.DOUBLE, requested?.first?.gesture)
            assertNull(requested?.second)
        }
    }

    @Test
    fun alternateOutputsPreserveOrderAndShowBindingStatus() {
        val ordinary = MappingRule(
            id = "space", deviceId = "keyboard", trigger = Trigger(InputControl.Key(KeyEvent.KEYCODE_F1)),
            action = OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_SPACE)),
        )
        val ab = ordinary.copy(
            sendMode = SendMode.AB,
            extraActions = listOf(OutputAction.KeyStroke(listOf(KeyEvent.KEYCODE_B))),
        )
        val row = mutableStateOf(RuleRow(ab, inherited = true))
        val menus = listOf(ActionMenu(id = "brushes", name = "笔刷", wheel = true))
        compose.setContent {
            KeyWeaveManagementTheme {
                CompositionLocalProvider(LocalMenus provides menus) {
                    Box(Modifier.width(360.dp)) {
                        ManagementPanel {
                            BindingGestureSlots(listOf(row.value), false, true, null, it) { _, _ -> }
                        }
                    }
                }
            }
        }

        fun textY(text: String) = compose.onNodeWithText(text, useUnmergedTree = true)
            .assertIsDisplayed().getUnclippedBoundsInRoot().top
        fun shortcutY(keys: List<Int>) = compose.onNodeWithContentDescription(keys.shortcutLabel(), useUnmergedTree = true)
            .assertIsDisplayed().getUnclippedBoundsInRoot().top
        textY("AB 模式")
        textY("松开")
        textY("继承全局")
        assertTrue(shortcutY(listOf(KeyEvent.KEYCODE_SPACE)) < shortcutY(listOf(KeyEvent.KEYCODE_B)))

        val undo = listOf(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_Z)
        compose.runOnIdle {
            row.value = RuleRow(ordinary.copy(
                packageName = "com.paint",
                feedbackLabel = "绘画动作",
                sendMode = SendMode.ROTATION,
                action = OutputAction.OpenMenu("brushes"),
                extraActions = listOf(OutputAction.KeyStroke(undo), OutputAction.Macro(emptyList())),
            ))
        }
        textY("轮换模式")
        textY("应用专属")
        textY("环形工具轮")
        assertTrue(textY("绘画动作") < textY("笔刷"))
        val undoY = shortcutY(undo)
        assertTrue(textY("笔刷") < undoY && undoY < textY("键盘宏 · 0 步"))

        compose.runOnIdle { row.value = RuleRow(ab.copy(enabled = false), fallback = ordinary) }
        textY("已停用覆盖 · 继承全局")
        compose.runOnIdle { row.value = RuleRow(ab.copy(enabled = false)) }
        textY("已停用")
    }
}
