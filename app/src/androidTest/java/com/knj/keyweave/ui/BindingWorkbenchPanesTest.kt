package com.knj.keyweave.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class BindingWorkbenchPanesTest {
    @get:Rule val compose = createComposeRule()

    private val overview get() = compose.onNodeWithTag("overview")
    private val detail get() = compose.onNodeWithTag("detail")
    private val scroll = ScrollState(0)
    private var dismissCount = 0
    private var collapsedCount = 0
    private lateinit var initialOverview: Rect
    private lateinit var initialDetail: Rect

    @Before fun showExpandedPanes() {
        val expanded = mutableStateOf(true)
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(1280.dp, 800.dp)) then
                    DeviceConfigurationOverride.FontScale(1f) then
                    DeviceConfigurationOverride.LayoutDirection(LayoutDirection.Ltr),
            ) {
                BindingWorkbenchPanes(
                    expanded = expanded.value,
                    onDismiss = {
                        dismissCount++
                        expanded.value = false
                    },
                    onCollapsed = { collapsedCount++ },
                    detailContent = { modifier ->
                        Box(modifier.testTag("detail").verticalScroll(scroll)) {
                            Spacer(Modifier.height(1600.dp))
                        }
                    },
                    overviewContent = { modifier, _, _ -> Box(modifier.testTag("overview")) },
                )
            }
        }
        initialOverview = overview.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        initialDetail = detail.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val contentWidth = initialOverview.width + initialDetail.width
        assertEquals(.70f, initialOverview.width / contentWidth, .01f)
        assertTrue(initialOverview.right <= initialDetail.left)
    }

    @Test fun shortDragMovesBothPanesThenSpringsBack() {
        startSlowDrag()
        assertFollowingFinger(.25f)
        detail.performTouchInput { up() }
        assertExpanded()
    }

    @Test fun longDragTracksFingerAndDismissesOnlyOnRelease() {
        startSlowDrag()
        assertFollowingFinger(.25f)
        detail.performTouchInput { moveQuarterWidth() }
        assertFollowingFinger(.50f)
        detail.performTouchInput { up() }
        assertDismissed()
    }

    @Test fun fastFlingDismissesOverTheSameShortDistance() {
        detail.performTouchInput {
            down(Offset(width * .2f, centerY))
            moveQuarterWidth(stepMillis = 6L)
            up()
        }
        assertDismissed()
    }

    @Test fun pausingAfterFastShortDragSpringsBack() {
        detail.performTouchInput {
            down(Offset(width * .2f, centerY))
            moveQuarterWidth(stepMillis = 6L)
            advanceEventTime(300L)
            up()
        }
        assertExpanded()
    }

    @Test fun reversingBeforeReleaseKeepsThePaneOpen() {
        startSlowDrag()
        detail.performTouchInput { moveQuarterWidth() }
        assertFollowingFinger(.50f)
        detail.performTouchInput {
            repeat(5) { moveBy(Offset(-initialDetail.width / 20f, 0f), delayMillis = 80L) }
        }
        assertFollowingFinger(.25f)
        detail.performTouchInput { up() }
        assertExpanded()
    }

    @Test fun verticalSwipeScrollsDetailWithoutDismissing() {
        detail.performTouchInput { swipeUp() }
        compose.runOnIdle { assertTrue("Detail should scroll", scroll.value > 0) }
        assertExpanded()
    }

    private fun startSlowDrag() {
        detail.performTouchInput {
            down(Offset(width * .2f, centerY))
            moveQuarterWidth()
        }
    }

    private fun TouchInjectionScope.moveQuarterWidth(stepMillis: Long = 80L) {
        // The visible detail width shrinks as the pane moves past the right edge.
        val step = Offset(initialDetail.width / 20f, 0f)
        repeat(5) { moveBy(step, delayMillis = stepMillis) }
    }

    private fun assertFollowingFinger(fraction: Float) {
        val shift = detail.fetchSemanticsNode().boundsInRoot.left - initialDetail.left
        val growth = overview.fetchSemanticsNode().boundsInRoot.width - initialOverview.width
        assertEquals("Detail follows drag", fraction * initialDetail.width, shift, initialDetail.width * .10f)
        assertEquals("Overview grows with detail", shift, growth, initialDetail.width * .05f)
        compose.runOnIdle {
            assertEquals(0, dismissCount)
            assertEquals(0, collapsedCount)
        }
    }

    private fun assertExpanded() {
        assertEquals(initialDetail.left, detail.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.left, 1f)
        assertEquals(initialOverview.width, overview.fetchSemanticsNode().boundsInRoot.width, 1f)
        compose.runOnIdle {
            assertEquals(0, dismissCount)
            assertEquals(0, collapsedCount)
        }
    }

    private fun assertDismissed() {
        detail.assertIsNotDisplayed()
        val fullWidth = initialDetail.right - initialOverview.left
        assertEquals(fullWidth, overview.fetchSemanticsNode().boundsInRoot.width, 1f)
        compose.runOnIdle {
            assertEquals(1, dismissCount)
            assertEquals(1, collapsedCount)
        }
    }
}
