package com.knj.keyweave.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate

// Front reference fitted to the same 414 × 218 shell as the other compact pads.
internal enum class Q37ProLayout(
    val dpadCenter: Offset,
    val leftStickCenter: Offset,
    val rightStickCenter: Offset,
) {
    STANDARD(Offset(86f, 91f), Offset(147f, 160f), Offset(266f, 160f)),
    LEFT_STICK_TOP(Offset(147f, 151f), Offset(86f, 84f), Offset(266f, 151f)),
}

internal val q37DpadCenter = Q37ProLayout.STANDARD.dpadCenter

internal val q37ProKeys = listOf(
    PadKey(1, "上", Offset(86f, 65f), Rect(73f, 50f, 99f, 78f)),
    PadKey(2, "下", Offset(86f, 117f), Rect(73f, 104f, 99f, 132f), 180f),
    PadKey(3, "左", Offset(60f, 91f), Rect(45f, 78f, 73f, 104f), -90f),
    PadKey(4, "右", Offset(112f, 91f), Rect(99f, 78f, 127f, 104f), 90f),
    PadKey(5, "A", Offset(325f, 122f), Rect(309f, 106f, 341f, 138f)),
    PadKey(6, "B", Offset(356f, 91f), Rect(340f, 75f, 372f, 107f)),
    PadKey(7, "X", Offset(294f, 91f), Rect(278f, 75f, 310f, 107f)),
    PadKey(8, "Y", Offset(325f, 60f), Rect(309f, 44f, 341f, 76f)),
    PadKey(9, "L", Offset(84f, 6f), Rect(16f, -35f, 112f, 40f)),
    PadKey(10, "R", Offset(330f, 6f), Rect(302f, -35f, 398f, 40f)),
    PadKey(11, "L2", Offset(132f, 6f), Rect(112f, -35f, 154f, 32f)),
    PadKey(12, "R2", Offset(282f, 6f), Rect(260f, -35f, 302f, 32f)),
    PadKey(13, "−", Offset(174f, 73f), Rect(157f, 62f, 190f, 84f)),
    PadKey(14, "+", Offset(240f, 73f), Rect(224f, 62f, 257f, 84f)),
    PadKey(15, "L3", Q37ProLayout.STANDARD.leftStickCenter, Rect(134f, 147f, 160f, 173f), title = "L3 左摇杆按压"),
    PadKey(16, "下方功能键", Offset(207f, 106f), Rect(194f, 94f, 220f, 118f)),
    PadKey(17, "左摇杆上", Offset(147f, 135f), Rect(134f, 124f, 160f, 147f)),
    PadKey(18, "左摇杆下", Offset(147f, 185f), Rect(134f, 173f, 160f, 196f), 180f),
    PadKey(19, "左摇杆左", Offset(122f, 160f), Rect(111f, 147f, 134f, 173f), -90f),
    PadKey(20, "左摇杆右", Offset(172f, 160f), Rect(160f, 147f, 183f, 173f), 90f),
    PadKey(21, "右摇杆上", Offset(266f, 135f), Rect(253f, 124f, 279f, 147f)),
    PadKey(22, "右摇杆下", Offset(266f, 185f), Rect(253f, 173f, 279f, 196f), 180f),
    PadKey(23, "右摇杆左", Offset(241f, 160f), Rect(230f, 147f, 253f, 173f), -90f),
    PadKey(24, "右摇杆右", Offset(291f, 160f), Rect(279f, 147f, 302f, 173f), 90f),
    PadKey(25, "R3", Q37ProLayout.STANDARD.rightStickCenter, Rect(253f, 147f, 279f, 173f), title = "R3 右摇杆按压"),
    PadKey(26, "上方功能键", Offset(207f, 73f), Rect(194f, 60f, 220f, 86f)),
)

