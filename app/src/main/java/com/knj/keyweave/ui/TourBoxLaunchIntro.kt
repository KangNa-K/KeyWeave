package com.knj.keyweave.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxControl.*
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val DEVICE_INTRO_MS = 1300
private const val LANDING_MS = 500
private val landingSpring = FloatSpringSpec(
    dampingRatio = Spring.DampingRatioMediumBouncy,
    stiffness = Spring.StiffnessMediumLow,
)

internal enum class TourBoxLanding(val start: Int, val scale: Float = 1.18f, val angle: Float = 0f) {
    KNOB(150, 1.25f, -12f),
    DIAL(230, 1.25f, 18f),
    SCROLL(300, 1.25f),
    CENTER(360),
    DIRECTIONS(420),
    PAIR(480),
    OUTER(540),
    SIDE_KEYS(600);

    val end = start + LANDING_MS
}

internal val TourBoxControl.landing: TourBoxLanding
    get() = when (this) {
        KNOB_CLICK, KNOB_CW, KNOB_CCW -> TourBoxLanding.KNOB
        DIAL_CLICK, DIAL_CW, DIAL_CCW -> TourBoxLanding.DIAL
        SCROLL_CLICK, SCROLL_UP, SCROLL_DOWN -> TourBoxLanding.SCROLL
        TOUR -> TourBoxLanding.CENTER
        DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT -> TourBoxLanding.DIRECTIONS
        C1, C2 -> TourBoxLanding.PAIR
        TOP, SIDE -> TourBoxLanding.OUTER
        TALL, SHORT -> TourBoxLanding.SIDE_KEYS
    }

@JvmInline
internal value class DeviceIntroFrame(val millis: Float) {
    private fun progress(start: Int, end: Int) = ((millis - start) / (end - start)).coerceIn(0f, 1f)
    private fun reveal(start: Int, end: Int) = LinearOutSlowInEasing.transform(progress(start, end))

    private fun displacement(start: Int): Float = when {
        millis <= start -> 1f
        millis >= start + LANDING_MS -> 0f
        else -> landingSpring.getValueFromNanos(((millis - start) * 1_000_000).toLong(), 1f, 0f, 0f)
    }

    val shellSettled get() = millis >= LANDING_MS
    val shellAlpha get() = reveal(0, 200)
    val shellScale get() = 1f + .06f * displacement(0)
    val workspaceAlpha get() = reveal(800, 1050)
    val directionProgress get() = progress(900, 1200)

    fun faceAlpha(start: Int) = reveal(start, start + 125)
    fun markerAlpha(part: TourBoxLanding) = reveal(part.end, part.end + 150)
    fun faceDisplacement(start: Int) = displacement(start)

    fun leaderProgress(group: Int) = FastOutSlowInEasing.transform(progress(900 + 50 * group, 1100 + 50 * group))
    fun labelAlpha(group: Int) = reveal(1000 + 50 * group, 1200 + 50 * group)
}

internal class TourBoxLaunchIntro(
    target: TourBoxLaunchTarget?,
) : DeviceLaunchIntro("TourBox", target?.let { it::interruptedBy })

internal class PadLaunchIntro(
    diagram: DeviceDiagram.Pad,
    deviceId: String,
    initialSignal: UiHidSignal?,
    connected: Boolean,
) : DeviceLaunchIntro(diagram.title, { state ->
    val signal = state.hidSignal
    (signal?.deviceId == deviceId && signal !== initialSignal && signal.down) ||
        (connected && state.devices.none { it.identity.id == deviceId && it.connected })
})

internal sealed class DeviceLaunchIntro(
    val deviceName: String,
    private val interruptedBy: ((UiState) -> Boolean)?,
) {
    private val clock = Animatable(0f)
    private var deviceBounds by mutableStateOf<Rect?>(null)
    val frame get() = DeviceIntroFrame(clock.value)

    var available by mutableStateOf(true)
        private set
    fun onDevicePositioned(coordinates: LayoutCoordinates) {
        deviceBounds = coordinates.boundsInRoot().takeUnless { it.isEmpty }
    }

    fun finish() {
        available = false
    }

    suspend fun play(window: WindowInfo, host: UiHost) = coroutineScope {
        try {
            if (interruptedBy != null) launch {
                host.state.first(interruptedBy)
                finish()
            }
            val destination = withTimeoutOrNull(350) {
                snapshotFlow { deviceBounds?.takeIf { window.isWindowFocused } }.filterNotNull().first()
            } ?: return@coroutineScope
            val windowSize = window.containerSize
            launch {
                snapshotFlow {
                    !window.isWindowFocused || window.containerSize != windowSize || deviceBounds != destination
                }.first { it }
                finish()
            }
            clock.animateTo(DEVICE_INTRO_MS.toFloat(), tween(DEVICE_INTRO_MS, easing = LinearEasing))
        } finally {
            coroutineContext.cancelChildren()
            finish()
        }
    }
}

@Composable
internal fun DeviceIntroPlayback(intro: DeviceLaunchIntro, host: UiHost) {
    val window = LocalWindowInfo.current
    val focus = LocalFocusManager.current
    LaunchedEffect(intro) {
        focus.clearFocus(force = true)
        intro.play(window, host)
    }
    BackHandler(onBack = intro::finish)
}

@Composable
internal fun DeviceIntroSkipTarget(intro: DeviceLaunchIntro, modifier: Modifier) {
    Box(modifier.clickable(interactionSource = null, indication = null, onClick = intro::finish)
        .semantics { contentDescription = "跳过 ${intro.deviceName} 开场动画" })
}

internal fun Modifier.revealWorkspace(intro: DeviceLaunchIntro?): Modifier =
    if (intro == null) this else graphicsLayer { alpha = intro.frame.workspaceAlpha }
