package com.knj.keyweave.runtime

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class HidDevicesTest {
    @Test fun microDAndKModesSharingDescriptorAreOnePermittedDevice() {
        val descriptor = "micro-descriptor"
        val dMode = HidDevices.Entry(10, DeviceIdentity(descriptor, "8BitDo Micro gamepad", Transport.HID, 0x2dc8, 0x9020))
        val kMode = HidDevices.Entry(11, DeviceIdentity(descriptor, "8BitDo Micro gamepad", Transport.HID, 0x2dc8, 0x9021))

        assertFalse(isAmbiguousHidIdentity(listOf(dMode, kMode), descriptor))
    }

    @Test fun twoNonMicroEntriesSharingDescriptorStillRequireConfirmation() {
        val descriptor = "duplicate-descriptor"
        val first = HidDevices.Entry(10, DeviceIdentity(descriptor, "Generic HID", Transport.HID, 0x1234, 0x0001))
        val second = HidDevices.Entry(11, DeviceIdentity(descriptor, "Generic HID", Transport.HID, 0x1234, 0x0002))

        assertTrue(isAmbiguousHidIdentity(listOf(first, second), descriptor))
    }
}
