package com.knj.keyweave.ui

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.PhysicalControl
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.slotKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class Q37ProDiagramTest {
    @get:Rule val compose = createComposeRule()
    private val diagram = DeviceDiagram.Q37Pro

    @Test fun physicalChordOpensRightPaneAndKeepsBothKeysForNewBinding() {
        val device = DeviceIdentity("q37", "ShanWan Q37 Pro", Transport.HID)
        val shoulder = InputControl.Key(KeyEvent.KEYCODE_BUTTON_L1, 310)
        val face = InputControl.Key(KeyEvent.KEYCODE_BUTTON_A, 304)
        val settings = HidSettings(bindings = listOf(PhysicalControl(9, shoulder), PhysicalControl(5, face)))
        val selected = mutableStateOf<String?>(null)
        val recentInput = mutableStateOf<UiHidSignal?>(null)
        val recentPress = mutableStateOf<UiHidSignal?>(null)
        var binding: Trigger? = null
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1280.dp, 800.dp))) {
                KeyWeaveManagementTheme {
                    MappingOverview(
                        entries = emptyList(), devices = mapOf(device.id to device), selectedId = selected.value,
                        ready = true, captureReady = true, capturing = false, pad = device, settings = settings,
                        recentInput = recentInput.value, recentPress = recentPress.value,
                        onSelect = { selected.value = it }, onCapture = {}, onBinding = { _, trigger, _ ->
                            binding = trigger
                        },
                    )
                }
            }
        }

        val first = UiHidSignal(device.id, shoulder, down = true, repeat = false, sequence = 1)
        val second = first.copy(key = face, sequence = 2, heldKeys = setOf(shoulder, face))
        compose.runOnIdle {
            recentInput.value = first
            recentPress.value = first
        }
        compose.onNodeWithContentDescription("返回映射总览").assertDoesNotExist()

        compose.runOnIdle {
            recentInput.value = second.copy(down = false, sequence = 3, heldKeys = emptySet())
            recentPress.value = second
        }
        val deviceBounds = compose.onNodeWithTag("q37ProDevice").getUnclippedBoundsInRoot()
        val detail = compose.onNodeWithText("L → A").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("The chord details should appear to the right of the device", detail.left > deviceBounds.right)

        compose.onNodeWithContentDescription("按下 · 添加绑定").performClick()
        compose.runOnIdle { assertEquals(Trigger(slotKey(5), prefix = slotKey(9)), binding) }
    }

    @Test fun all26TouchTargetsReturnTheirPhysicalIdsInEveryRotation() {
        val rotation = mutableStateOf(PadRotation.Normal)
        val clicks = mutableListOf<Int>()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(480.dp, 800.dp))) {
                KeyWeaveManagementTheme {
                    Surface(Modifier.fillMaxSize()) {
                        Box(contentAlignment = Alignment.Center) {
                            PadDeviceDiagram(
                                diagram = diagram, selected = null, mapped = emptySet(), pressed = emptySet(),
                                onSelect = { clicks.add(it) }, modifier = Modifier.width(420.dp), rotation = rotation.value,
                            )
                        }
                    }
                }
            }
        }

        for (orientation in PadRotation.entries) {
            compose.runOnIdle {
                rotation.value = orientation
                clicks.clear()
            }
            for (slot in 1..26) {
                val label = diagram.displayKey(slot, orientation).label
                compose.onNodeWithContentDescription(label).assertIsDisplayed().performTouchInput { click() }
            }
            compose.runOnIdle { assertEquals("Physical callbacks at $orientation", (1..26).toList(), clicks) }
        }
    }

    @Test fun bindingDiagramExposesEveryPhysicalLabel() {
        val clicks = mutableListOf<Int>()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1280.dp, 900.dp))) {
                KeyWeaveManagementTheme {
                    Surface(Modifier.fillMaxSize().testTag("q37Bindings")) {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            PadRotationButton(diagram)
                            PadBindingDiagram(
                                diagram = diagram, actions = emptyMap(), selected = 26, pressed = emptySet(),
                                controls = (1..26).toSet(), keyboard = false, enabled = true,
                                viewportHeight = 800.dp, intro = null, onlyEmpty = false, onSelect = { clicks.add(it) },
                            )
                        }
                    }
                }
            }
        }

        for (slot in 1..26) {
            compose.onNodeWithTag("q37ProLabel:$slot").assertHasClickAction()
                .performScrollTo().assertIsDisplayed().performTouchInput { click() }
        }
        compose.onNodeWithTag("q37ProLabel:26").assertIsSelected()
        compose.runOnIdle { assertEquals((1..26).toList(), clicks) }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val initialRotation = context.padRotation(diagram)
        val rotate = compose.onNodeWithContentDescription("顺时针旋转${diagram.title}设备图")
        repeat(4) { turn ->
            val orientation = PadRotation.entries[(initialRotation.ordinal + turn) % 4]
            for (slot in 17..24) {
                val title = diagram.displayKey(slot, orientation).title
                compose.onNodeWithTag("q37ProLabel:$slot").assert(hasContentDescription(title, substring = true))
            }
            if (orientation == PadRotation.Normal || orientation == PadRotation.Right) {
                snapshot("q37Bindings", "q37-bindings-${orientation.degrees}.png")
            }
            rotate.performClick()
        }
    }

    @Test fun pressingAnAddedStickOrFunctionControlChangesItsPixels() {
        val pressed = mutableStateOf(emptySet<Int>())
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(480.dp, 360.dp))) {
                KeyWeaveManagementTheme {
                    Surface(Modifier.width(420.dp)) {
                        PadDeviceDiagram(
                            diagram = diagram, selected = null, mapped = emptySet(), pressed = pressed.value,
                            onSelect = {}, enabled = false, rotation = PadRotation.Normal,
                        )
                    }
                }
            }
        }

        for (slot in listOf(15, 17, 21, 25, 26)) {
            compose.runOnIdle { pressed.value = emptySet() }
            val target = compose.onNodeWithContentDescription(diagram.keys[slot - 1].label)
            val before = target.captureToImage().asAndroidBitmap()
            compose.runOnIdle { pressed.value = setOf(slot) }
            val after = target.captureToImage().asAndroidBitmap()
            assertFalse("Pressed slot $slot should change its physical face", before.sameAs(after))
        }
    }

    @Test fun lightAndDarkDiagramsAreSaved() {
        val dark = mutableStateOf(false)
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(480.dp, 360.dp)) then
                    DeviceConfigurationOverride.DarkMode(dark.value),
            ) {
                KeyWeaveManagementTheme {
                    Surface(Modifier.fillMaxSize().testTag("q37Screenshot")) {
                        Box(contentAlignment = Alignment.Center) {
                            PadDeviceDiagram(
                                diagram = diagram, selected = null, mapped = emptySet(), pressed = emptySet(),
                                onSelect = {}, modifier = Modifier.width(420.dp), enabled = false, rotation = PadRotation.Normal,
                            )
                        }
                    }
                }
            }
        }

        val light = snapshot("q37Screenshot", "q37-light.png")
        compose.runOnIdle { dark.value = true }
        val darkImage = snapshot("q37Screenshot", "q37-dark.png")
        assertFalse("Light and dark diagrams should render different pixels", light.sameAs(darkImage))
    }

    @Test fun comparisonShowsMicroQ36AndQ37Together() {
        val diagrams = listOf(DeviceDiagram.Micro, DeviceDiagram.Q36Pro, diagram)
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(640.dp, 1100.dp)) then
                    DeviceConfigurationOverride.DarkMode(false),
            ) {
                KeyWeaveManagementTheme {
                    Surface(Modifier.fillMaxSize().testTag("q37Comparison")) {
                        Column(
                            Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.SpaceEvenly,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            for (pad in diagrams) {
                                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(pad.title)
                                    PadDeviceDiagram(
                                        diagram = pad, selected = null, mapped = emptySet(), pressed = emptySet(),
                                        onSelect = {}, modifier = Modifier.width(480.dp).testTag("comparison-${pad.key}"),
                                        enabled = false, rotation = PadRotation.Normal,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        for (pad in diagrams) {
            compose.onNodeWithText(pad.title).assertIsDisplayed()
            compose.onNodeWithTag("comparison-${pad.key}").assertIsDisplayed()
        }
        snapshot("q37Comparison", "q37-comparison.png")
    }

    private fun snapshot(tag: String, filename: String): Bitmap {
        val bitmap = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.openFileOutput(filename, 0).use { output ->
            assertTrue("PNG encoding for $filename", bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        }
        assertTrue("Saved $filename", context.getFileStreamPath(filename).length() > 0)
        return bitmap
    }
}
