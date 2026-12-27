package com.knj.keyweave.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.AppearanceSettings
import com.knj.keyweave.model.ThemeMode
import com.knj.keyweave.ui.DeviceDiagram.JoyCon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class JoyConArtworkTest {
    @get:Rule val compose = createComposeRule()
    private val layouts = listOf(JoyCon.Left, JoyCon.Right, JoyCon.Pair, JoyCon.Left2, JoyCon.Right2, JoyCon.Pair2)

    private fun snapshot(tag: String, name: String): Bitmap {
        val bitmap = compose.onNodeWithTag(tag).assertIsDisplayed().captureToImage().asAndroidBitmap()
        InstrumentationRegistry.getInstrumentation().targetContext.openFileOutput(name, 0).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        return bitmap
    }

    @Test fun artworkUsesTourBoxColorsAndFitsSingleAndPairedLayouts() {
        val layout = mutableStateOf(JoyCon.Left)
        val theme = mutableStateOf(ThemeMode.LIGHT)
        compose.setContent {
            KeyWeaveManagementTheme(AppearanceSettings(themeMode = theme.value)) {
                PadDeviceDiagram(
                    diagram = layout.value, selected = null, mapped = emptySet(), pressed = emptySet(),
                    onSelect = {}, rotation = PadRotation.Normal,
                    modifier = Modifier.width(400.dp * PadRotation.Normal.ratio(layout.value.viewport()))
                        .background(MaterialTheme.colorScheme.surfaceContainer).testTag("artwork"),
                )
            }
        }

        for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            for (diagram in layouts) {
                compose.runOnIdle {
                    theme.value = mode
                    layout.value = diagram
                }
                val bitmap = snapshot("artwork", "${diagram.key}-${mode.name.lowercase()}.png")
                val viewport = diagram.viewport()
                val colors = TourBoxDiagramModel.ELITE_PLUS.illustrationColors(mode == ThemeMode.DARK)
                assertEquals(viewport.width / viewport.height, bitmap.width.toFloat() / bitmap.height, .005f)

                fun pixel(x: Float, y: Float): Int = bitmap.getPixel(
                    (x / viewport.width * bitmap.width).toInt(),
                    (y / viewport.height * bitmap.height).toInt(),
                )

                val background = bitmap.getPixel(0, 0)
                fun checkRail(right: Boolean) {
                    fun sample(x: Float, y: Float) = pixel(if (right) viewport.right - x else x, y)
                    if (diagram.secondGeneration) {
                        assertEquals(colors.mountingPlate.toArgb(), sample(211f, 265f))
                        repeat(4) { index -> assertEquals(colors.ink.toArgb(), sample(212f, 288f + index * 20.5f)) }
                        assertEquals(background, sample(236f, 280f))
                        for (y in listOf(167f, 471f)) assertEquals(colors.key.toArgb(), sample(222f, y))
                        return
                    }
                    val rail = sample(222f, 280f)
                    assertEquals(colors.mountingPlate.toArgb(), rail)
                    assertEquals(colors.wordmark.toArgb(), sample(222f, 84f))
                    assertEquals(if (right) colors.wordmark.toArgb() else rail, sample(222f, 94f))
                    assertEquals(background, sample(276f, 280f))
                    for (y in listOf(180f, 424f)) {
                        val cap = sample(276f, y)
                        assertEquals(colors.key.toArgb(), cap)
                        assertEquals(cap, sample(276f, y + 30f))
                    }
                }
                if (diagram.hasLeft) {
                    if (diagram.secondGeneration) {
                        assertEquals(colors.ink.toArgb(), pixel(128f, 492f))
                        assertTrue(pixel(88f, 266f) != colors.shell.toArgb())
                    } else {
                        assertEquals(colors.shell.toArgb(), pixel(100f, 540f))
                    }
                    assertEquals(colors.wheel.toArgb(), pixel(131f, 193f))
                    assertEquals(colors.shell.toArgb(), pixel(189f, 280f))
                    checkRail(right = false)
                }
                if (diagram.hasRight) {
                    val edge = viewport.width
                    if (diagram.secondGeneration) {
                        assertTrue(pixel(edge - 52f, 486f) != colors.shell.toArgb())
                    } else {
                        assertEquals(colors.shell.toArgb(), pixel(edge - 100f, 540f))
                    }
                    assertEquals(colors.wheel.toArgb(), pixel(edge - 131f, 346f))
                    assertEquals(colors.shell.toArgb(), pixel(edge - 189f, 280f))
                    checkRail(right = true)
                    val belowHome = if (diagram.secondGeneration) colors.key else colors.shell
                    assertEquals(belowHome.toArgb(), pixel(edge - 146f, 495f))
                }
                if (diagram.hasLeft && diagram.hasRight) {
                    for (y in 0 until bitmap.height) {
                        assertEquals("Clear gap between controllers", background, bitmap.getPixel(bitmap.width / 2, y))
                    }
                }
                assertTrue("Clear margins around the device", (0 until bitmap.width).all { x ->
                    bitmap.getPixel(x, 0) == background && bitmap.getPixel(x, bitmap.height - 1) == background
                } && (0 until bitmap.height).all { y ->
                    bitmap.getPixel(0, y) == background && bitmap.getPixel(bitmap.width - 1, y) == background
                })
            }
        }
    }

    @Test fun everyTouchTargetResolvesToItsOwnPhysicalSlot() {
        val diagram = mutableStateOf(JoyCon.Left)
        val rotation = mutableStateOf(PadRotation.Normal)
        val clicks = mutableListOf<Int>()
        compose.setContent {
            KeyWeaveManagementTheme {
                val ratio = rotation.value.ratio(diagram.value.viewport())
                PadDeviceDiagram(
                    diagram.value, selected = null, mapped = emptySet(), pressed = emptySet(),
                    onSelect = { clicks.add(it) }, rotation = rotation.value,
                    modifier = Modifier.width(400.dp * minOf(1f, ratio)),
                )
            }
        }
        for (layout in layouts) {
            for (orientation in PadRotation.entries) {
                compose.runOnIdle {
                    diagram.value = layout
                    rotation.value = orientation
                    clicks.clear()
                }
                val targets = layout.keys.filter { orientation == PadRotation.Normal || it.id in 27..30 }
                for (key in targets) {
                    compose.onNodeWithContentDescription(key.label).assertIsDisplayed().performTouchInput { click() }
                }
                compose.runOnIdle { assertEquals("${layout.key} / $orientation", targets.map { it.id }, clicks) }
            }
        }
    }

    @Test fun pressingEachSideButtonHighlightsItsOwnCap() {
        val layout = mutableStateOf(JoyCon.Pair)
        val pressed = mutableStateOf(emptySet<Int>())
        compose.setContent {
            KeyWeaveManagementTheme {
                PadDeviceDiagram(
                    layout.value, selected = null, mapped = emptySet(), pressed = pressed.value,
                    onSelect = {}, rotation = PadRotation.Normal, modifier = Modifier.width(400.dp),
                )
            }
        }
        for (diagram in listOf(JoyCon.Pair, JoyCon.Pair2)) {
            compose.runOnIdle { layout.value = diagram }
            for (slot in 27..30) {
                compose.runOnIdle { pressed.value = emptySet() }
                val button = compose.onNodeWithContentDescription(diagram.keysBySlot.getValue(slot).label)
                val before = button.captureToImage().asAndroidBitmap()
                compose.runOnIdle { pressed.value = setOf(slot) }
                val after = button.captureToImage().asAndroidBitmap()
                assertFalse("${diagram.key} / K$slot", before.sameAs(after))
            }
        }
    }

    @Test fun bindingsAndLeadersCoverTheVisibleKeysInEachOrientation() {
        val diagram = mutableStateOf(JoyCon.Left)
        val clicks = mutableListOf<Int>()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1120.dp, 800.dp))) {
                KeyWeaveManagementTheme {
                    Surface(Modifier.fillMaxSize().testTag("bindings")) {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            PadRotationButton(diagram.value)
                            PadBindingDiagram(
                                diagram.value, actions = emptyMap(), selected = null, pressed = emptySet(),
                                controls = diagram.value.keysBySlot.keys, keyboard = false, enabled = true,
                                viewportHeight = 740.dp, intro = null, onlyEmpty = false, onSelect = { clicks.add(it) },
                            )
                        }
                    }
                }
            }
        }
        for (layout in layouts) {
            compose.runOnIdle { diagram.value = layout }
            val rotate = compose.onNodeWithContentDescription("顺时针旋转${layout.title}设备图")
            repeat(4) { turn ->
                compose.runOnIdle { clicks.clear() }
                for (key in layout.keys) {
                    val row = compose.onNodeWithTag("${layout.key}Label:${key.id}").assertHasClickAction()
                    if (key.id in 27..30) row.assert(hasContentDescription(key.label, substring = true)).performClick()
                }
                compose.runOnIdle { assertEquals(layout.keys.map { it.id }.filter { it in 27..30 }, clicks) }
                if (turn < 2) snapshot("bindings", "${layout.key}-bindings-$turn.png")
                rotate.performClick()
            }
        }
    }
}
