package com.knj.keyweave.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.knj.keyweave.model.*
import java.io.Closeable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HidCalibrationPanelTest {
    @get:Rule val compose = createComposeRule()
    private val device = DeviceIdentity("pad", "测试键盘", Transport.HID)
    private val first = InputControl.Key(29, 30)
    private val host = CalibrationHost(device)

    @Composable
    private fun DeviceScreen(backend: UiHost) {
        val state = backend.state.collectAsState().value
        MaterialTheme {
            DevicesPage(
                host = backend, state = state, profile = state.config.activeProfile,
                capturing = false, captureDeviceId = null, ready = true,
                tourBoxModel = TourBoxDiagramModel.ELITE_PLUS, onTourBoxModelPicker = {},
                onAccess = {}, onDeviceAction = { _, _ -> }, onLearn = { _, _ -> },
                quickStart = {}, onConfigureTourBox = {},
            )
        }
    }

    private fun open() {
        compose.setContent {
            DeviceScreen(host)
        }
        tap("诊断与校准")
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performScrollTo().performClick()
    }

    @Test fun joyConDiagnosticsShowsVoltageAndCanRefreshWithOnlyAnOriginalLevel() {
        val right = DeviceIdentity("joycon-right", "Joy-Con (R)", Transport.HID, 0x057e, 0x2007)
        val backend = object : CalibrationHost(right) {
            private var reads = 0
            override suspend fun readJoyConBatterySample(device: DeviceIdentity): JoyConBatterySample {
                assertEquals(right, device)
                return if (++reads == 1) JoyConBatterySample(0x76, 3763) else JoyConBatterySample(0x86, null)
            }
        }
        backend.state.value = backend.state.value.copy(
            keyboardReady = true, deviceBatteries = mapOf(right.id to joyConBattery(0x76)),
        )
        compose.setContent { DeviceScreen(backend) }
        compose.onNodeWithText("设备电量 · 约 75% · 充电中").performScrollTo().assertIsDisplayed()
        tap("诊断与校准")
        compose.onNodeWithText("原始档位 · 中档（3/4） · 充电中").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("电池电压 · 约 3763 mV").performScrollTo().assertIsDisplayed()
        val continuousSampling = compose.onNodeWithText("连续采样（每分钟）").performScrollTo()
        continuousSampling.assertIsNotSelected().performClick().assertIsSelected()
        continuousSampling.performClick().assertIsNotSelected()
        tap("刷新电池数据")
        compose.onNodeWithText("原始档位 · 满档（4/4） · 未充电").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("电池电压 · 暂不可读").performScrollTo().assertIsDisplayed()
    }

    @Test fun q36TakeoverDefaultsOnAndCanBeDisabledOrReenabled() {
        val q36 = DeviceIdentity("q36-k", "Q36 Pro for KM Keyboard", Transport.HID)
        val q36Host = CalibrationHost(q36)
        val settings = HidSettings(bindings = listOf(PhysicalControl(15, first)))
        q36Host.state.value = q36Host.state.value.copy(
            config = MappingConfig(hidSettings = mapOf(q36.id to settings)),
        )
        compose.setContent {
            DeviceScreen(q36Host)
        }
        tap("诊断与校准")
        val toggle = compose.onNodeWithText("接管 Q36 按键").performScrollTo()
        toggle.assertIsOn()
        compose.onNodeWithText("读取 L3 和原始按键。未映射按键的板载键鼠功能和宏需在 KeyWeave 中配置。")
            .assertExists()
        toggle.performClick().assertIsOff()
        compose.runOnIdle { assertEquals(0, q36Host.writes) }
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle {
            assertEquals(1, q36Host.writes)
            assertEquals(settings.copy(q36InputEnabled = false),
                q36Host.state.value.config.hidSettings.getValue(q36.id))
        }

        tap("诊断与校准")
        val reopenedToggle = compose.onNodeWithText("接管 Q36 按键").performScrollTo()
        reopenedToggle.assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle {
            assertEquals(2, q36Host.writes)
            assertEquals(settings.copy(q36InputEnabled = true),
                q36Host.state.value.config.hidSettings.getValue(q36.id))
        }
    }

    @Test fun joyConRumbleShowsAvailabilityTestsDraftAndSavesPerDevice() {
        val joyCon = DeviceIdentity("joycon-right", "Nintendo Switch Right Joy-Con", Transport.HID)
        val rumbleHost = object : CalibrationHost(joyCon) {
            val tests = mutableListOf<Triple<DeviceIdentity, JoyConRumbleSettings, Boolean>>()
            val cancelled = mutableListOf<DeviceIdentity>()

            override fun testJoyConRumble(device: DeviceIdentity, settings: JoyConRumbleSettings, repeat: Boolean) {
                tests += Triple(device, settings, repeat)
            }

            override fun cancelJoyConRumbleTest(device: DeviceIdentity) {
                cancelled += device
            }
        }
        rumbleHost.state.value = rumbleHost.state.value.copy(
            joyConRumbleStatus = mapOf(joyCon.id to UiJoyConRumbleStatus(
                available = false, message = "HID 写入不可用",
            )),
        )
        compose.setContent { DeviceScreen(rumbleHost) }
        tap("诊断与校准")
        compose.onNodeWithText("震动反馈").performClick()

        compose.onNodeWithText("HID 写入不可用").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("测试单击").assertIsNotEnabled()
        compose.onNodeWithText("测试连发").assertIsNotEnabled()
        compose.runOnIdle {
            rumbleHost.state.value = rumbleHost.state.value.copy(
                joyConRumbleStatus = mapOf(joyCon.id to UiJoyConRumbleStatus(
                    available = true, message = "已连接 · HID 震动可用",
                )),
            )
        }

        compose.onNodeWithText("已连接 · HID 震动可用").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("清脆刻度").performScrollTo().assertIsSelected()
        compose.onNodeWithText("震动时长", substring = true).assertDoesNotExist()
        tap("强烈")
        tap("测试单击")
        tap("测试连发")
        val crisp = JoyConRumbleSettings(intensity = JoyConRumbleIntensity.STRONG)
        compose.runOnIdle {
            assertEquals(listOf(Triple(joyCon, crisp, false), Triple(joyCon, crisp, true)), rumbleHost.tests)
            assertEquals(0, rumbleHost.writes)
        }
        compose.onNodeWithText("体感").performClick()
        compose.runOnIdle { assertEquals(listOf(joyCon), rumbleHost.cancelled) }
        compose.onNodeWithText("震动反馈").performClick()
        tap("自定义")
        compose.onNodeWithText("震动时长 30 ms").performScrollTo().assertIsDisplayed()
        tap("测试连发")
        val custom = crisp.copy(mode = JoyConRumbleMode.CUSTOM)
        compose.runOnIdle { assertEquals(Triple(joyCon, custom, true), rumbleHost.tests.last()) }
        tap("启用震动反馈")
        compose.onNodeWithText("测试连发").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(listOf(joyCon, joyCon), rumbleHost.cancelled)
        }
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle {
            assertEquals(1, rumbleHost.writes)
            assertEquals(
                custom.copy(enabled = false),
                rumbleHost.state.value.config.hidSettings.getValue(joyCon.id).joyConRumble,
            )
        }
        tap("诊断与校准")
        compose.onNodeWithText("震动反馈").performClick()
        tap("启用震动反馈")
        tap("测试连发")
        compose.runOnIdle { rumbleHost.state.value = rumbleHost.state.value.copy(devices = emptyList()) }
        compose.runOnIdle { assertEquals(listOf(joyCon, joyCon, joyCon), rumbleHost.cancelled) }
        compose.onNodeWithText("测试连发").assertIsNotEnabled()
    }

    @Test fun joyConSleepSavesTheSelectedControllerAndShowsBridgeStatus() {
        val left = DeviceIdentity("left-joycon", "Nintendo Switch Left Joy-Con", Transport.HID, 0x057e, 0x2006)
        val right = DeviceIdentity("right-joycon", "Nintendo Switch Right Joy-Con", Transport.HID, 0x057e, 0x2007)
        val sleepHost = CalibrationHost(left)
        val rightSettings = HidSettings(joyConSleep = JoyConSleepSettings(enabled = true, idleMinutes = 30))
        sleepHost.state.value = sleepHost.state.value.copy(
            config = MappingConfig(hidSettings = mapOf(right.id to rightSettings)),
            accessibility = AccessibilityStatus.CONNECTED,
            keyboardReady = true,
            joyConSleepStatus = mapOf(left.id to "系统未开放 Joy-Con HID 写入权限"),
        )
        compose.setContent { DeviceScreen(sleepHost) }
        tap("诊断与校准")
        compose.onNodeWithText("休眠").performClick()
        compose.onNodeWithText("自动休眠").assertIsOff().performClick()
        compose.onNodeWithText("10 分钟").assertIsSelected()
        tap("5 分钟")
        compose.onNodeWithText("保存后应用休眠设置").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle {
            assertEquals(JoyConSleepSettings(true, 5), sleepHost.state.value.config.hidSettings.getValue(left.id).joyConSleep)
            assertEquals(rightSettings, sleepHost.state.value.config.hidSettings.getValue(right.id))
        }
        tap("诊断与校准")
        compose.onNodeWithText("休眠").performClick()
        compose.onNodeWithText("自动休眠").assertIsOn()
        compose.onNodeWithText("5 分钟").assertIsSelected()
        compose.onNodeWithText("系统未开放 Joy-Con HID 写入权限").performScrollTo().assertIsDisplayed()
    }

    @Test fun cancellingQ36TakeoverDiscardsTheDraft() {
        val q36 = DeviceIdentity("q36-k", "Q36 Pro for KM Keyboard", Transport.HID)
        val q36Host = CalibrationHost(q36)
        compose.setContent {
            DeviceScreen(q36Host)
        }
        tap("诊断与校准")
        tap("接管 Q36 按键")
        compose.onNodeWithText("取消").performClick()
        tap("诊断与校准")
        compose.onNodeWithText("接管 Q36 按键").performScrollTo().assertIsOn()
        compose.runOnIdle {
            assertEquals(0, q36Host.writes)
            assertEquals(emptyMap<String, HidSettings>(), q36Host.state.value.config.hidSettings)
        }
    }

    @Test fun q36FirmwareCanBeReadWrittenAndSavedFromItsOwnPage() {
        val q36 = DeviceIdentity("q36-k", "Q36 Pro for KM Keyboard", Transport.HID)
        val firmware = Q36MotionSettings(listOf(5, 0x21, 0x17, 7, 10, 0), firmwareRevision = "1.00.00")
        val q36Host = object : CalibrationHost(q36) {
            override suspend fun readQ36Motion(device: DeviceIdentity, progress: (String) -> Unit): Q36MotionSettings {
                assertEquals(q36, device)
                return firmware
            }

            override suspend fun writeQ36Motion(
                device: DeviceIdentity, settings: Q36MotionSettings, progress: (String) -> Unit,
            ): Q36MotionSettings {
                assertEquals(q36, device)
                assertEquals(firmware, settings)
                return settings
            }
        }
        compose.setContent {
            DeviceScreen(q36Host)
        }
        tap("诊断与校准")
        compose.onNodeWithText("从手柄读取").assertDoesNotExist()
        compose.onNodeWithText("固件").assertIsDisplayed().performClick()
        compose.onNodeWithText("保存到手柄").assertIsNotEnabled()
        tap("从手柄读取")
        compose.onNodeWithText(firmware.firmwareRevision).assertIsDisplayed()
        tap("保存到手柄")
        compose.onNodeWithText("已保存到手柄，并通过回读校验").assertExists()
        compose.onNodeWithText("体感").performClick()
        compose.onNodeWithText("已读取固件参数 · 左摇杆").assertIsDisplayed()
        compose.onNodeWithText("保存").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, q36Host.writes)
            assertEquals(firmware, q36Host.state.value.config.hidSettings.getValue(q36.id).q36Motion)
        }
    }

    @Test fun q36TakeoverIsHiddenForOtherInputProfiles() {
        compose.setContent {
            DeviceScreen(host)
        }
        for (name in listOf(device.name, "ShanWan Q36 Pro", "Q36 Pro XInput", "Q36 Pro for KM Mouse")) {
            compose.runOnIdle {
                host.state.value = host.state.value.copy(devices = listOf(UiDevice(device.copy(name = name))))
            }
            tap("诊断与校准")
            compose.onNodeWithText("接管 Q36 按键").assertDoesNotExist()
            compose.onNodeWithText("取消").performClick()
        }
    }

    @Test fun legacyCanvasSettingsArePreservedWithoutExposingRemovedControls() {
        val gyro = GyroSettings(
            legacyCanvasButtonCode = 102,
            legacyCanvasShortcutsByPackage = mapOf("com.paint" to GyroCanvasShortcuts(20, 21, 81, 69)),
        )
        val config = MappingConfig(hidSettings = mapOf(device.id to HidSettings(gyro = gyro)))
        host.state.value = host.state.value.copy(config = config)
        open()
        compose.onNodeWithText("画布").assertDoesNotExist()
        compose.onNodeWithText("体感").performClick()
        compose.onNodeWithText("陀螺仪控制").assertExists()
        compose.onNodeWithText("启用陀螺仪控制").performScrollTo().assertIsOff()
        compose.onNodeWithText("工具轮按住键码").performScrollTo().assertTextContains("0")
        for (text in listOf("画布", "选择绘画应用", "更换应用", "顺时针旋转键码", "绘画软件", "com.paint")) {
            compose.onNodeWithText(text).assertDoesNotExist()
        }
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle {
            assertEquals(0, host.writes)
            assertEquals(config, host.state.value.config)
        }
    }

    @Test fun savingGyroSettingsPreservesAllLegacyCanvasShortcuts() {
        val gyro = GyroSettings(
            wheelButtonCode = 101,
            legacyCanvasButtonCode = 102,
            deadZoneRadiansPerSecond = .2f,
            sensitivity = 1.4f,
            legacyCanvasShortcutsByPackage = mapOf(
                "com.paint" to GyroCanvasShortcuts(20, 21, 81, 69),
                "com.sketch" to GyroCanvasShortcuts(22, 23, 24, 25),
            ),
        )
        val settings = HidSettings(bindings = listOf(PhysicalControl(1, first)), gyro = gyro)
        val config = MappingConfig(hidSettings = mapOf(device.id to settings))
        host.state.value = host.state.value.copy(config = config)
        open()
        compose.onNodeWithText("体感").performClick()
        compose.onNodeWithText("启用陀螺仪控制").performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText("工具轮按住键码").performScrollTo().performTextReplacement("102")
        compose.runOnIdle {
            assertEquals(0, host.writes)
            assertEquals(config, host.state.value.config)
        }
        compose.onNodeWithText("保存").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, host.writes)
            assertEquals(settings.copy(gyro = gyro.copy(enabled = true, wheelButtonCode = 102)),
                host.state.value.config.hidSettings.getValue(device.id))
        }
        tap("诊断与校准")
        compose.onNodeWithText("体感").performClick()
        compose.onNodeWithText("启用陀螺仪控制").performScrollTo().assertIsOn()
        compose.onNodeWithText("工具轮按住键码").performScrollTo().assertTextContains("102")
        compose.onNodeWithText("画布").assertDoesNotExist()
        compose.onNodeWithText("顺时针旋转键码").assertDoesNotExist()
    }

    @Test fun savingGripCalibrationPreservesLegacySettingsForUninstalledAppsAndForegroundChanges() {
        host.apps = emptyList()
        val gyro = GyroSettings(
            enabled = true,
            wheelButtonCode = 101,
            legacyCanvasButtonCode = 102,
            legacyCanvasShortcutsByPackage = mapOf("com.paint" to GyroCanvasShortcuts(20, 21, 81, 69)),
        )
        val settings = HidSettings(gyro = gyro)
        val config = MappingConfig(hidSettings = mapOf(device.id to settings))
        host.state.value = host.state.value.copy(config = config, foregroundPackage = "com.paint")
        open()
        compose.onNodeWithText("体感").performClick()
        compose.onNodeWithText("当前握持：沿用设备图").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("顺时针竖直").performScrollTo().performClick().assertIsSelected()
        compose.runOnIdle {
            host.state.value = host.state.value.copy(foregroundPackage = "com.other")
        }
        compose.onNodeWithText("顺时针竖直").assertIsSelected()
        compose.onNodeWithText("当前握持：顺时针竖直").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("选择绘画应用").assertDoesNotExist()
        compose.onNodeWithText("com.paint").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(0, host.writes)
            assertEquals(config, host.state.value.config)
        }
        compose.onNodeWithText("保存").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, host.writes)
            assertEquals(settings.copy(gyro = gyro.copy(
                gripCalibration = GyroGripCalibration(calibrated = true, rotationQuarterTurns = 1),
            )), host.state.value.config.hidSettings.getValue(device.id))
            assertEquals("com.other", host.state.value.foregroundPackage)
        }
        tap("诊断与校准")
        compose.onNodeWithText("体感").performClick()
        compose.onNodeWithText("顺时针竖直").performScrollTo().assertIsSelected()
    }

    @Test fun duplicateStopsSequenceAndSavesOnlyAcceptedSlots() {
        open()
        compose.onNodeWithText("校准").performClick()
        host.signals.trySend(first)
        host.signals.trySend(InputControl.Key(30, 30))
        tap("从此逐项录入")
        compose.onNodeWithText("信号重复，已用于K1").assertExists()
        compose.onNodeWithText("当前 · K2").assertExists()
        val second = InputControl.Key(29, 31)
        host.signals.trySend(second)
        tap("单项录入")
        compose.onNodeWithText("同时迁移此设备已保存的映射").assertIsOff()
        compose.runOnIdle { assertEquals(0, host.writes) }
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle {
            assertEquals(1, host.writes)
            assertEquals(listOf(PhysicalControl(1, first), PhysicalControl(2, second)),
                host.state.value.config.hidSettings.getValue(device.id).bindings)
        }
    }

    @Test fun knobHighlightIsDeviceScopedAndCancelDiscardsDraft() {
        open()
        compose.onNodeWithText("校准").performClick()
        tap("旋钮")
        host.signals.trySend(first)
        tap("单项录入")
        compose.runOnIdle { host.emit("other", first) }
        compose.onNodeWithText("R1 按压 · 按下").assertDoesNotExist()
        compose.runOnIdle { host.emit(device.id, first) }
        compose.onAllNodesWithText("R1 按压 · 按下").assertCountEquals(2)
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertEquals(0, host.writes) }
    }

    @Test fun savedUsbModeCanRequestAccessAgain() {
        host.state.value = host.state.value.copy(
            config = MappingConfig(hidSettings = mapOf(device.id to HidSettings(HidMode.USB_BUTTONS))),
            accessibility = AccessibilityStatus.CONNECTED,
        )
        open()
        compose.onNodeWithText("按钮测试").assertIsNotEnabled()
        tap("重新连接并授权 USB")
        compose.runOnIdle { assertEquals(device.id, host.reconnectId) }
    }

    @Test fun permissionPauseKeepsObserverUntilStop() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                DeviceScreen(host)
            }
        }
        tap("诊断与校准")
        tap("更多诊断")
        tap("蓝牙 LE")
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        compose.runOnIdle {
            assertEquals(emptyList<String>(), host.closed)
            owner.lifecycle.currentState = Lifecycle.State.CREATED
        }
        compose.runOnIdle { assertEquals(listOf("ble"), host.closed) }
    }

    @Test fun switchingSourceAndDisconnectCloseObservers() {
        open()
        tap("更多诊断")
        tap("内核")
        tap("按钮测试")
        compose.runOnIdle {
            assertEquals(listOf("kernel"), host.closed)
            host.state.value = host.state.value.copy(devices = emptyList())
        }
        compose.runOnIdle { assertEquals(listOf("kernel", "buttons"), host.closed) }
        compose.onNodeWithText("校准").performClick()
        compose.onNodeWithText("单项录入").performScrollTo().assertIsNotEnabled()
    }

    @Test fun switchingPagesClosesDiagnosticsAndKeepsCalibrationDraftUntilSave() {
        open()
        compose.onNodeWithText("固件").assertDoesNotExist()
        compose.onNodeWithText("按钮测试").performClick()
        compose.onNodeWithText("校准").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("buttons"), host.closed) }
        host.signals.trySend(first)
        tap("单项录入")
        compose.onNodeWithText("体感").assertIsDisplayed().performClick()
        compose.onNodeWithText("校准").assertIsDisplayed().performClick()
        compose.onNodeWithText("清除本项").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("保存").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, host.writes)
            assertEquals(listOf(PhysicalControl(1, first)), host.state.value.config.hidSettings.getValue(device.id).bindings)
        }
    }
}

