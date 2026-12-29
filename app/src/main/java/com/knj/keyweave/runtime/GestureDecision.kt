package com.knj.keyweave.runtime

import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Rule

internal enum class GestureStart {
    SINGLE,
    DOUBLE,
}

internal data class GesturePressDecision(
    val start: GestureStart?,
) {
    val singleStartedOnDown get() = start == GestureStart.SINGLE
    val doubleStartedOnDown get() = start == GestureStart.DOUBLE
}

internal fun gesturePressDecision(
    single: Rule?,
    double: Rule?,
    hasLongPress: Boolean,
    doubleCandidate: Boolean,
): GesturePressDecision {
    if (doubleCandidate && double != null) {
        val startDouble = !hasLongPress || double.action.isContinuousPressOutput()
        return GesturePressDecision(GestureStart.DOUBLE.takeIf { startDouble })
    }
    val startSingle = single != null && (double == null || single.action.isContinuousPressOutput())
    return GesturePressDecision(GestureStart.SINGLE.takeIf { startSingle })
}

internal fun OutputAction.isContinuousPressOutput(): Boolean = when (this) {
    is OutputAction.KeyStroke -> mode == KeyMode.HOLD || mode == KeyMode.KEYBOARD || mode == KeyMode.REPEAT
    is OutputAction.Q36MotionDial -> true
    is OutputAction.GyroMouseDrag -> true
    else -> false
}
