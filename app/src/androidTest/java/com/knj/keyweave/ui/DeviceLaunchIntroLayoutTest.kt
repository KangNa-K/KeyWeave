package com.knj.keyweave.ui

import android.animation.ValueAnimator
import android.view.KeyEvent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.PhysicalControl
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Transport
import com.knj.keyweave.tourbox.TourBoxControl.TOP
import com.knj.keyweave.update.AppUpdateController
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@OptIn(ExperimentalTestApi::class)
@RunWith(Parameterized::class)
class DeviceLaunchIntroLayoutTest(private val device: DeviceIdentity) {
    @get:Rule val compose = createComposeRule()

    private val launchRequest = mutableStateOf(0)
    private val pad get() = device.padDiagram
    private val diagramTag get() = pad?.let { "${it.key}Device" } ?: "tourBoxDiagramDevice"
    private val keyLabelTag get() = pad?.let { "${it.key}Label:5" } ?: "tourBoxLabel:${TOP.id}"
    private val keyDescription get() = if (pad != null) "A" else TOP.label()
    private val overviewBackDescription get() = if (pad != null) "返回映射总览" else "返回设备总览"
    private val introMatcher = hasContentDescription("开场动画", substring = true)
    private val quickStartText = "快速开始 · 连接设备、检查授权并试按"
    private val backgroundText = "后台运行受限，系统可能停止映射。建议将电池用量设为「不受限制」。"

    @Test fun overviewReentryAnimatesExistingDeviceAtItsSettledBounds() = withWorkspace {
        val originalBounds = deviceBounds()
        repeat(2) { assertReturnAnimatesExistingDevice(originalBounds) }
    }

    @Test fun selectedKeyReentryKeepsPadDetailAndAnimatesInPlace() = withWorkspace {
        compose.onNodeWithTag(keyLabelTag).performClick()
        compose.onNodeWithContentDescription(overviewBackDescription).assertIsDisplayed()
        val selectedBounds = if (pad != null) deviceBounds() else null
        assertReturnAnimatesExistingDevice(selectedBounds) {
            if (pad != null) {
                realKey().assertIsSelected()
                compose.onNodeWithContentDescription(overviewBackDescription, useUnmergedTree = true).assertIsDisplayed()
                compose.onNodeWithTag("bindingDetailPane", useUnmergedTree = true).assertIsDisplayed()
            } else {
                // TourBox intentionally resets selection on each foreground launch.
                realKey().assertIsNotSelected()
                compose.onNodeWithContentDescription(overviewBackDescription, useUnmergedTree = true).assertDoesNotExist()
            }
        }
    }

    @Test fun quickStartHintKeepsLayoutSpaceThroughoutReentry() = withWorkspace(
        accessibility = AccessibilityStatus.OFF,
    ) {
        val hint = compose.onNodeWithText(quickStartText, useUnmergedTree = true)
        val hintBounds = hint.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertReturnAnimatesExistingDevice(deviceBounds()) {
            assertBoundsEqual("Quick-start placeholder", hintBounds, hint.getUnclippedBoundsInRoot())
        }
        hint.assertIsDisplayed()
    }

    @Test fun backgroundRestrictionHintKeepsLayoutSpaceThroughoutReentry() = withWorkspace(
        backgroundRestricted = true,
    ) {
        val hint = compose.onNodeWithText(backgroundText, useUnmergedTree = true)
        val hintBounds = hint.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertReturnAnimatesExistingDevice(deviceBounds()) {
            assertBoundsEqual("Battery hint placeholder", hintBounds, hint.getUnclippedBoundsInRoot())
        }
        hint.assertIsDisplayed()
        compose.onNodeWithText("电池设置").assertIsDisplayed()
    }

