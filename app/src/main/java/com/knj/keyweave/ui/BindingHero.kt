package com.knj.keyweave.ui

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import kotlin.math.roundToInt

internal enum class BindingHeroEndpoint {
    SOURCE,
    TARGET,
}

internal fun tourBoxControlHeroKey(control: com.knj.keyweave.tourbox.TourBoxControl): String =
    "tourbox-control:${control.id}"

internal fun tourBoxActionHeroKey(
    control: com.knj.keyweave.tourbox.TourBoxControl,
    prefix: com.knj.keyweave.tourbox.TourBoxControl?,
    gesture: com.knj.keyweave.model.TriggerGesture,
    ruleId: String?,
): String = listOf(
    "tourbox-action",
    control.id,
    prefix?.id ?: "empty",
    gesture.name,
    ruleId?.let { "existing:$it" } ?: "new",
).joinToString(":")

internal class BindingHeroRegistry {
    private data class AnchorId(val key: String, val endpoint: BindingHeroEndpoint)

    @Stable
    class AnchorState {
        var bounds by mutableStateOf(Rect.Zero)
        var content by mutableStateOf<@Composable () -> Unit>({})
    }

    private val anchors = mutableStateMapOf<AnchorId, AnchorState>()
    var hostBounds by mutableStateOf(Rect.Zero)
        private set
    var progressByKey by mutableStateOf<Map<String, Float>>(emptyMap())
        private set

    fun updateHostBounds(bounds: Rect) {
        if (hostBounds != bounds) hostBounds = bounds
    }

    fun setProgress(progresses: Map<String, Float>) {
        if (progressByKey != progresses) progressByKey = progresses
    }

    fun anchor(key: String, endpoint: BindingHeroEndpoint): AnchorState =
        anchors.getOrPut(AnchorId(key, endpoint)) { AnchorState() }

    fun remove(key: String, endpoint: BindingHeroEndpoint) {
        anchors.remove(AnchorId(key, endpoint))
    }

    fun isActive(key: String): Boolean {
        val progress = progressByKey[key] ?: return false
        return progress > .001f && progress < .999f
    }

    fun activePair(key: String): Pair<AnchorState, AnchorState>? {
        if (!isActive(key)) return null
        val source = anchors[AnchorId(key, BindingHeroEndpoint.SOURCE)] ?: return null
        val target = anchors[AnchorId(key, BindingHeroEndpoint.TARGET)] ?: return null
        if (source.bounds.isEmpty || target.bounds.isEmpty || hostBounds.isEmpty) return null
        return source to target
    }
}

private val LocalBindingHeroRegistry = androidx.compose.runtime.staticCompositionLocalOf<BindingHeroRegistry?> { null }

@Composable
internal fun rememberSystemReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) <= 0f
    }
}

@Composable
internal fun BindingHeroHost(
    progressByKey: Map<String, Float>,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val registry = remember { BindingHeroRegistry() }
    SideEffect { registry.setProgress(progressByKey) }
    Box(
        modifier
            .onGloballyPositioned { registry.updateHostBounds(it.boundsInRoot()) },
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalBindingHeroRegistry provides registry) {
            content()
        }
        BindingHeroOverlay(registry)
    }
}

@Composable
internal fun BindingHeroAnchor(
    key: String,
    endpoint: BindingHeroEndpoint,
    modifier: Modifier = Modifier,
    visibleWhenIdle: Boolean = true,
    content: @Composable () -> Unit,
) {
    val registry = LocalBindingHeroRegistry.current
    if (registry == null) {
        Box(modifier) { content() }
        return
    }
    val anchor = remember(registry, key, endpoint) { registry.anchor(key, endpoint) }
    val hidden = registry.isActive(key)
    SideEffect {
        anchor.content = content
    }
    DisposableEffect(registry, key, endpoint) {
        onDispose { registry.remove(key, endpoint) }
    }
    Box(
        modifier
            .onGloballyPositioned { anchor.bounds = it.boundsInRoot() }
            .graphicsLayer { alpha = if (hidden) 0f else 1f }
            .then(if (hidden) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier),
    ) {
        if (visibleWhenIdle || hidden || endpoint == BindingHeroEndpoint.TARGET) content()
    }
}

@Composable
internal fun BindingHeroAnchorIf(
    key: String?,
    endpoint: BindingHeroEndpoint,
    modifier: Modifier = Modifier,
    visibleWhenIdle: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (key == null) Box(modifier) { content() }
    else BindingHeroAnchor(key, endpoint, modifier, visibleWhenIdle, content)
}

@Composable
private fun BindingHeroOverlay(registry: BindingHeroRegistry) {
    val density = LocalDensity.current
    registry.progressByKey.forEach { (key, progress) ->
        val pair = registry.activePair(key) ?: return@forEach
        val source = pair.first.bounds.relativeTo(registry.hostBounds)
        val target = pair.second.bounds.relativeTo(registry.hostBounds)
        val bounds = Rect(
            left = lerp(source.left, target.left, progress),
            top = lerp(source.top, target.top, progress),
            right = lerp(source.right, target.right, progress),
            bottom = lerp(source.bottom, target.bottom, progress),
        )
        if (bounds.width <= 0f || bounds.height <= 0f) return@forEach
        Box(
            Modifier
                .offset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
                .size(with(density) { bounds.width.toDp() }, with(density) { bounds.height.toDp() })
                .clipToBounds()
                .clearAndSetSemantics { hideFromAccessibility() },
        ) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - progress }) {
                pair.first.content()
            }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = progress }) {
                pair.second.content()
            }
        }
    }
}

private fun Rect.relativeTo(parent: Rect): Rect = translate(-parent.left, -parent.top)

private fun lerp(start: Float, end: Float, progress: Float): Float = start + (end - start) * progress
