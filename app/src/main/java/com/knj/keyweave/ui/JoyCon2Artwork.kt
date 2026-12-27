package com.knj.keyweave.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp

private val rail by lazy {
    tourBoxPath(
        "M196 20 Q196 12 201 12 H225 Q231 12 231 18 V86 C231 100 218 107 218 121 " +
            "V210 C218 220 226 224 226 235 V403 C226 414 218 417 218 427 " +
            "V516 C218 530 231 535 231 552 V615 Q231 621 225 621 H201 Q196 621 196 616 Z",
    )
}

internal fun DrawScope.drawJoyCon2Rail(colors: TourBoxIllustrationColors, right: Boolean) {
    drawPath(rail, colors.mountingPlate)
    drawPath(rail, colors.ink, style = Stroke(3.2f, join = StrokeJoin.Round))
    repeat(4) { index ->
        drawRoundRect(colors.ink, Offset(208f, 284f + 20.5f * index), Size(8f, 8f), CornerRadius(1f))
    }
    drawLine(colors.fitting, Offset(205f, 84f), Offset(221f, 84f), 3f, StrokeCap.Round)
    if (right) drawLine(colors.fitting, Offset(213f, 76f), Offset(213f, 92f), 3f, StrokeCap.Round)
}

private val star by lazy {
    tourBoxPath(
        "M-12 -45 Q0 -61 12 -45 L23 -28 L43 -23 Q61 -19 49 -3 L35 13 L36 34 " +
            "Q36 53 18 46 L0 39 L-18 46 Q-36 53 -36 34 L-35 13 L-49 -3 " +
            "Q-61 -19 -43 -23 L-23 -28 Z",
    )
}

// Positions are measured in each shell's local coordinates, before the right shell is mirrored.
internal fun DrawScope.drawJoyCon2Print(colors: TourBoxIllustrationColors, right: Boolean) {
    val pale = colors.ink.copy(alpha = .075f)
    val mid = colors.ink.copy(alpha = .15f)
    val bold = colors.ink.copy(alpha = .235f)
    val fleck = colors.ink.copy(alpha = .34f)
    fun print(x: Float, y: Float, radius: Float, angle: Float, tint: Color) {
        withTransform({
            translate(x, y)
            rotate(angle, pivot = Offset.Zero)
            scale(radius / 53f, radius / 53f, pivot = Offset.Zero)
        }) { drawPath(star, tint) }
    }

    if (right) {
        print(151f, 68f, 32f, -16f, pale)
        print(65f, 77f, 43f, 14f, mid)
        print(219f, 91f, 54f, -12f, bold)
        print(135f, 122f, 10f, 8f, fleck)
        print(112f, 177f, 49f, 27f, bold)
        print(120f, 177f, 7f, -11f, colors.shell)
        print(22f, 247f, 56f, 12f, bold)
        print(172f, 230f, 50f, -25f, pale)
        print(190f, 240f, 10f, -24f, fleck)
        print(31f, 336f, 42f, 16f, pale)
        print(95f, 367f, 68f, 10f, bold)
        print(95f, 385f, 8f, -13f, colors.shell)
        print(76f, 404f, 6f, 17f, colors.shell)
        print(160f, 397f, 46f, 8f, pale)
        print(158f, 494f, 56f, 19f, bold)
        print(55f, 476f, 58f, -13f, pale)
        print(52f, 486f, 11f, 12f, fleck)
        print(153f, 565f, 32f, -5f, pale)
        print(68f, 559f, 42f, 23f, mid)
    } else {
        print(70f, 65f, 39f, -13f, mid)
        print(153f, 72f, 30f, 13f, pale)
        print(159f, 145f, 59f, 18f, bold)
        print(150f, 125f, 7f, -8f, colors.shell)
        print(47f, 150f, 11f, 21f, fleck)
        print(29f, 197f, 39f, -22f, pale)
        print(151f, 241f, 39f, -16f, pale)
        print(88f, 269f, 65f, -24f, bold)
        print(91f, 246f, 5f, 17f, colors.shell)
        print(72f, 265f, 8f, 6f, colors.shell)
        print(141f, 294f, 21f, 16f, mid)
        print(179f, 334f, 40f, 18f, pale)
        print(17f, 391f, 56f, 16f, bold)
        print(27f, 363f, 6f, 17f, colors.shell)
        print(190f, 387f, 11f, -13f, fleck)
        print(114f, 401f, 12f, 9f, mid)
        print(103f, 458f, 50f, -7f, bold)
        print(92f, 447f, 7f, 10f, colors.shell)
        print(182f, 453f, 31f, -15f, pale)
        print(23f, 485f, 35f, 21f, pale)
        print(151f, 571f, 33f, 13f, pale)
        print(72f, 564f, 35f, -18f, pale)
        drawKirby(colors)
    }
}

private val feet by lazy {
    tourBoxPath(
        "M72 525 C60 543 59 563 68 567 Q77 572 96 558 Z " +
            "M107 561 Q120 588 139 562 Z",
    )
}
private val raisedArm by lazy { tourBoxPath("M138 476 C151 459 165 474 162 497 Z") }
private val body by lazy {
    tourBoxPath(
        "M73 492 C65 469 80 460 98 471 C121 462 149 469 163 490 " +
            "C181 517 168 555 138 563 C110 571 81 561 71 537 Q62 514 73 492 Z",
    )
}
private val expression by lazy { tourBoxPath("M73 492 L77 497 M134 502 Q136 505 138 502 Q140 505 142 503") }

private fun DrawScope.drawKirby(colors: TourBoxIllustrationColors) {
    val ink = lerp(colors.shell, colors.ink, .78f)
    val edge = Stroke(2.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(feet, colors.fitting)
    drawPath(feet, ink, style = edge)
    drawPath(raisedArm, colors.plate)
    drawPath(raisedArm, ink, style = edge)
    drawPath(body, lerp(colors.shell, colors.ink, .095f))
    drawPath(body, ink, style = edge)
    drawPath(expression, ink, style = Stroke(2f, cap = StrokeCap.Round))
    fun eye(x: Float, y: Float, angle: Float) {
        translate(x, y) {
            rotate(angle, pivot = Offset.Zero) {
                drawOval(colors.ink, Offset(-4.3f, -11f), Size(8.6f, 22f))
                drawOval(colors.shell, Offset(-2.4f, -9f), Size(4.8f, 7f))
            }
        }
    }
    eye(128f, 488f, -8f)
    eye(145f, 489f, -14f)
    drawOval(colors.fitting, Offset(108f, 495f), Size(13f, 7f))
    drawOval(colors.fitting, Offset(151f, 499f), Size(11f, 6f))
}
