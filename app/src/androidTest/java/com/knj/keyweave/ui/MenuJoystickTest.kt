package com.knj.keyweave.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.MenuEntry
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.runtime.WheelSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MenuJoystickTest {
    @get:Rule val compose = createComposeRule()

    @Test fun motionSelectionHighlightsSectorsWithoutDrawingALivePointer() {
        val action = OutputAction.System(SystemAction.BACK)
        val menu = ActionMenu("wheel", "工具", wheel = true, items = listOf(
            MenuEntry("north", "顶部工具", action = action, slot = 0),
            MenuEntry("east", "右侧工具", action = action, slot = 2),
        ))
        val selection = mutableStateOf(WheelSelection(0, 0, angleDegrees = 5f, strength = .3f, centered = false))
        compose.setContent {
            KeyWeaveManagementTheme {
                MenuFace(menu, 0, false, {}, { _, _ -> },
                    Modifier.size(360.dp).testTag("motionWheel"), wheelSelection = selection.value)
            }
        }
        val wheel = compose.onNodeWithTag("motionWheel")
        compose.onNodeWithText("顶部工具").assertIsSelected()
        val before = wheel.captureToImage().asAndroidBitmap()

        compose.runOnIdle {
            selection.value = selection.value.copy(angleDegrees = -20f, strength = 1f)
        }
        val sameSector = wheel.captureToImage().asAndroidBitmap()
        assertTrue("Motion within a sector must keep the wheel image unchanged", before.sameAs(sameSector))

        compose.runOnIdle {
            selection.value = selection.value.copy(slot = 2, angleDegrees = 90f)
        }
        compose.onNodeWithText("右侧工具").assertIsSelected()
        compose.onNodeWithText("顶部工具").assertIsNotSelected()
        assertFalse("Changing sectors must update the highlight", before.sameAs(wheel.captureToImage().asAndroidBitmap()))
    }

    @Test fun wheelSettingsCanDisableJoystickFromTheMenuList() {
        val profile = mutableStateOf(Profile("default", "默认", menus = listOf(
            ActionMenu("wheel", "常用工具", wheel = true),
        )))
        compose.setContent {
            KeyWeaveManagementTheme {
                MenuManager(profile.value, emptyList(), true, true, {}, false, {}, {},
                    { _, _, _ -> }, {}, { change, done -> profile.value = change(profile.value); done() })
            }
        }
        compose.onNodeWithText("常用工具").performClick()
        compose.onNodeWithText("摇杆选择").performScrollTo().assertIsOn().performClick().assertIsOff()
        compose.runOnIdle { assertFalse(profile.value.menus.single().joystickSelection) }
    }

    @Test fun listMenuDoesNotOfferJoystickSelection() {
        val profile = Profile("default", "默认", menus = listOf(ActionMenu("list", "列表操作", wheel = false)))
        compose.setContent {
            KeyWeaveManagementTheme {
                MenuManager(profile, emptyList(), true, true, {}, false, {}, {},
                    { _, _, _ -> }, {}, { _, done -> done() })
            }
        }
        compose.onNodeWithText("列表操作").performClick()
        compose.onNodeWithText("执行后保留菜单").assertExists()
        compose.onNodeWithText("摇杆选择").assertDoesNotExist()
    }

    @Test fun externalSelectionHighlightsTheVisibleGroupAndKeepsTouchSelectionWorking() {
        val action = OutputAction.System(SystemAction.BACK)
        val menu = ActionMenu("wheel", "工具", wheel = true, items = listOf(
            MenuEntry("north", "顶部工具", action = action, slot = 8),
            MenuEntry("east", "右侧工具", action = action, slot = 10),
        ))
        val highlighted = mutableStateOf(2)
        var selected: String? = null
        compose.setContent {
            KeyWeaveManagementTheme {
                MenuFace(menu, 1, false, {}, { entry, _ -> selected = entry?.id },
                    Modifier.size(360.dp), selectedSlot = highlighted.value)
            }
        }
        compose.onNodeWithText("橡皮").assertIsSelected()
        compose.onNodeWithText("右侧工具").assertIsSelected()
        compose.onNodeWithText("顶部工具").assertIsNotSelected().performClick()
        compose.runOnIdle {
            assertEquals("north", selected)
            highlighted.value = 0
        }
        compose.onNodeWithText("顶部工具").assertIsSelected()
        compose.onNodeWithText("右侧工具").assertIsNotSelected()
    }
}
