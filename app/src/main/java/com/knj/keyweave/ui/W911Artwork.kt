package com.knj.keyweave.ui

import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas

internal val w911Viewport = Rect(0f, 0f, 560f, 262f)

private data class W911KeySpec(
    val label: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val title: String = label,
)

private val w911KeySpecs = listOf(
    W911KeySpec("Esc", 140f, 25f, 51f, 51f),
    W911KeySpec("W", 194f, 25f, 50f, 51f),
    W911KeySpec("E", 248f, 25f, 50f, 51f),
    W911KeySpec("R", 302f, 25f, 50f, 51f),
    W911KeySpec("T", 356f, 25f, 50f, 51f),
    W911KeySpec("Del", 410f, 25f, 50f, 51f),
    W911KeySpec("Tab", 140f, 79f, 77f, 50f),
    W911KeySpec("A", 221f, 79f, 50f, 50f),
    W911KeySpec("S", 275f, 79f, 50f, 50f),
    W911KeySpec("D", 329f, 79f, 50f, 50f),
    W911KeySpec("Enter", 382f, 79f, 78f, 103f),
    W911KeySpec("Shift", 140f, 133f, 90f, 49f),
    W911KeySpec("Z", 234f, 133f, 50f, 49f),
    W911KeySpec("X", 288f, 133f, 50f, 49f),
    W911KeySpec("C", 342f, 133f, 50f, 49f),
    W911KeySpec("Ctrl", 140f, 186f, 64f, 50f),
    W911KeySpec("Alt", 208f, 186f, 64f, 50f),
    W911KeySpec("空格", 276f, 186f, 116f, 50f),
    W911KeySpec("•", 396f, 186f, 64f, 50f, title = "."),
    W911KeySpec("旋钮逆时针", 11f, 26f, 51f, 103f),
    W911KeySpec("旋钮顺时针", 62f, 26f, 51f, 103f),
    W911KeySpec("左侧小键（左）", 24f, 157f, 32f, 20f),
    W911KeySpec("左侧小键（右）", 68f, 157f, 32f, 20f),
    W911KeySpec("左侧小键（下）", 35f, 197f, 55f, 20f),
    W911KeySpec("摇杆上", 483f, 45f, 56f, 20f),
    W911KeySpec("摇杆下", 483f, 85f, 56f, 20f),
    W911KeySpec("摇杆左", 483f, 65f, 28f, 20f),
    W911KeySpec("摇杆右", 511f, 65f, 28f, 20f),
    W911KeySpec("滚轮向上", 500f, 157f, 22f, 28f),
    W911KeySpec("滚轮向下", 500f, 185f, 22f, 28f),
)

internal val w911Keys = w911KeySpecs.mapIndexed { index, spec ->
    val hit = Rect(spec.x, spec.y, spec.x + spec.width, spec.y + spec.height)
    PadKey(
        id = index + 1,
        label = spec.label,
        center = Offset(hit.center.x, hit.center.y),
        hit = hit,
        title = spec.title,
    )
}

internal fun DrawScope.drawW911Shell(colors: TourBoxIllustrationColors) = with(colors) {
    drawRoundRect(shell, Offset(2f, 3f), Size(556f, 256f), androidx.compose.ui.geometry.CornerRadius(33f))
    drawRoundRect(ink, Offset(2f, 3f), Size(556f, 256f), androidx.compose.ui.geometry.CornerRadius(33f), style = Stroke(2f))
    drawRoundRect(inset, Offset(121f, 3.5f), Size(357f, 255f), androidx.compose.ui.geometry.CornerRadius(13f), style = Stroke(1f))
    drawRoundRect(inset, Offset(136f, 21f), Size(328f, 219f), androidx.compose.ui.geometry.CornerRadius(5f))
    drawCircle(key, 50f, Offset(62f, 78f))
    drawCircle(ink, 50f, Offset(62f, 78f), style = Stroke(1.6f))
    drawCircle(inset, 42f, Offset(511f, 76f))
    drawCircle(key, 27f, Offset(511f, 76f))
    drawCircle(ink, 27f, Offset(511f, 76f), style = Stroke(1.6f))
    drawRoundRect(inset, Offset(498f, 156f), Size(25f, 59f), androidx.compose.ui.geometry.CornerRadius(4.5f))
    drawRoundRect(key, Offset(504f, 159.5f), Size(14f, 52f), androidx.compose.ui.geometry.CornerRadius(2f))
    drawRoundRect(ink, Offset(504f, 159.5f), Size(14f, 52f), androidx.compose.ui.geometry.CornerRadius(2f), style = Stroke(1.5f))
    repeat(8) { index -> drawLine(ink, Offset(506.5f, 164.5f + index * 6f), Offset(515.5f, 164.5f + index * 6f), 1.15f) }
    repeat(6) { index -> drawLine(inset, Offset(529f, 159f + index * 9.4f), Offset(556f, 159f + index * 9.4f), 1.6f) }
}

