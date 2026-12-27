package com.knj.keyweave.ui

import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidDiagram
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class W911DiagramTest {
    private val hid = DeviceIdentity("w911", "USB W-911 Keyboard", Transport.HID)

    @Test fun w911NamesSelectTheDiagramAndNearMatchesStayUnmatched() {
        for (name in listOf("W911", "USB W-911 Keyboard", "W_911 Keypad")) {
            assertEquals(name, DeviceDiagram.W911, hid.copy(name = name).padDiagram)
        }
        assertNull(hid.copy(name = "W9110 Keyboard").padDiagram)
        assertNull(hid.copy(transport = Transport.TOURBOX_BLE).padDiagram)
    }

    @Test fun layoutHasAllThirtyPhysicalControlsInTheSourceOrder() {
        assertEquals("W911", DeviceDiagram.W911.title)
        assertEquals((1..30).toList(), DeviceDiagram.W911.keys.map { it.id })
        assertEquals("Esc", DeviceDiagram.W911.keys.first().label)
        assertEquals("滚轮向下", DeviceDiagram.W911.keys.last().label)
        assertEquals(560f, DeviceDiagram.W911.viewport().width, .001f)
        assertEquals(262f, DeviceDiagram.W911.viewport().height, .001f)
    }

    @Test fun manualSelectionPersistsForTheConnectedDevice() {
        val saved = ConfigStore.decode(ConfigStore.encode(MappingConfig().withHidDiagram(hid, HidDiagram.W911)))
        assertEquals(HidDiagram.W911, saved.hidDiagrams[hid.id])
        assertEquals(DeviceDiagram.W911, saved.padDiagram(hid.copy(name = "USB Keyboard")))
    }
}
