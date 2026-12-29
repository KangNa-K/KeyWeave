package com.knj.keyweave.ui

import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidDiagram
import com.knj.keyweave.model.HidMode
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.PhysicalControl
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.calibratePadControl
import com.knj.keyweave.model.padControls
import com.knj.keyweave.model.slotKey
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Q37ProTest {
    private val device = DeviceIdentity("q37", "ShanWan Q37 Pro", Transport.HID)

    @Test fun diagramKeepsAllPhysicalIdsAndLabelsInOrder() {
        val diagram = DeviceDiagram.Q37Pro
        assertEquals("q37Pro", diagram.key)
        assertEquals("ShanWan Q37 Pro", diagram.title)
        assertEquals((1..26).toList(), diagram.keys.map { it.id })
        assertEquals(
            listOf(
                "上", "下", "左", "右", "A", "B", "X", "Y", "L", "R", "L2", "R2", "−", "+",
                "L3", "下方功能键", "左摇杆上", "左摇杆下", "左摇杆左", "左摇杆右",
                "右摇杆上", "右摇杆下", "右摇杆左", "右摇杆右", "R3", "上方功能键",
            ),
            diagram.keys.map { it.label },
        )
        assertEquals("L3 左摇杆按压", diagram.keys[14].title)
        assertEquals("R3 右摇杆按压", diagram.keys[24].title)
    }

    @Test fun explicitQ37ProNamesSelectTheDiagramAutomatically() {
        for (name in listOf("Q37Pro", "ShanWan Q37 Pro", "Q37 Pro for KM Keyboard")) {
            val named = device.copy(name = name)
            assertEquals(name, DeviceDiagram.Q37Pro, named.padDiagram)
            assertEquals(name, DeviceDiagram.Q37Pro, MappingConfig().padDiagram(named))
        }
    }

    @Test fun otherControllersKeepTheirOwnRecognition() {
        for (name in listOf("Q36", "Q36Pro", "ShanWan Q36 Pro", "Q37Plus", "Xbox Wireless Controller")) {
            val named = device.copy(name = name)
            assertNotEquals(name, DeviceDiagram.Q37Pro, named.padDiagram)
            assertNotEquals(name, DeviceDiagram.Q37Pro, MappingConfig().padDiagram(named))
        }
        assertEquals(DeviceDiagram.Q36Pro, device.copy(name = "ShanWan Q36 Pro").padDiagram)
        assertNull(device.copy(transport = Transport.TOURBOX_BLE).padDiagram)
    }

    @Test fun manualSelectionRoundTripsAndRemainsScopedToItsDevice() {
        val unknown = device.copy(id = "manual-q37", name = "Xbox Wireless Controller")
        val original = MappingConfig()
        val restored = ConfigStore.decode(ConfigStore.encode(original.withHidDiagram(unknown, HidDiagram.Q37_PRO)))

        assertEquals(HidDiagram.Q37_PRO, restored.hidDiagrams[unknown.id])
        assertEquals(DeviceDiagram.Q37Pro, restored.padDiagram(unknown))
        assertEquals(DeviceDiagram.Q37Pro, restored.padDiagram(unknown.copy(name = "Renamed controller")))
        assertNull(restored.padDiagram(unknown.copy(id = "other-controller")))
        assertNull(restored.padDiagram(unknown.copy(transport = Transport.TOURBOX_BLE)))
        assertEquals(original, restored.withHidDiagram(unknown, null))
    }

    @Test fun alternateLayoutKeepsPhysicalSlotsAndMatchesTheReferencePositions() {
        val diagram = DeviceDiagram.Q37ProStickTop
        assertEquals("q37ProStickTop", diagram.key)
        assertEquals("ShanWan Q37 Pro（左摇杆上置）", diagram.title)
        assertEquals((1..26).toList(), diagram.keys.map { it.id })
        fun center(slot: Int) = diagram.keys.single { it.id == slot }.center

        assertEquals(Offset(147f, 125f), center(1))
        assertEquals(Offset(121f, 151f), center(3))
        assertEquals(Offset(173f, 151f), center(4))
        assertEquals(Offset(86f, 84f), center(15))
        assertEquals(Offset(86f, 59f), center(17))
        assertEquals(Offset(327f, 52f), center(8))
        assertEquals(Offset(295f, 83f), center(7))
        assertEquals(Offset(359f, 83f), center(6))
        assertEquals(Offset(327f, 114f), center(5))
        assertEquals(Offset(266f, 151f), center(25))
        assertTrue(diagram.keys.all { it.hit.contains(it.center) })
    }

    @Test fun alternateLayoutSelectionRoundTripsAndStaysScopedToTheDevice() {
        val original = MappingConfig().withHidDiagram(device, HidDiagram.Q37_PRO_STICK_TOP)
        val restored = ConfigStore.decode(ConfigStore.encode(original))

        assertEquals(HidDiagram.Q37_PRO_STICK_TOP, restored.hidDiagrams[device.id])
        assertEquals(DeviceDiagram.Q37ProStickTop, restored.padDiagram(device))
        assertEquals(DeviceDiagram.Q37Pro, restored.padDiagram(device.copy(id = "another-device")))
    }

    @Test fun bothSticksRotateClockwiseWithTheDpad() {
        val expected = listOf(
            listOf(1, 2, 3, 4),
            listOf(4, 3, 1, 2),
            listOf(2, 1, 4, 3),
            listOf(3, 4, 2, 1),
        )
        for (diagram in listOf(DeviceDiagram.Q37Pro, DeviceDiagram.Q37ProStickTop)) {
            for (rotation in PadRotation.entries) {
                for (first in listOf(1, 17, 21)) {
                    val slots = first until first + 4
                    val displayed = expected[rotation.ordinal].map { it + first - 1 }
                    assertEquals("$diagram $rotation group $first", displayed, slots.map(rotation::displaySlot))
                    assertEquals(displayed, slots.map { diagram.displayKey(it, rotation).id })
                }
                for (slot in (5..16) + (25..26)) {
                    assertEquals("$diagram $rotation slot $slot", slot, rotation.displaySlot(slot))
                }
                assertEquals((1..26).toList(), diagram.keys.map { it.id })
            }
        }
    }

    @Test fun upperFunctionButtonCalibratesAndReturnsThroughPadControlsAfterReload() {
        val lowerSignal = InputControl.Key(29, 30)
        val upperSignal = InputControl.Key(30, 48)
        val settings = HidSettings(bindings = listOf(PhysicalControl(16, lowerSignal)))
        val original = MappingConfig(hidSettings = mapOf(device.id to settings))

        val calibrated = original.calibratePadControl(device, 26, upperSignal)
        val restored = ConfigStore.decode(ConfigStore.encode(calibrated))
        val restoredSettings = restored.hidSettings.getValue(device.id)

        assertEquals(HidMode.AUTO, restoredSettings.mode)
        assertEquals(listOf(PhysicalControl(16, lowerSignal), PhysicalControl(26, upperSignal)), restoredSettings.bindings)
        assertEquals(mapOf(16 to slotKey(16), 26 to slotKey(26)), device.padControls(restoredSettings))
        assertEquals(slotKey(26), restoredSettings.resolve(upperSignal))
    }
}
