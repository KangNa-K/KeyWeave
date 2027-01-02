package com.knj.keyweave.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.knj.keyweave.model.*
import com.knj.keyweave.model.Rule as MappingRule
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxPress
import com.knj.keyweave.update.AppUpdateController
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class WorkspaceInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val tourBox = DeviceIdentity("workspace-tourbox", "TourBox Elite", Transport.TOURBOX_USB)
    private val micro = DeviceIdentity("workspace-micro", "8BitDo Micro", Transport.HID)
    private val backend = object : CalibrationHost(tourBox) {
        var batteryRefreshes = 0
            private set

        override fun refreshDeviceBatteries() {
            batteryRefreshes++
        }
    }
    private val scope = MainScope()
    private var focused by mutableStateOf(true)
    private var previousDevice: String? = null
    private val workspace get() = compose.activity.getSharedPreferences("mapper_workspace", 0)

    @Before fun prepare() {
        previousDevice = workspace.getString("recent_device", null)
        val controls = micro.padControls(HidSettings())
        val key = controls.getValue(5)
        val rule = MappingRule("brush", micro.id, Trigger(key), "com.paint", OutputAction.KeyStroke(listOf(29)))
        val profile = Profile("default", "默认", devices = listOf(tourBox, micro), rules = listOf(rule))
        backend.state.value = UiState(
            config = MappingConfig(profiles = listOf(profile)), devices = profile.devices.map(::UiDevice),
            devicesLoaded = true, tourBoxConnected = true,
        )
        val brush = UsageAggregate(
            day = java.time.LocalDate.now().toString(), deviceId = micro.id, deviceName = micro.name,
            controlId = usageControlId(micro.id, key), control = "A", gesture = "按下", action = "画笔",
            packageName = rule.packageName, profileId = profile.id, planId = null, ruleId = rule.id,
            successCount = 2, failureCount = 0,
        )
        backend.usageRows = listOf(brush, brush.copy(
            controlId = usageControlId(micro.id, controls.getValue(6)), control = "B", action = "撤销",
            ruleId = null, successCount = 6,
        ))
    }

    @After fun cleanup() {
        workspace.edit().putString("recent_device", previousDevice).apply()
        scope.cancel()
    }

    private fun launch(): StateRestorationTester {
        val host = object : UiHost by backend {
            override val updates = AppUpdateController(compose.activity.applicationContext, scope)
        }
        val restore = StateRestorationTester(compose)
        restore.setContent {
            val window = LocalWindowInfo.current
            val testWindow = remember(window) {
                object : WindowInfo by window {
                    override val isWindowFocused get() = focused
                }
            }
            CompositionLocalProvider(LocalWindowInfo provides testWindow) {
                MapperApp(host, tourBoxLaunchRequest = 0)
            }
        }
        compose.waitForIdle()
        return restore
    }

    @Test fun drawerCreatesAndSwitchesProfilesAndOpensRootPages() {
        launch()
        val navigation = compose.onNodeWithContentDescription("打开导航")
        fun openProfiles() {
            navigation.assertIsDisplayed().performClick()
            compose.onNodeWithText("当前配置组").assertDoesNotExist()
            compose.onNodeWithText("默认").performScrollTo().performClick()
        }
        openProfiles()
        compose.onNodeWithText("1 条映射 · 0 条待处理").assertIsDisplayed()
        compose.onNodeWithText("新建配置组").performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("绘画配置")
        compose.onNodeWithText("创建").performClick()
        openProfiles()
        compose.onNodeWithText("绘画配置").performClick()
        compose.runOnIdle {
            org.junit.Assert.assertEquals("绘画配置", backend.state.value.config.activeProfile.name)
        }
        val buttonBounds = navigation.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { backend.state.value = backend.state.value.copy(loadError = "配置读取失败") }
        for (title in listOf("设备与连接", "使用统计", "自定义菜单", "软件预设", "设置与更新")) {
            navigation.assertIsDisplayed().performClick()
            compose.onNodeWithText(title).performScrollTo().performClick()
            compose.onNodeWithText(title).assertIsDisplayed()
            compose.onNodeWithText("配置读取失败").assertIsDisplayed()
            org.junit.Assert.assertEquals(title, buttonBounds, navigation.fetchSemanticsNode().boundsInRoot)
            compose.onNodeWithContentDescription("返回").assertDoesNotExist()
        }
        compose.runOnIdle { backend.state.value = backend.state.value.copy(loadError = null) }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("workspaceSettings").assertDoesNotExist()
        compose.onNodeWithText("默认方案").assertIsDisplayed()
    }

    @Test fun installedAppNamesAreAvailableInScopePickerAfterLaunch() {
        val restoration = launch()
        compose.onAllNodesWithText("全局", useUnmergedTree = true).onFirst().performClick()
        compose.onNodeWithText("绘画软件").performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("绘画软件").assertIsDisplayed()
    }

    @Test fun planManagerOffersBothScopesAndOpensDirectlyForAllDevices() {
        launch()
        compose.onNodeWithText("默认方案").performClick()
        compose.onNodeWithText("方案管理与分享").performScrollTo().performClick()
        compose.onNodeWithText("单个方案").assertIsEnabled()
        compose.onNodeWithText("整个配置组").assertIsEnabled().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNode(hasStateDescription("设备已连接") and hasClickAction()).performClick()
        compose.onNodeWithText("设备检查与试按").assertDoesNotExist()
        compose.onNodeWithText("所有设备").performClick()
        compose.onNodeWithText("方案管理与分享").performClick()
        compose.onNodeWithText("整个配置组").assertIsSelected()
        compose.onNodeWithText("从文件导入").assertIsEnabled()
    }

    @Test fun workbenchShowsLiveBatteryForSelectedAndConnectedDevices() {
        val leftJoyCon = DeviceIdentity("workspace-joycon-left", "Joy-Con (L)", Transport.HID, 0x057e, 0x2006)
        val rightJoyCon = DeviceIdentity("workspace-joycon-right", "Joy-Con (R)", Transport.HID, 0x057e, 0x2007)
        val joyCon2 = DeviceIdentity("workspace-joycon2", "Joy-Con 2 (R)", Transport.HID)
        val keyboard = DeviceIdentity("workspace-keyboard", "USB Keyboard", Transport.HID)
        fun picker(description: String) = compose.onNode(hasStateDescription(description) and hasClickAction())
        fun pick(name: String) = compose.onNode(hasText(name) and hasAnyAncestor(isPopup())).performClick()

        launch()
        compose.runOnIdle {
            org.junit.Assert.assertTrue(backend.batteryRefreshes > 0)
            val current = backend.state.value
            backend.state.value = current.copy(
                devices = current.devices + listOf(leftJoyCon, rightJoyCon, joyCon2, keyboard).map(::UiDevice),
                deviceBatteries = mapOf(
                    tourBox.id to DeviceBattery(tourBoxLevel = DeviceBattery.TourBoxLevel.LOW),
                    micro.id to DeviceBattery(50, approximate = true),
                    leftJoyCon.id to joyConBattery(0x20),
                    rightJoyCon.id to joyConBattery(0x76),
                    joyCon2.id to DeviceBattery(21),
                ),
            )
        }
        picker("设备已连接，电量 低档").assertIsDisplayed()
        compose.onNodeWithText("低档", useUnmergedTree = true).assertDoesNotExist()
        assertDeviceHeaderAlignment()

        picker("设备已连接，电量 低档").performClick()
        compose.onNode(hasText("电量 约 50%") and hasAnyAncestor(isPopup())).assertIsDisplayed()
        compose.onNode(hasText("电量 中档 · 充电中") and hasAnyAncestor(isPopup())).assertIsDisplayed()
        pick("所有设备")
        compose.onNodeWithTag("workbenchDeviceConnection", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("${micro.name} · 电量 约 50%").assertIsDisplayed()
        compose.onNodeWithText("${leftJoyCon.name} · 电量 极低").assertIsDisplayed()
        compose.onNodeWithText("${rightJoyCon.name} · 电量 中档 · 充电中").assertIsDisplayed()
        compose.onNodeWithText("${joyCon2.name} · 电量 21%").assertIsDisplayed()

        compose.onNodeWithText("所有设备").performClick()
        pick(rightJoyCon.name)
        picker("设备已连接，电量 中档 · 充电中").performClick()
        pick(leftJoyCon.name)
        picker("设备已连接，电量 极低").performClick()
        pick(joyCon2.name)
        picker("设备已连接，电量 21%").performClick()
        pick(keyboard.name)
        picker("设备已连接").performClick()
        pick(micro.name)

        picker("设备已连接，电量 约 50%").assertIsDisplayed()
        compose.onNodeWithText("约 50%", useUnmergedTree = true).assertDoesNotExist()
        assertDeviceHeaderAlignment()
        compose.runOnIdle {
            val current = backend.state.value
            backend.state.value = current.copy(devices = current.devices.map {
                if (it.identity.id == micro.id) it.copy(needsConfirmation = true) else it
            })
        }
        picker("设备未连接").assertIsDisplayed()

        val refreshesBeforeConfirmation = compose.runOnIdle {
            val current = backend.state.value
            backend.state.value = current.copy(devices = current.devices.map {
                if (it.identity.id == micro.id) it.copy(needsConfirmation = false, runtimeId = 123) else it
            }, deviceBatteries = current.deviceBatteries + (micro.id to DeviceBattery(76)))
            backend.batteryRefreshes
        }
        compose.waitUntil { backend.batteryRefreshes > refreshesBeforeConfirmation }
        picker("设备已连接，电量 76%").assertIsDisplayed()

        compose.runOnIdle {
            val current = backend.state.value
            backend.state.value = current.copy(devices = current.devices.map {
                if (it.identity.id == micro.id) it.copy(connected = false) else it
            })
        }
        picker("设备未连接").assertIsDisplayed()
        assertDeviceHeaderAlignment()
    }

    private fun assertDeviceHeaderAlignment() {
        fun bounds(part: String) = compose.onNodeWithTag("workbenchDevice$part", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val name = bounds("Name")
        val connection = bounds("Connection")
        val arrow = bounds("Expand")
        org.junit.Assert.assertEquals(name.center.y, connection.center.y, 1f)
        org.junit.Assert.assertEquals(name.center.y, arrow.center.y, 1f)
        org.junit.Assert.assertTrue(connection.right < name.left && name.right < arrow.left)
    }

    @Test fun backClosesDrawerBeforeLeavingMenuManager() {
        launch()
        val navigation = compose.onNodeWithContentDescription("打开导航")
        navigation.performClick()
        compose.onNodeWithText("自定义菜单").performScrollTo().performClick()
        navigation.performClick()
        compose.onNodeWithText("键织").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭导航").assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("键织").assertDoesNotExist()
        compose.onNodeWithText("自定义菜单").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("自定义菜单").assertDoesNotExist()
    }

    @Test fun backgroundPressIsIgnoredEvenAfterFocusReturns() {
        launch()
        fun press(control: TourBoxControl, sequence: Long) {
            compose.runOnIdle {
                backend.state.value = backend.state.value.copy(latestTourBoxPress = TourBoxPress(
                    tourBox.id, InputControl.TourBox(control.code, control.rotary), prefix = null, sequence = sequence,
                ))
            }
        }
        fun detail(title: String) = compose.onNode(
            hasContentDescription(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading),
            useUnmergedTree = true,
        ).performScrollTo().assertIsDisplayed()
        press(TourBoxControl.TOP, 1)
        detail("Top 顶键")
        compose.runOnIdle { focused = false }
        press(TourBoxControl.SHORT, 2)
        detail("Top 顶键")
        compose.runOnIdle { focused = true }
        detail("Top 顶键")
        press(TourBoxControl.SHORT, 3)
        detail("Short 短键")
    }

    private fun openHeatEditor() {
        compose.onNodeWithContentDescription("显示使用热力").performClick()
        compose.onNodeWithText("近 30 天").performClick()
        compose.onNodeWithText("筛选").performClick()
        compose.onNode(hasAnyAncestor(hasTestTag("usageFilter:设备")) and hasClickAction())
            .performScrollTo().performClick()
        compose.onNodeWithText(micro.name).performClick()
        compose.onNodeWithText("收起筛选").performScrollTo().performClick()
        compose.onNodeWithContentDescription("A").performClick()
        compose.onNodeWithText("编辑「画笔」映射").performScrollTo().performClick()
        compose.onNodeWithText("编辑绑定").assertIsDisplayed()
    }

    private fun assertHeatDetails() {
        compose.onNodeWithText("近 30 天 · 全部范围", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("A").assertIsSelected()
        compose.onNodeWithText("A · 使用明细").performScrollTo().assertIsDisplayed()
    }

    @Test fun crossDeviceAppEditRestoresHeatAndWorkspaceAfterRecreation() {
        val restore = launch()
        openHeatEditor()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithContentDescription("返回按键设置").performClick()
        assertHeatDetails()
        compose.onNodeWithText("编辑「画笔」映射").performScrollTo().performClick()
        compose.onNodeWithText("保存").performClick()
        assertHeatDetails()
        compose.onNodeWithContentDescription("隐藏使用热力").performClick()
        compose.onNodeWithTag("tourBoxDiagramDevice", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("全局").assertIsDisplayed()
    }

    @Test fun discardingAndDeletingReturnToTheSameHeatDetails() {
        launch()
        openHeatEditor()
        compose.onNode(hasText("启用映射") or hasContentDescription("启用映射")).performClick()
        compose.onNodeWithContentDescription("返回按键设置").performClick()
        compose.onNodeWithText("放弃更改").performClick()
        assertHeatDetails()
        val edit = compose.onNodeWithText("编辑「画笔」映射")
        edit.performScrollTo().performClick()
        compose.onNodeWithText("删除映射").performClick()
        compose.onNode(hasText("删除映射") and hasAnyAncestor(isDialog())).performClick()
        assertHeatDetails()
        edit.assertDoesNotExist()
    }
}
