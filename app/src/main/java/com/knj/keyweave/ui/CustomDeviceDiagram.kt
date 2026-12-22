package com.knj.keyweave.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.knj.keyweave.model.CustomControlKind
import com.knj.keyweave.model.CustomDeviceControl
import com.knj.keyweave.model.CustomDeviceMotion
import com.knj.keyweave.model.CustomDeviceMotionPreset
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.DevicePhotoLayout
import com.knj.keyweave.model.InputControl
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt

@Composable
internal fun CustomDeviceDiagram(
    template: CustomDeviceTemplate,
    motion: CustomDeviceMotion = CustomDeviceMotion(),
    selectedControlId: String? = null,
    selectedControlIds: Set<String> = emptySet(),
    pressedSignals: Set<InputControl.Key> = emptySet(),
    motionSignal: UiHidSignal? = null,
    editable: Boolean = false,
    snapEnabled: Boolean = false,
    onTransformPhoto: ((DevicePhotoLayout) -> Unit)? = null,
    modifier: Modifier = Modifier,
    onSelect: (CustomDeviceControl, CustomSignalSlot) -> Unit = { _, _ -> },
    onDragSelect: (CustomDeviceControl) -> Unit = { onSelect(it, CustomSignalSlot.PRESS) },
    onMove: (List<CustomDeviceControl>) -> Unit = {},
    highlightedControlIds: Set<String> = emptySet(),
    heatLevels: Map<String, Float> = emptyMap(),
    heatMode: Boolean = heatLevels.isNotEmpty(),
) {
    val ratio = template.aspectRatio
    val background = rememberCustomDeviceImage(template.backgroundAsset)
    val colors = TourBoxDiagramModel.ELITE_PLUS.illustrationColors(isSystemInDarkTheme())
    val preset = if (motion.enabled && ValueAnimator.areAnimatorsEnabled()) motion.preset
        else CustomDeviceMotionPreset.OFF
    // Release the full-width minimum so short, wide panes can fit the diagram by height.
    BoxWithConstraints(modifier.fillMaxWidth().wrapContentSize().aspectRatio(ratio), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, maxHeight * ratio)
        val height = width / ratio
        val widthPx = with(LocalDensity.current) { width.toPx() }
        val heightPx = with(LocalDensity.current) { height.toPx() }
        val tolerance = with(LocalDensity.current) { 6.dp.toPx() }
        var guideX by remember(template.id, snapEnabled, editable) { mutableStateOf<Float?>(null) }
        var guideY by remember(template.id, snapEnabled, editable) { mutableStateOf<Float?>(null) }
        Box(Modifier.size(width, height).testTag("customKeyboard")) {
            // The shell and the imported photo are one physical back surface.
            // Keeping them in the same layer prevents the photo from sliding
            // against the housing when the controller tilts.
            Box(Modifier.matchParentSize()) {
                Canvas(Modifier.matchParentSize()) {
                    val radius = CornerRadius(size.minDimension * .08f)
                    drawRoundRect(colors.shell, cornerRadius = radius)
                    drawRoundRect(colors.ink, cornerRadius = radius, style = Stroke(1.2.dp.toPx()))
                    val gap = size.minDimension * .016f
                    drawRoundRect(colors.seam, Offset(gap, gap), Size(size.width - 2 * gap, size.height - 2 * gap),
                        CornerRadius(radius.x - gap), style = Stroke(.85.dp.toPx()))
                }
                if (background != null) {
                    val photo = template.photoLayout
                    Box(Modifier.matchParentSize().clip(RoundedCornerShape(8))) {
                        Image(background, null, Modifier.matchParentSize().graphicsLayer {
                            scaleX = photo.scale * photo.stretch
                            scaleY = photo.scale
                            translationX = photo.offsetX * size.width
                            translationY = photo.offsetY * size.height
                        }, alpha = photo.opacity, contentScale = ContentScale.Fit)
                    }
                }
            }
            // All controls share one front plane and one pivot. Individual
            // controls still animate their press and detent states inside this
            // layer, but they cannot rotate away from the device body.
            Box(Modifier.matchParentSize()) {
                for (control in template.controls) key(template.id, control.id) {
                    val chosen = control.id == selectedControlId || control.id in selectedControlIds
                    val highlighted = control.id in highlightedControlIds
                    val heat = heatLevels[control.id] ?: 0f
                    val controlWidth = width * control.width
                    val controlHeight = height * control.height
                    CustomControlFace(
                        control, colors, chosen, highlighted, heat, heatMode, preset, pressedSignals, motionSignal, editable,
                        widthPx, heightPx, onSelect,
                        onDragStart = {
                            if (!chosen) onDragSelect(control)
                            ControlDrag(template.controls, control, selectedControlIds, ratio)
                        },
                        onMove = { drag, dx, dy ->
                            val raw = drag.advance(dx, dy)
                            var snapX = 0f
                            var snapY = 0f
                            if (snapEnabled) {
                                val nearby = raw.neighbors(drag.targets, 6 * tolerance / widthPx, 6 * tolerance / heightPx)
                                val sx = snapControlAxis(raw, nearby, horizontal = true, tolerance / widthPx)
                                val sy = snapControlAxis(raw, nearby, horizontal = false, tolerance / heightPx)
                                val offsetX = sx.position - raw.x
                                val offsetY = sy.position - raw.y
                                guideX = sx.guide?.takeIf { drag.canSnapX(offsetX) }
                                guideY = sy.guide?.takeIf { drag.canSnapY(offsetY) }
                                if (guideX != null) snapX = offsetX
                                if (guideY != null) snapY = offsetY
                            }
                            onMove(drag.moved(template.controls, snapX, snapY))
                        },
                        onDragFinished = {
                            guideX = null
                            guideY = null
                        },
                        if (controlWidth > controlHeight) controlHeight / controlWidth else 1f,
                        Modifier.zIndex(if (editable && chosen) 1f else 0f)
                            .absoluteOffset { IntOffset((control.x * widthPx).roundToInt(), (control.y * heightPx).roundToInt()) }
                            .size(controlWidth, controlHeight),
                    )
                }
            }
            if (onTransformPhoto != null) {
                val layout by rememberUpdatedState(template.photoLayout)
                val update by rememberUpdatedState(onTransformPhoto)
                Box(Modifier.matchParentSize().zIndex(3f).testTag("photoGestures")
                    .pointerInput(template.backgroundAsset, widthPx, heightPx) {
                        var lastLayout = layout
                        var pending = layout
                        detectTransformGestures { center, pan, zoom, _ ->
                            val before = if (lastLayout == layout) pending else layout
                            lastLayout = layout
                            val scale = (before.scale * zoom).coerceIn(DevicePhotoLayout.scaleRange)
                            // Keep the point under the fingers fixed while zooming.
                            val delta = 1f - scale / before.scale
                            val x = before.offsetX + pan.x / widthPx + (center.x / widthPx - .5f - before.offsetX) * delta
                            val y = before.offsetY + pan.y / heightPx + (center.y / heightPx - .5f - before.offsetY) * delta
                            pending = before.copy(scale = scale, offsetX = x.coerceIn(DevicePhotoLayout.offsetRange),
                                offsetY = y.coerceIn(DevicePhotoLayout.offsetRange))
                            update(pending)
                        }
                    })
            }
            if (guideX != null || guideY != null) {
                val accent = MaterialTheme.colorScheme.primary
                Canvas(Modifier.matchParentSize().zIndex(2f).testTag("customSnapGuides")) {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()))
                    guideX?.let {
                        val x = it * size.width
                        drawLine(accent, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx(), pathEffect = dash)
                    }
                    guideY?.let {
                        val y = it * size.height
                        drawLine(accent, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = dash)
                    }
                }
            }
        }
    }
}

