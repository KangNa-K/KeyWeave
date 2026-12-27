package com.knj.keyweave.overlay

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.compose.material3.Slider
import androidx.compose.ui.text.style.TextOverflow
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.hidSlot
import com.knj.keyweave.model.padControls
import com.knj.keyweave.model.resolveHidKey
import com.knj.keyweave.ui.*
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

private const val MIN_DEVICE_DIAGRAM_WIDTH_DP = 180f
private const val MAX_DEVICE_DIAGRAM_WIDTH_DP = 520f

internal class DeviceDiagramOverlay(
    private val service: AccessibilityService,
    private val diagram: DeviceDiagram,
    private val config: StateFlow<MappingConfig>,
    private val pressed: StateFlow<Set<InputControl.TourBox>>,
    private val hidSignal: StateFlow<UiHidSignal?>,
    private val device: DeviceIdentity?,
    private val onDismiss: () -> Unit,
) : SavedStateRegistryOwner {
    override val lifecycle = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = savedState.savedStateRegistry
    private val manager = service.getSystemService(WindowManager::class.java)
    private val prefs = service.getSharedPreferences("device_diagrams", android.content.Context.MODE_PRIVATE)
    private val key = diagram.key
    private var width by mutableFloatStateOf(clampDeviceDiagramWidth(prefs.getFloat("$key.width", 360f)))
    private var opacity by mutableFloatStateOf(prefs.getFloat("$key.opacity", 90f).coerceIn(30f, 100f))
    private var expanded by mutableStateOf(false)
    private var controlsVisible by mutableStateOf(false)
    private var positionKey = ""
    private var left = 0f
    private var top = 0f
    private var travelX = 0
    private var travelY = 0
    private var removed = false
    private var ratio = when (diagram) {
        is DeviceDiagram.TourBox -> tourBoxViewportWidth / tourBoxViewportHeight
        is DeviceDiagram.Pad -> PadRotation.Normal.ratio(diagram.viewport())
        is DeviceDiagram.Custom -> diagram.template.aspectRatio
    }
    private val image = ComposeView(service)
    private val handle = ComposeView(service)
    private val controls = windowParams("设备图控制栏")
    private val picture = windowParams("设备图").apply {
        flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    }

    private fun windowParams(label: String) = WindowManager.LayoutParams(
        1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        setFitInsetsTypes(0)
        title = "KeyWeave · $label"
    }

    fun show() {
        savedState.performRestore(null)
        for (view in listOf(image, handle)) {
            view.setViewTreeLifecycleOwner(this)
            view.setViewTreeSavedStateRegistryOwner(this)
        }
        lifecycle.currentState = Lifecycle.State.RESUMED
        handle.setContent { ConfiguredManagementTheme(config) { Toolbar() } }
        image.setContent {
            val current = config.collectAsState().value
            ConfiguredManagementTheme(config) {
                Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
                    // A diagram opened from the generic overlay menu has no
                    // preselected device. In that case follow the active
                    // device signal instead of filtering every signal out.
                    val signal = hidSignal.collectAsState().value?.takeIf { device == null || it.deviceId == device.id }
                    val heldKeys = signal?.heldKeys.orEmpty()
                    when (diagram) {
                        is DeviceDiagram.TourBox -> TourBoxDeviceImage(
                            diagram.model, selectedControl = null, enabled = false,
                            pressedControls = pressed.collectAsState().value.mapNotNull { it.knownControl() }.toSet(),
                            onChooseControl = {},
                        )
                        is DeviceDiagram.Pad -> {
                            val rotation = diagram.rotation()
                            val settings = device?.let { current.hidSettings[it.id] } ?: HidSettings()
                            val pressedSlots = device?.let { padPressedSlots(it, settings, heldKeys) }.orEmpty()
                            LaunchedEffect(rotation) {
                                ratio = rotation.ratio(diagram.viewport())
                                layout()
                            }
                            PadDeviceDiagram(diagram, selected = null, mapped = emptySet(), pressed = pressedSlots,
                                onSelect = {}, enabled = false, rotation = rotation,
                            )
                        }
                        is DeviceDiagram.Custom -> {
                            val template = current.customDevices.firstOrNull { it.id == diagram.template.id }
                            if (template == null) LaunchedEffect(Unit) { onDismiss() }
                            else {
                                LaunchedEffect(template.aspectRatio) {
                                    ratio = template.aspectRatio
                                    layout()
                                }
                                CustomDeviceDiagram(
                                    template,
                                    template.effectiveMotion(current.customDeviceMotion),
                                    pressedSignals = heldKeys,
                                    motionSignal = signal,
                                )
                            }
                        }
                    }
                }
            }
        }
        layout()
        manager.addView(image, picture)
        manager.addView(handle, controls)
        service.registerComponentCallbacks(callbacks)
    }

    private val callbacks = object : android.content.ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
            handle.post { layout() }
        }
        override fun onLowMemory() = Unit
    }

    private fun layout(adjusting: Boolean = false) {
        if (removed) return
        val metrics = manager.currentWindowMetrics
        val bounds = metrics.bounds
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout(),
        )
        val availableWidth = bounds.width() - insets.left - insets.right
        val availableHeight = bounds.height() - insets.top - insets.bottom
        val orientation = if (bounds.width() > bounds.height()) "landscape" else "portrait"
        if (positionKey != "$key.$orientation") {
            positionKey = "$key.$orientation"
            left = prefs.getFloat("$positionKey.x", .08f)
            top = prefs.getFloat("$positionKey.y", .94f)
        }
        val density = service.resources.displayMetrics.density
        val padding = (16 * density).roundToInt()
        val controlHeight = ((if (expanded) 144 else 48) * density).roundToInt()
        val visibleControlHeight = if (controlsVisible) controlHeight else 0
        controls.height = if (controlsVisible) controlHeight else (48 * density).roundToInt()
        val maxHeight = (availableHeight - visibleControlHeight - padding).coerceAtLeast(1)
        picture.width = minOf((width * density).roundToInt(), availableWidth, (maxHeight * ratio).toInt() + padding)
        picture.height = ((picture.width - padding) / ratio).roundToInt() + padding
        picture.alpha = opacity / 100f
        controls.alpha = if (controlsVisible) 1f else picture.alpha
        controls.width = when {
            !controlsVisible -> (48 * density).roundToInt()
            expanded -> minOf(availableWidth, (360 * density).roundToInt())
            else -> maxOf(picture.width, minOf(availableWidth, (280 * density).roundToInt()))
        }
        val groupWidth = if (controlsVisible) maxOf(controls.width, picture.width) else picture.width
        travelX = (availableWidth - groupWidth).coerceAtLeast(0)
        travelY = (availableHeight - visibleControlHeight - picture.height).coerceAtLeast(0)
        picture.x = insets.left + (left * travelX).roundToInt()
        picture.y = insets.top + (top * travelY).roundToInt() + visibleControlHeight
        // Keep the active slider under the finger until release.
        if (!adjusting) {
            controls.x = if (controlsVisible) picture.x else picture.x + picture.width - controls.width
            controls.y = if (controlsVisible) picture.y - controls.height else picture.y
        }
        if (image.isAttachedToWindow) manager.updateViewLayout(image, picture)
        if (handle.isAttachedToWindow) manager.updateViewLayout(handle, controls)
    }

    private fun save() {
        prefs.edit().putFloat("$key.width", width).putFloat("$key.opacity", opacity)
            .putFloat("$positionKey.x", left).putFloat("$positionKey.y", top).apply()
    }

    @Composable
    private fun Toolbar() {
        val colors = MaterialTheme.colorScheme
        if (!controlsVisible) {
            IconButton(
                onClick = { controlsVisible = true; layout() },
                modifier = Modifier.size(48.dp),
            ) {
                Surface(
                    modifier = Modifier.size(28.dp),
                    shape = MaterialTheme.shapes.small,
                    color = colors.surfaceContainer.copy(alpha = .8f),
                    contentColor = colors.onSurfaceVariant,
                    border = BorderStroke(1.dp, colors.outlineVariant),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Outlined.Tune,
                            contentDescription = "显示设备图控制栏",
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            return
        }

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = colors.surfaceContainer,
            border = BorderStroke(1.dp, if (expanded) colors.primary.copy(alpha = .45f) else colors.outlineVariant),
        ) {
            Column(Modifier.padding(horizontal = 12.dp)) {
                Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).fillMaxHeight().pointerInput(Unit) {
                        detectDragGestures(onDragEnd = ::save, onDragCancel = ::save) { change, delta ->
                            change.consume()
                            if (travelX > 0) left = (left + delta.x / travelX).coerceIn(0f, 1f)
                            if (travelY > 0) top = (top + delta.y / travelY).coerceIn(0f, 1f)
                            layout()
                        }
                    }, contentAlignment = Alignment.CenterStart) {
                        Text("⠿  ${diagram.title}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall)
                    }
                    if (diagram is DeviceDiagram.Pad) PadRotationButton(diagram)
                    TextButton(onClick = {
                        if (expanded) {
                            expanded = false
                            controlsVisible = false
                        } else {
                            expanded = true
                        }
                        layout()
                    }) { Text(if (expanded) "完成" else "调节") }
                    TextButton(onClick = onDismiss) { Text("关闭") }
                    IconButton(onClick = { expanded = false; controlsVisible = false; layout() }) {
                        Icon(Icons.Outlined.VisibilityOff, contentDescription = "隐藏设备图控制栏")
                    }
                }
                if (expanded) {
                    Adjustment(
                        "宽度 ${width.roundToInt()} dp",
                        width,
                        MIN_DEVICE_DIAGRAM_WIDTH_DP..MAX_DEVICE_DIAGRAM_WIDTH_DP,
                        33,
                    ) { width = clampDeviceDiagramWidth(it) }
                    Adjustment("不透明度 ${opacity.roundToInt()}%", opacity, 30f..100f, 13) { opacity = it }
                }
            }
        }
    }

    @Composable
    private fun Adjustment(label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, update: (Float) -> Unit) {
        Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.width(110.dp), style = MaterialTheme.typography.labelMedium)
            Slider(
                value = value,
                onValueChange = {
                    update(it)
                    layout(adjusting = true)
                },
                valueRange = range,
                steps = steps,
                onValueChangeFinished = {
                    layout()
                    save()
                },
            )
        }
    }

    fun remove() {
        if (removed) return
        removed = true
        service.unregisterComponentCallbacks(callbacks)
        for (view in listOf(handle, image)) {
            if (view.parent != null) runCatching { manager.removeViewImmediate(view) }
            view.disposeComposition()
        }
        lifecycle.currentState = Lifecycle.State.DESTROYED
    }
}

internal fun clampDeviceDiagramWidth(width: Float): Float =
    width.coerceIn(MIN_DEVICE_DIAGRAM_WIDTH_DP, MAX_DEVICE_DIAGRAM_WIDTH_DP)

internal fun padPressedSlots(
    device: DeviceIdentity,
    settings: HidSettings,
    pressedSignals: Set<InputControl.Key>,
): Set<Int> {
    if (pressedSignals.isEmpty()) return emptySet()
    val slotsByKeyCode = device.padControls(settings).entries.associate { (slot, key) -> key.keyCode to slot }
    return pressedSignals.mapNotNull { signal ->
        signal.keyCode.hidSlot() ?: device.resolveHidKey(settings, signal)?.keyCode?.let(slotsByKeyCode::get)
    }.toSet()
}
