package com.knj.keyweave.ui

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxControl.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

class TourBoxHeatDiagramTest {
    @get:Rule val compose = createComposeRule()

    @Test fun eliteWheelsShowHeatForEveryInputKind() = checkWheels(TourBoxDiagramModel.ELITE)
    @Test fun elitePlusWheelsShowHeatForEveryInputKind() = checkWheels(TourBoxDiagramModel.ELITE_PLUS)
    @Test fun neoWheelsShowHeatForEveryInputKind() = checkWheels(TourBoxDiagramModel.NEO)
    @Test fun liteWheelsShowHeatForEveryInputKind() = checkWheels(TourBoxDiagramModel.LITE)

    private fun checkWheels(model: TourBoxDiagramModel) {
        val counts = mutableStateOf<Map<TourBoxControl, Long>>(emptyMap())
        val selected = mutableStateOf<TourBoxControl?>(null)
        val wheels = linkedMapOf(
            SCROLL_CLICK to listOf(SCROLL_UP, SCROLL_DOWN),
            KNOB_CLICK to listOf(KNOB_CW, KNOB_CCW),
            DIAL_CLICK to listOf(DIAL_CW, DIAL_CCW),
        ).filterKeys { face -> tourBoxControlsFor(model).any { it.id == face.id } }
        compose.setContent {
            KeyWeaveManagementTheme {
                TourBoxDeviceImage(
                    model = model,
                    selectedControl = selected.value,
                    enabled = true,
                    modifier = Modifier.width(500.dp),
                    heatLevels = usageHeatLevels(tourBoxHeatCounts(counts.value)),
                    onChooseControl = { selected.value = it },
                )
            }
        }
        fun color(face: TourBoxControl): Int {
            val bitmap = compose.onNodeWithContentDescription(face.label()).captureToImage().asAndroidBitmap()
            return bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
        }
        val base = wheels.keys.associateWith(::color)
        for (kind in 0..3) {
            compose.runOnIdle {
                selected.value = null
                counts.value = wheels.entries.flatMapIndexed { index, (face, directions) ->
                    val count = (index + 1L) * (index + 1L)
                    when (kind) {
                        0 -> listOf(directions[0] to count)
                        1 -> listOf(directions[1] to count)
                        2 -> listOf(face to count)
                        else -> listOf(face to count, directions[0] to count, directions[1] to count)
                    }
                }.toMap()
            }
            val heated = wheels.keys.associateWith(::color)
            wheels.keys.forEach { face -> assertNotEquals("$model/$face input kind $kind must tint the physical face", base[face], heated[face]) }
            assertNotEquals("Different wheel totals must have different heat", heated[SCROLL_CLICK], heated[KNOB_CLICK])
            compose.runOnIdle { selected.value = KNOB_CW }
            assertEquals("Selecting rotation must preserve the wheel heat", heated[KNOB_CLICK], color(KNOB_CLICK))
        }
        compose.runOnIdle { counts.value = emptyMap(); selected.value = null }
        wheels.keys.forEach { assertEquals(base[it], color(it)) }
    }
}
