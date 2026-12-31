package com.knj.keyweave.ui

import android.view.KeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.ConfigValidation
import com.knj.keyweave.model.CustomControlKind
import com.knj.keyweave.model.CustomDeviceControl
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidMode
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.PhysicalControl
import com.knj.keyweave.model.Rule as MappingRule
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.slotKey
import com.knj.keyweave.runtime.RuleRouter
import com.knj.keyweave.update.AppUpdateController
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class HidChordWorkbenchTest {
    @get:Rule val compose = createComposeRule()

    private val ctrl = InputControl.Key(KeyEvent.KEYCODE_CTRL_LEFT, 29)
    private val z = InputControl.Key(KeyEvent.KEYCODE_Z, 44)

    @Test fun w911ShowsTheCalibratedChordInTheRightPane() {
        val settings = HidSettings(bindings = listOf(PhysicalControl(16, ctrl), PhysicalControl(13, z)))
        verifyChord(
            DeviceIdentity("w911-chord", "W911", Transport.HID), ctrl, z, settings, "Ctrl → Z",
            diagramTag = "w911Device",
        )
    }

    @Test fun genericHidCanSaveAChordForADeviceWithNoExistingBindings() {
        verifyChord(
            DeviceIdentity("generic-chord", "Drawing keypad", Transport.HID), ctrl, z, HidSettings(), "Ctrl → Z",
            save = true,
        )
    }

    @Test fun addChordInTheDeviceOverviewListensToTheSelectedDevice() {
        val device = DeviceIdentity("selected-keypad", "Drawing keypad", Transport.HID)
        val other = DeviceIdentity("other-keypad", "Other keypad", Transport.HID)
        withWorkbench(device, width = 420, other = other, record = { target, _ ->
            assertEquals(device.id, target)
            UiLearnedInput(device, z, prefix = ctrl)
        }) {
            compose.onNodeWithText("添加组合键").assertIsDisplayed().performClick()
            compose.onNodeWithContentDescription("Ctrl → Z").assertIsDisplayed()
            compose.onNodeWithContentDescription("按下 · 添加绑定").assertIsDisplayed()
        }
    }

    @Test fun customUsbButtonSlotsOpenTheirChordDetail() {
        val device = DeviceIdentity("custom-chord", "USB keypad", Transport.HID)
        val prefix = slotKey(1)
        val key = slotKey(2)
        val template = CustomDeviceTemplate(
            "chord-layout", "USB keypad layout", boundDeviceIds = listOf(device.id), controls = listOf(
                CustomDeviceControl("left", CustomControlKind.BUTTON, "左键", .1f, .1f, .3f, .3f, press = prefix),
                CustomDeviceControl("right", CustomControlKind.BUTTON, "右键", .6f, .1f, .3f, .3f, press = key),
            ),
        )
        verifyChord(device, prefix, key, HidSettings(mode = HidMode.USB_BUTTONS), "左键 → 右键", template = template, save = true)
    }

    @Test fun allDevicesOpensAndSavesACalibratedChordOnANarrowScreen() {
        val device = DeviceIdentity("all-keypad", "Drawing keypad", Transport.HID)
        val settings = HidSettings(bindings = listOf(PhysicalControl(1, ctrl), PhysicalControl(2, z)))
        withWorkbench(device, settings, width = 420) { backend ->
            openAllDevices(device.name)
            compose.onNodeWithText("添加组合键").assertIsDisplayed().assertIsEnabled()
            emitChord(backend, device, ctrl, z)
            compose.onNodeWithContentDescription("K1 → K2").assertIsDisplayed()
            compose.onNodeWithContentDescription("按下 · 添加绑定").performClick()
            compose.onNodeWithText("新建映射").assertIsDisplayed()
            saveShortcut()
            compose.onNodeWithContentDescription("按下 · 编辑绑定").assertIsDisplayed()
            compose.runOnIdle {
                val restored = ConfigStore.decode(ConfigStore.encode(backend.state.value.config))
                val profile = restored.activeProfile
                assertEquals(listOf(device), profile.devices)
                val rule = profile.rules.single()
                assertEquals(Trigger(slotKey(2), prefix = slotKey(1)), rule.trigger)
                val router = RuleRouter().also { it.updateProfile(profile) }
                router.down(RuleRouter.Input("hid:1", slotKey(1)), 1, false, device.id, "com.paint")
                val match = router.down(RuleRouter.Input("hid:1", slotKey(2)), 2, false, device.id, "com.paint")
                assertEquals(rule, match.match.rule)
            }
        }
    }

    @Test fun allDevicesButtonShowsProgressAndCanRetryWithoutReplacingTheSingleKey() {
        val device = DeviceIdentity("recording-keypad", "Recording keypad", Transport.HID)
        val single = MappingRule("single", device.id, Trigger(z), action = OutputAction.System(SystemAction.BACK))
        val complete = CompletableDeferred<UiLearnedInput>()
        var attempts = 0
        withWorkbench(device, rules = listOf(single), record = { target, onPrefix ->
            assertEquals(null, target)
            onPrefix(UiLearnedInput(device, ctrl))
            if (++attempts == 1) awaitCancellation()
            complete.await()
        }) { backend ->
            openAllDevices(device.name)
            compose.onNode(hasText("全局") and hasClickAction()).performClick()
            compose.onNodeWithText("选择应用").performClick()
            compose.onNodeWithText("绘画软件").performClick()
            compose.onNodeWithText("添加组合键").performClick()
            compose.onNodeWithText("已按住 Ctrl").assertIsDisplayed()
            compose.onNode(hasText(device.name, substring = true) and hasAnyAncestor(isDialog())).assertIsDisplayed()
            compose.onNodeWithText("取消").performClick()
            compose.onNodeWithText("正在录入").assertDoesNotExist()
            compose.onNodeWithContentDescription("返回映射总览").assertDoesNotExist()

            compose.onNodeWithText("添加组合键").performClick()
            compose.onNodeWithText("已按住 Ctrl").assertIsDisplayed()
            compose.runOnIdle { complete.complete(UiLearnedInput(device, z, prefix = ctrl)) }
            compose.onNodeWithContentDescription("Ctrl → Z").assertIsDisplayed()
            compose.onNodeWithContentDescription("按下 · 添加绑定").performClick()
            saveShortcut()
            compose.runOnIdle {
                val config = backend.state.value.config
                ConfigValidation.validate(config)
                assertEquals(single, config.activeProfile.rules.first { it.id == single.id })
                val chord = config.activeProfile.rules.first { it.id != single.id }
                assertEquals(Trigger(z, prefix = ctrl), chord.trigger)
                assertEquals("com.paint", chord.packageName)
            }
            compose.onNodeWithContentDescription("返回映射总览").performClick()
            emitChord(backend, device, ctrl, z, firstSequence = 4)
            compose.onNodeWithContentDescription("按下 · 编辑绑定").assertIsDisplayed()
        }
    }

    @Test fun searchFocusAndKeysFromSeparateDevicesLeaveTheOverviewOpen() {
        val device = DeviceIdentity("focused-keypad", "First keypad", Transport.HID)
        val other = DeviceIdentity("second-keypad", "Second keypad", Transport.HID)
        withWorkbench(device, other = other) { backend ->
            openAllDevices(device.name)
            val first = UiHidSignal(device.id, ctrl, down = true, repeat = false, sequence = 1)
            emit(backend, first)
            emit(backend, UiHidSignal(other.id, z, down = true, repeat = false, sequence = 2))
            compose.onNodeWithContentDescription("返回映射总览").assertDoesNotExist()
            compose.onNode(hasSetTextAction()).performClick()
            emit(backend, first.copy(key = z, sequence = 3, heldKeys = setOf(ctrl, z)))
            compose.onNode(hasSetTextAction()).assertIsFocused()
            compose.onNodeWithContentDescription("返回映射总览").assertDoesNotExist()
        }
    }

    private fun verifyChord(
        device: DeviceIdentity,
        prefix: InputControl.Key,
        key: InputControl.Key,
        settings: HidSettings,
        title: String,
        template: CustomDeviceTemplate? = null,
        diagramTag: String? = null,
        save: Boolean = false,
    ) = withWorkbench(device, settings, template) { backend ->
        emitChord(backend, device, prefix, key)
        val detail = compose.onNodeWithContentDescription(title).assertIsDisplayed().getUnclippedBoundsInRoot()
        diagramTag?.let { tag ->
            val diagram = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("The chord detail should open to the right of the diagram", detail.left > diagram.right)
        }
        compose.onNodeWithContentDescription("按下 · 添加绑定").performClick()
        compose.onNodeWithText(if (device.padDiagram == null) "新建映射" else "新增绑定").assertIsDisplayed()
        compose.onNodeWithText("更换前缀").assertIsDisplayed()
        if (save) {
            saveShortcut()
            compose.runOnIdle {
                val config = backend.state.value.config
                ConfigValidation.validate(config)
                val profile = config.activeProfile
                assertEquals(listOf(device), profile.devices)
                assertEquals(Trigger(key, prefix = prefix), profile.rules.single().trigger)
            }
        }
    }

    private fun withWorkbench(
        device: DeviceIdentity,
        settings: HidSettings = HidSettings(),
        template: CustomDeviceTemplate? = null,
        width: Int = 1280,
        other: DeviceIdentity? = null,
        rules: List<MappingRule> = emptyList(),
        record: suspend (String?, (UiLearnedInput?) -> Unit) -> UiLearnedInput = { _, _ -> error("Unused") },
        check: (CalibrationHost) -> Unit,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("mapper_workspace", 0)
        val previous = prefs.getString("recent_device", null)
        val scope = MainScope()
        val backend = CalibrationHost(device)
        val initial = backend.state.value
        backend.state.value = initial.copy(
            config = initial.config.copy(
                hidSettings = mapOf(device.id to settings), customDevices = listOfNotNull(template),
            ).changeProfile(initial.config.activeProfileId) {
                it.copy(devices = listOf(device).filter { rules.isNotEmpty() }, rules = rules)
            },
            devices = initial.devices + listOfNotNull(other?.let { UiDevice(it) }),
            devicesLoaded = true, accessibility = AccessibilityStatus.CONNECTED,
        )
        val host = object : UiHost by backend {
            override val updates = AppUpdateController(context, scope)
            override suspend fun learnHidChord(deviceId: String?, onPrefix: (UiLearnedInput?) -> Unit) =
                record(deviceId, onPrefix)
        }
        try {
            prefs.edit().putString("recent_device", encodeRecentDevice(device)).commit()
            compose.setContent {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 800.dp))) {
                    MapperApp(host, tourBoxLaunchRequest = 0)
                }
            }
            compose.onNode(hasText(template?.name ?: device.name) and hasStateDescription("设备已连接")).assertIsDisplayed()

            check(backend)
        } finally {
            prefs.edit().putString("recent_device", previous).commit()
            scope.cancel()
        }
    }

    private fun openAllDevices(deviceName: String) {
        compose.onNode(hasText(deviceName) and hasStateDescription("设备已连接")).performClick()
        compose.onNode(hasText("所有设备") and hasAnyAncestor(isPopup())).performClick()
    }

    private fun emitChord(
        backend: CalibrationHost,
        device: DeviceIdentity,
        prefix: InputControl.Key,
        key: InputControl.Key,
        firstSequence: Long = 1,
    ) {
        val first = UiHidSignal(device.id, prefix, down = true, repeat = false, sequence = firstSequence)
        emit(backend, first)
        compose.onNodeWithContentDescription("返回映射总览").assertDoesNotExist()
        val chord = first.copy(key = key, heldKeys = setOf(prefix, key), sequence = firstSequence + 1)
        emit(backend, chord, chord.copy(down = false, heldKeys = emptySet(), sequence = firstSequence + 2))
    }

    private fun emit(backend: CalibrationHost, press: UiHidSignal, latest: UiHidSignal = press) {
        compose.runOnIdle { backend.state.value = backend.state.value.copy(hidSignal = latest, recentHidPress = press) }
    }

    private fun saveShortcut() {
        compose.onNodeWithText("选择按键").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Z").performScrollTo().performClick()
        compose.onNodeWithText("应用").performClick()
        compose.onNodeWithText("保存映射").performClick()
    }
}
