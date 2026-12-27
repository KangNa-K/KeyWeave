package com.knj.keyweave.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.knj.keyweave.bridge.StylusSnapshot
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.MenuEntry
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.runtime.WindowTarget
import com.knj.keyweave.runtime.WheelSelection
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.ui.ConfiguredManagementTheme
import kotlinx.coroutines.flow.StateFlow
import com.knj.keyweave.ui.MenuFace
import kotlin.math.roundToInt

internal class MenuOverlay(
    service: AccessibilityService,
    private val config: StateFlow<MappingConfig>,
    profileId: String,
    private val menu: ActionMenu,
    target: WindowTarget,
    stylus: StylusSnapshot?,
    private val onSelect: (MenuEntry, OutputAction) -> Unit,
    private val onClosed: () -> Unit,
) : SavedStateRegistryOwner {
    override val lifecycle = LifecycleRegistry(this)
    private val controller = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = controller.savedStateRegistry
    private val manager = service.getSystemService(WindowManager::class.java)
    private val view = ComposeView(service)
    private val bounds = target.menuBounds
    private val preferences = service.getSharedPreferences("menu_positions", Context.MODE_PRIVATE)
    private val key = "${profileId.length}:$profileId:${menu.id}"
    private val positionKey = "$key:${target.layout}"
    private var closing by mutableStateOf(false)
    private var removed = false
    private val mutableWheelSelection = MutableStateFlow<WheelSelection?>(null)
    private val wheelSelection = mutableWheelSelection.asStateFlow()
    private var group by mutableIntStateOf(preferences.getInt("$key:group", 0).coerceIn(0, 2))
    val acceptsWheelInput get() = menu.wheel && !closing && !removed
    val wheelGroup get() = group
    private val pen = service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.let { display ->
        @Suppress("DEPRECATION")
        val size = Point().also(display::getRealSize)
        CustomMenuPlacement.stylusPointPx(stylus, display.rotation, size.x, size.y, SystemClock.uptimeMillis())
            ?.takeIf { bounds.contains(it.x.toInt(), it.y.toInt()) }
            ?.let { CustomMenuPointPx(it.x - bounds.left, it.y - bounds.top) }
    }

    fun show() {
        controller.performRestore(null)
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
        lifecycle.currentState = Lifecycle.State.RESUMED
        view.setContent { ConfiguredManagementTheme(config) { Content() } }
        val params = WindowManager.LayoutParams(
            bounds.width(), bounds.height(), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = bounds.left
            y = bounds.top
            setFitInsetsTypes(0)
            title = "KeyWeave · ${menu.name}"
        }
        try {
            manager.addView(view, params)
        } catch (failure: RuntimeException) {
            remove()
            throw failure
        }
    }

    fun dismiss() { closing = true }

    fun setWheelSelection(selection: WheelSelection) {
        if (!acceptsWheelInput) return
        this.group = selection.group.coerceIn(0, 2)
        mutableWheelSelection.value = selection.copy(group = this.group)
    }

    fun setWheelSelection(group: Int, slot: Int) {
        setWheelSelection(
            WheelSelection(
                group = group.coerceIn(0, 2),
                slot = slot.takeIf { it in 0..7 } ?: -1,
                centered = slot !in 0..7,
            ),
        )
    }

    fun cycleWheelGroup(delta: Int) {
        if (!acceptsWheelInput) return
        group = (group + delta + 3) % 3
        mutableWheelSelection.value = mutableWheelSelection.value?.copy(group = group)
        preferences.edit().putInt("$key:group", group).apply()
    }

    fun confirmWheelSelection(): Boolean {
        if (closing || removed || !menu.wheel) return false
        val selection = mutableWheelSelection.value ?: return false
        val slot = selection.slot.takeIf { it in 0..7 } ?: return false
        val group = selection.group
        val entry = menu.items.firstOrNull { it.slot == group * 8 + slot } ?: return false
        val action = entry.action?.takeIf { entry.enabled }
        if (action == null) return false
        if (action is OutputAction.KeyStroke) dismiss() else remove()
        onSelect(entry, action)
        return true
    }

    fun remove() {
        if (removed) return
        removed = true
        if (view.parent != null) runCatching { manager.removeViewImmediate(view) }
        view.disposeComposition()
        lifecycle.currentState = Lifecycle.State.DESTROYED
        onClosed()
    }

    @Composable
    private fun Content() {
        val progress = remember { Animatable(0f) }
        LaunchedEffect(closing) {
            if (closing) {
                progress.animateTo(0f, tween(95))
                view.post { remove() }
            } else progress.animateTo(1f, tween(155))
        }
        val externalSelection by wheelSelection.collectAsState()
        val visibleGroup = externalSelection?.group ?: group
        val density = LocalDensity.current.density
        var remembered by remember {
            mutableStateOf(CustomMenuNormalizedPosition(
                preferences.getFloat("$positionKey:x", .5f), preferences.getFloat("$positionKey:y", .5f),
            ))
        }
        var dragged by remember { mutableStateOf(false) }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
            val safe = CustomMenuRectPx(0f, 0f, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            var measured by remember { mutableStateOf<CustomMenuSizePx?>(null) }
            val size = measured ?: CustomMenuSizePx(1, 1)
            fun currentOrigin() = CustomMenuPlacement.place(
                size, safe, density, pen.takeUnless { dragged }, remembered,
                radialCenter = if (menu.wheel) CustomMenuPointPx(size.width / 2f, size.height / 2f) else null,
            )
            val origin = currentOrigin()
            LaunchedEffect(measured, dragged) {
                if (measured != null && (pen != null || dragged)) {
                    val normalized = CustomMenuPlacement.normalize(origin, size, safe)
                    preferences.edit().putFloat("$positionKey:x", normalized.x)
                        .putFloat("$positionKey:y", normalized.y).apply()
                }
            }
            val sizing = if (menu.wheel) Modifier.size(minOf(360.dp, maxWidth, maxHeight))
                else Modifier.width(minOf(340.dp, maxWidth))
            MenuFace(
                menu, visibleGroup, false,
                onGroup = {
                    group = it
                    mutableWheelSelection.value = WheelSelection(it, centered = true)
                    preferences.edit().putInt("$key:group", it).apply()
                },
                onEntry = { entry, _ ->
                    val action = entry?.action
                    if (!closing && !removed && entry?.enabled == true && action != null) {
                        if (action !is OutputAction.KeyStroke) remove()
                        else if (menu.wheel || !menu.keepOpen) dismiss()
                        onSelect(entry, action)
                    }
                },
                modifier = sizing.offset { IntOffset(origin.x.roundToInt(), origin.y.roundToInt()) }
                    .onSizeChanged { if (it.width > 0 && it.height > 0) measured = CustomMenuSizePx(it.width, it.height) }
                    .graphicsLayer {
                        alpha = if (measured == null) 0f else progress.value
                        scaleX = .96f + .04f * progress.value
                        scaleY = scaleX
                    },
                onClose = ::dismiss,
                onDrag = { delta ->
                    val current = currentOrigin()
                    dragged = true
                    remembered = CustomMenuPlacement.normalize(
                        CustomMenuPointPx(current.x + delta.x, current.y + delta.y), size, safe,
                    )
                    preferences.edit().putFloat("$positionKey:x", remembered.x)
                        .putFloat("$positionKey:y", remembered.y).apply()
                },
                wheelSelection = externalSelection,
            )
        }
    }
}
