package com.knj.keyweave.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DialogWindowTest {
    @get:Rule val compose = createComposeRule()

    @Test fun nameAndCreateActionStayVisibleWhileEditing() {
        compose.setContent {
            KeyWeaveManagementTheme {
                NewProfileDialog("新建方案", "", emptyList(), false, null, {}, {})
            }
        }
        val name = compose.onNodeWithText("方案名称")
        name.performTextReplacement("绘画")
        Thread.sleep(800)
        compose.onNode(hasText("绘画") and hasSetTextAction()).assertIsDisplayed()
        compose.onNodeWithText("创建").assertIsDisplayed().assertIsEnabled()
    }

    @Test fun appAndShortcutPickersShareWindowBounds() {
        val showKeys = mutableStateOf(false)
        compose.setContent {
            KeyWeaveManagementTheme {
                if (showKeys.value) {
                    KeyPicker(emptyList(), onDismiss = {}, onApply = {})
                } else {
                    AppPicker(
                        load = { listOf(UiApp("com.paint", "绘画软件")) },
                        configured = emptyList(),
                        onDismiss = {},
                        onPick = { showKeys.value = true },
                    )
                }
            }
        }
        val dialog = compose.onNode(isDialog())
        val bounds = dialog.getUnclippedBoundsInRoot()
        compose.onNodeWithText("应用名称或包名").performTextReplacement("绘画")
        compose.onNodeWithText("绘画软件").assertIsDisplayed().performClick()
        compose.onNodeWithText("设置快捷键").assertIsDisplayed()
        compose.onNodeWithText("应用").assertIsDisplayed()
        assertEquals(bounds, dialog.getUnclippedBoundsInRoot())
        compose.onNodeWithText("搜索按键名称或键码").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(2)
        compose.onNodeWithText("应用").assertIsDisplayed()
    }
}
