package com.knj.keyweave.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

// Front photo, origin (350, 315). The shoulder legends sit above the 414 × 235 body.
internal val microViewport = Rect(-8f, -8f, 422f, 243f)
internal val legendViewport = microViewport.copy(top = -36f)
private val dpad = Offset(97.5f, 120f)

internal class PadKey(
    val id: Int,
    val label: String,
    val center: Offset,
    val hit: Rect = Rect(center, 21.5f),
    val angle: Float = 0f,
    val title: String = label,
)

internal val microKeys = listOf(
    PadKey(1, "上", Offset(97.5f, 84f), Rect(79f, 62f, 116f, 102f)),
    PadKey(2, "下", Offset(97.5f, 156f), Rect(79f, 138f, 116f, 178f), 180f),
    PadKey(3, "左", Offset(61.5f, 120f), Rect(39f, 102f, 79f, 138f), -90f),
    PadKey(4, "右", Offset(133.5f, 120f), Rect(116f, 102f, 156f, 138f), 90f),
    PadKey(5, "A", Offset(359.5f, 120f)),
    PadKey(6, "B", Offset(316.5f, 163f)),
    PadKey(7, "X", Offset(316.5f, 77f)),
    PadKey(8, "Y", Offset(273.5f, 120f)),
    PadKey(9, "L", Offset(76f, 5f), Rect(3f, -35f, 112f, 53f)),
    PadKey(10, "R", Offset(338f, 5f), Rect(302f, -35f, 411f, 53f)),
    PadKey(11, "L2", Offset(131f, 5f), Rect(112f, -35f, 155f, 30f)),
    PadKey(12, "R2", Offset(283f, 5f), Rect(259f, -35f, 302f, 30f)),
    PadKey(13, "−", Offset(165.5f, 70f)),
    PadKey(14, "+", Offset(248.5f, 70f)),
    PadKey(15, "星", Offset(181f, 168f), title = "星键"),
    PadKey(16, "心", Offset(233f, 168f), title = "心键"),
)

