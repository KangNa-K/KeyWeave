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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate

// Slots follow the calibration order. The stick click has its own hit area between the four directions.
internal val q36ProKeys = listOf(
    PadKey(1, "摇杆上", Offset(97.5f, 77f)),
    PadKey(2, "摇杆下", Offset(97.5f, 163f), angle = 180f),
    PadKey(3, "摇杆左", Offset(54.5f, 120f), angle = -90f),
    PadKey(4, "摇杆右", Offset(140.5f, 120f), angle = 90f),
    PadKey(5, "A", Offset(316.5f, 163f)),
    PadKey(6, "B", Offset(359.5f, 120f)),
    PadKey(7, "X", Offset(273.5f, 120f)),
    PadKey(8, "Y", Offset(316.5f, 77f)),
    PadKey(9, "L", Offset(84f, 6f), Rect(16f, -35f, 112f, 54f)),
    PadKey(10, "R", Offset(330f, 6f), Rect(302f, -35f, 398f, 54f)),
    PadKey(11, "L2", Offset(132f, 6f), Rect(112f, -35f, 154f, 32f)),
    PadKey(12, "R2", Offset(282f, 6f), Rect(260f, -35f, 302f, 32f)),
    PadKey(13, "−", Offset(168f, 172f), Rect(148f, 158f, 188f, 186f)),
    PadKey(14, "+", Offset(246f, 172f), Rect(226f, 158f, 266f, 186f)),
    PadKey(15, "L3", Offset(97.5f, 120f)),
    PadKey(16, "Home", Offset(207f, 172f), Rect(192f, 157f, 222f, 187f)),
)

