package com.knj.keyweave.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.knj.keyweave.tourbox.TourBoxControl
import kotlin.math.pow
import kotlin.math.sqrt

internal fun usageHeatLevel(count: Long, maximum: Long, sensitivity: Float = 1f): Float {
    if (count <= 0L || maximum <= 0L) return 0f
    return sqrt(count.toDouble() / maximum).toFloat().pow(sensitivity).coerceIn(0f, 1f)
}

internal fun <K> usageHeatLevels(
    counts: Map<K, Long>,
    sensitivity: Float = 1f,
    maximumOverride: Long? = null,
): Map<K, Float> {
    val maximum = maximumOverride?.takeIf { it > 0L }
        ?: counts.values.maxOrNull()?.takeIf { it > 0L }
        ?: return emptyMap()
    return counts.mapNotNull { (key, count) ->
        usageHeatLevel(count, maximum, sensitivity).takeIf { it > 0f }?.let { key to it }
    }.toMap()
}

internal fun <K> usageHeatCounts(counts: Iterable<Pair<K, Long>>): Map<K, Long> {
    val result = linkedMapOf<K, Long>()
    counts.forEach { (key, count) ->
        if (count > 0L) {
            val previous = result[key] ?: 0L
            result[key] = if (count > Long.MAX_VALUE - previous) Long.MAX_VALUE else previous + count
        }
    }
    return result
}

internal fun tourBoxHeatCounts(counts: Map<TourBoxControl, Long>): Map<TourBoxControl, Long> =
    counts + usageHeatCounts(counts.map { (control, count) -> control.faceControl() to count })

internal fun usageHeatFill(base: Color, accent: Color, level: Float): Color {
    if (level <= 0f) return base
    val tint = .18f + .82f * level.coerceIn(0f, 1f)
    return lerp(base, accent, tint)
}
