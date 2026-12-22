package com.knj.keyweave.bridge.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RelativeStickFramesTest {
    @Test
    fun emitsSmallRelativeReportsAsSelectableDirections() {
        val samples = mutableListOf<String>()
        val frames = RelativeStickFrames(samples::add)

        frames.accept("0002 0000 00000001")
        frames.accept("0002 0001 ffffffff")
        frames.accept("0000 0000 00000000")

        assertEquals(listOf("STICK:1.0:-1.0"), samples)
    }

    @Test
    fun preservesTwentyToOneDirection() {
        assertEquals(listOf("STICK:1.0:0.05"), samples(20, 1))
    }

    @Test
    fun preservesSignsAndEitherDominantAxis() {
        assertEquals(listOf("STICK:-1.0:0.05"), samples(-20, 1))
        assertEquals(listOf("STICK:0.05:-1.0"), samples(1, -20))
        assertEquals(listOf("STICK:-0.05:-1.0"), samples(-1, -20))
        assertEquals(listOf("STICK:-0.05:1.0"), samples(-1, 20))
    }

    @Test
    fun smallestCardinalAndDiagonalSamplesCrossTheWheelDeadzone() {
        for ((x, y) in listOf(1 to 0, 0 to -1, -1 to 1)) {
            val sample = samples(x, y).single().split(':').drop(1).map(String::toFloat)
            assertTrue(kotlin.math.hypot(sample[0], sample[1]) >= 1f)
        }
    }

    @Test
    fun accumulatesEachFrameBeforeNormalizingAndResetsAfterSync() {
        val samples = mutableListOf<String>()
        val frames = RelativeStickFrames(samples::add)

        frames.accept("0002 0000 00000013")
        frames.accept("0002 0000 00000001")
        frames.accept("0002 0001 00000001")
        frames.accept("0000 0000 00000000")
        frames.accept("0002 0001 ffffffff")
        frames.accept("0000 0000 00000000")

        assertEquals(listOf("STICK:1.0:0.05", "STICK:0.0:-1.0"), samples)
    }

    @Test
    fun zeroMotionDoesNotEmitOrDivideByZero() {
        assertTrue(samples(0, 0).isEmpty())
    }

    @Test
    fun largestNegativeValuePreservesItsDirection() {
        val sample = samples(Int.MIN_VALUE, 1).single().split(':')
        assertEquals(-1f, sample[1].toFloat(), 0f)
        assertEquals(1f / 2_147_483_648f, sample[2].toFloat(), 0f)
    }

    @Test
    fun droppedFrameDiscardsBothAxesAndResumesWithFreshMotion() {
        val samples = mutableListOf<String>()
        val frames = RelativeStickFrames(samples::add)

        frames.accept("0002 0000 00000014")
        frames.accept("0000 0003 00000000")
        frames.accept("0002 0001 00000014")
        frames.accept("0000 0000 00000000")
        frames.accept("0002 0000 ffffffff")
        frames.accept("0000 0000 00000000")

        assertEquals(listOf("STICK:-1.0:0.0"), samples)
    }

    private fun samples(x: Int, y: Int): List<String> {
        val samples = mutableListOf<String>()
        val frames = RelativeStickFrames(samples::add)
        frames.accept("0002 0000 ${x.toUInt().toString(16).padStart(8, '0')}")
        frames.accept("0002 0001 ${y.toUInt().toString(16).padStart(8, '0')}")
        frames.accept("0000 0000 00000000")
        return samples
    }
}
