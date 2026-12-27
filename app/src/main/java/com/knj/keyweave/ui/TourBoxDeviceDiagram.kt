package com.knj.keyweave.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxControl.*
import kotlin.math.abs

internal const val tourBoxViewportWidth = 360f
internal const val tourBoxViewportHeight = 320f

// Photo coordinates relative to the shell's top-left (277, 327), at 0.465 viewport units per pixel.
// The six directional inputs sit outside their respective wheel faces.
internal val tourBoxDiagramControls: List<TourBoxControlGeometry> = listOf(
    SIDE.geometry(10f, 74f, 16f, 60f),
    TOP.geometry(128f, 50f, 85f, 33f),
    SHORT.geometry(296f, 205f, 38f, 57f),
    TALL.geometry(241f, 182f, 47f, 80f),
    C1.geometry(249f, 99f, 25f, circular = true),
    C2.geometry(286f, 99f, 25f, circular = true),
    DPAD_UP.geometry(176f, 200f, 23f, 31f),
    DPAD_DOWN.geometry(175.5f, 244f, 23.5f, 32f),
    DPAD_LEFT.geometry(149f, 226f, 31f, 23f),
    DPAD_RIGHT.geometry(194f, 226f, 32f, 23f),
    SCROLL_CLICK.geometry(75f, 71f, 27f, 68f),
    KNOB_CLICK.geometry(155f, 120f, 64f, circular = true),
    DIAL_CLICK.geometry(45f, 180f, 91f, circular = true),
    TOUR.geometry(136f, 161f, 32f, 34f),
    SCROLL_UP.geometry(75f, 26f, 27f, 22f),
    SCROLL_DOWN.geometry(75f, 153f, 27f, 23f),
    KNOB_CW.geometry(221f, 132f, 26f, 25f),
    KNOB_CCW.geometry(128f, 132f, 25f, 25f),
    DIAL_CW.geometry(137f, 202f, 12f, 32f),
    DIAL_CCW.geometry(25f, 202f, 19f, 32f),
)

private val tourBoxShell by lazy {
    PathParser().parsePathString(
        "M25 74 C30 50 45 24 68 21 C89 18 121 20 148 17 " +
            "C177 14 203 9 239 9 C265 9 307 16 329 31 C348 43 351 69 351 100 " +
            "L351 288 Q352 303 336 307 C308 315 287 307 274 304 " +
            "C254 297 231 310 207 308 C177 307 142 300 116 301 " +
            "C84 301 48 311 32 300 C12 288 8 261 8 226 C7 191 13 157 18 129 Z",
    ).toPath()
}

private val tourBoxScrollRecess by lazy {
    PathParser().parsePathString(
        "M92 48 C102 46 111 66 112 89 Q113 110 111 139 Q110 153 100 152 " +
            "C77 152 62 137 62 112 C61 88 76 54 92 48 Z",
    ).toPath()
}

private val tourBoxWordmark by lazy {
    PathParser().parsePathString(
        "M252 52 V59.5 Q252 62.5 255.5 62.5 H257.5 M252 55 H257.5 " +
            "M265.5 55 C269 55 270.5 56.5 270.5 59 C270.5 61.5 269 62.5 265.5 62.5 " +
            "C262 62.5 260.5 61.5 260.5 59 C260.5 56.5 262 55 265.5 55 Z " +
            "M274 55 V59.5 Q274 62.5 278.5 62.5 Q283 62.5 283 59.5 V55 " +
            "M286.5 62.5 V59 Q286.5 55 291 55 H293 " +
            "M253.5 62 V70.5 Q253.5 74.5 258.5 74.5 C262 74.5 264 73 264 70.5 " +
            "Q264 66.5 258.5 66.5 H256.5 " +
            "M272.5 66.5 C276 66.5 277.5 68 277.5 70.5 C277.5 73 276 74.5 272.5 74.5 " +
            "C269 74.5 267.5 73 267.5 70.5 C267.5 68 269 66.5 272.5 66.5 Z " +
            "M280.5 66.5 C282.5 68.5 284 70.5 285.5 70.5 C287 70.5 288.5 72.5 290.5 74.5 " +
            "M290.5 66.5 C288.5 68.5 287 70.5 285.5 70.5 C284 70.5 282.5 72.5 280.5 74.5",
    ).toPath()
}

