package com.knj.keyweave.protocol

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbReportDescriptorTest {
    private fun hex(text: String) = text.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    private fun button(usage: String) = parseUsbReportDescriptor(hex("85 01 05 09 09 $usage 75 01 95 01 81 02"))

    @Test fun interfacesShareReportIdsButKeepOriginalSlotsAndIndependentState() {
        val keyboard = parseUsbReportDescriptor(hex("05 07 75 08 95 01 81 00"))
        val plan = usbButtonPlan(mapOf(9 to button("80"), 4 to keyboard, 2 to button("03")))
        assertEquals(setOf(9, 2), plan.keys)
        val events = mutableListOf<Pair<Int, Boolean>>()
        fun send(id: Int, packet: String) {
            plan.getValue(id).accept(hex(packet)) { slot, down -> events += slot to down }
        }
        send(9, "01 01")
        send(2, "01 01")
        send(9, "01 00")
        send(2, "01 01")
        send(2, "01 00")
        assertEquals(listOf(128 to true, 3 to true, 128 to false, 3 to false), events)
    }

    @Test fun refusesPartialPlansAndConflictsRegardlessOfInterfaceOrder() {
        val valid = button("07")
        val conflict = parseUsbReportDescriptor(hex("05 09 19 06 29 08 75 01 95 03 81 02"))
        for (other in listOf(null, conflict)) {
            for (inputs in listOf(mapOf(4 to valid, 8 to other), mapOf(8 to other, 4 to valid))) {
                val error = assertThrows(IllegalArgumentException::class.java) { usbButtonPlan(inputs) }
                assertTrue(error.message.orEmpty().contains(if (other == null) "接口 8" else "K7"))
            }
        }
    }

    @Test fun excludesMouseKeyboardAndAxisReportsEvenWithButtonBits() {
        val bits = "05 09 09 01 75 01 95 01 81 02"
        for (data in listOf(
            "05 01 09 02 A1 01 $bits C0",
            "05 01 09 06 A1 01 $bits C0",
            "$bits 05 01 09 30 75 08 81 02",
            "$bits 0B 38 00 01 00 75 08 81 06",
            "$bits 05 07 75 08 81 00",
        )) {
            val descriptor = parseUsbReportDescriptor(hex(data))
            assertEquals(data, 0, UsbButtons(descriptor).count)
            assertEquals(setOf(3), usbButtonPlan(mapOf(1 to descriptor, 3 to button("01"))).keys)
        }
        val separate = parseUsbReportDescriptor(hex("85 01 $bits 05 01 09 30 75 08 81 06 85 02 $bits"))
        assertEquals(setOf(1), UsbButtons(separate).slots)
        assertThrows(IllegalArgumentException::class.java) { usbButtonPlan(mapOf(3 to button("81"))) }
    }

    @Test fun rejectsNonButtonEncodingsAndDuplicateUsagesAcrossIds() {
        for (input in listOf("81 00", "81 03", "81 06", "82 02 01", "75 08 81 02")) {
            val descriptor = parseUsbReportDescriptor(hex("05 09 09 01 75 01 95 01 $input"))
            assertEquals(input, 0, UsbButtons(descriptor).count)
        }
        val duplicate = parseUsbReportDescriptor(hex("05 09 75 01 95 01 85 01 09 05 81 02 85 02 09 05 81 02"))
        assertThrows(IllegalArgumentException::class.java) { usbButtonPlan(mapOf(1 to duplicate)) }
    }

    @Test fun independentButtonsPreserveStateAcrossReportIdsAndIgnoreKeyboardChanges() {
        val decoder = UsbButtons(parseUsbReportDescriptor(hex("""
            85 01 05 09 19 01 29 03 75 01 95 03 81 02
            85 02 05 07 75 08 95 01 81 00
        """)))
        assertEquals(3, decoder.count)
        val events = mutableListOf<Pair<Int, Boolean>>()
        for (report in listOf("01 05", "02 04", "01 05", "02 05", "01 04", "01 00")) {
            decoder.accept(hex(report)) { slot, pressed -> events += slot to pressed }
        }
        assertEquals(listOf(1 to true, 3 to true, 1 to false, 3 to false), events)
        assertThrows(IllegalArgumentException::class.java) { decoder.accept(hex("01")) { _, _ -> } }
    }

    @Test fun keyboardAndVendorDataCannotQualifyAsIndependentButtons() {
        assertEquals(0, UsbButtons(parseUsbReportDescriptor(hex("05 07 75 01 95 01 09 04 81 02"))).count)
        assertEquals(0, UsbButtons(parseUsbReportDescriptor(hex("06 00 FF 75 01 95 01 09 04 81 02"))).count)
        assertThrows(IllegalArgumentException::class.java) {
            UsbButtons(parseUsbReportDescriptor(hex("05 09 75 01 95 02 09 01 81 02")))
        }
    }

    @Test fun requiresSelectedHidAndExactHardwareIds() {
        val device = DeviceIdentity("external", "Pad", Transport.HID, 1234, 5678)
        assertTrue(usbMatches(device, 1234, 5678))
        assertFalse(usbMatches(device, 1234, 5679))
        assertFalse(usbMatches(device, 1235, 5678))
        assertFalse(usbMatches(device.copy(transport = Transport.TOURBOX_USB), 1234, 5678))
        assertFalse(usbMatches(device.copy(vendorId = 0), 0, 5678))
        assertFalse(usbMatches(device.copy(id = ""), 1234, 5678))
    }

    @Test fun readsReportLengthOnMatchingDefaultInterfaceOnly() {
        val raw = hex("""
            09 04 03 01 01 03 00 00 00 09 21 11 01 00 01 22 40 00
            09 04 07 00 01 03 00 00 00 0C 21 11 01 00 02 23 02 00 22 34 01
        """)
        assertEquals(0x134, usbReportLength(raw, 7))
        assertNull(usbReportLength(raw, 3))
        assertNull(usbReportLength(raw.copyOf(raw.size - 1), 7))
        assertNull(usbReportLength(hex("00 21"), 0))
    }

    @Test fun decodesButtonRangePaddingAndSignedRelativeAxes() {
        val descriptor = parseUsbReportDescriptor(hex("""
            05 01 09 02 A1 01 05 09 19 01 29 03 75 01 95 03 81 02
            75 05 95 01 81 01 05 01 09 30 09 31 15 81 75 08 95 02 81 06 C0
        """))
        assertEquals(listOf(0x10002L), descriptor.applications)
        assertEquals(3, descriptor.inputBytes)
        assertEquals("ID=0 0009/0001=1 0009/0002=0 0009/0003=1 0001/0030Δ=-2 0001/0031Δ=4",
            descriptor.describe(hex("FD FE 04")))
    }

    @Test fun separatesIdsAndDirectionsAndRestoresGlobals() {
        val descriptor = parseUsbReportDescriptor(hex("""
            85 01 75 08 95 01 81 02 91 02 B1 02 A4 85 02 75 10 81 02 B4 81 02
        """))
        assertEquals(4, descriptor.layouts.size)
        assertEquals(3, descriptor.inputBytes)
        assertEquals(8, descriptor.layouts.getValue(UsbReportKey(UsbReportKind.FEATURE, 1)).bits)
        assertEquals("ID=1 bit0=5 bit8=6", descriptor.describe(hex("01 05 06")))
        assertEquals("ID=2 bit0=1541", descriptor.describe(hex("02 05 06")))
        assertTrue(descriptor.describe(hex("01 02")).contains("过短"))
        assertTrue(descriptor.describe(hex("03 02")).contains("未知"))
    }

    @Test fun readsUnalignedSignedTwelveBitFieldAndExtendedUsage() {
        val descriptor = parseUsbReportDescriptor(hex("75 04 95 01 81 01 0B 12 00 01 FF 75 0C 16 00 F8 81 02"))
        assertEquals("ID=0 FF01/0012=-2", descriptor.describe(hex("E0 FF")))
    }

    @Test fun arraysKeepRawSelectorsAndSkipLongItems() {
        val descriptor = parseUsbReportDescriptor(hex("FE 02 99 00 00 05 07 75 08 95 02 81 00"))
        assertEquals("ID=0 0007[]=4 0007[]=0", descriptor.describe(hex("04 00")))
    }

    @Test fun rejectsTruncatedUnbalancedOrOversizedItems() {
        for (invalid in listOf("76 01", "FE 02 01 03", "B4", "C0", "85 00", "81 02",
            "75 20 97 FF FF FF 7F 81 02", "A1 01 75 01 95 01 81 02", "75 01 95 01 81 02 85 01 81 02")) {
            assertThrows(invalid, IllegalArgumentException::class.java) { parseUsbReportDescriptor(hex(invalid)) }
        }
    }
}