private class Detent(val slot: CustomSignalSlot, val count: Int)

@Composable
private fun CustomControlFace(
    control: CustomDeviceControl,
    colors: TourBoxIllustrationColors,
    chosen: Boolean,
    highlighted: Boolean,
    heatLevel: Float,
    heatMode: Boolean,
    preset: CustomDeviceMotionPreset,
    pressed: Set<InputControl.Key>,
    signal: UiHidSignal?,
    editable: Boolean,
    widthPx: Float,
    heightPx: Float,
    onSelect: (CustomDeviceControl, CustomSignalSlot) -> Unit,
    onDragStart: () -> ControlDrag,
    onMove: (ControlDrag, Float, Float) -> Unit,
    onDragFinished: () -> Unit,
    circleWidthFraction: Float,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val current by rememberUpdatedState(control)
    val select by rememberUpdatedState(onSelect)
    val startDrag by rememberUpdatedState(onDragStart)
    val move by rememberUpdatedState(onMove)
    val finish by rememberUpdatedState(onDragFinished)
    val source = remember { MutableInteractionSource() }
    val touching by source.collectIsPressedAsState()
    var dragging by remember { mutableStateOf(false) }
    var pulse by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf<Detent?>(null) }
    val travel = remember { Animatable(0f) }
    val rich = preset == CustomDeviceMotionPreset.RICH
    val animate = preset != CustomDeviceMotionPreset.OFF
    val held = pressed.any { control.slotFor(it) != null }
    val active = touching || held || pulse
    val target = when {
        !animate -> 1f
        dragging -> if (rich) 1.065f else 1.02f
        active -> if (rich) .92f else .97f
        chosen -> 1.015f
        else -> 1f
    }
    val scale by animateFloatAsState(target, spring(if (rich) .57f else .9f, 640f), label = "customControl")
    // Keep the detent visible through an immediate key-up or an unrelated key event.
    LaunchedEffect(signal?.sequence) {
        if (signal != null && (signal.down || signal.steps != 0)) {
            control.slotFor(signal.key)?.let { step = Detent(it, abs(signal.steps).coerceIn(1, 4)) }
        }
    }
    LaunchedEffect(step, preset) {
        val event = step ?: return@LaunchedEffect
        val slot = event.slot
        pulse = true
        if (animate && slot != CustomSignalSlot.PRESS) {
            val direction = if (slot == CustomSignalSlot.POSITIVE) 1 else -1
            val delta = direction * event.count * if (rich) 14f else 7f
            travel.animateTo(travel.value + delta, tween(82))
            travel.animateTo(0f, spring(if (rich) .62f else .9f, 525f))
        } else {
            travel.snapTo(0f)
            delay(110)
        }
        pulse = false
        step = null
    }
    val gesture = if (!editable) Modifier else Modifier.pointerInput(control.id, control.rotation, widthPx, heightPx) {
        var drag: ControlDrag? = null
        val finishDrag = {
            drag = null
            dragging = false
            finish()
        }
        val angle = Math.toRadians(current.rotation.toDouble())
        val cosine = cos(angle).toFloat()
        val sine = sin(angle).toFloat()
        detectDragGestures(
            onDragStart = {
                drag = startDrag()
                dragging = true
            },
            onDragEnd = finishDrag,
            onDragCancel = finishDrag,
        ) { change, amount ->
            change.consume()
            // Drag hits follow the rotated face. Convert local travel back to board axes.
            val dx = (amount.x * cosine - amount.y * sine) * scale
            val dy = (amount.x * sine + amount.y * cosine) * scale
            drag?.let { move(it, dx / widthPx, dy / heightPx) }
        }
    }
    val ink = when {
        heatMode -> if (heatLevel >= .55f) scheme.onPrimary else colors.ink
        active -> scheme.onPrimary
        chosen -> scheme.onPrimaryContainer
        highlighted -> scheme.onPrimaryContainer
        else -> colors.ink
    }
    val baseFill = if (control.kind == CustomControlKind.WHEEL) colors.wheel else colors.key
    val fill = when {
        heatMode -> usageHeatFill(baseFill, scheme.primary, heatLevel)
        active -> scheme.primary
        chosen -> scheme.primaryContainer
        highlighted -> scheme.primaryContainer
        else -> baseFill
    }
    val outline = when {
        heatMode && chosen -> scheme.onSurface
        chosen || highlighted || active -> scheme.primary
        heatLevel > 0f -> usageHeatFill(colors.ink, scheme.primary, heatLevel)
        else -> colors.ink
    }
    Box(modifier.graphicsLayer {
        rotationZ = control.rotation
        scaleX = if (animate) scale else 1f
        scaleY = scaleX
        if (rich && dragging) shadowElevation = 4.dp.toPx()
    }.then(gesture).semantics {
        contentDescription = control.label
        selected = chosen
    }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            drawControl(control.kind, colors, ink, fill, outline, chosen || highlighted || active || heatLevel > 0f,
                if (animate) travel.value else 0f, step?.slot, chosen)
        }
        val faceWidth = widthPx * control.width
        val faceHeight = heightPx * control.height
        val labelWidth = when (control.kind) {
            CustomControlKind.DIAL -> .42f * minOf(faceWidth, faceHeight)
            CustomControlKind.KNOB -> .66f * minOf(faceWidth, faceHeight)
            else -> {
                // The horizontal center line can extend beyond the unrotated layout.
                val angle = Math.toRadians(control.rotation.toDouble())
                val horizontal = faceWidth / abs(cos(angle)).toFloat()
                val vertical = faceHeight / abs(sin(angle)).toFloat()
                .86f * minOf(horizontal, vertical)
            }
        }
        Text(
            control.label, color = ink, style = MaterialTheme.typography.labelSmall, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.requiredWidth(with(LocalDensity.current) { labelWidth.toDp() })
                .graphicsLayer { rotationZ = -control.rotation },
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        fun hit(slot: CustomSignalSlot): Modifier = Modifier
            .semantics { contentDescription = "${control.label} ${slot.title(control.kind)}" }
            .clickable(source, indication = null, role = Role.Button) {
                step = Detent(slot, 1)
                select(current, slot)
            }
        when (control.kind) {
            CustomControlKind.WHEEL -> Column(Modifier.fillMaxSize()) {
                for (slot in listOf(CustomSignalSlot.POSITIVE, CustomSignalSlot.PRESS, CustomSignalSlot.NEGATIVE)) {
                    Box(Modifier.weight(1f).fillMaxWidth().then(hit(slot)))
                }
            }
            CustomControlKind.KNOB, CustomControlKind.DIAL -> Row(Modifier.fillMaxSize()) {
                // Keep center press inside the visible hub even on a wide keyboard.
                Box(Modifier.weight(1f).fillMaxHeight().then(hit(CustomSignalSlot.NEGATIVE)))
                Box(Modifier.fillMaxWidth(circleWidthFraction / 3f).fillMaxHeight().then(hit(CustomSignalSlot.PRESS)))
                Box(Modifier.weight(1f).fillMaxHeight().then(hit(CustomSignalSlot.POSITIVE)))
            }
            else -> Box(Modifier.fillMaxSize().then(hit(CustomSignalSlot.PRESS)))
        }
    }
}

