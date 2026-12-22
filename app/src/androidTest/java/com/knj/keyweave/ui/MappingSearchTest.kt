package com.knj.keyweave.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule as MappingRule
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.update.AppUpdateController
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@OptIn(ExperimentalTestApi::class)
@RunWith(Parameterized::class)
class MappingSearchTest(private val width: Int) {
    @get:Rule val compose = createComposeRule()

    @Test fun searchOnlyAppearsForAllDevicesAndClearsWhenSelectingDevice() {
        val keyboard = DeviceIdentity("keyboard", "USB Keyboard", Transport.HID)
        val pad = DeviceIdentity("pad", "ShanWan Q36 Pro", Transport.HID)
        val keyboardRule = MappingRule("back", keyboard.id, Trigger(InputControl.Key(29, 30)),
            action = OutputAction.System(SystemAction.BACK))
        val padRule = MappingRule("home", pad.id, Trigger(InputControl.Key(21, 105)),
            action = OutputAction.System(SystemAction.HOME))
        val backend = CalibrationHost(keyboard)
        backend.state.value = UiState(
            config = MappingConfig(profiles = listOf(Profile(
                "default", "Default", devices = listOf(keyboard, pad), rules = listOf(keyboardRule, padRule),
            ))),
            devices = listOf(UiDevice(keyboard), UiDevice(pad)), devicesLoaded = true,
            accessibility = AccessibilityStatus.CONNECTED, keyboardReady = true,
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("mapper_workspace", 0)
        val previousRecent = prefs.getString("recent_device", null)
        val previousRemoved = prefs.getStringSet("removed_device_ids", null)
        val scope = MainScope()
        val host = object : UiHost by backend {
            override val updates = AppUpdateController(context, scope)
        }
        fun switchDevice(current: String, next: String) {
            val picker = hasText(current) and if (current == "所有设备") hasClickAction()
                else hasStateDescription("设备已连接")
            compose.onNode(picker).performClick()
            compose.onNode(hasText(next) and hasAnyAncestor(isPopup())).performClick()
        }
        fun assertSearchHidden() {
            compose.onNodeWithContentDescription("搜索映射").assertDoesNotExist()
            compose.onNode(hasSetTextAction()).assertDoesNotExist()
        }
        fun openSearch(): SemanticsNodeInteraction {
            if (width < 640) compose.onNodeWithContentDescription("搜索映射").performClick()
            return compose.onNode(hasSetTextAction()).assertIsDisplayed()
        }
        try {
            prefs.edit().remove("removed_device_ids").putString("recent_device", encodeRecentDevice(keyboard)).apply()
            compose.setContent {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 800.dp))) {
                    MapperApp(host, tourBoxLaunchRequest = 0)
                }
            }
            assertSearchHidden()
            val keyboardTitle = listOf(RuleRow(keyboardRule)).mappingOverviewEntries().single().title
            compose.onNodeWithText(keyboardTitle).assertIsDisplayed()

            switchDevice(keyboard.name, "所有设备")
            var search = openSearch().assertTextEquals("")
            search.performTextInput("主页")
            compose.onNodeWithText(pad.name).assertIsDisplayed()
            compose.onNodeWithText(keyboard.name).assertDoesNotExist()
            search.performTextReplacement("missing-mapping")
            compose.onNodeWithText("没有匹配的映射").assertIsDisplayed()

            switchDevice("所有设备", pad.name)
            assertSearchHidden()
            compose.onNodeWithTag("q36ProLabel:5").performScrollTo().assertIsDisplayed()

            switchDevice(pad.name, "所有设备")
            search = openSearch().assertTextEquals("")
            search.performTextInput("返回")
            compose.onNodeWithText(keyboard.name).assertIsDisplayed()
            compose.onNodeWithText(pad.name).assertDoesNotExist()

            switchDevice("所有设备", keyboard.name)
            assertSearchHidden()
            compose.onNodeWithText(keyboardTitle).assertIsDisplayed()
            switchDevice(keyboard.name, "所有设备")
            openSearch().assertTextEquals("")
        } finally {
            prefs.edit().putString("recent_device", previousRecent).putStringSet("removed_device_ids", previousRemoved).apply()
            scope.cancel()
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "width={0}dp")
        fun widths(): List<Array<Any>> = listOf(arrayOf(420), arrayOf(1280))
    }
}
