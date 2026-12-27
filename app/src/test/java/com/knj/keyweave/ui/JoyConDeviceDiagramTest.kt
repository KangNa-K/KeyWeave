package com.knj.keyweave.ui

import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidDiagram
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.calibratePadControl
import com.knj.keyweave.ui.DeviceDiagram.JoyCon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JoyConDeviceDiagramTest {
    private val controller = DeviceIdentity("gamepad", "Controller", Transport.HID, 0x057E)
    private val manualLayouts = mapOf(
        HidDiagram.JOY_CON_LEFT to JoyCon.Left,
        HidDiagram.JOY_CON_RIGHT to JoyCon.Right,
        HidDiagram.JOY_CON_PAIR to JoyCon.Pair,
        HidDiagram.JOY_CON_2_LEFT to JoyCon.Left2,
        HidDiagram.JOY_CON_2_RIGHT to JoyCon.Right2,
        HidDiagram.JOY_CON_2_PAIR to JoyCon.Pair2,
    )

    @Test fun productIdTakesPriorityOverName() {
        assertEquals(JoyCon.Left, controller.copy(name = "Joy-Con (R)", productId = 0x2006).padDiagram)
        assertEquals(JoyCon.Right, controller.copy(productId = 0x2007).padDiagram)
    }

    @Test fun namesIdentifySeparateControllersAndPairs() {
        assertEquals(JoyCon.Left, controller.copy(name = "Joy-Con (L)").padDiagram)
        assertEquals(JoyCon.Right, controller.copy(name = "Nintendo Joy-Con (R)").padDiagram)
        assertEquals(JoyCon.Right, controller.copy(name = "Right JoyCon").padDiagram)
        assertEquals(JoyCon.Left2, controller.copy(name = "Joy-Con 2 (L)").padDiagram)
        assertEquals(JoyCon.Right2, controller.copy(name = "Joy-Con 2 (R)").padDiagram)
        assertEquals(JoyCon.Pair, controller.copy(name = "Joy-Con (L/R)").padDiagram)
        assertEquals(JoyCon.Pair, controller.copy(name = "Joy-Con Charging Grip", productId = 0x200E).padDiagram)
        assertEquals(JoyCon.Left, controller.copy(name = "Joy-Con (L)", productId = 0x200E).padDiagram)
        assertNull(controller.copy(name = "Nintendo Switch Pro Controller", productId = 0x2009).padDiagram)
        assertNull(controller.copy(name = "JoyControl").padDiagram)
        assertNull(controller.copy(name = "Joy-Con (L)", transport = Transport.TOURBOX_USB).padDiagram)
    }

    @Test fun manualSelectionChoosesBothGenerationAndSideRegardlessOfDetection() {
        val first = controller.copy(id = "first", name = "Joy-Con (L)", productId = 0x2006)
        val second = controller.copy(id = "second", name = "Joy-Con 2 (L/R)")
        var config = MappingConfig()
        for ((choice, expected) in manualLayouts) {
            config = config.withHidDiagram(first, choice).withHidDiagram(second, choice)
            assertEquals("First generation / $choice", expected, config.padDiagram(first))
            assertEquals("Second generation / $choice", expected, config.padDiagram(second))
        }
        config = config.withHidDiagram(first, null).withHidDiagram(second, null)
        assertEquals(JoyCon.Left, config.padDiagram(first))
        assertEquals(JoyCon.Pair2, config.padDiagram(second))
    }

    @Test fun manualSelectionSurvivesReloadAndResetPreservesCalibration() {
        val other = controller.copy(id = "other", name = "Joy-Con (R)")
        val original = MappingConfig().calibratePadControl(controller, 26, InputControl.Key(29, 30))
        for ((selection, diagram) in manualLayouts) {
            val selected = ConfigStore.decode(ConfigStore.encode(original.withHidDiagram(controller, selection)))
            assertEquals(diagram, selected.padDiagram(controller))
            assertEquals(JoyCon.Right, selected.padDiagram(other))
            assertEquals(original, selected.withHidDiagram(controller, null))
        }
    }

    @Test fun eachSideRetainsItsCalibratedKeyNumbersWhenPairedOrRotated() {
        assertEquals("截图", JoyCon.Left.keysBySlot.getValue(26).label)
        assertEquals("Home", JoyCon.Right.keysBySlot.getValue(16).label)
        for ((left, right, pair) in listOf(
            Triple(JoyCon.Left, JoyCon.Right, JoyCon.Pair),
            Triple(JoyCon.Left2, JoyCon.Right2, JoyCon.Pair2),
        )) {
            assertEquals((1..30).toList(), (left.keys + right.keys).map { it.id }.sorted())
            assertEquals((1..30).toList(), pair.keys.map { it.id })
            for (diagram in listOf(left, right)) {
                for (key in diagram.keys) {
                    for (rotation in PadRotation.entries) {
                        assertEquals(pair.displayKey(key.id, rotation).label, diagram.displayKey(key.id, rotation).label)
                    }
                }
            }
        }
    }

    @Test fun railButtonsMirrorThePhysicalOrderAndHaveDistinctTouchTargets() {
        for (diagram in manualLayouts.values) {
            val viewport = diagram.viewport()
            fun checkRail(top: Int, bottom: Int, side: String) {
                val upper = diagram.keysBySlot.getValue(top)
                val lower = diagram.keysBySlot.getValue(bottom)
                assertTrue(upper.center.y < lower.center.y)
                assertEquals(upper.center.x, lower.center.x, 0f)
                for (key in listOf(upper, lower)) {
                    val name = if (key.id == 27 || key.id == 29) "SL" else "SR"
                    assertEquals("$side $name", key.label)
                    assertEquals(key.hit, viewport.intersect(key.hit))
                    assertTrue(key.hit.contains(key.center))
                    assertTrue(diagram.keys.none { it.id != key.id && it.hit.overlaps(key.hit) })
                    for (rotation in PadRotation.entries) {
                        assertEquals(key.id, diagram.displayKey(key.id, rotation).id)
                    }
                }
            }
            if (diagram.hasLeft) {
                checkRail(27, 28, "左")
                assertTrue(diagram.keysBySlot.getValue(27).center.x > diagram.keysBySlot.getValue(13).center.x)
            }
            if (diagram.hasRight) {
                checkRail(30, 29, "右")
                assertTrue(diagram.keysBySlot.getValue(30).center.x < diagram.keysBySlot.getValue(14).center.x)
            }
        }
    }

    @Test fun manualChoiceOverridesDetectionAndCustomTemplatesKeepPriority() {
        val left = controller.copy(name = "Joy-Con (L)")
        val config = MappingConfig().withHidDiagram(left, HidDiagram.JOY_CON_RIGHT)
        assertEquals(JoyCon.Right, config.padDiagram(left))
        assertEquals(JoyCon.Left, config.withHidDiagram(left, null).padDiagram(left))
        val custom = com.knj.keyweave.model.CustomDeviceTemplate("custom", "自定义", boundDeviceIds = listOf(left.id))
        assertNull(config.copy(customDevices = listOf(custom)).padDiagram(left))
    }
}
