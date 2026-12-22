package com.knj.keyweave.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.MappingPlan
import com.knj.keyweave.model.PlanBarSettings
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Transport
import com.knj.keyweave.update.AppUpdateController
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@OptIn(ExperimentalTestApi::class)
@RunWith(Parameterized::class)
class SettingsLayoutTest(
    private val caseName: String,
    private val viewportWidth: Int,
    private val viewportHeight: Int,
    private val fontScale: Float,
) {
    @get:Rule val compose = createComposeRule()

    private val device = DeviceIdentity("settings-layout-hid", "设置回归键盘", Transport.HID)
    private val plans = listOf(MappingPlan("paint", "回归绘画"), MappingPlan("sketch", "回归草图"))
    private val tabs = listOf("常规", "操作", "配置", "诊断")
    private val inSettings = hasAnyAncestor(isDialog() or hasTestTag("settingsTestSurface"))
    private var savedPlanBar: PlanBarSettings? = null

    @Test
    fun toolbarEntryOpensAllFourTabsAndDoneClosesTheDialog() = withHost { host ->
        compose.setContent {
            DeviceConfigurationOverride(configuration()) {
                // MapperApp installs KeyWeaveManagementTheme itself.
                MapperApp(host, tourBoxLaunchRequest = 0)
            }
        }
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        val entry = compose.onNode(
            (hasText("设置与更新") or hasContentDescription("设置与更新")) and hasClickAction(),
        )
        entry.assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
        compose.onAllNodes(isDialog()).assertCountEquals(1)
        text("设置与更新").assertIsDisplayed()
        assertTabs("常规")
        text("软件更新").assertIsDisplayed()
        button("检查更新").assertIsDisplayed().assertIsEnabled()
        text("服务与权限").performScrollTo().assertIsDisplayed()

        selectTab("操作")
        for (label in listOf("按压识别", "TourBox 滚轮震动", "操作提示与使用统计", "方案栏")) {
            text(label).performScrollTo().assertIsDisplayed()
        }
        selectTab("配置")
        text("配置组").assertIsDisplayed()
        text("备份与数据").performScrollTo().assertIsDisplayed()
        selectTab("诊断")
        // These sections are available immediately, without expanding a secondary panel.
        text("HID 诊断与校准").assertIsDisplayed()
        text("兼容性矩阵").performScrollTo().assertIsDisplayed()
        text("最近一次输入").performScrollTo().assertIsDisplayed()
        capture(compose.onNode(isDialog()), "actual-dialog")

        button("完成").assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        entry.assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun constrainedContentScrollsWhileTitleTabsAndDoneStayFixed() = withHost { host ->
        showConstrainedSettings(host)
        selectTab("操作")
        val viewport = compose.onNodeWithTag("settingsTestViewport").getUnclippedBoundsInRoot()
        val surface = compose.onNodeWithTag("settingsTestSurface").getUnclippedBoundsInRoot()
        assertEquals(viewportWidth.toFloat(), (viewport.right - viewport.left).value, 1f)
        assertEquals(viewportHeight.toFloat(), (viewport.bottom - viewport.top).value, 1f)
        assertEquals(minOf(1200f, viewportWidth - 24f), (surface.right - surface.left).value, 1f)
        assertEquals(minOf(720f, viewportHeight - 24f), (surface.bottom - surface.top).value, 1f)
        assertTrue("Leave at least 12 dp around the settings surface",
            surface.left >= viewport.left + 11.dp && surface.top >= viewport.top + 11.dp &&
                surface.right <= viewport.right - 11.dp && surface.bottom <= viewport.bottom - 11.dp)
        val fixed = listOf(text("设置与更新")) + tabs.map(::tab) + button("完成")
        val originalBounds = fixed.map { node ->
            node.assertIsDisplayed().assert(hasAnyAncestor(hasScrollAction()).not())
            node.getUnclippedBoundsInRoot()
        }
        assertTrue("Long operation content must overflow", scrollMaximum() > 0f)
        capture(compose.onNodeWithTag("settingsTestSurface"), "operation-top")

        content().performTouchInput { swipeUp() }
        assertTrue("A touch swipe must scroll the content", scrollPosition() > 0f)
        text("方案栏").performScrollTo().assertIsDisplayed()
        for ((index, node) in fixed.withIndex()) {
            val bounds = node.assertIsDisplayed().getUnclippedBoundsInRoot()
            assertBoundsEqual("Fixed settings element $index", originalBounds[index], bounds)
            assertTrue("Fixed settings element $index stays inside the surface",
                bounds.left >= surface.left && bounds.right <= surface.right &&
                    bounds.top >= surface.top && bounds.bottom <= surface.bottom)
        }
        val scrollBounds = content().getUnclippedBoundsInRoot()
        assertTrue("Tabs stay above the scroll viewport", originalBounds[1].bottom <= scrollBounds.top)
        assertTrue("Done stays below the scroll viewport", scrollBounds.bottom <= originalBounds.last().top)
        capture(compose.onNodeWithTag("settingsTestSurface"), "operation-scrolled")
        selectTab("配置")
        selectTab("诊断")
        selectTab("常规")
    }

    @Test
    fun eachTabRestoresItsOwnScrollAndDiagnosticDisclosure() = withHost(longContent = true) { host ->
        showConstrainedSettings(host)
        val positions = mutableMapOf<String, Float>()
        for (label in tabs) {
            selectTab(label)
            assertEquals("$label starts with independent scroll", 0f, scrollPosition(), 1f)
            if (label == "诊断") {
                button("与 CSPDeck 并装").performScrollTo().performClick()
                button("收起并装说明").assertExists()
            }
            val maximum = scrollMaximum()
            assertTrue("$label has genuinely scrollable fixture content", maximum > 0f)
            content().performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> scroll(0f, maximum) }
            positions[label] = scrollPosition()
            assertTrue("$label scrolled away from its initial position", positions.getValue(label) > 0f)
        }
        // Start with a different tab so every check includes disposal and restoration.
        for (label in tabs) {
            selectTab(label)
            assertEquals("$label restores its own scroll position", positions.getValue(label), scrollPosition(), 1f)
        }
        button("收起并装说明").assertExists()
        button("与 CSPDeck 并装").assertDoesNotExist()
    }

    @Test
    fun unsavedPlanBarOrderAndExpansionSurviveTabChanges() = withHost { host ->
        showConstrainedSettings(host)
        selectTab("操作")
        val panel = text("方案栏").performScrollTo().assertIsDisplayed()
        panel.performClick()
        text(plans[0].name).performScrollTo().assertIsDisplayed()
        val down = compose.onNode(hasContentDescription("下移${plans[0].name}") and inSettings)
        down.performScrollTo().assertIsEnabled().performClick()
        fun assertDraftOrder() {
            val first = text(plans[1].name).fetchSemanticsNode().positionInRoot.y
            val second = text(plans[0].name).fetchSemanticsNode().positionInRoot.y
            assertTrue("The unsaved second plan moves above the first", first < second)
            compose.runOnIdle { assertNull("Reordering alone must leave a draft", savedPlanBar) }
        }
        assertDraftOrder()
        for (label in listOf("常规", "配置", "诊断", "操作")) selectTab(label)
        // The panel must still be expanded, and its unsaved order must still be rendered.
        text(plans[1].name).assertExists().performScrollTo().assertIsDisplayed()
        assertDraftOrder()
        button("保存").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf(plans[1].id, plans[0].id), savedPlanBar?.order)
            assertEquals(device.id, savedPlanBar?.deviceId)
            assertEquals("com.settings.layout", savedPlanBar?.packageName)
        }
    }

    private fun configuration() =
        DeviceConfigurationOverride.ForcedSize(DpSize(viewportWidth.dp, viewportHeight.dp)) then
            DeviceConfigurationOverride.FontScale(fontScale) then
            DeviceConfigurationOverride.LayoutDirection(LayoutDirection.Ltr)

    private fun showConstrainedSettings(host: UiHost) {
        compose.setContent {
            DeviceConfigurationOverride(configuration()) {
                KeyWeaveManagementTheme {
                    // ForcedSize cannot resize a separate Android Dialog window. Constrain the
                    // production content here, and exercise the actual window through MapperApp above.
                    Box(Modifier.fillMaxSize().testTag("settingsTestViewport"), contentAlignment = Alignment.Center) {
                        Surface(
                            Modifier.dialogSize(DialogSize.Settings).testTag("settingsTestSurface"),
                            shape = MaterialTheme.shapes.extraLarge,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Column {
                                SettingsHeader()
                                val state = host.state.collectAsState().value
                                SettingsPage(
                                    host = host, state = state, active = state.config.activeProfile, ready = true,
                                    onProfile = {}, onResolveReminder = {}, onCreateProfile = {},
                                    onShareProfile = {}, onPause = {}, onAccess = {}, onImport = {}, onExport = {},
                                    onGestureSettings = {}, onFeedbackSettings = {}, onClearUsage = {},
                                    onExportUsage = {}, onUsageHeat = {}, onHaptics = { _, _ -> },
                                    planBarDevice = device, planBarPackage = "com.settings.layout", planBarPlans = plans,
                                    onPlanBarSettings = { savedPlanBar = it }, updates = host.updates,
                                )
                            }
                        }
                    }
                }
            }
        }
        text("设置与更新").assertIsDisplayed()
        assertTabs("常规")
        button("完成").assertIsDisplayed().assertIsEnabled()
    }

    private fun text(label: String) = compose.onNode(hasText(label) and inSettings)
    private fun button(label: String) = compose.onNode(hasText(label) and hasClickAction() and inSettings)
    private fun tab(label: String) = compose.onNode(
        hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and inSettings,
    )
    private fun content() = compose.onNode(
        hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and inSettings,
    )
    private fun scrollPosition() = content().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
    private fun scrollMaximum() = content().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()

    private fun selectTab(label: String) {
        tab(label).assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
        assertTabs(label)
        button("完成").assertIsDisplayed().assertIsEnabled()
    }

    private fun assertTabs(selected: String) {
        for (label in tabs) {
            val node = tab(label).assertIsDisplayed()
            if (label == selected) node.assertIsSelected() else node.assertIsNotSelected()
        }
    }

    private fun assertBoundsEqual(message: String, expected: DpRect, actual: DpRect) {
        assertEquals("$message left", expected.left.value, actual.left.value, .5f)
        assertEquals("$message top", expected.top.value, actual.top.value, .5f)
        assertEquals("$message right", expected.right.value, actual.right.value, .5f)
        assertEquals("$message bottom", expected.bottom.value, actual.bottom.value, .5f)
    }

    private fun capture(node: SemanticsNodeInteraction, suffix: String) {
        val bitmap = node.captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fileName = "settings-$caseName-$suffix-${bitmap.width}x${bitmap.height}.png"
        context.openFileOutput(fileName, Context.MODE_PRIVATE).use { output ->
            assertTrue("Save $fileName", bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        }
    }

    private fun withHost(longContent: Boolean = false, check: (UiHost) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.getSharedPreferences("mapper_workspace", Context.MODE_PRIVATE)
        val previousDevice = workspace.getString("recent_device", null)
        val previousRemoved = workspace.getStringSet("removed_device_ids", null)?.toSet()
        val updatePreferences = "settings_layout_test_updates_$caseName"
        // Use an empty, test-owned update cache. Neither fixture calls onForeground/check,
        // and the check-update button is only asserted, so no update request is started.
        val updateContext = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(if (name == "keyweave_updates") updatePreferences else name, mode)
        }
        val scope = MainScope()
        try {
            context.getSharedPreferences(updatePreferences, Context.MODE_PRIVATE).edit().clear().commit()
            val backend = CalibrationHost(device)
            val profiles = (0 until if (longContent) 14 else 1).map { index ->
                Profile("settings-profile-$index", "回归配置组 $index", devices = listOf(device))
            }
            backend.state.value = UiState(
                config = MappingConfig(profiles = profiles, activeProfileId = profiles.first().id),
                devices = listOf(UiDevice(device)), devicesLoaded = true,
                accessibility = AccessibilityStatus.CONNECTED, keyboardReady = true,
                keyboardStatus = if (longContent) (1..16).joinToString("\n") { "权限布局回归说明 $it" } else null,
            )
            val host = object : UiHost by backend {
                override val updates = AppUpdateController(updateContext, scope)
            }
            workspace.edit().putString("recent_device", encodeRecentDevice(device)).remove("removed_device_ids").commit()
            check(host)
        } finally {
            scope.cancel()
            workspace.edit().putString("recent_device", previousDevice)
                .putStringSet("removed_device_ids", previousRemoved).commit()
            context.deleteSharedPreferences(updatePreferences)
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = listOf(
            arrayOf("phone", 420, 800, 1f),
            arrayOf("short-landscape", 1000, 400, 1f),
            arrayOf("large-font", 420, 800, 1.5f),
        )
    }
}
