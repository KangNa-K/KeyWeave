package com.knj.keyweave.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import com.knj.keyweave.ui.DeviceDiagram.JoyCon

// Front view with the rail fitted. Mirror the entire assembly about the viewport.
internal val joyConDpadCenter = Offset(108f, 323f)

internal fun joyConViewport(pair: Boolean, secondGeneration: Boolean): Rect {
    // Joy-Con 2 front reference cropped at (210, 54), including the narrower rails.
    val width = if (secondGeneration) {
        if (pair) 572f else 244f
    } else {
        if (pair) 768f else 308f
    }
    return Rect(0f, 0f, width, 634f)
}

// Use the same K slots as the other dual-stick pads, including in single-controller mode.
internal fun JoyCon.joyConKeys(): List<PadKey> = buildList {
    // Extend the narrow caps' touch targets into the rail and its outside margin.
    fun sideButtons(right: Boolean) {
        val inset = if (secondGeneration) 222f else 276f
        val x = if (right) viewport().right - inset else inset
        val halfWidth = if (secondGeneration) 22f else 32f
        fun button(slot: Int, label: String, y: Float) {
            val hit = Rect(x - halfWidth, y - 52f, x + halfWidth, y + 52f)
            add(PadKey(slot, label, Offset(x, y), hit))
        }
        val top = if (secondGeneration) 167f else 180f
        val bottom = if (secondGeneration) 471f else 424f
        if (right) {
            button(30, "右 SR", top)
            button(29, "右 SL", bottom)
        } else {
            button(27, "左 SL", top)
            button(28, "左 SR", bottom)
        }
    }

    fun stick(first: Int, click: Int, side: String, center: Offset) {
        val label = side + "摇杆"
        val symbol = if (click == 15) "L3" else "R3"
        add(PadKey(click, symbol, center, Rect(center, 17f), title = "$symbol ${label}按压"))
        fun direction(index: Int, suffix: String, offset: Offset, angle: Float) {
            val point = center + offset
            add(PadKey(first + index, label + suffix, point, Rect(point, 16f), angle))
        }
        direction(0, "上", Offset(0f, -33f), 0f)
        direction(1, "下", Offset(0f, 33f), 180f)
        direction(2, "左", Offset(-33f, 0f), -90f)
        direction(3, "右", Offset(33f, 0f), 90f)
    }

    if (hasLeft) {
        add(PadKey(1, "上", joyConDpadCenter - Offset(0f, 43f)))
        add(PadKey(2, "下", joyConDpadCenter + Offset(0f, 43f), angle = 180f))
        add(PadKey(3, "左", joyConDpadCenter - Offset(45f, 0f), angle = -90f))
        add(PadKey(4, "右", joyConDpadCenter + Offset(45f, 0f), angle = 90f))
        add(PadKey(9, "L", Offset(65f, 46f), Rect(8f, 9f, 143f, 101f)))
        add(PadKey(11, "ZL", Offset(165f, 16f), Rect(143f, 6f, 193f, 45f)))
        add(PadKey(13, "−", Offset(164f, 84f), title = "− 减号"))
        add(PadKey(26, "截图", Offset(146f, 432f)))
        stick(17, 15, "左", Offset(108f, 170f))
        sideButtons(right = false)
    }
    if (hasRight) {
        val edge = viewport().right
        add(PadKey(5, "A", Offset(edge - 63f, 170f)))
        add(PadKey(6, "B", Offset(edge - 108f, 213f)))
        add(PadKey(7, "X", Offset(edge - 108f, 127f)))
        add(PadKey(8, "Y", Offset(edge - 153f, 170f)))
        add(PadKey(10, "R", Offset(edge - 65f, 46f), Rect(edge - 143f, 9f, edge - 8f, 101f)))
        add(PadKey(12, "ZR", Offset(edge - 165f, 16f), Rect(edge - 193f, 6f, edge - 143f, 45f)))
        add(PadKey(14, "+", Offset(edge - 164f, 84f), title = "+ 加号"))
        add(PadKey(16, "Home", Offset(edge - 146f, 432f), title = "Home 主页"))
        stick(21, 25, "右", Offset(edge - 108f, 323f))
        sideButtons(right = true)
    }
}.sortedBy { it.id }

