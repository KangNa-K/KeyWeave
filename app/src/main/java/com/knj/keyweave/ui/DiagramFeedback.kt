package com.knj.keyweave.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

// The hit region stays fixed. Only the artwork moves, and only on release is it animated.
@Composable
internal fun diagramPressScale(pressed: Boolean): State<Float> = animateFloatAsState(
    targetValue = if (pressed && ValueAnimator.areAnimatorsEnabled()) .96f else 1f,
    animationSpec = if (pressed) snap() else tween(100),
    label = "deviceKeyScale",
)

@Composable
internal fun rememberDiagramLeaders(hasFocus: Boolean): DiagramLeaders {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    return remember(scheme, density, hasFocus) { DiagramLeaders(scheme, density, hasFocus) }
}

internal class DiagramLeaders(scheme: ColorScheme, density: Density, hasFocus: Boolean) {
    private val regular = scheme.outline.copy(alpha = if (hasFocus) .31f else .5f)
    private val faint = scheme.outline.copy(alpha = .17f)
    private val accent = scheme.primary
    private val separator = scheme.surfaceContainer.copy(alpha = .88f)
    private fun stroke(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val thin = stroke(with(density) { 1.dp.toPx() })
    private val bold = stroke(with(density) { 2.dp.toPx() })
    private val underlay = stroke(with(density) { 4.dp.toPx() })

    fun draw(scope: DrawScope, path: Path, anchor: Offset?, active: Boolean, dimmed: Boolean = false) {
        with(scope) {
            val color = when {
                active -> accent
                dimmed -> faint
                else -> regular
            }
            // Separate a selected route from crossing lines and busy imported backgrounds.
            if (active) drawPath(path, separator, style = underlay)
            drawPath(path, color, style = if (active) bold else thin)
            if (anchor != null) {
                if (active) drawCircle(separator, 4.dp.toPx(), anchor)
                drawCircle(color, if (active) 2.75.dp.toPx() else 1.6.dp.toPx(), anchor)
            }
        }
    }
}