internal open class CalibrationHost(private val device: DeviceIdentity) : UiHost {
    override fun toggleDeviceDiagram(diagram: DeviceDiagram) = Unit
    override suspend fun pickMouseDragAnchor(
        packageName: String,
        layout: com.knj.keyweave.model.TouchLayout,
    ): com.knj.keyweave.model.MouseDragAnchor? = null
    override val state = MutableStateFlow(UiState(MappingConfig(), devices = listOf(UiDevice(device))))
    val signals = Channel<InputControl.Key>(Channel.UNLIMITED)
    val closed = mutableListOf<String>()
    val observers = mutableMapOf<String, (String) -> Unit>()
    var apps = listOf(UiApp("com.paint", "绘画软件"), UiApp("com.sketch", "速写软件"))
    var usageRows = emptyList<com.knj.keyweave.model.UsageAggregate>()
    var inputUsageRows = emptyList<com.knj.keyweave.model.InputUsageAggregate>()
    var writes = 0

    fun emit(id: String, key: InputControl.Key) {
        state.value = state.value.copy(hidSignal = UiHidSignal(id, key, down = true, repeat = false))
    }

    override suspend fun learnSignal(deviceId: String): InputControl.Key {
        assertEquals(device.id, deviceId)
        return signals.receive()
    }