internal fun q37ProKeysFor(layout: Q37ProLayout): List<PadKey> {
    if (layout == Q37ProLayout.STANDARD) return q37ProKeys

    val dpadOffset = layout.dpadCenter - Q37ProLayout.STANDARD.dpadCenter
    val leftStickOffset = layout.leftStickCenter - Q37ProLayout.STANDARD.leftStickCenter
    val rightStickOffset = layout.rightStickCenter - Q37ProLayout.STANDARD.rightStickCenter
    return q37ProKeys.map { key ->
        val offset = when (key.id) {
            in 1..4 -> dpadOffset
            15, in 17..20 -> leftStickOffset
            in 21..25 -> rightStickOffset
            5 -> Offset(2f, -8f)
            6 -> Offset(3f, -8f)
            7 -> Offset(1f, -8f)
            8 -> Offset(2f, -8f)
            else -> Offset.Zero
        }
        if (offset == Offset.Zero) key else PadKey(
            id = key.id,
            label = key.label,
            center = key.center + offset,
            hit = Rect(
                key.hit.left + offset.x, key.hit.top + offset.y,
                key.hit.right + offset.x, key.hit.bottom + offset.y,
            ),
            angle = key.angle,
            title = key.title,
        )
    }
}

private val outline = Stroke(1.45f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val cross by lazy {
    tourBoxPath(
        "M-10 -41 H10 Q13 -41 13 -38 V-16 Q13 -13 16 -13 H38 Q41 -13 41 -10 " +
            "V10 Q41 13 38 13 H16 Q13 13 13 16 V38 Q13 41 10 41 H-10 Q-13 41 -13 38 " +
            "V16 Q-13 13 -16 13 H-38 Q-41 13 -41 10 V-10 Q-41 -13 -38 -13 H-16 Q-13 -13 -13 -16 V-38 Q-13 -41 -10 -41 Z",
    )
}
private val rightStickClick by lazy {
    tourBoxPath(
        "M-9 6 V-6 H-5 C2 -6 2 0 -5 0 H-9 M-5 0 L0 6 " +
            "M3 -5 C10 -10 14 -1 6 0 C14 0 11 10 3 5",
    )
}

internal fun DrawScope.drawQ37ProShell(colors: TourBoxIllustrationColors, layout: Q37ProLayout) = with(colors) {
    drawShanWanShell(colors)
    translate(207f, 38f) {
        scale(.8f, pivot = Offset.Zero) { drawPath(shanWanWordmark, wordmark, style = outline) }
    }
    for (stick in listOf(layout.leftStickCenter, layout.rightStickCenter)) {
        drawCircle(frame, 35f, stick)
        drawCircle(seam, 35f, stick, style = outline)
        drawCircle(wheel, 31.5f, stick)
        drawCircle(ink, 31.5f, stick, style = outline)
        drawCircle(key, 27.5f, stick)
        drawCircle(seam, 27.5f, stick, style = Stroke(.9f))
    }
    for (button in q37ProKeysFor(layout)) {
        if (button.id !in 5..8) continue
        drawCircle(frame, 17.5f, button.center)
        drawCircle(seam, 17.5f, button.center, style = Stroke(.9f))
    }
}

internal fun DrawScope.drawQ37ProDpad(colors: TourBoxIllustrationColors) {
    drawPath(cross, colors.seam, style = Stroke(6f, join = StrokeJoin.Round))
    drawPath(cross, colors.key)
    drawPath(cross, colors.ink, style = outline)
}

internal fun DrawScope.drawQ37ProFace(
    id: Int,
    fill: Color,
    ink: Color,
    border: Color,
    accent: Boolean,
    rotation: PadRotation,
) {
    val stroke = if (accent) Stroke(2.6f) else outline
    when (id) {
        in 1..8 -> scale(.7f, pivot = Offset.Zero) { drawFace(id, fill, ink, border, accent, rotation) }
        13, 14 -> scale(.8f, pivot = Offset.Zero) { drawQ36ProFace(id, fill, ink, border, accent, rotation) }
        15, 25 -> {
            drawCircle(fill, 12f, Offset.Zero)
            drawCircle(if (accent) border else ink.copy(alpha = .35f), 12f, Offset.Zero, style = stroke)
            scale(.65f, pivot = Offset.Zero) {
                rotate(-rotation.degrees.toFloat(), pivot = Offset.Zero) {
                    drawPath(if (id == 15) leftStickClick else rightStickClick, ink, style = Stroke(2f, cap = StrokeCap.Round))
                }
            }
        }
        in 17..24 -> scale(.7f, pivot = Offset.Zero) { drawQ36ProFace(1, fill, ink, border, accent, rotation) }
        16, 26 -> {
            val radius = if (id == 16) 8f else 12f
            drawCircle(fill, radius, Offset.Zero)
            drawCircle(border, radius, Offset.Zero, style = stroke)
        }
    }
}
