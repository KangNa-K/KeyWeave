package com.knj.keyweave.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

class ActionFeedbackPlacementTest {
    @Test fun drawingFeedbackUsesCspDeckToolbarClearance() {
        assertEquals(135, ActionFeedbackPlacement.topOffsetPx(0, 56, 1.875f))
        assertEquals(32, ActionFeedbackPlacement.trailingOffsetPx(2800, 2800, 0, 1.875f))
    }

    @Test fun fullscreenFeedbackKeepsItsPositionWhenSystemBarsHide() {
        assertEquals(135, ActionFeedbackPlacement.topOffsetPx(0, 0, 1.875f))
    }

    @Test fun splitWindowFeedbackStaysRelativeToItsOwnTopAndRightEdges() {
        assertEquals(704, ActionFeedbackPlacement.topOffsetPx(560, 56, 2f))
        assertEquals(1434, ActionFeedbackPlacement.trailingOffsetPx(2800, 1400, 0, 2f))
    }

    @Test fun feedbackClearsLargeStatusAndRightCutoutInsets() {
        assertEquals(212, ActionFeedbackPlacement.topOffsetPx(0, 180, 2f))
        assertEquals(74, ActionFeedbackPlacement.trailingOffsetPx(2800, 2800, 40, 2f))
    }
}
