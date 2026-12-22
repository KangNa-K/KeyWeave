package com.knj.keyweave.overlay

import kotlin.math.roundToInt

internal object ActionFeedbackPlacement {
    // CSPDeck places drawing feedback below its 55dp toolbar with a 17dp gap.
    private const val TOP_OFFSET_DP = 72f
    private const val SYSTEM_MARGIN_DP = 16f
    private const val TRAILING_MARGIN_DP = 17f

    fun topOffsetPx(windowTopPx: Int, systemTopPx: Int, density: Float): Int = maxOf(
        windowTopPx + (TOP_OFFSET_DP * density).roundToInt(),
        systemTopPx + (SYSTEM_MARGIN_DP * density).roundToInt(),
    )

    fun trailingOffsetPx(displayRightPx: Int, windowRightPx: Int, systemRightInsetPx: Int, density: Float): Int =
        maxOf(displayRightPx - windowRightPx, systemRightInsetPx) + (TRAILING_MARGIN_DP * density).roundToInt()
}
