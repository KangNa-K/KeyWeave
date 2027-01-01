package com.knj.keyweave.runtime

import android.hardware.BatteryState
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun invalidAndroidBatteryCapacityIsIgnored() {
        val state = batteryState(present = true, capacity = -0.01f)

        assertNull(state.toDeviceBattery())
    }

    @Test fun validAndroidBatteryCapacityIsConvertedToPercent() {
        val state = batteryState(present = true, capacity = 0.36f)

        assertEquals(36, state.toDeviceBattery()?.percent)
    }

    private fun batteryState(present: Boolean, capacity: Float) = object : BatteryState() {
        override fun isPresent() = present
        override fun getCapacity() = capacity
        override fun getStatus() = BatteryState.STATUS_DISCHARGING
    }
}