    @Test fun bothHintsKeepLayoutSpaceThroughoutReentry() = withWorkspace(
        accessibility = AccessibilityStatus.OFF,
        backgroundRestricted = true,
    ) {
        val quickStart = compose.onNodeWithText(quickStartText, useUnmergedTree = true)
        val battery = compose.onNodeWithText(backgroundText, useUnmergedTree = true)
        val quickStartBounds = quickStart.assertIsDisplayed().getUnclippedBoundsInRoot()
        val batteryBounds = battery.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertReturnAnimatesExistingDevice(deviceBounds()) {
            assertBoundsEqual("Quick-start placeholder", quickStartBounds, quickStart.getUnclippedBoundsInRoot())
            assertBoundsEqual("Battery hint placeholder", batteryBounds, battery.getUnclippedBoundsInRoot())
        }
    }

    @Test fun heatWorkbenchReentryPreservesHeatAndSkipsIntro() = withWorkspace {
        compose.onNodeWithContentDescription("显示使用热力").performClick()
        val heat = compose.onNodeWithTag("usageHeatWorkbench")
        val statistics = compose.onNodeWithTag("usageHeatStatistics")
        val heatBounds = heat.assertIsDisplayed().getUnclippedBoundsInRoot()
        val statisticsBounds = statistics.assertIsDisplayed().getUnclippedBoundsInRoot()
        val diagramBounds = deviceBounds()
        assertReturnSkipsIntro {
            heat.assertIsDisplayed()
            compose.onNodeWithContentDescription("隐藏使用热力").assertIsDisplayed()
            assertBoundsEqual("Heat workbench", heatBounds, heat.getUnclippedBoundsInRoot())
            assertBoundsEqual("Heat statistics", statisticsBounds, statistics.getUnclippedBoundsInRoot())
            assertBoundsEqual("Heat device", diagramBounds, deviceBounds())
            assertSingleDevice()
        }
        compose.onNodeWithContentDescription("隐藏使用热力").performClick()
        heat.assertDoesNotExist()
        compose.onAllNodes(introMatcher, useUnmergedTree = true).assertCountEquals(0)
        assertReturnAnimatesExistingDevice(deviceBounds())
    }

    @Test fun deviceInspectionReentryPreservesPageAndSkipsIntro() = withWorkspace {
        val selectedName = if (pad == null) TourBoxDiagramModel.ELITE_PLUS.title else device.name
        compose.onNode(hasText(selectedName) and hasStateDescription("设备已连接")).performClick()
        compose.onNodeWithText("设备检查与试按").performClick()
        val heading = compose.onNodeWithText("设备检查")
        val headingBounds = heading.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertReturnSkipsIntro {
            heading.assertIsDisplayed()
            assertBoundsEqual("Device inspection page", headingBounds, heading.getUnclippedBoundsInRoot())
        }
    }

    @Test fun bindingEditorReentryPreservesDraftAndSkipsIntro() = withWorkspace {
        compose.onNodeWithTag(keyLabelTag).performClick()
        compose.onNodeWithContentDescription("按下 · 添加绑定").performClick()
        val heading = compose.onNodeWithText("新增绑定")
        val headingBounds = heading.assertIsDisplayed().getUnclippedBoundsInRoot()
        val headingId = heading.fetchSemanticsNode().id
        val dialogCount = compose.onAllNodes(isDialog(), useUnmergedTree = true).fetchSemanticsNodes().size
        assertReturnSkipsIntro(dialogCount) {
            heading.assertIsDisplayed()
            assertEquals("Preserve the open binding editor", headingId, heading.fetchSemanticsNode().id)
            assertBoundsEqual("Binding editor", headingBounds, heading.getUnclippedBoundsInRoot())
        }
    }

    @Test fun settingsDialogReentryPreservesTheExistingDialogAndSkipsIntro() = withWorkspace {
        compose.onNode(hasText("设置与更新") or hasContentDescription("设置与更新")).performClick()
        val dialog = compose.onNode(isDialog(), useUnmergedTree = true)
        val dialogId = dialog.assertIsDisplayed().fetchSemanticsNode().id
        val dialogBounds = dialog.getUnclippedBoundsInRoot()
        assertReturnSkipsIntro(dialogCount = 1) {
            dialog.assertIsDisplayed()
            assertEquals("Preserve the open settings dialog", dialogId, dialog.fetchSemanticsNode().id)
            assertBoundsEqual("Settings dialog", dialogBounds, dialog.getUnclippedBoundsInRoot())
        }
    }

