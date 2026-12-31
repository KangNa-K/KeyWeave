package com.knj.keyweave.tourbox

import com.knj.keyweave.model.DeviceBattery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TourBoxBatteryReadingsTest {
    @Test fun failedFirstStandardReadKeepsTheUnlockBattery() {
        val readings = TourBoxBatteryReadings()
        val unlockBattery = DeviceBattery(tourBoxLevel = DeviceBattery.TourBoxLevel.HIGH)

        assertEquals(unlockBattery, readings.acceptNotification(unlockBattery))
        assertEquals(unlockBattery, readings.current)
        assertEquals(unlockBattery, readings.completeStandardRead(null))
        assertNull(readings.acceptNotification(unlockBattery))
    }

    @Test fun validStandardReadingTakesPriorityAndFailedRefreshUsesTheLatestNotification() {
        val readings = TourBoxBatteryReadings()
        val initialBattery = DeviceBattery(percent = 70)
        val notification = DeviceBattery(tourBoxLevel = DeviceBattery.TourBoxLevel.LOW)
        val recoveredBattery = DeviceBattery(percent = 25)

        assertEquals(initialBattery, readings.completeStandardRead(initialBattery))
        assertNull(readings.acceptNotification(notification))
        assertEquals(initialBattery, readings.current)
        assertEquals(notification, readings.completeStandardRead(null))
        assertEquals(recoveredBattery, readings.completeStandardRead(recoveredBattery))
    }
}
