package com.knj.keyweave.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityStatusTest {
    @Test
    fun enabledServiceWaitsForBindingBeforeOfferingTroubleshooting() {
        val pending = AccessibilityStatus.resolve(connected = false, enabled = true)
        assertEquals(AccessibilityStatus.CONNECTING, pending)
        assertTrue(pending.waiting)
        val stalled = AccessibilityStatus.resolve(connected = false, enabled = true, timedOut = true)
        assertEquals(AccessibilityStatus.DISCONNECTED, stalled)
        assertFalse(stalled.waiting)
    }

    @Test
    fun lateConnectionWinsEvenIfTheSettingIsStaleOrUnreadable() {
        listOf(true, false, null).forEach { enabled ->
            assertEquals(AccessibilityStatus.CONNECTED, AccessibilityStatus.resolve(true, enabled, timedOut = true))
        }
    }

    @Test
    fun onlyConfirmedRemovalPromptsForAuthorization() {
        assertEquals(AccessibilityStatus.UNKNOWN, AccessibilityStatus.resolve(false, null))
        assertEquals(AccessibilityStatus.OFF, AccessibilityStatus.resolve(false, false, timedOut = true))
    }
}
