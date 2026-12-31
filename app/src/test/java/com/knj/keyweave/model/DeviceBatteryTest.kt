package com.knj.keyweave.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class DeviceBatteryTest {
    @Test fun joyConLevelsStayCategoricalAndCarryTheChargingBit() {
        for (level in DeviceBattery.JoyConLevel.entries) {
            assertEquals(DeviceBattery(joyConLevel = level), joyConBattery((level.ordinal shl 5) or 6))
            assertEquals(
                DeviceBattery(chargeState = DeviceBattery.ChargeState.CHARGING, joyConLevel = level),
                joyConBattery((level.ordinal shl 5) or 0x17),
            )
        }
        assertNull(joyConBattery(-1))
        assertNull(joyConBattery(0xa6))
        assertNull(joyConBattery(256))
    }

    @Test fun parsesStandardBatteryLevelAsUnsignedPercent() {
        assertEquals(DeviceBattery(0), BluetoothBatteryLevel.parse(byteArrayOf(0)))
        assertEquals(DeviceBattery(100), BluetoothBatteryLevel.parse(byteArrayOf(100)))
        assertNull(BluetoothBatteryLevel.parse(byteArrayOf()))
        assertNull(BluetoothBatteryLevel.parse(byteArrayOf(35, 1)))
        assertNull(BluetoothBatteryLevel.parse(byteArrayOf(101)))
        assertNull(BluetoothBatteryLevel.parse(byteArrayOf(0xff.toByte())))
    }
}
