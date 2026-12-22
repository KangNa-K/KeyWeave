package com.knj.keyweave.runtime

import android.graphics.Rect
import android.graphics.Region
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.overlay.CustomMenuPlacement
import com.knj.keyweave.overlay.CustomMenuPointPx
import com.knj.keyweave.overlay.CustomMenuRectPx
import com.knj.keyweave.overlay.CustomMenuSizePx
import org.junit.Assert.assertEquals
import org.junit.Test

class MenuBoundsTest {
    @Test fun floatingControlsLeaveLowerHalfAvailableToBothMenus() {
        val screen = Rect(0, 0, 2800, 1752)
        val visible = Region(screen).apply {
            op(Rect(0, 0, 2800, 56), Region.Op.DIFFERENCE)
            op(Rect(1303, 4, 1491, 57), Region.Op.DIFFERENCE)
            op(Rect(-5, 1010, 85, 1100), Region.Op.DIFFERENCE)
            op(Rect(15, 1143, 127, 1255), Region.Op.DIFFERENCE)
            op(Rect(2753, 1363, 2800, 1533), Region.Op.DIFFERENCE)
        }
        val target = WindowTarget("test", 1, null, screen, visible, TouchLayout.LANDSCAPE)
        assertEquals(Rect(0, 57, 2800, 1010), target.touchBounds)
        val bounds = target.menuBounds
        assertEquals(Rect(0, 56, 2800, 1752), bounds)
        val area = CustomMenuRectPx(0f, 0f, bounds.width().toFloat(), bounds.height().toFloat())
        val pen = CustomMenuPointPx(1400f, 1400f - bounds.top)
        val size = CustomMenuSizePx(500, 500)
        val center = CustomMenuPointPx(250f, 250f)
        assertEquals(CustomMenuPointPx(1150f, 1094f),
            CustomMenuPlacement.place(size, area, 2f, pen, radialCenter = center))
        assertEquals(CustomMenuPointPx(1432f, 812f), CustomMenuPlacement.place(size, area, 2f, pen))
    }

    @Test fun splitPaneAndFullWidthKeyboardStillLimitMenus() {
        val pane = Rect(1410, 0, 2800, 1752)
        val visible = Region(pane).apply {
            op(Rect(0, 1100, 2800, 1752), Region.Op.DIFFERENCE)
            op(Rect(2753, 600, 2800, 700), Region.Op.DIFFERENCE)
        }
        val target = WindowTarget("test", 1, null, pane, visible, TouchLayout.SPLIT_LANDSCAPE)
        assertEquals(Rect(1410, 0, 2800, 1100), target.menuBounds)
    }
}
