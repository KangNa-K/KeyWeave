package com.knj.keyweave.ui

import android.view.KeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.presets.AppShortcut
import com.knj.keyweave.presets.LayoutBinding
import com.knj.keyweave.presets.PresetApp
import com.knj.keyweave.presets.PresetLayout
import com.knj.keyweave.tourbox.TourBoxDeviceIdentity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class PresetLibraryLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun showLibrary(width: Int) {
        val device = TourBoxDeviceIdentity.genericDevices.first()
        val host = CalibrationHost(device)
        val state = host.state.value
        val actions = listOf(AppShortcut("undo", "撤销笔迹", "编辑", listOf(KeyEvent.KEYCODE_Z), KeyMode.TAP))
        val layout = PresetLayout("paint", "绘图布局", false, listOf(LayoutBinding("SIDE", "undo")), emptyList())
        val paint = PresetApp("paint", "绘图工具", emptyList(), "绘画", listOf("com.paint"), 1,
            actions, emptyList(), listOf(layout), "绘图提示")
        val sketch = paint.copy(id = "sketch", name = "速写工具", packages = listOf("com.sketch"),
            layouts = listOf(layout.copy(name = "速写布局")))
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 720.dp)) then
                DeviceConfigurationOverride.FontScale(1f)) {
                KeyWeaveManagementTheme {
                    CompositionLocalProvider(LocalPresetApps provides listOf(paint, sketch)) {
                        PresetLibrary(host, state, emptyList(), null, device, TourBoxDiagramModel.ELITE,
                            null, true, { _, _ -> }, { _, _ -> }, { _, _ -> error("预览时不应写入预设") })
                    }
                }
            }
        }
    }

    @Test fun wideLibraryKeepsTheListVisibleThroughShortcutSelectionAndReview() {
        showLibrary(1120)
        val library = compose.onNode(hasText("速写工具") and hasClickAction())
        val detail = compose.onNodeWithText("绘图布局", substring = true)
        assertTrue(library.fetchSemanticsNode().boundsInRoot.right <= detail.fetchSemanticsNode().boundsInRoot.left)
        library.performClick().assertIsSelected()
        compose.onNodeWithText("速写布局", substring = true).assertIsDisplayed()
        compose.onNodeWithText("个人快捷键").performClick()
        compose.onNodeWithText("撤销笔迹").assertIsDisplayed().performClick()
        compose.onNodeWithText("重新录入").assertIsDisplayed()
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("预览变更").assertIsEnabled().performClick()
        compose.onNodeWithText("预览变更 · 仅填充空键").assertIsDisplayed()
        compose.onNode(isDialog()).assertDoesNotExist()
        library.assertIsDisplayed()
        compose.onNode(hasText("绘图工具") and hasClickAction()).performClick()
        detail.assertIsDisplayed()
    }

    @Test fun narrowLibraryReturnsToTheFilteredList() {
        showLibrary(390)
        compose.onNode(hasSetTextAction()).performTextInput("速写")
        compose.onNodeWithText("速写工具").performClick()
        compose.onNodeWithText("速写布局", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("速写")
        compose.onNodeWithText("速写工具").assertIsDisplayed()
        compose.onNodeWithText("绘图工具").assertDoesNotExist()
    }
}
