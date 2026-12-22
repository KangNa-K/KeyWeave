package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.knj.keyweave.model.SystemAction
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SystemActionOptionsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun showsGroupedActionsAndDisablesActionsRequiringANewerAndroidVersion() {
        val selected = mutableStateOf(SystemAction.BACK)
        compose.setContent {
            KeyWeaveManagementTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    SystemActionOptions(selected.value, enabled = true, apiLevel = 30) {
                        selected.value = it
                    }
                }
            }
        }

        compose.onNodeWithText("导航").assertExists()
        compose.onNodeWithText("系统面板").assertExists()
        compose.onNodeWithText("窗口与设备").assertExists()
        compose.onNodeWithText("媒体").assertExists()
        compose.onNodeWithText("返回").assertIsEnabled().performClick()
        compose.onNodeWithText("收起通知栏 · 需 Android 12+").assertIsNotEnabled()
        compose.onNodeWithText("方向键上 · 需 Android 13+").assertIsNotEnabled()
        compose.onNodeWithText("播放／暂停 · 需 Android 16+").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(SystemAction.BACK, selected.value) }
    }

    @Test
    fun selectionUpdatesAndApiThirtyOneActionsBecomeAvailable() {
        val selected = mutableStateOf(SystemAction.BACK)
        compose.setContent {
            KeyWeaveManagementTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    SystemActionOptions(selected.value, enabled = true, apiLevel = 31) {
                        selected.value = it
                    }
                }
            }
        }

        compose.onNodeWithText("主页").performClick()
        compose.onNodeWithText("全部应用").assertIsEnabled()
        compose.onNodeWithText("方向键上 · 需 Android 13+").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(SystemAction.HOME, selected.value) }
    }

    @Test
    fun androidThirteenAndSixteenActionsFollowTheirApiBoundaries() {
        val apiLevel = mutableStateOf(33)
        val selected = mutableStateOf(SystemAction.BACK)
        compose.setContent {
            KeyWeaveManagementTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    SystemActionOptions(selected.value, enabled = true, apiLevel = apiLevel.value) {
                        selected.value = it
                    }
                }
            }
        }

        compose.onNodeWithText("方向键上").assertIsEnabled().performClick()
        compose.onNodeWithText("菜单 · 需 Android 16+").assertIsNotEnabled()
        compose.onNodeWithText("播放／暂停 · 需 Android 16+").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(SystemAction.DPAD_UP, selected.value)
            apiLevel.value = 36
        }
        compose.onNodeWithText("菜单").assertIsEnabled()
        compose.onNodeWithText("播放／暂停").assertIsEnabled()
    }
}
