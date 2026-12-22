package com.knj.keyweave.overlay

import com.knj.keyweave.bridge.StylusSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MenuInteractionTest {
    private val layout = CustomMenuRadialLayout(CustomMenuPointPx(100f, 100f), 100f)
    private val gesture = ToolWheelGesture(6f)

    @Test fun clockwiseTargetsAndCenterSwipe() {
        assertEquals(ToolWheelTarget.Group(0), layout.toolWheelTarget(100f, 65f))
        assertEquals(ToolWheelTarget.Group(1), layout.toolWheelTarget(135f, 120f))
        assertEquals(ToolWheelTarget.Group(2), layout.toolWheelTarget(65f, 120f))
        gesture.begin(ToolWheelTarget.Center, 100f, 100f)
        gesture.move(layout.toolWheelTarget(100f, 15f), 100f, 15f)
        assertEquals(0, gesture.candidate)
        assertEquals(ToolWheelTarget.Sector(2), gesture.release(layout.toolWheelTarget(185f, 100f), 185f, 100f))
        assertNull(gesture.candidate)
    }

    @Test fun returningToCenterOrCrossingFromAnotherSectorNeverExecutes() {
        gesture.begin(ToolWheelTarget.Center, 100f, 100f)
        gesture.move(ToolWheelTarget.Sector(2), 185f, 100f)
        assertEquals(ToolWheelTarget.Outside, gesture.release(ToolWheelTarget.Center, 100f, 100f))
        gesture.begin(ToolWheelTarget.Sector(0), 100f, 15f)
        assertNull(gesture.release(ToolWheelTarget.Sector(2), 185f, 100f))
    }

    @Test fun splitPaneClampsWheelFlipsListAndRestoresRelativePosition() {
        val area = CustomMenuRectPx(500f, 20f, 1000f, 820f)
        val size = CustomMenuSizePx(200, 200)
        val pen = CustomMenuPointPx(985f, 790f)
        assertEquals(CustomMenuPointPx(753f, 558f), CustomMenuPlacement.place(size, area, 2f, pen))
        val wheel = CustomMenuPlacement.place(size, area, 2f, pen, radialCenter = CustomMenuPointPx(100f, 100f))
        assertEquals(CustomMenuPointPx(800f, 620f), wheel)
        val relative = CustomMenuPlacement.normalize(wheel, size, area)
        assertEquals(wheel, CustomMenuPlacement.place(size, area, 2f, rememberedPosition = relative))
    }

    @Test fun landscapeSensorExtremesStayInsideLastPixel() {
        val pen = StylusSnapshot(16714f, 0f, 0f, 16714f, 0f, 26712f, true, false, 500)
        assertEquals(CustomMenuPointPx(2799f, 1751f), CustomMenuPlacement.stylusPointPx(pen, 3, 2800, 1752, 600))
    }

    @Test fun rotationAndStalePenFallback() {
        val pen = StylusSnapshot(25f, 75f, 0f, 100f, 0f, 100f, true, false, 500)
        assertEquals(CustomMenuPointPx(750f, 375f), CustomMenuPlacement.stylusPointPx(pen, 1, 1000, 500, 600))
        assertNull(CustomMenuPlacement.stylusPointPx(pen, 1, 1000, 500, 2100))
    }
}
