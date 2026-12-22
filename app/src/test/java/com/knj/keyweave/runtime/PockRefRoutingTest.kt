package com.knj.keyweave.runtime

import com.knj.keyweave.model.*
import org.junit.Assert.*
import org.junit.Test

class PockRefRoutingTest {
    private val key = RuleRouter.Input("usb", InputControl.Key(29))
    private val second = RuleRouter.Input("usb", InputControl.Key(30))
    private val wheel = RuleRouter.Input("usb", InputControl.TourBox(10, true))
    private val settings = PockRefLinkSettings(enabled = true, takeover = mapOf("kbd" to key.control))
    private val route = PockRefRouting().apply {
        configure(settings)
        event(1, "open", 0)
    }

    @Test fun repeatedHoverReportsDoNotPostponeTakeoverOrRelease() {
        route.event(1, "enter", 10)
        route.event(1, "enter", 90)
        assertEquals(1, route.down(key, 110))
        route.up(key, 110)
        route.event(1, "exit", 120)
        route.event(1, "exit", 220)
        assertEquals(0, route.down(key, 320))
    }

    @Test fun quickPassAndReentryCancelDelayedChanges() {
        route.event(1, "enter", 10)
        route.event(1, "exit", 90)
        assertFalse(route.highlighted(400))
        route.event(1, "enter", 500)
        assertFalse(route.highlighted(599))
        assertTrue(route.highlighted(600))
        route.event(1, "exit", 700)
        route.event(1, "enter", 850)
        assertTrue(route.highlighted(950))
    }

    @Test fun chordAndRotaryStayOnOriginalTargetUntilFinished() {
        assertEquals(0, route.down(key, 0))
        route.event(1, "touch", 1)
        assertEquals(0, route.down(second, 2))
        route.up(second, 2)
        route.up(key, 0)
        assertEquals(1, route.down(wheel, 5))
        route.up(wheel, 5)
        route.event(1, "outside", 10)
        assertEquals(1, route.down(wheel, 80))
        route.up(wheel, 80)
        assertEquals(0, route.down(wheel, 240))
    }

    @Test fun recentUsesTouchesAndIgnoresHover() {
        route.configure(settings.copy(mode = PockRefMode.RECENT))
        route.event(1, "touch", 0)
        route.event(1, "exit", 1)
        assertTrue(route.highlighted(500))
        route.event(1, "outside", 501)
        assertFalse(route.highlighted(501))
    }

    @Test fun recentRestoresTouchTargetOnReconnectEvenAfterHoverExit() {
        route.configure(settings.copy(mode = PockRefMode.RECENT))
        route.event(1, "exit", 0, lastTouchInside = true)
        assertEquals(1, route.down(key, 1))
        route.up(key, 1)
        route.event(0, "close", 2)
        route.event(1, "enter", 3, lastTouchInside = false)
        assertEquals(0, route.down(key, 4))
    }

    @Test fun closingMidRotationImmediatelyRestoresForeground() {
        route.event(1, "touch", 0)
        assertEquals(1, route.down(wheel, 1))
        route.up(wheel, 1)
        route.event(0, "close", 2)
        assertEquals(0, route.down(wheel, 3))
        route.up(wheel, 3)
        route.event(2, "touch", 4)
        assertEquals(2, route.down(wheel, 5))
    }

    @Test fun overlayRejectsMainWindowCommandsButAllowsDirectSaveAndZoom() {
        listOf("file.open", "file.import", "file.export", "file.exportImages", "edit.paste",
            "window.help", "window.settings").forEach { assertTrue(requiresPockRefMainWindow(it)) }
        assertFalse(requiresPockRefMainWindow("file.save"))
        assertFalse(requiresPockRefMainWindow("canvas.zoom.in"))
    }

    @Test fun manualModeAcceptsInheritedControlAndAllowsDisablingWithoutKey() {
        val device = DeviceIdentity("tourbox:usb:1234", "TourBox", Transport.TOURBOX_USB)
        val manual = settings.copy(mode = PockRefMode.MANUAL)
        assertTrue(manual.needsManualKey(manual.inheritedKey(device)))
        assertFalse(manual.copy(enabled = false).needsManualKey(null))
        assertFalse(settings.needsManualKey(null))
        val inherited = manual.copy(takeover = mapOf(device.ruleAliases().single() to InputControl.TourBox(4)))
        assertFalse(inherited.needsManualKey(inherited.inheritedKey(device)))
    }

    @Test fun manualReleaseSurvivesCloseAndNewWindowRejectsOldChord() {
        route.configure(settings.copy(mode = PockRefMode.MANUAL))
        route.event(1, "touch", 0)
        assertFalse(route.highlighted(1))
        assertTrue(route.takeover(key, 2, DeviceIdentity("kbd", "HID", Transport.HID), emptyList()))
        assertEquals(1, route.down(second, 3))
        route.event(0, "close", 4)
        assertTrue(route.up(key, 2))
        route.event(2, "open", 5)
        assertEquals(1, route.down(wheel, 6))
        assertFalse(route.highlighted(7))
        route.up(second, 3)
        route.up(wheel, 6)
        assertEquals(0, route.down(wheel, 8))
    }
}