    var reconnectId: String? = null
    override fun reconnectUsb(deviceId: String) { reconnectId = deviceId }

    override fun observeHid(device: DeviceIdentity, source: String, update: (String) -> Unit): Closeable {
        assertEquals(this.device, device)
        observers[source] = update
        return Closeable {
            observers.remove(source)
            closed.add(source)
        }
    }

    override suspend fun updateConfig(transform: (MappingConfig) -> MappingConfig) {
        writes++
        state.value = state.value.copy(config = transform(state.value.config))
    }

    override val updates: com.knj.keyweave.update.AppUpdateController get() = error("Unused")
    override suspend fun learnInput(deviceId: String?) = error("Unused")
    override suspend fun learnHidChord(deviceId: String?, onPrefix: (UiLearnedInput?) -> Unit): UiLearnedInput =
        error("Unused")
    override suspend fun probeInput() = error("Unused")
    override suspend fun listApps() = apps
    override suspend fun deviceAction(action: UiDeviceAction, candidate: String?) = error("Unused")
    override suspend fun openAccess(kind: UiAccess) = error("Unused")
    override suspend fun recordTouch(packageName: String, layout: TouchLayout) = error("Unused")
    override suspend fun testTouch(variant: TouchVariant) = error("Unused")
    override suspend fun pickImport() = error("Unused")
    override suspend fun applyImport(preview: UiImportPreview, asGlobal: Boolean) = error("Unused")
    override suspend fun exportConfig() = error("Unused")
    override suspend fun clearUsageStats() = error("Unused")
    override suspend fun exportUsageStats() = error("Unused")
    override suspend fun queryUsageStats(filter: com.knj.keyweave.model.UsageFilter) = usageRows
    override suspend fun queryInputUsageStats(filter: com.knj.keyweave.model.UsageFilter) = inputUsageRows
}