private val tourBoxShapedKeys by lazy {
    mapOf(
        SIDE.id to "M16 75 L25 74 Q26 76 25 83 L21 126 Q20 134 17 134 L10 133 Q14 102 14 80 Q14 76 16 75 Z",
        TALL.id to "M260 183 Q263 182 270 182 Q281 182 284 189 C290 201 288 233 286 251 " +
            "Q285 261 283 262 H244 Q240 262 242 258 C250 246 252 230 252 210 Q251 186 260 183 Z",
        SHORT.id to "M296 231 Q296 206 311 205 Q329 203 332 222 Q335 237 333 257 " +
            "Q333 262 329 262 H300 Q296 262 296 256 Z",
        TOUR.id to "M147 163 Q151 159 152 164 Q156 177 166 183 Q170 186 164 190 " +
            "Q154 198 144 192 Q135 187 137 176 Q138 169 147 163 Z",
        DPAD_UP.id to "M179 200 H196 Q199 200 199 203 V220 Q199 222 197 224 L190 231 " +
            "Q187.5 233 185 230 L178 223 Q176 221 176 219 V203 Q176 200 179 200 Z",
        DPAD_DOWN.id to "M185 245 Q187.5 242 190 245 L197 252 Q199 254 199 256 V272 " +
            "Q199 276 196 276 H179 Q176 276 176 273 V256 Q176 254 178 252 Z",
        DPAD_LEFT.id to "M152 226 H168 Q170 226 172 228 L179 235 Q181 237.5 179 240 L172 247 " +
            "Q170 249 168 249 H152 Q149 249 149 246 V230 Q149 226 152 226 Z",
        DPAD_RIGHT.id to "M196 234 L202 228 Q204 226 207 226 H222 Q226 226 226 230 V246 " +
            "Q226 249 222 249 H207 Q204 249 202 247 L196 241 Q192 237.5 196 234 Z",
    ).mapValues { (_, path) -> PathParser().parsePathString(path).toPath() }
}

internal val tourBoxControlsById = TourBoxControl.entries.associateBy(TourBoxControl::id)
// Shaped keys meet at the D-pad and beside the knob. Clip touch and ripple to the visible face.
private fun hitShapes(controls: List<TourBoxControlGeometry>, faces: Map<String, Path>) =
    faces.mapValues { (id, face) ->
        val bounds = controls.first { it.id == id }
        val localFace = Path().apply { addPath(face, Offset(-bounds.x, -bounds.y)) }
        GenericShape { size, _ ->
            addPath(localFace)
            transform(Matrix().apply { scale(size.width / bounds.width, size.height / bounds.height) })
        }
    }