internal fun DrawScope.drawW911Face(
    key: PadKey,
    fill: Color,
    ink: Color,
    border: Color,
    accent: Boolean,
) {
    val hit = key.hit
    if (key.id in 20..21) {
        val centerX = if (key.id == 20) 25.5f else -25.5f
        val start = if (key.id == 20) 119f else -61f
        drawArc(border.copy(alpha = if (accent) 1f else .35f), start, 122f, false,
            Offset(centerX - 50f, -50f), Size(100f, 100f), style = Stroke(if (accent) 4f else 2f))
        return
    }
    if (key.id in 25..28) {
        if (accent) {
            val (centerX, centerY, start) = when (key.id) {
                25 -> Triple(0f, 21f, -123f)
                26 -> Triple(0f, -19f, 57f)
                27 -> Triple(14f, 1f, 147f)
                else -> Triple(-14f, 1f, -33f)
            }
            drawArc(border, start, 66f, false,
                Offset(centerX - 28.5f, centerY - 28.5f), Size(57f, 57f), style = Stroke(3.4f))
        }
        return
    }
    if (key.id in 29..30) {
        if (accent) {
            val y = if (key.id == 29) -7f else 7f
            drawLine(border, Offset(-4.5f, y), Offset(4.5f, y), 2f)
        }
        return
    }
    val corner = 3.5f
    val left = -hit.width / 2f
    val top = -hit.height / 2f
    if (key.id == 11) {
        val enter = Path().apply {
            moveTo(left + corner, top)
            lineTo(hit.width / 2f - corner, top)
            quadraticTo(hit.width / 2f, top, hit.width / 2f, top + corner)
            lineTo(hit.width / 2f, hit.height / 2f + hit.height / 2f)
            lineTo(left + 14f + corner, hit.height / 2f + hit.height / 2f)
            quadraticTo(left + 14f, hit.height / 2f + hit.height / 2f, left + 14f, hit.height / 2f + hit.height / 2f - corner)
            lineTo(left + 14f, hit.height / 2f - 1f + corner)
            quadraticTo(left + 14f, hit.height / 2f - 1f, left + 14f - corner, hit.height / 2f - 1f)
            lineTo(left + corner, hit.height / 2f - 1f)
            quadraticTo(left, hit.height / 2f - 1f, left, hit.height / 2f - 1f - corner)
            lineTo(left, top + corner)
            quadraticTo(left, top, left + corner, top)
            close()
        }
        drawPath(enter, fill)
        drawPath(enter, border, style = Stroke(if (accent) 2.8f else 1.5f))
    } else {
        drawRoundRect(fill, Offset(left, top), Size(hit.width, hit.height), androidx.compose.ui.geometry.CornerRadius(corner))
        drawRoundRect(border, Offset(left, top), Size(hit.width, hit.height), androidx.compose.ui.geometry.CornerRadius(corner), style = Stroke(if (accent) 2.8f else 1.5f))
    }
    val fontSize = if (key.label.length == 1) 19f else 13f
    drawIntoCanvas { canvas ->
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            setColor(android.graphics.Color.argb(
                (ink.alpha * 255).toInt(),
                (ink.red * 255).toInt(),
                (ink.green * 255).toInt(),
                (ink.blue * 255).toInt(),
            ))
            setTextAlign(Paint.Align.CENTER)
            setTextSize(fontSize)
            setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL))
        }
        val x = 0f
        val y = -(paint.ascent() + paint.descent()) / 2f
        if (key.id == 11) {
            "ENTER".forEachIndexed { index, character ->
                canvas.nativeCanvas.drawText(character.toString(), x, y + (index - 2f) * 13.5f, paint)
            }
        } else {
            canvas.nativeCanvas.drawText(key.label, x, y, paint)
        }
    }
}
