package com.knj.keyweave.overlay

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.HidMode
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.PhysicalControl
import com.knj.keyweave.model.Transport
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceDiagramOverlayTest {
    @Test
    fun calibratedGamepadSignalHighlightsItsPadSlot() {
        val device = DeviceIdentity("q36", "ShanWan Q36 Pro", Transport.HID)
        val signal = InputControl.Key(113, 29)
        val settings = HidSettings(bindings = listOf(PhysicalControl(5, signal)))

        assertEquals(setOf(5), padPressedSlots(device, settings, setOf(signal)))
        assertEquals(emptySet<Int>(), padPressedSlots(device, settings, setOf(InputControl.Key(97, 48))))
    }

    @Test
    fun microScanCodeHighlightsTheBuiltInButton() {
        val device = DeviceIdentity("micro", "8BitDo Micro", Transport.HID, 0x2dc8, 0x9020)

        assertEquals(setOf(5), padPressedSlots(device, HidSettings(), setOf(InputControl.Key(96, 304))))
    }

    @Test
    fun usbButtonSignalHighlightsItsDirectSlot() {
        val device = DeviceIdentity("usb", "USB gamepad", Transport.HID)

        assertEquals(setOf(5), padPressedSlots(device, HidSettings(HidMode.USB_BUTTONS), setOf(InputControl.Key(0x4005))))
    }

    @Test
    fun floatingDiagramWidthSupportsNarrowerThanThePreviousMinimum() {
        assertEquals(180f, clampDeviceDiagramWidth(120f), 0f)
        assertEquals(220f, clampDeviceDiagramWidth(220f), 0f)
        assertEquals(520f, clampDeviceDiagramWidth(600f), 0f)
    }
}