private fun shapedKeysFor(model: TourBoxDiagramModel) = when (model) {
    TourBoxDiagramModel.LITE -> liteShapedKeys
    TourBoxDiagramModel.ELITE_PLUS -> plusShapedKeys
    else -> tourBoxShapedKeys
}
private val tourBoxOutlineStroke = Stroke(1.65f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val tourBoxSelectionStroke = Stroke(2.35f, cap = StrokeCap.Round, join = StrokeJoin.Round)

internal val TourBoxControlGeometry.center: Offset
    get() = Offset(x + width / 2f, y + height / 2f)

private fun DrawScope.drawTourBoxShell(model: TourBoxDiagramModel, colors: TourBoxIllustrationColors) {
    when (model) {
        TourBoxDiagramModel.LITE -> drawLiteShell(colors, tourBoxWordmark)
        TourBoxDiagramModel.ELITE_PLUS -> drawPlusShell(tourBoxShell, colors, tourBoxWordmark)
        else -> {
            drawPath(tourBoxShell, colors.shell)
            drawPath(tourBoxShell, colors.ink, style = Stroke(2f, join = StrokeJoin.Round))
            drawPath(tourBoxScrollRecess, colors.inset)
            drawCircle(colors.ink, 2.8f, Offset(280f, 151.5f))
            drawPath(tourBoxWordmark, colors.ink, style = tourBoxOutlineStroke)
        }
    }
}

private fun TourBoxControl.usesWheelColor(model: TourBoxDiagramModel) = when (this) {
    DIAL_CLICK, KNOB_CLICK, SCROLL_CLICK -> model != TourBoxDiagramModel.ELITE_PLUS
    else -> false
}

private class AssemblyDrawing {
    private val paint = Paint()
    private val viewport = Rect(0f, 0f, tourBoxViewportWidth, tourBoxViewportHeight)

    fun DrawScope.drawShell(frame: DeviceIntroFrame, model: TourBoxDiagramModel, colors: TourBoxIllustrationColors) {
        scale(frame.shellScale, pivot = viewport.center) {
            fadePart(viewport, frame.shellAlpha) { drawTourBoxShell(model, colors) }
        }
    }

    fun DrawScope.drawKey(
        frame: DeviceIntroFrame,
        control: TourBoxControl,
        geometry: TourBoxControlGeometry,
        path: Path?,
        model: TourBoxDiagramModel,
        drawFace: DrawScope.() -> Unit,
    ) {
        val part = control.landing
        if (frame.millis <= part.start) return
        if (frame.millis >= part.end) {
            drawFace()
            return
        }
        val displacement = frame.faceDisplacement(part.start)
        val height = displacement.coerceAtLeast(0f)
        val origin = Offset(geometry.x, geometry.y)
        val size = Size(geometry.width, geometry.height)
        scale(1f + (part.scale - 1f) * displacement, pivot = geometry.center) {
            rotate(part.angle * displacement, pivot = geometry.center) {
                fadePart(Rect(origin, size).inflate(6f), frame.faceAlpha(part.start)) {
                    if (height > 0f) {
                        for (layer in 1..3) {
                            translate(top = layer * 1.5f * height) {
                                val shade = Color.Black.copy(alpha = .065f * height)
                                when {
                                    path != null -> drawPath(path, shade)
                                    geometry.circular -> drawCircle(shade, size.width / 2f, geometry.center)
                                    else -> drawRoundRect(shade, origin, size,
                                        CornerRadius(faceCornerRadius(control, geometry, model)))
                                }
                            }
                        }
                    }
                    drawFace()
                }
            }
        }
    }

    private inline fun DrawScope.fadePart(bounds: Rect, alpha: Float, draw: DrawScope.() -> Unit) {
        if (alpha >= 1f) draw() else if (alpha > 0f) {
            paint.alpha = alpha
            drawContext.canvas.withSaveLayer(bounds, paint) { draw() }
        }
    }
}

private fun DrawScope.drawTourBoxDeviceArtwork(
    model: TourBoxDiagramModel,
    colors: TourBoxIllustrationColors,
    scheme: ColorScheme,
    selected: TourBoxControl? = null,
    pressed: Set<String> = emptySet(),
    emphasized: Set<TourBoxControl> = emptySet(),
    pressScales: Map<String, State<Float>> = emptyMap(),
    focusedMarker: String? = null,
    frame: DeviceIntroFrame? = null,
    assembly: AssemblyDrawing? = null,
    heatLevels: Map<TourBoxControl, Float> = emptyMap(),
    heatMode: Boolean = heatLevels.isNotEmpty(),
    heatAccent: Color = scheme.primary,
) {
    val ink = colors.ink
    if (assembly != null && frame != null && !frame.shellSettled) {
        with(assembly) { drawShell(frame, model, colors) }
    } else drawTourBoxShell(model, colors)

    val controls = tourBoxControlsFor(model)
    val faces = shapedKeysFor(model)
    val selectedFace = selected?.faceControl()
    for (geometry in controls) {
        val control = tourBoxControlsById.getValue(geometry.id)
        val isPressed = geometry.id in pressed && !heatMode
        val isSelected = control == selected || control == selectedFace
        val accent = isSelected || control in emphasized
        val heat = heatLevels[control] ?: 0f
        if (control.rotary) {
            val markerWidth = when {
                isPressed -> 2.65f
                accent -> 2.2f
                geometry.id == focusedMarker -> 2.2f
                heat > 0f -> 1.45f + heat
                else -> 1.45f
            }
            val color = when {
                isPressed || accent || geometry.id == focusedMarker -> scheme.primary
                heat > 0f -> usageHeatFill(ink, heatAccent, heat)
                else -> ink
            }
            val alpha = frame?.markerAlpha(control.landing) ?: 1f
            if (alpha > 0f) drawTourBoxDirection(control, geometry, controls, color.copy(alpha = alpha), markerWidth)
            continue
        }
        val baseFill = if (control.usesWheelColor(model)) colors.wheel else colors.key
        val border = when {
            isSelected && heatMode -> scheme.onSurface
            isPressed || accent -> scheme.primary
            heat > 0f -> usageHeatFill(ink, heatAccent, heat)
            else -> ink
        }
        val fill = when {
            isPressed -> scheme.primary
            heat > 0f -> usageHeatFill(baseFill, heatAccent, heat)
            accent && !heatMode -> scheme.primaryContainer
            else -> baseFill
        }
        val detail = when {
            isPressed || heat >= .55f -> scheme.onPrimary
            accent && !heatMode -> scheme.onPrimaryContainer
            else -> ink
        }
        val outline = if (isSelected || isPressed) tourBoxSelectionStroke else tourBoxOutlineStroke
        val path = faces[geometry.id]
        val pressScale = pressScales[geometry.id]?.value ?: 1f
        if (assembly != null && frame != null) {
            with(assembly) {
                drawKey(frame, control, geometry, path, model) {
                    drawTourBoxFace(control, geometry, path, model, fill, border, detail, outline)
                }
            }
        } else if (pressScale != 1f) {
            scale(pressScale, pivot = geometry.center) {
                drawTourBoxFace(control, geometry, path, model, fill, border, detail, outline)
            }
        } else drawTourBoxFace(control, geometry, path, model, fill, border, detail, outline)
    }
}

internal fun TourBoxControl.faceControl(): TourBoxControl = when (this) {
    SCROLL_UP, SCROLL_DOWN -> SCROLL_CLICK
    KNOB_CW, KNOB_CCW -> KNOB_CLICK
    DIAL_CW, DIAL_CCW -> DIAL_CLICK
    else -> this
}

private fun DrawScope.drawTourBoxDirection(
    control: TourBoxControl,
    geometry: TourBoxControlGeometry,
    controls: List<TourBoxControlGeometry>,
    ink: Color,
    width: Float,
) {
    when (control) {
        SCROLL_UP, SCROLL_DOWN -> drawTourBoxScrollChevron(geometry.center,
            if (control == SCROLL_UP) -1f else 1f, ink, width)
        KNOB_CW, KNOB_CCW, DIAL_CW, DIAL_CCW -> {
            val face = control.faceControl()
            val knob = face == KNOB_CLICK
            val clockwise = control == KNOB_CW || control == DIAL_CW
            val angle = if (knob) 26f else 20f
            val sweep = if (knob) 31f else 28f
            val target = controls.first { it.id == face.id }
            val radius = target.width / 2f - 1f + if (knob) 7.5f else 8f
            drawTourBoxRotationArrow(target.center, radius,
                if (clockwise) -angle else 180f + angle, if (clockwise) sweep else -sweep, ink, width)
        }
        else -> Unit
    }
}

internal fun faceCornerRadius(control: TourBoxControl, face: TourBoxControlGeometry, model: TourBoxDiagramModel) = when {
    model == TourBoxDiagramModel.LITE && control == SCROLL_CLICK -> 8f
    model == TourBoxDiagramModel.LITE -> minOf(face.width, face.height) / 2f
    control == TOP -> 12f
    else -> 6f
}

private fun DrawScope.drawTourBoxFace(
    control: TourBoxControl,
    geometry: TourBoxControlGeometry,
    path: Path?,
    model: TourBoxDiagramModel,
    fill: Color,
    border: Color,
    detail: Color,
    outline: Stroke,
) {
        val lite = model == TourBoxDiagramModel.LITE
        val plus = model == TourBoxDiagramModel.ELITE_PLUS
        val center = geometry.center
        val origin = Offset(geometry.x, geometry.y)
        val faceSize = Size(geometry.width, geometry.height)

        when {
            path != null -> {
                drawPath(path, fill)
                drawPath(path, border, style = outline)
            }
            geometry.circular -> {
                val radius = geometry.width / 2f - 1f
                drawCircle(fill, radius, center)
                drawCircle(border, radius, center, style = outline)
                when (control) {
                    KNOB_CLICK -> if (lite) drawLiteKnob(center, radius, detail)
                        else drawTourBoxWheelGrooves(center, radius, 8, if (plus) 3f else 2.2f, detail)
                    DIAL_CLICK -> drawTourBoxWheelGrooves(center, radius, 15, if (plus) 3f else 5f, detail)
                    else -> Unit
                }
            }
            else -> {
                val corner = CornerRadius(faceCornerRadius(control, geometry, model))
                drawRoundRect(fill, origin, faceSize, corner)
                drawRoundRect(border, origin, faceSize, corner, style = outline)
            }
        }

        when (control) {
            SCROLL_CLICK -> repeat(4) { index ->
                val y = if (plus) geometry.y + geometry.height * (.24f + .20f * index)
                    else geometry.y + geometry.height * (14f + 13f * index) / 68f
                drawLine(detail, Offset(geometry.x + 4f, y), Offset(geometry.x + geometry.width - 4f, y),
                    1.4f, StrokeCap.Round)
            }
            TALL -> repeat(3) { index ->
                val y = geometry.y + 31f + index * 12f
                if (lite) drawCircle(detail, 1.8f, Offset(center.x + 3f, geometry.y + 26f + 13.3f * index))
                else {
                    val x = if (plus) 260.5f else geometry.x + 21f
                    drawLine(detail, Offset(x, y), Offset(x + 17f, y), 1.5f, StrokeCap.Round)
                }
            }
            TOP -> if (lite) drawLine(detail, center - Offset(26f, 0f), center + Offset(26f, 0f), 3.4f, StrokeCap.Round)
            C1, C2 -> if (lite) drawCircle(detail, 1.7f, center)
            else -> Unit
        }
}

@Composable
internal fun TourBoxControlGlyph(
    control: TourBoxControl,
    model: TourBoxDiagramModel,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val controls = tourBoxControlsFor(model)
    val faceControl = control.faceControl()
    val face = controls.firstOrNull { it.id == faceControl.id } ?: return
    val paths = shapedKeysFor(model)
    val isDpad = control.id.startsWith("dpad_")
    val faces = remember(model, faceControl) { if (isDpad) controls.filter { it.id.startsWith("dpad_") } else listOf(face) }
    val numbered = control == C1 || control == C2
    Box(modifier.size(28.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val left = faces.minOf { it.x }
            val top = faces.minOf { it.y }
            val width = faces.maxOf { it.x + it.width } - left
            val height = faces.maxOf { it.y + it.height } - top
            val extra = if (control.rotary) 26f else 0f
            val scale = minOf((size.width - 4.dp.toPx()) / (width + extra),
                (size.height - 4.dp.toPx()) / (height + extra))
            val stroke = 1.45.dp.toPx() / scale
            val outline = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
            translate(size.width / 2f, size.height / 2f) {
                scale(scale, scale, pivot = Offset.Zero) {
                    translate(-left - width / 2f, -top - height / 2f) {
                        for (part in faces) {
                            val ink = if (part == face) tint else tint.copy(alpha = .42f)
                            drawTourBoxFace(tourBoxControlsById.getValue(part.id), part, paths[part.id], model,
                                if (isDpad && part == face) tint else Color.Transparent, ink,
                                if (numbered) Color.Transparent else ink, outline)
                        }
                        if (control.rotary) {
                            for (part in controls) {
                                val direction = tourBoxControlsById.getValue(part.id)
                                if (direction != control) continue
                                if (faceControl == SCROLL_CLICK) {
                                    val sign = if (direction == SCROLL_UP) -1f else 1f
                                    drawTourBoxScrollChevron(face.center + Offset(0f, sign * (height / 2f + 8f)), sign, tint, stroke)
                                } else drawTourBoxDirection(direction, part, controls, tint, stroke)
                            }
                        }
                    }
                }
            }
        }
        if (numbered) Text(control.label(), color = tint, softWrap = false,
            style = TextStyle(fontSize = with(LocalDensity.current) { 10.dp.toSp() }, fontWeight = FontWeight.Bold))
    }
}

internal fun DrawScope.drawTourBoxWheelGrooves(
    center: Offset, radius: Float, count: Int, rim: Float, ink: Color, strokeScale: Float = 1f,
) {
    val faceRadius = radius - rim
    drawCircle(ink, faceRadius, center, style = Stroke(1.15f * strokeScale))
    repeat(count) { index ->
        rotate(360f * index / count, pivot = center) {
            drawLine(ink, center - Offset(0f, faceRadius - 1.5f), center - Offset(0f, faceRadius * 0.36f),
                1.35f * strokeScale, StrokeCap.Round)
        }
    }
}

internal fun DrawScope.drawTourBoxScrollChevron(center: Offset, direction: Float, ink: Color, width: Float) {
    val tip = center + Offset(0f, 2.5f * direction)
    drawLine(ink, center + Offset(-5f, -2.5f * direction), tip, width, StrokeCap.Round)
    drawLine(ink, center + Offset(5f, -2.5f * direction), tip, width, StrokeCap.Round)
}

internal fun DrawScope.drawTourBoxRotationArrow(
    center: Offset,
    radius: Float,
    startAngle: Float,
    sweepAngle: Float,
    ink: Color,
    width: Float,
) {
    val endAngle = startAngle + sweepAngle
    drawArc(
        ink, minOf(startAngle, endAngle), abs(sweepAngle), useCenter = false,
        topLeft = center - Offset(radius, radius), size = Size(radius * 2f, radius * 2f),
        style = Stroke(width, cap = StrokeCap.Round),
    )
    val tip = center + Offset(radius, 0f)
    // At zero degrees the clockwise tangent points down.
    val tailY = if (sweepAngle > 0f) -4.5f else 4.5f
    rotate(endAngle, pivot = center) {
        drawLine(ink, tip + Offset(-2.8f, tailY), tip, width, StrokeCap.Round)
        drawLine(ink, tip + Offset(2.8f, tailY), tip, width, StrokeCap.Round)
    }
}

@Composable
private fun WithDeviceKeyHitRegions(content: @Composable () -> Unit) {
    val viewConfiguration = LocalViewConfiguration.current
    val exactHitRegions = remember(viewConfiguration) {
        object : ViewConfiguration by viewConfiguration {
            // Keep closely spaced physical controls independently selectable.
            override val minimumTouchTargetSize: DpSize = DpSize.Zero
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides exactHitRegions, content = content)
}

@Composable
internal fun TourBoxDeviceImage(
    model: TourBoxDiagramModel,
    selectedControl: TourBoxControl?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    pressedControls: Set<TourBoxControl> = emptySet(),
    additionalSelection: TourBoxControl? = null,
    intro: TourBoxLaunchIntro? = null,
    onChooseControl: (TourBoxControl) -> Unit,
    highlightedControls: Set<TourBoxControl> = emptySet(),
    heatLevels: Map<TourBoxControl, Float> = emptyMap(),
    heatMode: Boolean = heatLevels.isNotEmpty(),
    heroControls: Set<TourBoxControl> = emptySet(),
) {
    val density = LocalDensity.current
    val scheme = MaterialTheme.colorScheme
    val heatAccent = usageHeatAccent()
    val colors = model.illustrationColors(isManagementDarkTheme())
    val keyIndication = ripple(color = scheme.primary)
    val controls = tourBoxControlsFor(model)
    val selectedFace = selectedControl?.takeIf { heatMode }?.faceControl()
    val emphasized = if (additionalSelection == null) highlightedControls else highlightedControls + additionalSelection
    val hitShapes = remember(model) { hitShapes(controls, shapedKeysFor(model)) }
    val interactions = remember(controls) { controls.associate { it.id to MutableInteractionSource() } }
    val pressedIds = pressedControls.mapTo(mutableSetOf()) { it.id }
    val pressScales = mutableMapOf<String, State<Float>>()
    var focusedMarker: String? = null
    for ((id, source) in interactions) {
        if (source.collectIsPressedAsState().value) pressedIds.add(id)
        if (tourBoxControlsById.getValue(id).rotary) {
            if (source.collectIsFocusedAsState().value) focusedMarker = id
        } else {
            pressScales[id] = diagramPressScale(id in pressedIds && !heatMode)
        }
    }
    val assembly = if (intro != null) remember { AssemblyDrawing() } else null
    val placement = if (intro != null) Modifier.onGloballyPositioned(intro::onDevicePositioned) else Modifier

    WithDeviceKeyHitRegions {
        BoxWithConstraints(
            modifier = modifier.then(placement)
                .fillMaxWidth()
                .aspectRatio(tourBoxViewportWidth / tourBoxViewportHeight),
            contentAlignment = AbsoluteAlignment.TopLeft,
        ) {
            val unit = maxWidth / tourBoxViewportWidth
            Canvas(Modifier.matchParentSize()) {
                val imageScale = size.width / tourBoxViewportWidth
                scale(imageScale, imageScale, pivot = Offset.Zero) {
                    drawTourBoxDeviceArtwork(
                        model = model,
                        colors = colors,
                        scheme = scheme,
                        selected = selectedControl,
                        pressed = pressedIds,
                        emphasized = emphasized,
                        pressScales = pressScales,
                        focusedMarker = focusedMarker,
                        frame = intro?.frame,
                        assembly = assembly,
                        heatLevels = heatLevels,
                        heatMode = heatMode,
                        heatAccent = heatAccent,
                    )
                }
            }

            for (control in controls) {
                val isPressed = control.id in pressedIds
                val isSelected = control.id == selectedControl?.id || control.id == additionalSelection?.id ||
                    control.id == selectedFace?.id
                val rotary = tourBoxControlsById.getValue(control.id).rotary
                // Round edges before deriving sizes so shared edges stay disjoint in pixels.
                val left = with(density) { (unit * control.x).roundToPx() }
                val top = with(density) { (unit * control.y).roundToPx() }
                val width = with(density) { ((unit * (control.x + control.width)).roundToPx() - left).toDp() }
                val height = with(density) { ((unit * (control.y + control.height)).roundToPx() - top).toDp() }
                val hitShape = if (control.circular) CircleShape else hitShapes[control.id]
                val hitRegion = Modifier
                        .absoluteOffset { IntOffset(left, top) }
                        .size(width, height)
                        .then(if (hitShape != null) Modifier.clip(hitShape) else Modifier)
                        .clickable(
                            enabled = enabled,
                            interactionSource = interactions.getValue(control.id),
                            indication = if (rotary) null else keyIndication,
                            role = Role.Button,
                            onClickLabel = "选择 ${control.label}",
                        ) {
                            onChooseControl(tourBoxControlsById.getValue(control.id))
                        }
                        .clearAndSetSemantics {
                            contentDescription = control.label
                            selected = isSelected
                            if (isPressed) stateDescription = "按下"
                        }
                val physicalControl = tourBoxControlsById.getValue(control.id)
                if (physicalControl in heroControls) {
                    BindingHeroAnchor(
                        key = tourBoxControlHeroKey(physicalControl),
                        endpoint = BindingHeroEndpoint.SOURCE,
                        modifier = hitRegion,
                        visibleWhenIdle = false,
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            TourBoxControlGlyph(physicalControl, model, scheme.primary)
                        }
                    }
                } else {
                    Box(modifier = hitRegion)
                }
            }
        }
    }
}
