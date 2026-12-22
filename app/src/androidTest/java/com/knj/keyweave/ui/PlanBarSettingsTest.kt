package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import com.knj.keyweave.overlay.PlanBarFace
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.knj.keyweave.model.MappingPlan
import com.knj.keyweave.model.PlanBarSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PlanBarSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun hiddenActivePlanCanCollapseWithoutSwitching() {
        val active = MappingPlan("one", "绘画")
        val visible = MappingPlan("two", "草图")
        var selected: String? = null
        var collapsed = false
        compose.setContent {
            KeyWeaveManagementTheme {
                Box(Modifier.size(64.dp, 52.dp)) {
                    PlanBarFace(
                        PlanBarSettings(deviceId = "device", hidden = setOf(active.id)),
                        active, listOf(visible), 28,
                        Modifier.pointerInput(Unit) { detectDragGestures { change, _ -> change.consume() } },
                        onSelect = { selected = it }, onCollapsed = { collapsed = it },
                    )
                }
            }
        }
        compose.onNodeWithText("草图").performTouchInput { longClick() }
        compose.runOnIdle {
            assertTrue(collapsed)
            assertEquals(null, selected)
        }
        compose.onNodeWithText("草图").performTouchInput { click() }
        compose.runOnIdle { assertEquals(visible.id, selected) }
    }

    @Test
    fun tapCollapsedNameThenTapAnotherPlan() {
        val plans = listOf(MappingPlan("one", "绘画"), MappingPlan("two", "草图"))
        val active = mutableStateOf(plans.first())
        val collapsed = mutableStateOf(true)
        compose.setContent {
            KeyWeaveManagementTheme {
                Box(Modifier.size(64.dp, if (collapsed.value) 52.dp else 104.dp)) {
                    PlanBarFace(
                        PlanBarSettings(deviceId = "device", collapsed = collapsed.value),
                        active.value, plans, 28,
                        Modifier.pointerInput(Unit) { detectDragGestures { change, _ -> change.consume() } },
                        onSelect = { id -> active.value = plans.single { it.id == id } },
                        onCollapsed = { collapsed.value = it },
                    )
                }
            }
        }
        compose.onNodeWithText("草图").assertDoesNotExist()
        compose.onNodeWithText("绘画").performTouchInput { click() }
        compose.onNodeWithText("草图").assertIsDisplayed().performTouchInput { click() }
        compose.onNodeWithText("草图").assertIsSelected()
        compose.onNodeWithText("草图").performTouchInput { click() }
        compose.onNodeWithText("绘画").assertDoesNotExist()
        compose.onNodeWithText("草图").assertIsDisplayed()
    }

    @Test
    fun verticalBarSelectsAndCollapses() {
        val plans = listOf(MappingPlan("one", "绘画"), MappingPlan("two", "草图"))
        var selected = "one"
        var collapsed = false
        compose.setContent {
            KeyWeaveManagementTheme {
                Box(Modifier.size(64.dp, 104.dp)) {
                    PlanBarFace(PlanBarSettings(deviceId = "device"), plans.first(), plans, 28, Modifier,
                        onSelect = { selected = it }, onCollapsed = { collapsed = it })
                }
            }
        }
        compose.onNodeWithText("草图").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("收起方案栏").performClick()
        compose.runOnIdle {
            assertEquals("two", selected)
            assertTrue(collapsed)
        }
    }

    @Test
    fun reorderUpdatesVisibleRowsBeforeSavingDraftOrder() {
        var saved: PlanBarSettings? = null
        compose.setContent {
            KeyWeaveManagementTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PlanBarSettingsPanel(
                        settings = PlanBarSettings(packageName = "com.example.app", deviceId = "device"),
                        plans = listOf(MappingPlan("one", "绘画"), MappingPlan("two", "修图")),
                        ready = true,
                        onSave = { saved = it },
                    )
                }
            }
        }

        fun top(name: String) = compose.onNodeWithText(name).fetchSemanticsNode().positionInRoot.y

        compose.onNodeWithText("方案栏").performClick()
        compose.onNodeWithText("修图").performScrollTo().assertIsDisplayed()
        assertTrue(top("绘画") < top("修图"))
        compose.onNodeWithContentDescription("下移绘画").performClick()
        assertTrue(top("修图") < top("绘画"))
        compose.onNodeWithText("保存").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("two", "one"), saved?.order) }
    }
}