private val outline = Stroke(3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val shell by lazy {
    tourBoxPath(
        "M141 22 Q158 20 175 20 H192 Q196 20 196 24 V617 Q196 621 192 621 H177 " +
            "C60 621 12 564 12 437 V206 Q12 175 15 154 C24 77 67 31 141 22 Z",
    )
}
private val shoulder by lazy {
    tourBoxPath("M-50 108 C-41 31 2 -15 76 -24 L75 -32 C-4 -23 -49 28 -56 107 Z")
}
private val rail by lazy {
    tourBoxPath(
        "M196 21 C236 23 268 52 268 96 V548 C268 583 248 609 216 620 " +
            "Q213 621 213 618 Q213 600 196 599 Z",
    )
}
private val railBevel by lazy {
    tourBoxPath("M205 31 C237 36 259 62 259 96 V548 Q259 577 239 597")
}
private val plus by lazy { tourBoxPath("M-5 -15 H5 V-5 H15 V5 H5 V15 H-5 V5 H-15 V-5 H-5 Z") }
private val chatMark by lazy { tourBoxPath("M6 -6 C1 -11 -7 -8 -7 0 C-7 8 1 11 6 6") }

private fun DrawScope.drawRail(colors: TourBoxIllustrationColors, right: Boolean) {
    drawPath(rail, colors.mountingPlate)
    drawPath(rail, colors.ink, style = outline)
    drawPath(railBevel, colors.fitting.copy(alpha = .35f), style = outline)
    // The stamps identify the rail. Only the adjacent face buttons send −/+.
    translate(222f, 84f) {
        if (right) drawPath(plus, colors.wordmark)
        else drawRoundRect(colors.wordmark, Offset(-15f, -5f), Size(30f, 10f), CornerRadius(2f))
    }
}

private fun DrawScope.drawJoyConBody(colors: TourBoxIllustrationColors, secondGeneration: Boolean, right: Boolean) {
    drawPath(shell, colors.shell)
    if (secondGeneration) {
        clipPath(shell) { drawJoyCon2Print(colors, right) }
        drawJoyCon2Rail(colors, right)
    } else {
        drawRail(colors, right)
    }
    drawPath(shell, colors.ink, style = Stroke(3.8f, join = StrokeJoin.Round))
}

internal fun DrawScope.drawJoyConShells(diagram: JoyCon, colors: TourBoxIllustrationColors, rotation: PadRotation) {
    if (diagram.hasLeft) drawJoyConBody(colors, diagram.secondGeneration, right = false)
    if (diagram.hasRight) {
        val edge = diagram.viewport().right
        scale(-1f, 1f, pivot = Offset(edge / 2f, 0f)) {
            drawJoyConBody(colors, diagram.secondGeneration, right = true)
        }
        if (diagram.secondGeneration) translate(edge - 146f, 495f) {
            drawSquareKey(colors.key, colors.ink, outline)
            rotate(-rotation.degrees.toFloat(), pivot = Offset.Zero) {
                drawPath(chatMark, colors.ink, style = outline)
            }
        }
    }
    for (key in diagram.keys) {
        when (key.id) {
            in 1..8 -> {
                drawCircle(colors.frame, 25f, key.center)
                drawCircle(colors.seam, 25f, key.center, style = Stroke(1.5f))
            }
            15, 25 -> {
                drawCircle(colors.inset, 51f, key.center)
                drawCircle(colors.ink, 51f, key.center, style = outline)
                drawCircle(colors.wheel, 44f, key.center)
                drawCircle(colors.ink, 44f, key.center, style = Stroke(2f))
            }
        }
    }
}

private fun DrawScope.drawSquareKey(fill: Color, border: Color, stroke: Stroke) {
    drawRoundRect(fill, Offset(-16f, -16f), Size(32f, 32f), CornerRadius(3f))
    drawRoundRect(border, Offset(-16f, -16f), Size(32f, 32f), CornerRadius(3f), style = stroke)
}

internal fun DrawScope.drawJoyConFace(
    id: Int, fill: Color, ink: Color, border: Color, accent: Boolean, rotation: PadRotation, secondGeneration: Boolean,
) {
    val stroke = if (accent) Stroke(4f) else outline
    when (id) {
        in 1..4 -> {
            drawCircle(fill, 21f, Offset.Zero)
            drawCircle(border, 21f, Offset.Zero, style = stroke)
            scale(1.5f, pivot = Offset.Zero) { drawFace(id, fill, ink, border, false) }
        }
        in 5..8 -> drawFace(id, fill, ink, border, accent, rotation, stroke)
        9, 10 -> scale(if (id == 9) 1f else -1f, 1f, pivot = Offset.Zero) {
            drawPath(shoulder, fill)
            drawPath(shoulder, border, style = stroke)
        }
        11, 12 -> {
            drawRoundRect(fill, Offset(-19f, -4f), Size(38f, 8f), CornerRadius(2f))
            drawRoundRect(border, Offset(-19f, -4f), Size(38f, 8f), CornerRadius(2f), style = stroke)
        }
        13 -> {
            drawRoundRect(fill, Offset(-15f, -5f), Size(30f, 10f), CornerRadius(2f))
            drawRoundRect(border, Offset(-15f, -5f), Size(30f, 10f), CornerRadius(2f), style = stroke)
        }
        14 -> {
            drawPath(plus, fill)
            drawPath(plus, border, style = stroke)
        }
        15, 25 -> {
            drawCircle(fill, 17f, Offset.Zero)
            drawCircle(if (accent) border else ink.copy(alpha = .45f), 17f, Offset.Zero, style = Stroke(2f))
        }
        16 -> scale(1.3f, pivot = Offset.Zero) { drawQ36ProFace(id, fill, ink, border, accent, rotation) }
        in 17..24 -> drawQ36ProFace(1, fill, ink, border, accent, rotation)
        26 -> {
            drawSquareKey(fill, border, stroke)
            drawCircle(ink, 9f, Offset.Zero, style = Stroke(2.4f))
        }
        in 27..30 -> {
            if (secondGeneration) {
                val origin = Offset(-5f, -50f)
                val cap = Size(10f, 100f)
                drawRoundRect(fill, origin, cap, CornerRadius(3f))
                drawRoundRect(border, origin, cap, CornerRadius(3f), style = stroke)
                return
            }
            val origin = Offset(-10f, -42f)
            val cap = Size(20f, 84f)
            val corner = CornerRadius(4f)
            drawRoundRect(fill, origin, cap, corner)
            drawRoundRect(border, origin, cap, corner, style = stroke)
            drawLine(ink.copy(alpha = .45f), Offset(-5f, -31f), Offset(5f, -31f), 3f, StrokeCap.Round)
        }
    }
}