    private fun realDevice() = compose.onNodeWithTag(diagramTag, useUnmergedTree = true)

    private fun realKey() = compose.onNode(
        hasContentDescription(keyDescription) and hasAnyAncestor(hasTestTag(diagramTag)),
        useUnmergedTree = true,
    )

    private fun deviceBounds() = realDevice().assertIsDisplayed().getUnclippedBoundsInRoot()

    private fun assertSingleDevice() {
        compose.onAllNodesWithTag(diagramTag, useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithContentDescription(keyDescription, useUnmergedTree = true).assertCountEquals(1)
        realDevice().assertIsDisplayed()
    }

    private fun foregroundReturn() {
        // Keep the same MapperApp composition, host and selection when Android resumes it.
        compose.runOnIdle { launchRequest.value++ }
        // Commit the layout after the foreground TourBox selection reset.
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun assertReturnAnimatesExistingDevice(
        expectedBounds: DpRect?,
        checkPage: () -> Unit = {},
    ) {
        compose.mainClock.autoAdvance = false
        try {
            foregroundReturn()
            compose.onAllNodes(isDialog(), useUnmergedTree = true).assertCountEquals(0)
            compose.onAllNodes(introMatcher, useUnmergedTree = true).assertCountEquals(1)
            assertSingleDevice()
            val targetBounds = expectedBounds ?: deviceBounds()
            assertBoundsEqual("First intro frame", targetBounds, deviceBounds())
            val animatedNodeId = realDevice().fetchSemanticsNode().id
            val animatedImage = realDevice().captureToImage().asAndroidBitmap()
            checkPage()

            for (elapsed in listOf(200L, 350L, 450L)) {
                compose.mainClock.advanceTimeBy(elapsed)
                compose.waitForIdle()
                compose.onAllNodes(isDialog(), useUnmergedTree = true).assertCountEquals(0)
                compose.onAllNodes(introMatcher, useUnmergedTree = true).assertCountEquals(1)
                assertSingleDevice()
                assertBoundsEqual("Intro frame at ${compose.mainClock.currentTime} ms", targetBounds, deviceBounds())
                assertEquals("Animate the existing device node", animatedNodeId, realDevice().fetchSemanticsNode().id)
                checkPage()
            }

            compose.mainClock.advanceTimeBy(DEVICE_INTRO_MS.toLong() + 160L)
            compose.waitForIdle()
            compose.onAllNodes(introMatcher, useUnmergedTree = true).assertCountEquals(0)
            compose.onAllNodes(isDialog(), useUnmergedTree = true).assertCountEquals(0)
            assertSingleDevice()
            assertBoundsEqual("Settled device", targetBounds, deviceBounds())
            assertEquals("Keep the real device after the intro", animatedNodeId, realDevice().fetchSemanticsNode().id)
            checkPage()
            val settledImage = realDevice().captureToImage().asAndroidBitmap()
            assertEquals(animatedImage.width, settledImage.width)
            assertEquals(animatedImage.height, settledImage.height)
            assertFalse("The visible real device must actually animate", animatedImage.sameAs(settledImage))
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun assertReturnSkipsIntro(dialogCount: Int = 0, checkPage: () -> Unit) {
        compose.mainClock.autoAdvance = false
        try {
            foregroundReturn()
            for (elapsed in listOf(0L, 200L, DEVICE_INTRO_MS.toLong() + 160L)) {
                compose.mainClock.advanceTimeBy(elapsed)
                compose.waitForIdle()
                compose.onAllNodes(introMatcher, useUnmergedTree = true).assertCountEquals(0)
                compose.onAllNodes(isDialog(), useUnmergedTree = true).assertCountEquals(dialogCount)
                checkPage()
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun assertBoundsEqual(message: String, expected: DpRect, actual: DpRect) {
        assertEquals("$message left", expected.left.value, actual.left.value, .5f)
        assertEquals("$message top", expected.top.value, actual.top.value, .5f)
        assertEquals("$message right", expected.right.value, actual.right.value, .5f)
        assertEquals("$message bottom", expected.bottom.value, actual.bottom.value, .5f)
    }

    private fun withWorkspace(
        accessibility: AccessibilityStatus = AccessibilityStatus.CONNECTED,
        backgroundRestricted: Boolean = false,
        check: () -> Unit,
    ) {
        assertTrue("Launch-intro tests require enabled Android system animations", ValueAnimator.areAnimatorsEnabled())
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.getSharedPreferences("mapper_workspace", 0)
        val previousDevice = workspace.getString("recent_device", null)
        val previousRemoved = workspace.getStringSet("removed_device_ids", null)?.toSet()
        val diagrams = context.getSharedPreferences("device_diagrams", 0)
        val rotationKey = pad?.let { "${it.key}.rotation" }
        val previousRotation = rotationKey?.let { diagrams.all[it] as? Int }
        val models = context.getSharedPreferences("tourbox_diagram_models", 0)
        val previousModel = models.getString(device.id, null)
        val scope = MainScope()
        val backend = CalibrationHost(device)
        val profile = Profile("launch-intro-profile", "回归测试", devices = listOf(device))
        // Q36 needs calibration before Label:5 can open its actual binding detail.
        val hidSettings = if (pad == DeviceDiagram.Q36Pro) mapOf(
            device.id to HidSettings(bindings = listOf(
                PhysicalControl(5, InputControl.Key(KeyEvent.KEYCODE_BUTTON_A, 304)),
            )),
        ) else emptyMap()
        backend.state.value = UiState(
            config = MappingConfig(profiles = listOf(profile), activeProfileId = profile.id, hidSettings = hidSettings),
            devices = listOf(UiDevice(device)), devicesLoaded = true,
            accessibility = accessibility, keyboardReady = true,
            backgroundRestricted = backgroundRestricted,
            tourBoxConnected = device.transport != Transport.HID,
        )
        val host = object : UiHost by backend {
            override val updates = AppUpdateController(context, scope)
        }
        try {
            workspace.edit().putString("recent_device", encodeRecentDevice(device)).remove("removed_device_ids").commit()
            if (rotationKey != null) diagrams.edit().putInt(rotationKey, PadRotation.Normal.ordinal).commit()
            if (pad == null) models.edit().putString(device.id, TourBoxDiagramModel.ELITE_PLUS.name).commit()
            compose.setContent {
                DeviceConfigurationOverride(
                    DeviceConfigurationOverride.ForcedSize(DpSize(1280.dp, 800.dp)) then
                        DeviceConfigurationOverride.FontScale(1f) then
                        DeviceConfigurationOverride.LayoutDirection(LayoutDirection.Ltr),
                ) {
                    MapperApp(host, tourBoxLaunchRequest = launchRequest.value)
                }
            }
            compose.waitForIdle()
            assertSingleDevice()
            check()
        } finally {
            compose.mainClock.autoAdvance = true
            scope.cancel()
            workspace.edit().putString("recent_device", previousDevice)
                .putStringSet("removed_device_ids", previousRemoved).commit()
            if (rotationKey != null) {
                val editor = diagrams.edit()
                if (previousRotation == null) editor.remove(rotationKey) else editor.putInt(rotationKey, previousRotation)
                editor.commit()
            }
            if (pad == null) models.edit().putString(device.id, previousModel).commit()
        }
    }

    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun devices(): List<Array<Any>> = listOf(
            arrayOf(DeviceIdentity("launch-micro", "8BitDo Micro gamepad", Transport.HID, 0x2dc8, 0x9020)),
            arrayOf(DeviceIdentity("launch-q36", "ShanWan Q36 Pro", Transport.HID)),
            arrayOf(DeviceIdentity("launch-tourbox", "TourBox Elite Plus", Transport.TOURBOX_USB)),
        )
    }
}
