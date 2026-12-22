package com.knj.keyweave.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxDeviceIdentity
import com.knj.keyweave.tourbox.TourBoxControl.*

internal class TourBoxIllustrationColors(
    val shell: Color,
    val inset: Color = Color(0xFFE9E9E9),
    val key: Color = Color.White,
    val wheel: Color = Color(0xFFF4F4F4),
    val ink: Color = Color(0xFF626262),
    val rim: Color = Color(0xFFF1F1F1),
    val frame: Color = Color(0xFFEAEAEA),
    val mountingPlate: Color = frame,
    val plate: Color = Color(0xFFF6F6F6),
    val knobPlate: Color = Color(0xFFFAFAFA),
    val seam: Color = Color(0xFFD6D6D6),
    val fitting: Color = Color(0xFFC4C4C4),
    val wordmark: Color = Color(0xFFADADAD),
)

private val DarkTourBoxColors = TourBoxIllustrationColors(
    shell = Color(0xFF30363F),
    inset = Color(0xFF262B33),
    key = Color(0xFF424A56),
    wheel = Color(0xFF383F4A),
    ink = Color(0xFFABB6C6),
)

private val DarkPlusColors = TourBoxIllustrationColors(
    shell = Color(0xFF2D333C),
    inset = DarkTourBoxColors.inset,
    key = Color(0xFF4A5463),
    wheel = Color(0xFF404956),
    ink = Color(0xFFBBC6D5),
    rim = Color(0xFF39414D),
    frame = Color(0xFF242B34),
    mountingPlate = Color(0xFF404A58),
    plate = Color(0xFF343B46),
    knobPlate = Color(0xFF39424E),
    seam = Color(0xFF556170),
    fitting = Color(0xFF738094),
    wordmark = Color(0xFF98A5B7),
)

internal enum class TourBoxDiagramModel(val title: String, lightShell: Color) {
    ELITE("TourBox Elite", Color(0xFFF9F9F9)),
    ELITE_PLUS("TourBox Elite Plus", Color(0xFFFDFDFD)),
    NEO("TourBox NEO", Color(0xFFF9F9F9)),
    LITE("TourBox Lite", Color(0xFFFBFBFB));

    private val lightColors = TourBoxIllustrationColors(lightShell)

    fun illustrationColors(darkTheme: Boolean): TourBoxIllustrationColors = when {
        !darkTheme -> lightColors
        this == ELITE_PLUS -> DarkPlusColors
        else -> DarkTourBoxColors
    }

    val supportsHapticAdjustment: Boolean get() = this == ELITE || this == ELITE_PLUS

    companion object {
        fun detectedFromName(name: String?): TourBoxDiagramModel? =
            entries.firstOrNull { it.title == TourBoxDeviceIdentity.modelName(name) }
    }
}

internal val TourBoxControl.id: String get() = name.lowercase()

internal data class TourBoxControlGeometry(
    val id: String,
    val label: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val circular: Boolean,
)

internal fun TourBoxControl.geometry(
    x: Float, y: Float, width: Float, height: Float = width, circular: Boolean = false,
) = TourBoxControlGeometry(id, label(), x, y, width, height, circular)

// 1288 px front reference centered at (654, 656), scaled uniformly by .42 into the 360 x 320 viewport.
private val liteControls = listOf(
    TOP.geometry(123f, 46.5f, 85f, 36f),
    C1.geometry(236f, 80.5f, 28f, circular = true), C2.geometry(272f, 104.5f, 28f, circular = true),
    SCROLL_CLICK.geometry(74f, 74f, 25f, 52f), KNOB_CLICK.geometry(147.5f, 123.5f, 66.5f, circular = true),
    TOUR.geometry(101.4f, 199.2f, 32f, 32f), TALL.geometry(224.5f, 186.5f, 44.5f, 78f),
    SHORT.geometry(276.1f, 208.5f, 38f, 56f),
    SCROLL_UP.geometry(73f, 50f, 27f, 22f), SCROLL_DOWN.geometry(73f, 128f, 27f, 22f),
    KNOB_CW.geometry(214f, 139f, 23f, 25f), KNOB_CCW.geometry(124f, 139f, 23f, 25f),
)

internal fun tourBoxControlsFor(model: TourBoxDiagramModel): List<TourBoxControlGeometry> = when (model) {
    TourBoxDiagramModel.LITE -> liteControls
    TourBoxDiagramModel.ELITE_PLUS -> plusControls
    else -> tourBoxDiagramControls
}

internal fun tourBoxPath(data: String): Path = PathParser().parsePathString(data).toPath()

