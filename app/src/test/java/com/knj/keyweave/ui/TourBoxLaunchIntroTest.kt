package com.knj.keyweave.ui

import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxControl.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TourBoxLaunchIntroTest {
    @Test
    fun assemblyStartsAtTheKnobAndMovesOutward() {
        assertEquals(1.06f, DeviceIntroFrame(0f).shellScale, .0001f)
        assertTrue(DeviceIntroFrame(180f).shellScale < 1f)
        assertTrue(DeviceIntroFrame(360f).shellScale > 1f)
        assertEquals(1f, DeviceIntroFrame(500f).shellScale, 0f)
        assertEquals(-12f, KNOB_CLICK.landing.angle, 0f)
        assertEquals(18f, DIAL_CLICK.landing.angle, 0f)
        val order = listOf(KNOB_CLICK, DIAL_CLICK, SCROLL_CLICK, TOUR, DPAD_UP, C1, TOP, TALL)
        assertTrue(order.zipWithNext().all { (first, second) -> second.landing.start - first.landing.start in 60..80 })
        assertEquals(C1.landing, C2.landing)
        assertEquals(TALL.landing, SHORT.landing)
        assertTrue(listOf(DPAD_LEFT, DPAD_RIGHT, DPAD_DOWN).all { it.landing == DPAD_UP.landing })
    }

    @Test
    fun eachFaceCompressesThenReboundsWithLessAmplitude() {
        for (part in TourBoxLanding.entries) {
            val start = DeviceIntroFrame(part.start.toFloat())
            assertEquals(0f, start.faceAlpha(part.start), 0f)
            assertEquals(1f, start.faceDisplacement(part.start), 0f)
            val compression = DeviceIntroFrame(part.start + 180f).faceDisplacement(part.start)
            val rebound = DeviceIntroFrame(part.start + 360f).faceDisplacement(part.start)
            assertTrue(compression in -.2f..-.1f)
            assertTrue(rebound > 0f && rebound < -compression)
            assertEquals(0f, DeviceIntroFrame(part.end - 1f).faceDisplacement(part.start), .01f)
            assertEquals(0f, DeviceIntroFrame(part.end.toFloat()).faceDisplacement(part.start), 0f)
        }
    }

    @Test
    fun rotaryArrowsWaitForTheirWheel() {
        for (marker in TourBoxControl.entries.filter { it.rotary }) {
            val wheel = marker.faceControl().landing
            assertEquals(wheel, marker.landing)
            assertEquals(0f, DeviceIntroFrame(wheel.end.toFloat()).markerAlpha(wheel), 0f)
            assertEquals(1f, DeviceIntroFrame(wheel.end + 150f).markerAlpha(wheel), 0f)
        }
    }

    @Test
    fun workspaceAndCalloutsOverlapButFinishWithinTheSameClock() {
        assertEquals(1300, DEVICE_INTRO_MS)
        assertEquals(0f, DeviceIntroFrame(800f).workspaceAlpha, 0f)
        assertTrue(DeviceIntroFrame(900f).workspaceAlpha > 0f)
        assertEquals(1f, DeviceIntroFrame(1050f).workspaceAlpha, 0f)
        val end = DeviceIntroFrame(DEVICE_INTRO_MS.toFloat())
        assertEquals(1f, end.directionProgress, 0f)
        for (group in 0..2) {
            val firstLabel = DeviceIntroFrame(1000f + group * 50)
            assertTrue(firstLabel.leaderProgress(group) > 0f)
            assertEquals(0f, firstLabel.labelAlpha(group), 0f)
            assertEquals(1f, end.leaderProgress(group), 0f)
            assertEquals(1f, end.labelAlpha(group), 0f)
        }
    }
}