internal val q36Shoulder = tourBoxPath("M18 53 Q51 0 106 0 Q110 0 110 4 V11 Q56 11 24 57 Q18 57 18 53 Z")
internal val q36InnerShoulder = tourBoxPath("M114 11 V4 Q114 0 118 0 H146 Q150 0 150 4 V11 Z")
private val q36Outline = Stroke(1.45f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val mark = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val stickArrow = tourBoxPath("M-6 3 L0 -3 L6 3")
internal val leftStickClick = tourBoxPath("M-9 -6 V6 H-2 M2 -5 C9 -10 13 -1 5 0 C13 0 10 10 2 5")
private val home = tourBoxPath("M-8 0 L0 -7 L8 0 M-6 -1 V6 H-2 V2 H2 V6 H6 V-1")
internal val shanWanWordmark = tourBoxPath(
    "M-26 -5 H-31 Q-35 -5 -35 -2.5 T-31 0 Q-27 0 -27 2.5 T-31 5 H-36 " +
        "M-23 -5 V5 M-23 0 H-17 M-17 -5 V5 M-14 5 L-10 -5 L-6 5 M-12 1 H-8 " +
        "M-3 5 V-5 L4 5 V-5 M7 -5 L9.5 5 L13 -4 L16.5 5 L19 -5 " +
        "M20 5 L24 -5 L28 5 M22 1 H26 M31 5 V-5 L38 5 V-5",
)
private val modelMark = tourBoxPath(
    "M-21 -4 Q-25 -4 -25 0 T-21 4 Q-17 4 -17 0 T-21 -4 M-21 1 L-17 5 " +
        "M-14 -4 H-9 L-12 0 Q-8 -1 -9 2 Q-9 5 -14 4 M-1 -4 Q-6 -4 -6 2 A2.5 2.5 0 1 0 -6 1 " +
        "M5 4 V-4 H8 A2.5 2.5 0 0 1 8 1 H5 M14 4 V-1 M14 1 Q15 -1 17 -1 M22 -1 A2.5 2.5 0 1 0 22.1 -1",
)

internal fun DrawScope.drawShanWanShell(colors: TourBoxIllustrationColors) = with(colors) {
    drawRoundRect(rim, Offset(0f, 11f), Size(414f, 218f), CornerRadius(109f))
    drawRoundRect(ink, Offset(0f, 11f), Size(414f, 218f), CornerRadius(109f), style = Stroke(2f))
    drawRoundRect(shell, Offset(7f, 18f), Size(400f, 204f), CornerRadius(102f))
    drawRoundRect(plate, Offset(15f, 26f), Size(384f, 188f), CornerRadius(94f))
    drawRoundRect(seam, Offset(15f, 26f), Size(384f, 188f), CornerRadius(94f), style = Stroke(1f))
}

internal fun DrawScope.drawQ36ProShell(colors: TourBoxIllustrationColors) = with(colors) {
    drawShanWanShell(colors)
    for (x in listOf(96f, 318f)) {
        drawCircle(fitting, 4f, Offset(x, 35f))
        drawCircle(shell, 2f, Offset(x, 35f))
        drawCircle(fitting, 4f, Offset(x, 205f))
        drawCircle(shell, 2f, Offset(x, 205f))
    }
    drawRoundRect(frame, Offset(188f, 13f), Size(38f, 14f), CornerRadius(3f))
    drawRoundRect(fitting, Offset(194f, 16f), Size(26f, 6f), CornerRadius(3f))
    for (x in listOf(195f, 203f, 211f, 219f)) drawCircle(fitting, 1.8f, Offset(x, 42f))
    translate(207f, 74f) { drawPath(shanWanWordmark, wordmark, style = mark) }
    drawLine(wordmark, Offset(189f, 88f), Offset(225f, 88f), 1.2f)
    translate(207f, 100f) { drawPath(modelMark, wordmark, style = q36Outline) }
    drawCircle(mountingPlate, 72f, Offset(316.5f, 120f))
    drawCircle(seam, 72f, Offset(316.5f, 120f), style = Stroke(1f))
    for (key in q36ProKeys) {
        if (key.id in 5..8) {
            drawCircle(frame, 25f, key.center)
            drawCircle(seam, 25f, key.center, style = Stroke(1f))
            drawCircle(seam, 23f, key.center, style = Stroke(1.5f))
        }
    }
}

internal fun DrawScope.drawQ36ProStick(colors: TourBoxIllustrationColors) = with(colors) {
    drawCircle(frame, 50f, Offset.Zero)
    drawCircle(seam, 50f, Offset.Zero, style = Stroke(1f))
    drawCircle(wheel, 46f, Offset.Zero)
    drawCircle(ink, 46f, Offset.Zero, style = q36Outline)
    drawCircle(seam, 36f, Offset.Zero)
    drawCircle(fitting, 33f, Offset.Zero)
}

internal fun DrawScope.drawQ36ProFace(id: Int, fill: Color, ink: Color, border: Color, accent: Boolean, rotation: PadRotation) {
    val stroke = if (accent) Stroke(2.6f) else q36Outline
    when (id) {
        in 1..4 -> {
            if (accent) {
                drawCircle(fill, 13f, Offset.Zero)
                drawCircle(border, 13f, Offset.Zero, style = stroke)
            }
            drawPath(stickArrow, ink, style = mark)
        }
        13, 14 -> {
            drawRoundRect(fill, Offset(-16f, -8f), Size(32f, 16f), CornerRadius(8f))
            drawRoundRect(border, Offset(-16f, -8f), Size(32f, 16f), CornerRadius(8f), style = stroke)
            rotate(-rotation.degrees.toFloat(), pivot = Offset.Zero) {
                drawLine(ink, Offset(-7f, 0f), Offset(7f, 0f), 3f)
                if (id == 14) drawLine(ink, Offset(0f, -7f), Offset(0f, 7f), 3f)
            }
        }
        15 -> {
            drawCircle(fill, 26f, Offset.Zero)
            drawCircle(border, 26f, Offset.Zero, style = stroke)
            drawCircle(ink.copy(alpha = .35f), 21f, Offset.Zero, style = q36Outline)
            rotate(-rotation.degrees.toFloat(), pivot = Offset.Zero) { drawPath(leftStickClick, ink, style = mark) }
        }
        16 -> {
            drawCircle(fill, 15f, Offset.Zero)
            drawCircle(border, 15f, Offset.Zero, style = stroke)
            rotate(-rotation.degrees.toFloat(), pivot = Offset.Zero) { drawPath(home, ink, style = mark) }
        }
    }
}