private val outline = Stroke(1.45f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val lettering = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val shoulder = tourBoxPath(
    "M4 50 C15 19 42 0 76 0 H107 Q111 0 111 4 V11 H74 C45 11 22 27 9 53 L5 52 Q3 52 4 50 Z",
)
private val innerShoulder = tourBoxPath("M114 11 V4 Q114 0 118 0 H145 Q148 0 148 4 V11 Z")
private val cross = tourBoxPath(
    "M-17 -51 Q-17 -55 -13 -55 H13 Q17 -55 17 -51 V-20 Q17 -17 20 -17 H51 Q55 -17 55 -13 " +
        "V13 Q55 17 51 17 H20 Q17 17 17 20 V51 Q17 55 13 55 H-13 Q-17 55 -17 51 V20 " +
        "Q-17 17 -20 17 H-51 Q-55 17 -55 13 V-13 Q-55 -17 -51 -17 H-20 Q-17 -17 -17 -20 Z",
)
private val arm = tourBoxPath("M-17 18 V-15 Q-17 -19 -13 -19 H13 Q17 -19 17 -15 V18 L0 35 Z")
private val arrow = tourBoxPath("M0 -6 L6 4 H-6 Z")
private val glyphs = mapOf(
    5 to tourBoxPath("M-6 8 L0 -8 L6 8 M-4 3 H4"),
    6 to tourBoxPath("M-5 -8 H0 C7 -8 7 0 0 0 H-5 M0 0 C8 0 8 8 0 8 H-5 V-8"),
    7 to tourBoxPath("M-5.5 -8 L5.5 8 M5.5 -8 L-5.5 8"),
    8 to tourBoxPath("M-6 -8 L0 1 L6 -8 M0 1 V8"),
    9 to tourBoxPath("M-3 -6 V6 H4"),
    10 to tourBoxPath("M-4 6 V-6 H0 C6 -6 6 1 0 1 H-4 M0 1 L5 6"),
    11 to tourBoxPath("M-4 -3 C-4 -8 5 -7 4 -2 Q4 0 -4 6 H4"),
    13 to tourBoxPath("M-7 0 H7"),
    14 to tourBoxPath("M-7 0 H7 M0 -7 V7"),
    15 to tourBoxPath("M0 -12 L3.5 -4 L12 -3 L5.6 3 L7 10 L0 6.5 L-7 10 L-5.6 3 L-12 -3 L-3.5 -4 Z"),
    16 to tourBoxPath(
        "M-7.5 -10 h5 v5 h-5 Z M2.5 -10 h5 v5 h-5 Z M-12.5 -5 h5 v5 h-5 Z M-2.5 -5 h5 v5 h-5 Z " +
            "M7.5 -5 h5 v5 h-5 Z M-7.5 0 h5 v5 h-5 Z M2.5 0 h5 v5 h-5 Z M-2.5 5 h5 v5 h-5 Z",
    ),
)

// Use the same monochrome artwork as the keycaps, independent of the device's emoji font.
@Composable
internal fun MicroKeyIcon(slot: Int, color: Color) {
    val glyph = glyphs.getValue(slot)
    Canvas(Modifier.padding(end = 5.dp).size(16.dp)) {
        translate(center.x, center.y) {
            scale(size.minDimension / 25f, pivot = Offset.Zero) { drawPath(glyph, color) }
        }
    }
}

// Printed 8BitDo mark and model name. Keep the strokes independent of the system font scale.
private val microWordmark = tourBoxPath(
    "M7 24 C-3 18 -1 0 15 0 C31 0 32 14 23 17 C35 25 33 44 15 44 C-2 44 -4 27 7 24 Z " +
        "M20 16 C20 11 19 2 14 2 C8 2 11 10 20 16 Z M10 26 C9 36 11 42 16 42 C22 42 20 34 10 26 Z " +
        "M31 1 H50 C65 1 66 17 55 21 C70 23 67 43 50 43 H31 V41 H34 V3 H31 Z " +
        "M46 3 V20 C53 20 53 3 46 3 Z M46 22 V41 C54 41 54 22 46 22 Z " +
        "M65 15 H78 V43 H65 V41 H67 V17 H65 Z M65 7 A7 7 0 1 1 79 7 A7 7 0 1 1 65 7 Z " +
        "M79 15 Q89 14 91 5 H94 V15 H99 V18 H94 V36 Q95 42 98 35 L100 36 C98 47 82 47 82 35 V18 H79 Z " +
        "M100 1 H117 C141 1 141 43 117 43 H100 V41 H103 V3 H100 Z M115 3 V41 C124 41 124 3 115 3 Z " +
        "M136 29 C136 9 164 9 164 29 C164 49 136 49 136 29 Z M148 29 C148 46 152 46 152 29 C152 12 148 12 148 29 Z",
).apply { fillType = PathFillType.EvenOdd }
private val modelName = tourBoxPath(
    "M190 138 V131 M190 133 Q194 128 195 133 V138 M195 133 Q199 128 200 133 V138 " +
        "M204 131 V138 M204 128 V128.2 M213 132 C206 127 206 142 213 137 " +
        "M217 138 V131 M217 134 Q218 131 220 131 M222 134.5 C222 130 228 130 228 134.5 C228 139 222 139 222 134.5 Z",
)

// Schematic parts under the clear cover. The switches and wells follow the face geometry.
private val fineStroke = Stroke(.85f, join = StrokeJoin.Round)
private val backing = tourBoxPath(
    "M29 81 Q29 66 43 66 H58 L72 51 H116 L128 39 H173 L182 30 H232 L241 39 H286 " +
        "L298 51 H342 L356 66 H371 Q385 66 385 81 V158 Q385 174 370 174 H357 L337 193 " +
        "H276 L265 203 H149 L138 193 H77 L57 174 H44 Q29 174 29 158 Z",
)
private val dpadPlate = tourBoxPath(
    "M-53 -35 Q-53 -53 -35 -53 H-26 L-18 -63 H18 L26 -53 H35 Q53 -53 53 -35 " +
        "V-26 L63 -18 V18 L53 26 V35 Q53 53 35 53 H26 L18 63 H-18 L-26 53 H-35 " +
        "Q-53 53 -53 35 V26 L-63 18 V-18 L-53 -26 Z",
)
private val buttonPlate = tourBoxPath(
    "M-23 -65 Q0 -86 23 -65 L65 -23 Q86 0 65 23 L23 65 Q0 86 -23 65 L-65 23 Q-86 0 -65 -23 Z",
)
private val shoulderBracket = tourBoxPath(
    "M69 17 H100 V28 L112 41 H144 V49 H104 L92 36 H69 Q66 36 66 33 V20 Q66 17 69 17 Z",
)
private val traces = tourBoxPath(
    "M102 187 V191 H139 L147 199 H181 V180 M109 185 H142 L151 194 H174 V180 " +
        "M125 117 H146 L165.5 97.5 V80 M125 124 H146 L165 143 V168 H175 " +
        "M142 120 H152 L169 137 H176 M174 70 H191 L201 60 H207",
)
private val screwCenters = listOf(Offset(46f, 45f), Offset(368f, 45f), Offset(46f, 197f), Offset(368f, 197f))
private val platePosts = listOf(Offset(-37f, -37f), Offset(37f, -37f), Offset(-37f, 37f), Offset(37f, 37f))

// The four hit regions and the cross share one pivot, so the D-pad lands as one part.
private fun Modifier.assemble(intro: PadLaunchIntro?, id: Int, bounds: Rect, directionalPivot: Offset): Modifier {
    if (intro == null) return this
    val start = when (id) {
        in 1..4 -> 150
        8 -> 230 // Y, X, A, B clockwise
        7 -> 300
        5 -> 360
        6 -> 420
        13, 14 -> 480
        15, 16 -> 540
        else -> 600
    }
    val pivot = if (id in 1..4) directionalPivot else bounds.center
    return graphicsLayer {
        val frame = intro.frame
        val displacement = frame.faceDisplacement(start)
        transformOrigin = TransformOrigin((pivot.x - bounds.left) / bounds.width, (pivot.y - bounds.top) / bounds.height)
        alpha = frame.faceAlpha(start)
        scaleX = 1f + .18f * displacement
        scaleY = scaleX
        if (id in 9..12) translationY = -12.dp.toPx() * displacement
    }
}

@Composable
internal fun PadDeviceDiagram(
    diagram: DeviceDiagram.Pad,
    selected: Int?,
    mapped: Set<Int>,
    pressed: Set<Int>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    showShoulderLabels: Boolean = true,
    enabled: Boolean = true,
    intro: PadLaunchIntro? = null,
    rotation: PadRotation = diagram.rotation(),
    highlightedKeys: Set<Int> = emptySet(),
    heatLevels: Map<Int, Float> = emptyMap(),
    heatMode: Boolean = heatLevels.isNotEmpty(),
) {
    val viewport = diagram.viewport(showShoulderLabels)
    val directionalPivot = diagram.q37ProLayout?.dpadCenter ?: when (diagram) {
        is DeviceDiagram.JoyCon -> joyConDpadCenter
        else -> dpad
    }
    val placement = if (intro == null) Modifier else Modifier.onGloballyPositioned(intro::onDevicePositioned)
    val colors = TourBoxDiagramModel.ELITE_PLUS.illustrationColors(isManagementDarkTheme())
    val scheme = MaterialTheme.colorScheme
    val heatAccent = usageHeatAccent()
    BoxWithConstraints(
        modifier.then(placement).fillMaxWidth().aspectRatio(rotation.ratio(viewport)).padRotation(rotation),
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        val unit = minOf(maxWidth / viewport.width, maxHeight / viewport.height)
        val originX = (maxWidth - unit * viewport.width) / 2f - unit * viewport.left
        val originY = (maxHeight - unit * viewport.height) / 2f - unit * viewport.top
        val shell = if (intro == null) Modifier else Modifier.graphicsLayer {
            alpha = intro.frame.shellAlpha
            scaleX = intro.frame.shellScale
            scaleY = scaleX
        }
        val artwork = if (diagram is DeviceDiagram.JoyCon) {
            Modifier.semantics { contentDescription = "${diagram.title} 设备图" }
        } else Modifier
        Box(Modifier.matchParentSize().then(artwork)) {
            Canvas(Modifier.matchParentSize().then(shell)) {
                translate(originX.toPx(), originY.toPx()) {
                    scale(unit.toPx(), pivot = Offset.Zero) {
                        when (diagram) {
                            DeviceDiagram.Micro -> drawMicroShell(colors)
                            DeviceDiagram.Q36Pro -> drawQ36ProShell(colors)
                            DeviceDiagram.Q37Pro, DeviceDiagram.Q37ProStickTop ->
                                drawQ37ProShell(colors, checkNotNull(diagram.q37ProLayout))
                            DeviceDiagram.W911 -> drawW911Shell(colors)
                            is DeviceDiagram.JoyCon -> drawJoyConShells(diagram, colors, rotation)
                        }
                    }
                }
            }
            Canvas(Modifier.matchParentSize().assemble(intro, 1, viewport, directionalPivot)) {
                translate(originX.toPx() + directionalPivot.x * unit.toPx(), originY.toPx() + directionalPivot.y * unit.toPx()) {
                    scale(unit.toPx(), pivot = Offset.Zero) {
                        when (diagram) {
                            DeviceDiagram.Q36Pro -> drawQ36ProStick(colors)
                            DeviceDiagram.Q37Pro, DeviceDiagram.Q37ProStickTop -> drawQ37ProDpad(colors)
                            DeviceDiagram.W911 -> Unit
                            is DeviceDiagram.JoyCon -> Unit
                            DeviceDiagram.Micro -> {
                                drawPath(cross, colors.seam, style = Stroke(8f, join = StrokeJoin.Round))
                                drawPath(cross, colors.key)
                                drawPath(cross, colors.ink, style = outline)
                            }
                        }
                    }
                }
            }
            for (key in diagram.keys) {
                val source = remember { MutableInteractionSource() }
                val touching = source.collectIsPressedAsState().value
                val focused = source.collectIsFocusedAsState().value
                val active = touching || key.id in pressed
                val pressScale = diagramPressScale(active && !heatMode)
                val chosen = selected == key.id
                val bound = key.id in mapped
                val heat = heatLevels[key.id] ?: 0f
                val hit = key.hit.intersect(viewport)
                Canvas(
                    Modifier
                        .absoluteOffset(originX + unit * hit.left, originY + unit * hit.top)
                        .size(unit * hit.width, unit * hit.height)
                        .assemble(intro, key.id, hit, directionalPivot)
                        .semantics {
                            contentDescription = diagram.displayKey(key.id, rotation).label
                            this.selected = chosen
                            when {
                                active && !heatMode -> stateDescription = "按下"
                                !heatMode -> stateDescription = if (bound) "已映射" else "未映射"
                            }
                        }
                        .clickable(source, indication = null, enabled = enabled, role = Role.Button) { onSelect(key.id) },
                ) {
                    val fill = when {
                        heatMode -> usageHeatFill(colors.key, heatAccent, heat)
                        active -> scheme.primary
                        chosen -> scheme.primaryContainer
                        key.id in highlightedKeys -> scheme.primaryContainer
                        else -> colors.key
                    }
                    val ink = when {
                        heatMode -> if (heat >= .55f) scheme.onPrimary else colors.ink
                        active -> scheme.onPrimary
                        chosen -> scheme.onPrimaryContainer
                        key.id in highlightedKeys -> scheme.onPrimaryContainer
                        else -> colors.ink
                    }
                    val accent = chosen || focused || active || heat > 0f || key.id in highlightedKeys
                    val border = when {
                        heatMode && chosen -> scheme.onSurface
                        accent -> scheme.primary
                        else -> colors.ink
                    }
                    val unitPx = unit.toPx()
                    withTransform({
                        scale(pressScale.value, pressScale.value)
                        scale(unitPx, unitPx, Offset.Zero)
                    }) {
                        translate(-hit.left, -hit.top) {
                            if (key.id in 9..12 && diagram !is DeviceDiagram.JoyCon) {
                                drawShoulder(diagram, key, fill, border, showShoulderLabels, rotation)
                            }
                            translate(key.center.x, key.center.y) {
                                rotate(key.angle, pivot = Offset.Zero) {
                                    if (diagram is DeviceDiagram.JoyCon) {
                                        drawJoyConFace(key.id, fill, ink, border, accent, rotation, diagram.secondGeneration)
                                    } else if (diagram == DeviceDiagram.W911) {
                                        drawW911Face(key, fill, ink, border, accent)
                                    } else if (diagram.q37ProLayout != null) {
                                        drawQ37ProFace(key.id, fill, ink, border, accent, rotation)
                                    } else if (diagram == DeviceDiagram.Q36Pro && (key.id <= 4 || key.id >= 13)) {
                                        drawQ36ProFace(key.id, fill, ink, border, accent, rotation)
                                    } else if (key.id !in 9..12) {
                                        drawFace(key.id, fill, ink, border, accent, rotation)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawMicroShell(colors: TourBoxIllustrationColors) = with(colors) {
    drawRoundRect(fitting, Offset(200f, 229f), Size(14f, 6f), CornerRadius(1.5f))
    drawRoundRect(ink, Offset(148f, 8f), Size(118f, 6f), CornerRadius(3f))
    drawRoundRect(rim, Offset(0f, 10f), Size(414f, 222f), CornerRadius(70f))
    drawRoundRect(shell, Offset(7f, 17f), Size(400f, 208f), CornerRadius(63f))
    drawRoundRect(ink, Offset(0f, 10f), Size(414f, 222f), CornerRadius(70f), style = Stroke(2f))

    drawPath(backing, plate)
    drawPath(backing, seam, style = fineStroke)
    for (direction in listOf(1f, -1f)) {
        scale(direction, 1f, pivot = Offset(207f, 0f)) {
            drawPath(shoulderBracket, mountingPlate)
            drawPath(shoulderBracket, seam, style = fineStroke)
            drawRoundRect(seam, Offset(76f, 12f), Size(13f, 9f), CornerRadius(2f))
            drawRoundRect(fitting, Offset(122f, 17f), Size(18f, 7f), CornerRadius(2f))
            drawRoundRect(frame, Offset(118f, 23f), Size(26f, 14f), CornerRadius(2f))
            drawRoundRect(seam, Offset(123f, 27f), Size(16f, 6f), CornerRadius(1f))
            drawCircle(fitting, 4f, Offset(82.5f, 28f))
            drawCircle(shell, 2f, Offset(82.5f, 28f))
            drawPath(traces, seam, style = fineStroke)
        }
    }
    drawRoundRect(frame, Offset(184f, 15f), Size(46f, 29f), CornerRadius(4f))
    drawRoundRect(seam, Offset(184f, 15f), Size(46f, 29f), CornerRadius(4f), style = fineStroke)
    drawRoundRect(fitting, Offset(189f, 15f), Size(36f, 6f), CornerRadius(2f))
    for (x in 193..221 step 7) {
        drawLine(seam, Offset(x.toFloat(), 39f), Offset(x.toFloat(), 49f), 3f)
    }
    for (center in screwCenters) {
        drawCircle(frame, 8.2f, center)
        drawCircle(fitting, 5.5f, center, style = Stroke(1.1f))
        drawCircle(shell, 3.2f, center)
    }
    translate(dpad.x, dpad.y) {
        drawPath(dpadPlate, frame)
        drawPath(dpadPlate, seam, style = fineStroke)
        for (post in platePosts) {
            drawCircle(shell, 6f, post)
            drawCircle(seam, 6f, post, style = fineStroke)
            drawCircle(fitting, 2f, post)
        }
    }
    translate(316.5f, 120f) {
        drawPath(buttonPlate, mountingPlate)
        drawPath(buttonPlate, seam, style = fineStroke)
        drawCircle(seam, 11f, Offset.Zero)
        drawCircle(shell, 7.5f, Offset.Zero)
        drawCircle(fitting, 2.5f, Offset.Zero)
    }
    for (button in microKeys) {
        if (button.id in 5..8 || button.id >= 13) {
            val radius = faceRadius(button.id) + 4f
            drawCircle(frame, radius, button.center)
            drawCircle(seam, radius, button.center, style = fineStroke)
            drawCircle(seam, radius - 2f, button.center, style = Stroke(1.5f))
        }
    }
    drawCircle(ink, 2.6f, Offset(207f, 70f))
    translate(179f, 94f) {
        scale(56f / 164f, pivot = Offset.Zero) { drawPath(microWordmark, wordmark) }
    }
    drawLine(wordmark, Offset(189f, 120f), Offset(225f, 120f), 1.2f)
    drawPath(modelName, wordmark, style = Stroke(1.5f, cap = StrokeCap.Round))
}

private fun DrawScope.drawShoulder(diagram: DeviceDiagram.Pad, key: PadKey, fill: Color, border: Color, showLabel: Boolean, rotation: PadRotation) {
    val right = key.id == 10 || key.id == 12
    val inner = key.id == 11 || key.id == 12
    val cap = when (diagram) {
        DeviceDiagram.Micro -> if (inner) innerShoulder else shoulder
        else -> if (inner) q36InnerShoulder else q36Shoulder
    }
    scale(if (right) -1f else 1f, 1f, pivot = Offset(207f, 0f)) {
        drawPath(cap, fill)
        drawPath(cap, border, style = outline)
    }
    if (!showLabel) return
    drawLine(border.copy(alpha = .55f), Offset(key.center.x, -11f), Offset(key.center.x, 5f), 1f)
    drawCircle(border, 1.8f, Offset(key.center.x, 5f))
    rotate(-rotation.degrees.toFloat(), pivot = Offset(key.center.x, -22f)) {
        translate(key.center.x, -22f) {
            translate(if (inner) -6f else 0f) {
                drawPath(glyphs.getValue(if (right) 10 else 9), border, style = lettering)
            }
            if (inner) translate(6f) { drawPath(glyphs.getValue(11), border, style = lettering) }
        }
    }
}

private fun faceRadius(id: Int) = when (id) {
    in 5..8 -> 21f
    13, 14 -> 13.5f
    else -> 17.5f
}

internal fun DrawScope.drawFace(
    id: Int, fill: Color, ink: Color, border: Color, accent: Boolean,
    rotation: PadRotation = PadRotation.Normal,
    outlineStroke: Stroke = if (accent) Stroke(2.6f) else outline,
) {
    if (id in 1..4) {
        if (accent) {
            drawPath(arm, fill)
            drawPath(arm, border, style = lettering)
        }
        drawPath(arrow, ink)
        return
    }
    val radius = faceRadius(id)
    drawCircle(fill, radius, Offset.Zero)
    drawCircle(border, radius, Offset.Zero, style = outlineStroke)
    val glyph = glyphs.getValue(id)
    rotate(-rotation.degrees.toFloat(), pivot = Offset.Zero) {
        when (id) {
            15, 16 -> drawPath(glyph, ink)
            13, 14 -> drawPath(glyph, ink, style = Stroke(3f))
            else -> drawPath(glyph, ink, style = lettering)
        }
    }
}
