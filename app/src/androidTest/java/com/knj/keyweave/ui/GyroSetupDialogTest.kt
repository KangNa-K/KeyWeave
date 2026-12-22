package com.knj.keyweave.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class GyroSetupDialogTest {
    @get:Rule val compose = createComposeRule()
    private val wheel = ActionMenu("wheel", "绘画工具", wheel = true)
    private val list = ActionMenu("list", "常用动作", wheel = false)
    private val profile = Profile("default", "测试配置", menus = listOf(wheel, list))
    private val first = DeviceIdentity("first", "第一个手柄", Transport.HID)
    private val second = DeviceIdentity("second", "第二个手柄", Transport.HID)
    private val host = CalibrationHost(second)

    private fun openSetup(devices: List<UiDevice>, menuId: String? = wheel.id, dismiss: () -> Unit = {}) {
        host.state.value = UiState(MappingConfig(profiles = listOf(profile)), devices = devices)
        compose.setContent {
            KeyWeaveManagementTheme {
                GyroSetupDialog(host, host.state.collectAsState().value, menuId, dismiss)
            }
        }
    }

    private fun openMenus(ready: Boolean = true, onConfigureGyro: ((ActionMenu?) -> Unit)? = null) {
        compose.setContent {
            KeyWeaveManagementTheme {
                MenuManager(
                    profile = profile,
                    apps = emptyList(),
                    ready = ready,
                    access = true,
                    onBack = {},
                    dismissRequested = false,
                    onDismissHandled = {},
                    onSelectApp = {},
                    onRecord = { _, _, _ -> },
                    onTestTouch = {},
                    onUpdate = { _, _ -> },
                    onConfigureGyro = onConfigureGyro,
                )
            }
        }
    }

    @Test fun noConnectedHidShowsConnectionPrompt() {
        val tourBox = DeviceIdentity("tourbox", "TourBox", Transport.TOURBOX_BLE)
        openSetup(listOf(UiDevice(first, connected = false), UiDevice(tourBox)))

        compose.onNodeWithText("请先通过 USB 或蓝牙连接带陀螺仪的 HID 设备，连接后可在这里设置。")
            .assertIsDisplayed()
        compose.onNodeWithText(first.name).assertDoesNotExist()
        compose.onNodeWithText(tourBox.name).assertDoesNotExist()
        compose.onNodeWithText("启用陀螺仪控制").assertDoesNotExist()
    }

    @Test fun singleHidOpensGyroSettingsAndSavesRequestedWheel() {
        openSetup(listOf(UiDevice(second, connected = false), UiDevice(second), UiDevice(second)))

        compose.onNodeWithText(second.name).assertIsDisplayed()
        compose.onNodeWithText("启用陀螺仪控制").assertIsDisplayed()
        compose.onNodeWithText(wheel.name).performScrollTo().assertIsSelected()
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle {
            assertEquals(wheel.id, host.state.value.config.hidSettings.getValue(second.id).gyro.wheelMenuId)
        }
    }

    @Test fun gyroDetectionDisplaysFailureAndStopsItsReader() {
        openSetup(listOf(UiDevice(second)))

        compose.onNodeWithText("检测陀螺仪").performClick()
        compose.runOnIdle {
            host.observers.getValue("gyro")("当前手柄模式未提供陀螺仪数据")
        }
        compose.onNodeWithText("当前手柄模式未提供陀螺仪数据").assertIsDisplayed()
        compose.onNodeWithText("停止陀螺仪检测").performClick()
        compose.runOnIdle {
            assertTrue("gyro" !in host.observers)
            assertEquals(1, host.closed.count { it == "gyro" })
        }
    }

    @Test fun deviceDisconnectClosesGyroDetection() {
        openSetup(listOf(UiDevice(second)))

        compose.onNodeWithText("检测陀螺仪").performClick()
        compose.runOnIdle {
            assertTrue("gyro" in host.observers)
            host.state.value = host.state.value.copy(devices = listOf(UiDevice(second, connected = false)))
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue("gyro" !in host.observers)
            assertEquals(1, host.closed.count { it == "gyro" })
        }
    }

    @Test fun multipleHidDevicesRequireSelectionAndConfigureChosenDevice() {
        openSetup(listOf(UiDevice(first), UiDevice(second)))

        compose.onNodeWithText("选择要设置的已连接 HID 设备").assertIsDisplayed()
        compose.onNodeWithText("启用陀螺仪控制").assertDoesNotExist()
        compose.onNodeWithText(second.name).performClick()
        compose.onNodeWithText("启用陀螺仪控制").assertIsDisplayed()
        compose.onNodeWithText(wheel.name).performScrollTo().assertIsSelected()
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle {
            assertEquals(setOf(second.id), host.state.value.config.hidSettings.keys)
        }
    }

    @Test fun newlyConnectedHidOpensSettingsFromConnectionPrompt() {
        openSetup(emptyList(), menuId = null)

        compose.runOnIdle { host.state.value = host.state.value.copy(devices = listOf(UiDevice(second))) }
        compose.onNodeWithText(second.name).assertIsDisplayed()
        compose.onNodeWithText("启用陀螺仪控制").assertIsDisplayed()
    }

    @Test fun disconnectKeepsSelectedDeviceWhileAnotherHidRemainsConnected() {
        openSetup(listOf(UiDevice(first), UiDevice(second)))
        compose.onNodeWithText(second.name).performClick()

        compose.runOnIdle { host.state.value = host.state.value.copy(devices = listOf(UiDevice(first))) }
        compose.onNodeWithText(second.name).assertIsDisplayed()
        compose.onNodeWithText("设备已断开，重新连接后可继续录入。").assertExists()
        compose.onNodeWithText(first.name).assertDoesNotExist()
    }

    @Test fun closingDevicePickerDiscardsWithoutWriting() {
        var dismissed = false
        openSetup(listOf(UiDevice(first), UiDevice(second)), dismiss = { dismissed = true })

        compose.onNodeWithText("关闭").performClick()
        compose.runOnIdle {
            assertTrue(dismissed)
            assertEquals(0, host.writes)
        }
    }

    @Test fun wheelListEntryPassesNoMenuAndExplainsHoldGesture() {
        var requests = 0
        var requested: ActionMenu? = wheel
        openMenus(onConfigureGyro = { requested = it; requests++ })

        compose.onNodeWithText("陀螺仪选择").performScrollTo().performClick()
        compose.onNodeWithText("开启陀螺仪控制后，录入「工具轮按住键」。按住并倾斜手柄选择，松开执行。")
            .assertExists()
        compose.runOnIdle {
            assertEquals(1, requests)
            assertEquals(null, requested)
        }
    }

    @Test fun selectedWheelEntryPassesSelectedMenu() {
        var requested: ActionMenu? = null
        openMenus(onConfigureGyro = { requested = it })

        compose.onNodeWithText(wheel.name).performScrollTo().performClick()
        compose.onNodeWithText("陀螺仪选择").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(wheel, requested) }
    }

    @Test fun listMenusHaveNoGyroEntry() {
        openMenus(onConfigureGyro = {})

        compose.onNodeWithText("列表菜单").performScrollTo().performClick()
        compose.onNodeWithText("陀螺仪选择").assertDoesNotExist()
        compose.onNodeWithText(list.name).performScrollTo().performClick()
        compose.onNodeWithText("陀螺仪选择").assertDoesNotExist()
    }

    @Test fun unavailableActionsDisableGyroEntry() {
        openMenus(ready = false, onConfigureGyro = {})

        compose.onNodeWithText("陀螺仪选择").performScrollTo().assertIsNotEnabled()
    }

    @Test fun optionalCallbackKeepsEntryHiddenForExistingCallers() {
        openMenus()

        compose.onNodeWithText("陀螺仪选择").assertDoesNotExist()
    }
}
