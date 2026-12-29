package com.knj.keyweave.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.tourbox.TourBoxBleDiagnostics
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxPress
import com.knj.keyweave.tourbox.TourBoxControl.C1
import com.knj.keyweave.tourbox.TourBoxControl.KNOB_CCW
import com.knj.keyweave.tourbox.TourBoxControl.KNOB_CW
import com.knj.keyweave.tourbox.TourBoxControl.SCROLL_CLICK
import com.knj.keyweave.tourbox.TourBoxControl.SHORT
import com.knj.keyweave.tourbox.TourBoxControl.SIDE
import com.knj.keyweave.tourbox.TourBoxControl.TOP
import com.knj.keyweave.model.InputControl
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TourBoxWorkbenchTest {
    @get:Rule
    val compose = createComposeRule()

    private val editRequests = mutableListOf<EditRequest>()

    @Test
    fun keyboardOnlyShowsSeparateGattStatusAndCanStopScheduledRetry() {
        val keyboard = DeviceIdentity("hid", "TourBox Lite BT Keyboard", Transport.HID, 6421, 61166)
        val state = UiState(
            config = MappingConfig(), devices = listOf(UiDevice(keyboard)),
            bleDiagnostics = TourBoxBleDiagnostics(error = "连接异常（133）", retrySeconds = 12),
        )
        var action: UiDeviceAction? = null
        compose.setContent {
            MaterialTheme {
                TourBoxConnectionControls(state, null, true, { request, _ -> action = request })
            }
        }
        compose.onNodeWithText("蓝牙诊断").performClick()
        compose.onNodeWithText("系统 TourBox 键盘 · 已识别", substring = true).assertExists()
        compose.onNodeWithText("GATT · 未就绪", substring = true).assertExists()
        compose.onNodeWithText("连接异常（133）", substring = true).assertExists()
        compose.onNodeWithText("复制诊断与输入记录").performClick()
        compose.onNodeWithText("停止重连").performClick()
        compose.runOnIdle { assertEquals(UiDeviceAction.CANCEL_CONNECTION, action) }
    }

    @Test
    fun emptyDetailOnlyShowsPressSlotAndExplicitAddActions() {
        showWorkbench()
        tapDeviceControl(SHORT)
        assertDetail("Short 短键")
        compose.onNode(hasContentDescription("双击 · 添加绑定"), useUnmergedTree = true).assertDoesNotExist()
        compose.onNode(hasContentDescription("长按 · 添加绑定"), useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("添加按下动作").assertDoesNotExist()
        compose.onNodeWithText("添加双击动作").performScrollTo().assertIsDisplayed().performClick()
        assertEditRequests(listOf(EditRequest(SHORT, null, TriggerGesture.DOUBLE)))
    }

    @Test
    fun mouseDragSettingsAreReachableFromTheWorkbenchHeader() {
        var opened = false
        showWorkbench { opened = true }

        compose.onNode(hasTestTag("tourBoxMouseDragSettings")).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(true, opened) }
    }

    @Test
    fun physicalTourBoxPressAndChordOpenTheMatchingDetailForEveryModel() {
        val model = mutableStateOf(TourBoxDiagramModel.ELITE)
        val press = mutableStateOf<TourBoxPress?>(null)
        compose.setContent {
            var selected by remember { mutableStateOf<TourBoxControl?>(null) }
            var prefix by remember { mutableStateOf<TourBoxControl?>(null) }

            MaterialTheme {
                TourBoxWorkbench(
                    model = model.value,
                    rows = emptyList(),
                    selected = selected,
                    selectedPrefix = prefix,
                    onSelection = { control, selectedPrefix ->
                        selected = control
                        prefix = selectedPrefix
                    },
                    ready = true,
                    canConfigure = true,
                    connected = true,
                    pressedControls = emptySet(),
                    physicalSelection = press.value,
                    editing = false,
                    onConnectDevice = {},
                    onTuneWheel = null,
                    onEditControl = { control, selectedPrefix, gesture ->
                        editRequests += EditRequest(control, selectedPrefix, gesture)
                    },
                    onRule = {},
                    onOverviewVisible = {},
                )
            }

        }
        val top = InputControl.TourBox(TOP.code)
        val short = InputControl.TourBox(SHORT.code)
        TourBoxDiagramModel.entries.forEachIndexed { index, current ->
            val single = TourBoxPress("tourbox", top, prefix = null, sequence = index * 2L + 1)
            compose.runOnIdle {
                model.value = current
                press.value = single
            }
            assertDetail("Top 顶键")
            compose.runOnIdle { press.value = single.copy(control = short, prefix = top, sequence = single.sequence + 1) }
            assertDetail("Top 顶键 → Short 短键")
            addPressBinding()
        }
        assertEditRequests(TourBoxDiagramModel.entries.map { EditRequest(SHORT, TOP, TriggerGesture.PRESS) })
    }

    @Test
    fun switchingFromSingleDetailAllowsAddingShortAndScrollClickCombination() {
        showWorkbench()
        startAddingFromShortSingleDetail()

        tapDeviceControl(SHORT)
        assertPendingShort()
        assertNoDetail("Short 短键")
        assertEditRequests(emptyList())

        tapDeviceControl(SCROLL_CLICK)
        assertDetail("Short 短键 → 滚轮按下")
        assertNoDetail("Short 短键")
        assertNoDetail("滚轮按下")
        assertEditRequests(emptyList())

        addPressBinding()
        assertEditRequests(listOf(EditRequest(SCROLL_CLICK, SHORT, TriggerGesture.PRESS)))
    }

    @Test
    fun repeatingPrefixAndCancellingAllowFreshCombinations() {
        showWorkbench()
        startAddingFromShortSingleDetail()

        tapDeviceControl(SHORT)
        assertPendingShort()
        tapDeviceControl(SHORT)
        assertPrompt("先选择一个要按住的实体键")
        compose.onNodeWithText("已选 Short 短键，再选择触发键", useUnmergedTree = true)
            .assertDoesNotExist()
        assertNoDetail("Short 短键")

        tapDeviceControl(SHORT)
        assertPendingShort()
        clickHeaderAction("取消添加")
        compose.onNodeWithText("已选 Short 短键，再选择触发键", useUnmergedTree = true)
            .assertDoesNotExist()
        assertEditRequests(emptyList())

        clickHeaderAction("添加组合")
        assertPrompt("先选择一个要按住的实体键")
        tapDeviceControl(TOP)
        assertPrompt("已选 Top 顶键，再选择触发键")
        tapDeviceControl(C1)
        assertDetail("Top 顶键 → C1")
        addPressBinding()

        // The callback only records the request, so the draft stays visible until cancelled.
        clickHeaderAction("取消添加")
        assertNoDetail("Top 顶键 → C1")
        clickHeaderAction("添加组合")
        tapDeviceControl(SIDE)
        assertPrompt("已选 Side 侧键，再选择触发键")
        tapDeviceControl(SCROLL_CLICK)
        assertDetail("Side 侧键 → 滚轮按下")
        addPressBinding()

        assertEditRequests(
            listOf(
                EditRequest(C1, TOP, TriggerGesture.PRESS),
                EditRequest(SCROLL_CLICK, SIDE, TriggerGesture.PRESS),
            ),
        )
    }

    @Test
    fun rotaryDirectionRequiresButtonPrefixAndPreservesSelectedDirection() {
        showWorkbench()
        startAddingFromShortSingleDetail()

        tapDeviceControl(KNOB_CW)
        assertPrompt("先选择一个要按住的实体键")
        assertNoDetail("旋钮顺时针")
        assertEditRequests(emptyList())

        tapDeviceControl(SHORT)
        assertPendingShort()
        tapDeviceControl(KNOB_CCW)
        assertDetail("Short 短键 → 旋钮逆时针")
        assertNoDetail("旋钮按下")
        assertNoDetail("Short 短键 → 旋钮顺时针")
        compose.onNode(hasContentDescription("长按 · 添加绑定"), useUnmergedTree = true)
            .assertDoesNotExist()

        addPressBinding()
        assertEditRequests(listOf(EditRequest(KNOB_CCW, SHORT, TriggerGesture.PRESS)))
    }

    private fun showWorkbench(onMouseDrags: () -> Unit = {}) {
        compose.setContent {
            var selected by remember { mutableStateOf<TourBoxControl?>(null) }
            var prefix by remember { mutableStateOf<TourBoxControl?>(null) }

            MaterialTheme {
                TourBoxWorkbench(
                    model = TourBoxDiagramModel.ELITE,
                    rows = emptyList(),
                    selected = selected,
                    selectedPrefix = prefix,
                    onSelection = { control, selectedPrefix ->
                        selected = control
                        prefix = selectedPrefix
                    },
                    ready = true,
                    canConfigure = true,
                    connected = false,
                    pressedControls = emptySet(),
                    physicalSelection = null,
                    editing = false,
                    onConnectDevice = {},
                    onTuneWheel = null,
                    onEditControl = { control, selectedPrefix, gesture ->
                        editRequests += EditRequest(control, selectedPrefix, gesture)
                    },
                    onRule = {},
                    onOverviewVisible = {},
                    onMouseDrags = onMouseDrags,
                )
            }
        }
    }

    private fun startAddingFromShortSingleDetail() {
        // Warm the diagram's click handlers in single mode before switching modes.
        tapDeviceControl(SHORT)
        assertDetail("Short 短键")
        clickHeaderAction("组合键")
        clickHeaderAction("添加组合")
        assertPrompt("先选择一个要按住的实体键")
    }

    private fun tapDeviceControl(control: TourBoxControl) {
        // Match the device hit region, excluding binding labels and detail glyphs.
        compose.onNode(
            hasContentDescription(control.label()) and
                hasAnyAncestor(hasTestTag("tourBoxDiagramDevice")),
            useUnmergedTree = true,
        ).performScrollTo()
            .assertIsDisplayed()
            .performTouchInput { click() }
    }

    private fun clickHeaderAction(label: String) {
        // Compact headers expose an icon description, wider headers expose text.
        val labelMatcher = hasText(label) or hasContentDescription(label)
        compose.onNode(
            hasClickAction() and (labelMatcher or hasAnyDescendant(labelMatcher)),
            useUnmergedTree = true,
        ).assertIsDisplayed()
            .performClick()
    }

    private fun assertPrompt(text: String) {
        compose.onNodeWithText(text, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
    }

    private fun assertPendingShort() {
        assertPrompt("已选 Short 短键，再选择触发键")
    }

    private fun assertDetail(title: String) {
        compose.onNode(detailHeading(title), useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
    }

    private fun assertNoDetail(title: String) {
        compose.onNode(detailHeading(title), useUnmergedTree = true).assertDoesNotExist()
    }

    private fun detailHeading(title: String): SemanticsMatcher =
        hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun addPressBinding() {
        compose.onNode(
            hasContentDescription("按下 · 添加绑定") and hasClickAction(),
            useUnmergedTree = true,
        ).performScrollTo()
            .assertIsDisplayed()
            .performClick()
    }

    private fun assertEditRequests(expected: List<EditRequest>) {
        compose.runOnIdle { assertEquals(expected, editRequests.toList()) }
    }

    private data class EditRequest(
        val control: TourBoxControl,
        val prefix: TourBoxControl?,
        val gesture: TriggerGesture,
    )
}
