package com.knj.keyweave.model

import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxWheel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MouseDragConfigTest {
    @Test
    fun bindingsAndPerAppOriginsRoundTripThroughConfigStorage() {
        val binding = TourBoxMouseDragBinding(
            id = "clip-studio-slider",
            modifier = InputControl.TourBox(TourBoxControl.SIDE.code),
            wheel = TourBoxWheel.KNOB,
            target = MouseDragTarget.SLIDER_HORIZONTAL,
            reverseDirection = true,
            stepsPerDetent = 3,
            anchors = listOf(
                MouseDragAnchor(
                    packageName = "com.clipstudio.paint",
                    layout = TouchLayout.LANDSCAPE,
                    point = TouchPoint(0.4f, 0.7f),
                    referenceWidthPx = 1920,
                    referenceHeightPx = 1080,
                ),
            ),
        )
        val config = MappingConfig(profiles = listOf(Profile(
            id = "default",
            name = "绘画",
            tourBoxMouseDrags = listOf(binding),
        )))

        ConfigValidation.validate(config)
        val restored = ConfigStore.decode(ConfigStore.encode(config))

        assertEquals(listOf(binding), restored.activeProfile.tourBoxMouseDrags)
    }

    @Test
    fun sameModifierAndWheelCannotBeBoundTwiceForOneApp() {
        val first = binding("first", TourBoxControl.SIDE)
        val second = binding("second", TourBoxControl.SIDE)
        val config = MappingConfig(profiles = listOf(Profile(
            id = "default",
            name = "绘画",
            tourBoxMouseDrags = listOf(first, second),
        )))

        assertThrows(IllegalArgumentException::class.java) { ConfigValidation.validate(config) }
    }

    private fun binding(id: String, modifier: TourBoxControl) = TourBoxMouseDragBinding(
        id = id,
        modifier = InputControl.TourBox(modifier.code),
        wheel = TourBoxWheel.KNOB,
        target = MouseDragTarget.CANVAS_HORIZONTAL,
        anchors = listOf(
            MouseDragAnchor(
                packageName = "com.clipstudio.paint",
                layout = TouchLayout.PORTRAIT,
                point = TouchPoint(0.5f, 0.5f),
                referenceWidthPx = 1200,
                referenceHeightPx = 1600,
            ),
        ),
    )
}