internal val liteShapedKeys by lazy {
    mapOf(
        TOUR.id to tourBoxPath("M112 200 Q114 198.7 115.5 201 C120 207.6 126.3 213.4 132.4 217 Q134 218 132.3 221.6 C128.8 229 122.8 231.4 116.3 230.4 C106.7 229.8 100.8 222.9 101.7 213.3 Q102.7 204.8 112 200 Z"),
        TALL.id to tourBoxPath("M241 187 C251 185.5 261 185.7 264 191.4 C269.3 202.6 269.1 234.8 268.2 250 C267.9 259 265.6 263.5 260 264 Q244 265.7 230 263.5 Q222.7 262.2 225.4 255.2 C232.7 239.8 231.2 221.4 232.2 203 Q232.5 189.3 241 187 Z"),
        SHORT.id to tourBoxPath("M285 209.3 C293.4 206.3 302 209.8 306.6 217.5 C313 227.7 314.4 242.2 313.3 253.4 Q313 262.1 306 263.7 Q293.4 266 281.7 263.3 Q276.2 262.8 276.2 257.4 L276.6 234.3 Q276.9 214.2 285 209.3 Z"),
    )
}

internal val liteShell by lazy { tourBoxPath("M112 12 C145 10.2 205 10.4 240 11.4 C283 12 315 32 328 74 C336 104 337 180 334.8 220 C332.9 263.6 310.7 292 276 302.5 C247 311 217 298.7 194 299.4 C167 299.4 144 309 118 309.5 C76 310.3 44 288 31.8 251 C21 222.2 22.3 167.5 24.8 120 C26 82 32.7 53 55 33.4 C73.3 17.2 89.7 13.2 112 12 Z") }
private val liteDeck by lazy { tourBoxPath("M102 33.5 C139 29 207 29.3 246 31.8 C282 34 305 51 312.5 80.5 C319 112 318.8 182 317 222 Q314.8 267.2 274 281.5 C246 291 218 279 193.5 280 C159.8 280.1 137 290.3 109 289 C73.8 286 53 269 45.8 240.3 C38 209 39 162.5 42.4 113 C45 69.6 59.5 38.3 102 33.5 Z") }
private val liteTourWell by lazy { tourBoxPath("M57.2 197 C76.7 194.8 101.6 177.8 120 181 C129.6 182.3 127.2 192.8 142 202.9 C148.9 207.6 153.9 211.6 150 225.1 C143.6 244.9 129 251.2 111 249.8 C89.4 248 62.8 240.1 51.2 230.1 C43.8 223.6 45.9 204.1 57.2 197 Z") }
private val liteTallWell by lazy { tourBoxPath("M219.4 249 C216.9 227.8 218.8 206.3 225.8 190.8 C234.3 171.5 247.4 164 260.2 167.7 C275.3 171.7 290.8 184.7 302 201.7 Q319.6 228.5 318 249.4 C318.1 267.8 300.5 273.7 276.5 273.5 C252.7 273.5 232.6 271.2 224.9 265.6 Q220.7 262.1 219.4 249 Z") }
private val liteScrollWell by lazy { tourBoxPath("M66 75 C65.5 62.9 73.4 54.6 85.5 54.3 C98.3 54 106.2 63.2 106.6 75.6 V124.6 C106.1 138.5 97.3 146.7 85.7 146.5 C73.4 146.5 66.2 137.3 66 126 Z") }
private val liteWells by lazy { listOf(liteScrollWell, liteTourWell, liteTallWell) }

internal fun DrawScope.drawLiteShell(colors: TourBoxIllustrationColors, wordmark: Path) {
    drawPath(liteShell, colors.inset)
    drawPath(liteShell, colors.ink, style = Stroke(2f))
    drawPath(liteDeck, colors.shell)
    for (path in liteWells) {
        drawPath(path, colors.inset)
    }
    drawRoundRect(colors.inset, Offset(115.3f, 36.7f), Size(107.5f, 49.3f), CornerRadius(24.6f))
    for (center in listOf(Offset(250f, 94.5f), Offset(286f, 118.5f))) {
        drawCircle(colors.inset, 18f, center)
    }
    drawCircle(colors.inset, 47.7f, Offset(180.8f, 156.7f))
    translate(56.5f, 202.5f) {
        scale(1f, 1.09f, pivot = Offset.Zero) {
            translate(-252f, -52f) {
                drawPath(wordmark, colors.ink, style = Stroke(1.6f, cap = StrokeCap.Round))
            }
        }
    }
    drawCircle(colors.ink, 2.5f, Offset(251.4f, 130.6f))
}

internal fun DrawScope.drawLiteKnob(center: Offset, radius: Float, ink: Color) {
    drawCircle(ink, radius * .64f, center, style = Stroke(1.6f))
    repeat(8) { index ->
        rotate(45f * index, center) {
            drawLine(ink, center - Offset(0f, radius - 1f), center - Offset(0f, radius - 4f), 2.4f, StrokeCap.Round)
        }
    }
}
