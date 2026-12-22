package com.knj.keyweave.tourbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TourBoxDeviceIdentityTest {
    @Test
    fun recognizesLiteKeyboardAndBluetoothNames() {
        assertEquals("TourBox Lite", TourBoxDeviceIdentity.modelName("TourBox Lite BT Keyboard"))
        assertEquals("TourBox Lite BT", TourBoxDeviceIdentity.bleName(null, "TourBox Lite BT"))
    }

    @Test
    fun distinguishesLinkKeyErrorsFromGattErrorsAndTimeouts() {
        assertTrue(TourBoxBleLink.authenticationFailed(5, connection = true))
        assertTrue(TourBoxBleLink.authenticationFailed(6, connection = true))
        assertFalse(TourBoxBleLink.authenticationFailed(8, connection = true))
        assertFalse(TourBoxBleLink.authenticationFailed(133, connection = true))
        assertTrue(TourBoxBleLink.authenticationFailed(5, connection = false))
        assertTrue(TourBoxBleLink.authenticationFailed(15, connection = false))
        assertFalse(TourBoxBleLink.authenticationFailed(6, connection = false))
    }

    @Test
    fun recognizesTourBoxBleServiceWhenTheAndroidNameIsMissing() {
        assertTrue(TourBoxDeviceIdentity.isBleCandidate(null, null, hasTourBoxService = true))
        assertEquals("TourBox Elite Plus", TourBoxDeviceIdentity.modelName("TourBox Elite+"))
        assertFalse(TourBoxDeviceIdentity.isBleCandidate("Keyboard", null, hasTourBoxService = false))
    }

    @Test
    fun recognizesBothDocumentedEliteUsbIdFamilies() {
        assertTrue(TourBoxDeviceIdentity.matchesUsb(0x0483, 0x5741, null, null, cdc = true))
        assertTrue(TourBoxDeviceIdentity.matchesUsb(0x0483, 0x5740, null, null, cdc = true))
        assertTrue(TourBoxDeviceIdentity.matchesUsb(0xC251, 0x2005, null, null, cdc = true))
        assertFalse(TourBoxDeviceIdentity.matchesUsb(0x0483, 0x5741, null, null, cdc = false))
    }
}