internal fun CustomDeviceControl.slotFor(key: InputControl.Key): CustomSignalSlot? =
    CustomSignalSlot.entries.firstOrNull { slot ->
        val bound = signal(slot) ?: return@firstOrNull false
        if (bound.scanCode > 0) bound.scanCode == key.scanCode else bound.keyCode == key.keyCode
    }

private fun DrawScope.drawControl(
    kind: CustomControlKind,
    colors: TourBoxIllustrationColors,
    ink: Color,
    fill: Color,
    outline: Color,
    highlighted: Boolean,
    travel: Float,
    slot: CustomSignalSlot?,
    chosen: Boolean,
) {
    val direction = slot?.takeUnless { it == CustomSignalSlot.PRESS }
    fun marker(side: CustomSignalSlot) = if (direction == side || (direction == null && chosen)) outline else colors.ink
    fun shift(side: CustomSignalSlot) = if (direction == side) (abs(travel) / 14f).coerceAtMost(1f) else 0f
    val positive = CustomSignalSlot.POSITIVE
    val negative = CustomSignalSlot.NEGATIVE
    val edge = Stroke(if (highlighted) 2.dp.toPx() else 1.dp.toPx())
    val unit = size.minDimension
    if (unit <= 0f) return
    val gap = minOf(unit * .065f, 4.dp.toPx())
    val face = Size(size.width - gap * 2, size.height - gap * 2)
    val origin = Offset(gap, gap)
    when (kind) {
        CustomControlKind.DIAL, CustomControlKind.KNOB -> {
            val dial = kind == CustomControlKind.DIAL
            val faceScale = unit / if (dial) 112f else 86f
            val radius = faceScale * if (dial) 44.5f else 31f
            // Draw the outline in screen pixels before scaling the artwork.
            drawCircle(colors.seam, radius + minOf(gap, 3.5f * faceScale))
            drawCircle(fill, radius)
            drawCircle(outline, radius, style = edge)
            scale(faceScale) {
                // Fine details can shrink on small controls, but never grow past their dp widths.
                val strokeScale = minOf(1f, density / faceScale)
                if (dial) {
                    rotate(travel) {
                        drawTourBoxWheelGrooves(center, 44.5f, 15, 3f, ink, strokeScale)
                    }
                    drawCircle(fill, 25f)
                } else {
                    repeat(24) { tick ->
                        rotate(travel + tick * 15f) {
                            val major = tick == 0
                            drawLine(ink, center - Offset(0f, 28f),
                                center - Offset(0f, if (major) 16f else 24f),
                                strokeWidth = strokeScale * if (major) 3f else 1f)
                        }
                    }
                }
                val arrowRadius = if (dial) 52f else 38.5f
                val angle = if (dial) 20f else 26f
                val sweep = if (dial) 28f else 31f
                val arrowWidth = 1.6f * strokeScale
                drawTourBoxRotationArrow(center, arrowRadius, 180f + angle - shift(negative) * 5f,
                    -sweep, marker(negative), arrowWidth)
                drawTourBoxRotationArrow(center, arrowRadius, -angle + shift(positive) * 5f,
                    sweep, marker(positive), arrowWidth)
            }
        }
        CustomControlKind.WHEEL -> {
            val markerScale = minOf(size.width / 27f, size.height / 88f)
            val inset = markerScale * 10f
            val body = Size(size.width, size.height - inset * 2)
            val radius = CornerRadius(unit * .23f)
            drawRoundRect(colors.seam, Offset(0f, inset), body, radius)
            val top = origin + Offset(0f, inset)
            val panel = Size(face.width, body.height - gap * 2)
            drawRoundRect(fill, top, panel, radius)
            drawRoundRect(outline, top, panel, radius, style = edge)
            fun chevron(side: CustomSignalSlot, sign: Float) {
                val distance = body.height / 2f + markerScale * (5f + shift(side) * 1.5f)
                val point = center + Offset(0f, sign * distance)
                scale(markerScale, pivot = point) {
                    drawTourBoxScrollChevron(point, sign, marker(side), 1.6f * minOf(1f, density / markerScale))
                }
            }
            chevron(positive, -1f)
            chevron(negative, 1f)
            for (i in -6..6) {
                val offset = i * .069f - (travel / 180f) % .069f
                if (abs(offset) in .16f.. .37f) {
                    val y = center.y + body.height * offset
                    drawLine(ink.copy(alpha = .68f), Offset(size.width * .18f, y),
                        Offset(size.width * .82f, y), 1.dp.toPx())
                }
            }
        }
        CustomControlKind.KEY, CustomControlKind.BUTTON -> {
            val radius = CornerRadius(unit * if (kind == CustomControlKind.KEY) .16f else .5f)
            drawRoundRect(colors.seam, cornerRadius = radius)
            drawRoundRect(fill, origin, face, radius)
            drawRoundRect(outline, origin, face, radius, style = edge)
            if (kind == CustomControlKind.KEY) {
                drawRoundRect(ink.copy(alpha = .28f), Offset(gap * 2, gap * 1.6f),
                    Size(size.width - gap * 4, size.height - gap * 4), CornerRadius(unit * .09f),
                    style = Stroke(.8.dp.toPx()))
            }
        }
    }
}
