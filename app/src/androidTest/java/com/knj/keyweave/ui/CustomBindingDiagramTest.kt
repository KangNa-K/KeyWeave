package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.CustomControlKind
import com.knj.keyweave.model.CustomDeviceControl
import com.knj.keyweave.model.CustomDeviceMotion
import com.knj.keyweave.model.CustomDeviceTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@OptIn(ExperimentalTestApi::class)
@RunWith(Parameterized::class)
class CustomBindingDiagramTest(private val width: Int, private val fontScale: Float) {
    @get:Rule
    val compose = createComposeRule()

    private val motion = CustomDeviceMotion(enabled = false)
    // Keep enough labels on one side to exceed the former height limit on tablets too.
    private val template = CustomDeviceTemplate(
        id = "test-grid",
        name = "测试按键布局",
        width = 1f,
        height = 1f / 1.6f,
        controls = (0 until 12).map { index ->
            CustomDeviceControl(
                id = "key-${index + 1}",
                kind = CustomControlKind.BUTTON,
                label = "按键 ${index + 1}",
                x = .02f + (index % 4) * .245f,
                y = .02f + (index / 4) * .32f,
                width = .22f,
                height = .28f,
            )
        },
    ).let { original ->
        original.copy(controls = original.controls.map { it.copy(x = it.x / 2, width = it.width / 2) })
    }
    private val configuration = DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 640.dp)) then
        DeviceConfigurationOverride.FontScale(fontScale)

    @Test
    fun overviewScrollsToEveryLabelAndReceivesTouchClicks() {
        val selections = mutableListOf<Pair<String, CustomSignalSlot>>()
        compose.setContent {
            DeviceConfigurationOverride(configuration) {
                MaterialTheme {
                    MappingOverview(
                        entries = emptyList(), devices = emptyMap(), selectedId = null,
                        ready = true, captureReady = false, capturing = false,
                        customTemplate = template, customMotion = motion,
                        onSelect = {}, onCapture = {}, onBinding = { _, _, _ -> },
                        onCustomControl = { control, slot -> selections += control.id to slot },
                    )
                }
            }
        }
        compose.onNodeWithContentDescription("搜索映射").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        assertResponsiveLayout("${template.controls.first().label} · 按压，未绑定")
        template.controls.forEach { control ->
            val label = compose.onNodeWithContentDescription("${control.label} · 按压，未绑定")
            label.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(60.dp * fontScale - 4.dp)
                .performTouchInput { click(center) }
            compose.runOnIdle { assertEquals(control.id to CustomSignalSlot.PRESS, selections.last()) }
        }
        assertEquals(template.controls.size, selections.size)
    }

    @Test
    fun heatReuseScrollsToEverySlotAndPreservesSelection() {
        val heatTemplate = template.copy(controls = template.controls.mapIndexed { index, control ->
            if (index == 0) control.copy(kind = CustomControlKind.KNOB, label = "旋钮") else control
        })
        val counts = heatTemplate.controls.associate { control ->
            control.id to slots(control).associateWith { it.ordinal + 1L }
        }
        val selected = mutableStateOf<Pair<String, CustomSignalSlot>?>(null)
        compose.setContent {
            DeviceConfigurationOverride(configuration) {
                MaterialTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        CustomBindingDiagram(
                            template = heatTemplate, entries = emptyList(), motion = motion,
                            recentInput = null, enabled = true,
                            onCustomControl = { control, slot -> selected.value = control.id to slot },
                            usageCounts = counts,
                            heatLevels = heatTemplate.controls.associate { it.id to .5f },
                            selectedControlId = selected.value?.first,
                            selectedSlot = selected.value?.second,
                        )
                    }
                }
            }
        }
        assertResponsiveLayout("旋钮 · 按压，1 次")
        heatTemplate.controls.forEach { control ->
            slots(control).forEach { slot ->
                val count = counts.getValue(control.id).getValue(slot)
                val title = "${control.label} · ${slot.title(control.kind)}，$count 次"
                val label = compose.onNodeWithContentDescription(title)
                label.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(60.dp * fontScale - 4.dp)
                    .performTouchInput { click(center) }
                label.assertIsSelected()
                compose.runOnIdle { assertEquals(control.id to slot, selected.value) }
            }
        }
    }

    private fun assertResponsiveLayout(firstLabel: String) {
        val label = compose.onNodeWithContentDescription(firstLabel).getUnclippedBoundsInRoot()
        val diagram = compose.onNodeWithTag("customKeyboard").getUnclippedBoundsInRoot()
        if (width >= 1000) {
            assertTrue("Wide layouts keep labels beside the diagram", label.right <= diagram.left)
        } else {
            assertTrue("Narrow layouts stack labels after the diagram", label.top >= diagram.bottom)
        }
    }

    private fun slots(control: CustomDeviceControl): List<CustomSignalSlot> = when (control.kind) {
        CustomControlKind.BUTTON, CustomControlKind.KEY -> listOf(CustomSignalSlot.PRESS)
        CustomControlKind.WHEEL, CustomControlKind.KNOB, CustomControlKind.DIAL -> CustomSignalSlot.entries
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "width={0}dp fontScale={1}")
        fun configurations(): List<Array<Any>> = listOf(
            arrayOf(360, 1f), arrayOf(360, 2f), arrayOf(1280, 1f), arrayOf(1280, 2f),
        )
    }
}
