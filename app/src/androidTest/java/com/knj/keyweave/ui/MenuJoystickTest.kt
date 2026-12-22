package com.knj.keyweave.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.MappingConfig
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

    @OptIn(ExperimentalTestApi::class)
    @Test fun wideMenuPreviewsDraftAndDiscardsItBeforeRestoringThePage() {
        val entry = MenuEntry("undo", "撤销笔迹", action = OutputAction.System(SystemAction.BACK))
        val menu = ActionMenu("list", "画布操作", wheel = false, items = listOf(entry))
        val profile = Profile("default", "默认", menus = listOf(menu))
        val visible = mutableStateOf(true)
        val dismiss = mutableStateOf(false)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1120.dp, 720.dp)) then
                DeviceConfigurationOverride.FontScale(1f)) {
                KeyWeaveManagementTheme {
                    val pages = rememberSaveableStateHolder()
                    WorkspaceNavigation(rememberDrawerState(DrawerValue.Closed), Page.MENUS,
                        MappingConfig(profiles = listOf(profile)), true, {}, {}, {}) {
                        if (visible.value) pages.SaveableStateProvider("menus") {
                            MenuManager(profile, emptyList(), true, true, { visible.value = false },
                                dismiss.value, { dismiss.value = false }, {}, { _, _, _ -> }, {},
                                { _, _ -> error("放弃时不应保存菜单") })
                        }
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("打开导航").assertIsDisplayed()
        val library = compose.onNodeWithText(menu.name).assertIsSelected().fetchSemanticsNode().boundsInRoot
        val preview = compose.onNodeWithText(entry.name).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val properties = compose.onNodeWithText("菜单属性").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(library.right <= preview.left && preview.right <= properties.left)
        compose.onNodeWithText(entry.name).performClick()
        compose.onNodeWithContentDescription("打开导航").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextReplacement("临时修改")
        compose.onNode(hasText("临时修改") and isSelected()).assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("继续编辑").performClick()
        compose.onNodeWithText("保存条目").assertIsEnabled()
        compose.runOnIdle { dismiss.value = true }
        compose.onNodeWithText("放弃更改").performClick()
        compose.onNodeWithText("菜单属性").assertDoesNotExist()
        compose.runOnIdle { visible.value = true }
        compose.onNodeWithContentDescription("打开导航").assertIsDisplayed()
        compose.onNodeWithText(entry.name).assertIsDisplayed()
        compose.onNodeWithText("临时修改").assertDoesNotExist()
        compose.onNodeWithText("保存条目").assertDoesNotExist()
    }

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
