package com.knj.keyweave.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.*
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxControl.*
import java.io.File
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class UsageHeatWorkbenchTest {
    @get:Rule val compose = createComposeRule()
    private val device = DeviceIdentity("heat-tourbox", "TourBox Elite", Transport.TOURBOX_USB)

    @Test fun widePanesAndRotarySelectionKeepPhysicalFaceHeat() = withWorkbench { _, _ ->
        val left = compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot
        val right = compose.onNodeWithTag("usageHeatStatistics").fetchSemanticsNode().boundsInRoot
        assertEquals(left.top, right.top, 1f)
        assertEquals(left.bottom, right.bottom, 1f)
        val contentWidth = left.width + right.width
        val expectedWidth = with(compose.density) {
            if (contentWidth + 12.dp.toPx() >= 1100.dp.toPx()) {
                (contentWidth * .30f).coerceIn(360.dp.toPx(), 440.dp.toPx())
            } else {
                (contentWidth * .36f).coerceIn(320.dp.toPx(), 360.dp.toPx())
            }
        }
        assertEquals(expectedWidth, right.width, 1f)
        compose.onNodeWithText("最多 26 次").assertIsDisplayed()
        compose.onNodeWithText("TourBox Elite Plus · 近 7 天 · 全局映射").assertIsDisplayed()
        val before = faceColor(KNOB_CLICK)
        compose.onNodeWithContentDescription(SCROLL_UP.label()).performClick()
        compose.onNodeWithTag(rowTag(SCROLL_UP)).assertIsSelected().assertIsDisplayed()
        assertEquals(before, faceColor(KNOB_CLICK))
        compose.onNodeWithTag(rowTag(KNOB_CW)).performClick()
        compose.onNodeWithContentDescription(KNOB_CW.label()).assertIsSelected()
        assertEquals(before, faceColor(KNOB_CLICK))
        compose.onNodeWithTag("tourBoxLabel:${KNOB_CW.id}").performClick()
        compose.onNodeWithTag(rowTag(KNOB_CW)).assertIsSelected()
        compose.onNodeWithContentDescription(DIAL_CLICK.label()).performClick()
        compose.onNodeWithTag(rowTag(DIAL_CCW)).assertIsSelected()
        screenshot("heat-workbench-wide")
    }

    @Test fun emptyHistoryKeepsDeviceAndCloseButton() = withWorkbench(empty = true) { _, _ ->
        compose.onNodeWithText("还没有使用记录").assertIsDisplayed()
        compose.onNodeWithContentDescription(KNOB_CLICK.label()).assertIsDisplayed()
        compose.onNodeWithContentDescription("隐藏使用热力").performClick()
        compose.onNodeWithText("已返回设备图").assertIsDisplayed()
    }

    @Test fun offlineModelKeepsItsDiagramWithoutAnyDeviceHistory() = withWorkbench(
        empty = true, knownDevices = false, activeDevice = { null },
    ) { _, _ ->
        compose.onNodeWithText("还没有使用记录").assertIsDisplayed()
        compose.onNodeWithContentDescription(KNOB_CLICK.label()).assertIsDisplayed()
        compose.onNodeWithText("TourBox Elite Plus · 近 7 天 · 全局映射").assertIsDisplayed()
    }

    @Test fun narrowWorkbenchStacksPanesAndScrollsLabels() = withWorkbench(narrow = true) { _, _ ->
        val left = compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot
        val right = compose.onNodeWithTag("usageHeatStatistics").fetchSemanticsNode().boundsInRoot
        assertTrue("Statistics must follow the device pane vertically", right.top >= left.bottom)
        val row = hasTestTag(rowTag(DIAL_CCW))
        compose.onNode(hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("usageHeatStatistics")))
            .performScrollToNode(row)
        compose.onNode(row).assertIsDisplayed().performClick()
        compose.onNodeWithTag(rowTag(DIAL_CCW)).assertIsSelected()
        screenshot("heat-workbench-narrow")
        compose.onNodeWithTag("tourBoxLabel:${DIAL_CCW.id}").performScrollTo().performClick()
        compose.onNodeWithTag(rowTag(DIAL_CCW)).assertIsDisplayed().assertIsSelected()
    }

    @Test fun narrowDetailHandleResizesAndDismissesStatistics() = withWorkbench(narrow = true) { _, _ ->
        val handle = compose.onNodeWithContentDescription("拖动调整详情高度")
        val panel = compose.onNodeWithTag("bindingDetailPane")
        val height = panel.fetchSemanticsNode().size.height.toFloat()
        handle.performTouchInput { swipe(center, center - Offset(0f, height * .20f), 420) }
        val expandedHeight = panel.fetchSemanticsNode().size.height
        assertTrue("Drag up expands the statistics", expandedHeight > height * 1.10f)
        handle.performTouchInput { swipe(center, center + Offset(0f, expandedHeight * .85f), 480) }
        compose.onNodeWithText("已返回设备图").assertIsDisplayed()
    }

    @Test fun darkWorkbenchKeepsWheelHeat() = withWorkbench(dark = true) { _, _ ->
        assertNotEquals(faceColor(SCROLL_CLICK), faceColor(KNOB_CLICK))
        screenshot("heat-workbench-dark")
    }

    @Test fun largeTextKeepsControlsReachable() = withWorkbench(fontScale = 1.5f) { _, _ ->
        compose.onNodeWithContentDescription("隐藏使用热力").assertIsDisplayed()
        compose.onNodeWithTag(rowTag(KNOB_CW)).assertIsDisplayed()
        screenshot("heat-workbench-large-text")
    }

    @Test fun loadFailureStillAllowsReturningToDevice() = withWorkbench(failure = true) { _, _ ->
        compose.onNodeWithText("测试读取失败").assertIsDisplayed()
        compose.onNodeWithContentDescription("隐藏使用热力").performClick()
        compose.onNodeWithText("已返回设备图").assertIsDisplayed()
    }

    @Test fun retryLoadsStatisticsWithoutLeavingTheDiagram() = withWorkbench(failure = true) { _, _ ->
        compose.onNodeWithText("测试读取失败").assertIsDisplayed()
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithText("测试读取失败").assertDoesNotExist()
        compose.onNodeWithText("最多 26 次").assertIsDisplayed()
        compose.onNodeWithTag(rowTag(KNOB_CW)).assertIsSelected()
    }

    @Test fun changingScopeClearsPreviousSelection() {
        val packageName = mutableStateOf<String?>(null)
        withWorkbench(scopePackage = { packageName.value }) { _, _ ->
            compose.onNodeWithTag(rowTag(SCROLL_UP)).performClick()
            compose.runOnIdle { packageName.value = "com.paint" }
            compose.onNodeWithText("还没有使用记录").assertIsDisplayed()
            compose.onNodeWithContentDescription(KNOB_CLICK.label()).assertIsNotSelected()
            compose.runOnIdle { packageName.value = null }
            compose.onNodeWithTag(rowTag(KNOB_CW)).assertIsSelected()
        }
    }

    @Test fun timeRangeFilterIsVisibleAndUpdatesHeatSubtitle() = withWorkbench { _, _ ->
        compose.onNodeWithText("时间").assertIsDisplayed()
        compose.onNodeWithText("近 7 天").assertIsDisplayed()
        compose.onNodeWithText("近 30 天").performClick()
        compose.onNodeWithText("TourBox Elite Plus · 近 30 天 · 全局映射").assertIsDisplayed()
        compose.onNodeWithText("全部时间").performClick()
        compose.onNodeWithText("TourBox Elite Plus · 全部时间 · 全局映射").assertIsDisplayed()
    }

    @Test fun changingDeviceKeepsTheNewEmptyDeviceDiagram() {
        val active = mutableStateOf(device.id)
        withWorkbench(activeDevice = { active.value }, includeOtherDevice = true) { _, _ ->
            compose.runOnIdle { active.value = "other-tourbox" }
            compose.onNodeWithText("还没有使用记录").assertIsDisplayed()
            compose.onNodeWithContentDescription(KNOB_CLICK.label()).assertIsDisplayed().assertIsNotSelected()
        }
    }

    @Test fun clickingCalloutScrollsToAnOffscreenStatistic() = withWorkbench(allControls = true) { _, _ ->
        compose.onNodeWithTag(rowTag(DPAD_RIGHT)).assertDoesNotExist()
        compose.onNodeWithTag("tourBoxLabel:${DPAD_RIGHT.id}").performClick()
        compose.onNodeWithTag(rowTag(DPAD_RIGHT)).assertIsDisplayed().assertIsSelected()
    }

    @Test fun workspaceOpensHeatAndReturnsToTheDeviceDiagram() = withWorkbench(fullApp = true) { _, _ ->
        compose.onNodeWithContentDescription("显示使用热力").performClick()
        compose.onNodeWithTag("usageHeatWorkbench").assertIsDisplayed()
        compose.onNodeWithContentDescription(SCROLL_CLICK.label()).performClick()
        compose.onNodeWithTag(rowTag(SCROLL_UP)).assertIsSelected()
        screenshot("heat-workspace-entry")
        compose.onNodeWithContentDescription("隐藏使用热力").performClick()
        compose.onNodeWithContentDescription("显示使用热力").assertIsDisplayed()
        compose.onNodeWithTag("usageHeatWorkbench").assertDoesNotExist()
    }

    @Test fun workspaceAnimatesHeatSidebarOnEveryOpen() = withWorkbench(fullApp = true) { _, _ ->
        repeat(2) {
            compose.mainClock.autoAdvance = false
            compose.onNodeWithContentDescription("显示使用热力").performClick()
            compose.mainClock.advanceTimeBy(96)
            val workbench = compose.onNodeWithTag("usageHeatWorkbench").fetchSemanticsNode().boundsInRoot
            val enteringDiagram = compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot
            val enteringSidebar = compose.onNodeWithTag("bindingDetailPane").fetchSemanticsNode().boundsInRoot
            assertTrue("Diagram starts shrinking during entry", enteringDiagram.width < workbench.width - 1f)

            compose.mainClock.advanceTimeBy(300)
            val settledDiagram = compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot
            val settledSidebar = compose.onNodeWithTag("bindingDetailPane").fetchSemanticsNode().boundsInRoot
            assertTrue("Diagram keeps shrinking until the animation settles", enteringDiagram.width > settledDiagram.width + 1f)
            assertTrue("Sidebar slides in from the right", enteringSidebar.left > settledSidebar.left + 1f)

            compose.mainClock.autoAdvance = true
            compose.onNodeWithContentDescription("隐藏使用热力").performClick()
            compose.onNodeWithTag("usageHeatWorkbench").assertDoesNotExist()
        }
    }

    @Test fun narrowWorkbenchAnimatesStatisticsOnEntry() {
        compose.mainClock.autoAdvance = false
        withWorkbench(narrow = true) { _, _ ->
            compose.mainClock.advanceTimeBy(96)
            val enteringDiagram = compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot
            compose.onNodeWithTag("usageHeatStatistics").assertIsDisplayed()

            compose.mainClock.advanceTimeBy(300)
            val settledDiagram = compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot
            assertTrue("Diagram makes room for statistics during entry", enteringDiagram.height > settledDiagram.height + 1f)
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun heatSidebarShortDragTracksFingerAndSpringsBack() = withWorkbench(fullApp = true) { _, _ ->
        compose.onNodeWithContentDescription("显示使用热力").performClick()
        val sidebar = compose.onNodeWithTag("bindingDetailPane")
        val initialSidebar = sidebar.fetchSemanticsNode().boundsInRoot
        val initialDiagram = compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot
        startHeatSidebarDrag(.25f)
        val shift = sidebar.fetchSemanticsNode().boundsInRoot.left - initialSidebar.left
        val growth = compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot.width - initialDiagram.width
        assertEquals("Sidebar follows the finger", initialSidebar.width * .25f, shift, initialSidebar.width * .10f)
        assertEquals("Diagram grows with the sidebar", shift, growth, initialSidebar.width * .05f)
        sidebar.performTouchInput { up() }
        assertEquals(initialSidebar.left, sidebar.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.left, 1f)
        assertEquals(initialDiagram.width, compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot.width, 1f)
    }

    @Test fun heatSidebarLongDragReturnsToDeviceAfterSettling() = withWorkbench(fullApp = true) { _, _ ->
        compose.onNodeWithContentDescription("显示使用热力").performClick()
        startHeatSidebarDrag(.50f)
        val draggedDiagram = compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("bindingDetailPane").performTouchInput { up() }
        compose.onNodeWithTag("usageHeatWorkbench").assertExists()
        compose.mainClock.advanceTimeBy(96)
        val closingDiagram = compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot
        assertTrue("Diagram continues expanding after release", closingDiagram.width > draggedDiagram.width + 1f)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithContentDescription("显示使用热力").assertIsDisplayed()
        compose.onNodeWithTag("usageHeatWorkbench").assertDoesNotExist()
    }

    @Test fun heatSidebarFastFlingClosesOverShortDistance() = withWorkbench(fullApp = true) { _, _ ->
        compose.onNodeWithContentDescription("显示使用热力").performClick()
        startHeatSidebarDrag(.25f, stepMillis = 6L)
        compose.onNodeWithTag("bindingDetailPane").performTouchInput { up() }
        compose.onNodeWithContentDescription("显示使用热力").assertIsDisplayed()
        compose.onNodeWithTag("usageHeatWorkbench").assertDoesNotExist()
    }

    @Test fun heatSidebarFullDragWaitsForReleaseToClose() = withWorkbench(fullApp = true) { _, _ ->
        compose.onNodeWithContentDescription("显示使用热力").performClick()
        startHeatSidebarDrag(1.10f)
        compose.onNodeWithTag("usageHeatWorkbench").assertExists()
        compose.onNodeWithTag("bindingDetailPane").performTouchInput { up() }
        compose.onNodeWithContentDescription("显示使用热力").assertIsDisplayed()
        compose.onNodeWithTag("usageHeatWorkbench").assertDoesNotExist()
    }

    @Test fun heatSidebarVerticalSwipeScrollsStatistics() = withWorkbench(allControls = true) { _, _ ->
        val statistics = compose.onNode(hasScrollAction() and hasAnyAncestor(hasTestTag("usageHeatStatistics")))
        val initialScroll = statistics.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        statistics.performTouchInput { swipeUp() }
        val finalScroll = statistics.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        assertTrue("Vertical swipes scroll the statistics", finalScroll > initialScroll)
        compose.onNodeWithContentDescription("隐藏使用热力").assertIsDisplayed()
    }

    @Test fun heatToggleWaitsForClosingAnimation() = withWorkbench(fullApp = true) { _, _ ->
        compose.onNodeWithContentDescription("显示使用热力").performClick()
        val initialDiagram = compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("隐藏使用热力").performClick()
        compose.mainClock.advanceTimeBy(96)
        val closingDiagram = compose.onNodeWithTag("usageHeatDevicePanel").fetchSemanticsNode().boundsInRoot
        assertTrue("Closing heat animates the diagram expansion", closingDiagram.width > initialDiagram.width + 1f)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithContentDescription("显示使用热力").assertIsDisplayed()
        compose.onNodeWithTag("usageHeatWorkbench").assertDoesNotExist()
    }

    private fun startHeatSidebarDrag(fraction: Float, stepMillis: Long = 80L) {
        val sidebar = compose.onNodeWithTag("bindingDetailPane")
        val initialWidth = sidebar.fetchSemanticsNode().boundsInRoot.width
        sidebar.performTouchInput {
            down(Offset(width * .2f, centerY))
            repeat(5) { moveBy(Offset(initialWidth * fraction / 5f, 0f), delayMillis = stepMillis) }
        }
    }

    private fun rowTag(control: TourBoxControl) = "usageHeatRow:${usageControlId(device.id, InputControl.TourBox(control.code, control.rotary))}"

    private fun faceColor(control: TourBoxControl): Int {
        val bitmap = compose.onNodeWithContentDescription(control.label()).captureToImage().asAndroidBitmap()
        return bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
    }

    private fun screenshot(name: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        File(context.getExternalFilesDir(null), "$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun withWorkbench(
        empty: Boolean = false,
        narrow: Boolean = false,
        dark: Boolean = false,
        failure: Boolean = false,
        fontScale: Float = 1f,
        scopePackage: () -> String? = { null },
        activeDevice: () -> String? = { device.id },
        includeOtherDevice: Boolean = false,
        knownDevices: Boolean = true,
        allControls: Boolean = false,
        fullApp: Boolean = false,
        check: (UiHost, Profile) -> Unit,
    ) {
        val backend = CalibrationHost(device)
        val devices = when {
            !knownDevices -> emptyList()
            includeOtherDevice -> listOf(device, device.copy(id = "other-tourbox"))
            else -> listOf(device)
        }
        val profile = Profile("heat-profile", "默认", devices = devices)
        val state = UiState(config = MappingConfig(
            profiles = listOf(profile), activeProfileId = profile.id,
            appearance = AppearanceSettings(usageLabelMode = UsageLabelMode.COUNT),
        ),
            devices = devices.map(::UiDevice), devicesLoaded = true)
        backend.state.value = state
        if (!empty) {
            val counts = if (allControls) TourBoxControl.entries.map { it to if (it == DPAD_RIGHT) 1L else 100L }
                else listOf(KNOB_CW to 26L, SCROLL_UP to 7L, DIAL_CCW to 1L, TOP to 2L)
            backend.usageRows = counts.map { (control, count) ->
                UsageAggregate(
                    day = java.time.LocalDate.now().toString(), deviceId = device.id, deviceName = device.name,
                    controlId = usageControlId(device.id, InputControl.TourBox(control.code, control.rotary)),
                    control = "旧名称 ${control.code}", gesture = "按下", action = "画笔", packageName = null,
                    profileId = profile.id, planId = null, successCount = count, failureCount = 0,
                )
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = MainScope()
        val host = object : UiHost by backend {
            override val updates = com.knj.keyweave.update.AppUpdateController(context, scope)
            private var failNextQuery = failure
            override suspend fun queryUsageStats(filter: UsageFilter): List<UsageAggregate> {
                if (failNextQuery) {
                    failNextQuery = false
                    error("测试读取失败")
                }
                return backend.usageRows
            }
        }
        val closed = mutableStateOf(false)
        val workspacePreferences = context.getSharedPreferences("mapper_workspace", 0)
        val previousDevice = workspacePreferences.getString("recent_device", null)
        try {
            if (fullApp) workspacePreferences.edit().putString("recent_device", encodeRecentDevice(device)).apply()
            compose.setContent {
                if (fullApp) {
                    MapperApp(host, tourBoxLaunchRequest = 0)
                    return@setContent
                }
                val configuration = Configuration(LocalConfiguration.current).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                }
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalConfiguration provides configuration,
                    LocalDensity provides Density(density.density, fontScale),
                ) {
                    KeyWeaveManagementTheme(state.config.appearance) {
                        Box(if (narrow) Modifier.width(480.dp).fillMaxSize() else Modifier.fillMaxSize()) {
                            if (closed.value) {
                                androidx.compose.material3.Text("已返回设备图")
                            } else UsageHeatWorkbench(
                                host, state, profile, devices, activeDevice(), scopePackage(),
                                tourBoxModel = TourBoxDiagramModel.ELITE_PLUS,
                                onUsageHeat = { closed.value = true },
                            )
                        }
                    }
                }
            }
            compose.waitForIdle()
            check(host, profile)
        } finally {
            if (fullApp) workspacePreferences.edit().putString("recent_device", previousDevice).apply()
            scope.cancel()
        }
    }
}
