package com.knj.keyweave.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxControl.*

private val plusDpadCenter = Offset(186.7f, 238.8f)
private val plusDpadUp by lazy {
    tourBoxPath("M-7 -37.6 H7 Q11 -37.6 11 -33.6 V-19.2 Q11 -16.8 9.2 -15 L3.8 -9.6 Q0 -5.8 -3.8 -9.6 L-9.2 -15 Q-11 -16.8 -11 -19.2 V-33.6 Q-11 -37.6 -7 -37.6 Z")
}

private fun plusDpadFace(angle: Float) = Path().apply {
    addPath(plusDpadUp)
    transform(Matrix().apply { rotateZ(angle) })
    translate(plusDpadCenter)
}

// Front photo (1288 px square): subtract (259.7, 304), then scale uniformly by .465.
internal val plusShapedKeys by lazy {
    mapOf(
        SIDE.id to tourBoxPath("M16 75.5 L25.6 74.7 Q27.6 75 26.8 79.2 C23.7 94.8 23.7 118.8 21.8 129.9 Q21.4 133 18.4 133.3 L12 133.2 Q11.3 133.1 11.7 131.2 C14.2 111.8 14.7 93.7 14.2 78.7 Q14.1 76 16 75.5 Z"),
        TOUR.id to tourBoxPath("M146 165.2 C148.8 163.4 150.2 164 151.5 167 C154.2 173.6 158.9 179.5 164 183.7 C166.5 185.7 166 187.5 163.5 189.5 C159.1 193.3 153.5 195.1 148.5 194.2 C138.5 192.7 134.9 184 137.6 175.6 Q139.7 169.2 146 165.2 Z"),
        TALL.id to tourBoxPath("M259 186 Q265 184.3 275 185.4 Q282 186 283.9 193.6 C288.6 210.7 287.3 240.1 283.3 257.9 Q282.3 261.5 278.5 261.5 H248 C244.2 261.5 242.8 259.7 244.5 256.4 C250.9 243.8 251.1 230.5 251.1 212.2 Q250.4 189.2 259 186 Z"),
        SHORT.id to tourBoxPath("M296 229.6 Q296.2 208 310 207.4 Q324 205.5 328.7 219.6 C333.3 232.6 332.8 247.4 332 257.9 Q331.5 261.6 327 261.7 L300.5 261.7 Q296.2 261.6 296.1 256.5 Z"),
        DPAD_UP.id to plusDpadFace(0f),
        DPAD_DOWN.id to plusDpadFace(180f),
        DPAD_LEFT.id to plusDpadFace(-90f),
        DPAD_RIGHT.id to plusDpadFace(90f),
    )
}

private fun TourBoxControl.plusFaceGeometry() = plusShapedKeys.getValue(id).getBounds().let { face ->
    geometry(face.left, face.top, face.width, face.height)
}

internal val plusControls by lazy {
    listOf(
        SIDE.plusFaceGeometry(), TOP.geometry(128f, 52.4f, 83.6f, 31f),
        SHORT.plusFaceGeometry(), TALL.plusFaceGeometry(),
        C1.geometry(248.4f, 99.6f, 24.8f, circular = true), C2.geometry(285.7f, 99.6f, 24.8f, circular = true),
        DPAD_UP.plusFaceGeometry(), DPAD_DOWN.plusFaceGeometry(), DPAD_LEFT.plusFaceGeometry(), DPAD_RIGHT.plusFaceGeometry(),
        SCROLL_CLICK.geometry(76.4f, 76.2f, 22.7f, 62.9f), KNOB_CLICK.geometry(154f, 120.8f, 65.2f, circular = true),
        DIAL_CLICK.geometry(48f, 186.3f, 82.8f, circular = true), TOUR.plusFaceGeometry(),
        SCROLL_UP.geometry(74.2f, 48.2f, 27f, 22f), SCROLL_DOWN.geometry(74.2f, 143.5f, 27f, 22f),
        KNOB_CW.geometry(221f, 133f, 24f, 26f), KNOB_CCW.geometry(128.5f, 133f, 24f, 26f),
        DIAL_CW.geometry(132.2f, 208f, 15.5f, 27f), DIAL_CCW.geometry(30.7f, 208f, 15.8f, 27f),
    )
}

private val plusControlsById by lazy { plusControls.associateBy { it.id } }

private val plusScrollBracket by lazy {
    tourBoxPath(
        "M52 79 H73 L77 74 H101 L107 82 H112 V99 H131 V122 L136 127 V141 " +
            "Q136 152 124 152 V182.5 Q124 184.5 122 184.5 H56 Q52 184.5 52 180.5 Z",
    )
}

private val plusScrollRecess by lazy {
    tourBoxPath("M73 79 H101 Q111.5 79 111.5 94 V136 Q111.5 149 100 149 H92 C72 149 60.5 133 60.5 112 Q60.5 79 73 79 Z")
}

private val plusScrollCoupling by lazy {
    tourBoxPath("M131 81 H157 V94.5 H154 Q145 94.5 145 103 V121 L139 126 H132 Q129 126 129 123 V115 L126.5 112 V103 L129 100 V83 Z")
}

private val plusDpadPlate by lazy {
    tourBoxPath(
        "M128.5 157 Q128.5 153 133 153 H161 V177 H228 L238.5 204 V279 Q238.5 289 229 289 " +
            "L124 285.3 Q116 285 116 279 V267 L111 262 V188 H128.5 Z",
    )
}

private val plusDpadSocket by lazy {
    tourBoxPath(
        "M-8 -42 H8 Q15 -42 15 -35 V-19 L19 -15 H35 Q42 -15 42 -8 V8 Q42 15 35 15 " +
            "H19 L15 19 V35 Q15 42 8 42 H-8 Q-15 42 -15 35 V19 L-19 15 H-35 " +
            "Q-42 15 -42 8 V-8 Q-42 -15 -35 -15 H-19 L-15 -19 V-35 Q-15 -42 -8 -42 Z",
    )
}

private val plusDpadLinks by lazy {
    tourBoxPath(
        "M-10.5 -16 L-5 -10.5 L-10.5 -5 L-16 -10.5 Z M10.5 -16 L16 -10.5 L10.5 -5 L5 -10.5 Z " +
            "M10.5 16 L5 10.5 L10.5 5 L16 10.5 Z M-10.5 16 L-16 10.5 L-10.5 5 L-5 10.5 Z",
    )
}

private val plusKnobPlate by lazy {
    tourBoxPath(
        "M153 94.5 H230 Q238.5 94.5 238.5 103 V189 Q238.5 197 231 197 H205 " +
            "C194 197 185 191 176 188 L168 195 C154 207 130 200 130 180 " +
            "Q130 166 146 156 L150 153 V147 L145 142 V103 Q145 94.5 153 94.5 Z",
    )
}

private val plusRightPlate by lazy {
    tourBoxPath(
        "M238.5 115 Q238.5 99 254 99 H309 L318 106 H326 Q330 106 330 111 V137 " +
            "Q330 141 326 141 H319 L310 136.5 H265 L258 144 Q256 146 253 146 H244 Q238.5 146 238.5 141 Z",
    )
}

private val plusRightSupport by lazy {
    tourBoxPath("M235 123 H305 V136.5 L317 142 V167 L310 176 H238 V170 H251 V151 H235 Z")
}

private val plusKeyWell by lazy {
    tourBoxPath(
        "M238.5 186 Q238.5 176 248 176 H313 Q320 176 320 183 V204 " +
            "C331 209 335 221 335 240 V258 Q335 266 327 266 H311 Q306 266 306 271 " +
            "V277 Q306 283 299 283 H245 Q238.5 283 238.5 277 Z",
    )
}

private val plusScrewCenters = listOf(Offset(67.4f, 52.5f), Offset(307.8f, 52.7f), Offset(42.9f, 273.3f), Offset(319.8f, 278.2f))
private val plusMountingHoles = listOf(Offset(124f, 138.7f), Offset(251.7f, 163.3f))
private val plusRoundKeys = listOf(C1, C2)
private val plusPaddleKeys = listOf(TALL, SHORT)
private val plusWheels = listOf(DIAL_CLICK, KNOB_CLICK)
private val plusGuidePosts = listOf(Offset(165.5f, 119f), Offset(223.3f, 127.7f), Offset(217.2f, 187f), Offset(153.3f, 211.1f), Offset(153.4f, 271.9f), Offset(220.2f, 274.1f))
private val plusGuidePost by lazy {
    tourBoxPath("M-2.5 -5.8 H2.5 Q3.2 -5.8 3.6 -5.1 L6.1 -.7 Q6.5 0 6.1 .7 L3.6 5.1 Q3.2 5.8 2.5 5.8 H-2.5 Q-3.2 5.8 -3.6 5.1 L-6.1 .7 Q-6.5 0 -6.1 -.7 L-3.6 -5.1 Q-3.2 -5.8 -2.5 -5.8 Z")
}

private val plusFineStroke = Stroke(.85f, join = StrokeJoin.Round)

private fun DrawScope.drawPlusPlate(path: Path, fill: Color, seam: Color) {
    drawPath(path, fill)
    drawPath(path, seam, style = plusFineStroke)
}

private fun DrawScope.drawPlusButtonWell(control: TourBoxControl, color: Color, padding: Float) {
    val face = plusControlsById.getValue(control.id)
    val corner = faceCornerRadius(control, face, TourBoxDiagramModel.ELITE_PLUS) + padding
    drawRoundRect(color, Offset(face.x - padding, face.y - padding),
        Size(face.width + 2 * padding, face.height + 2 * padding), CornerRadius(corner))
}

private fun DrawScope.drawPlusScroll(colors: TourBoxIllustrationColors) {
    drawPlusPlate(plusScrollBracket, colors.plate, colors.seam)
    drawPlusPlate(plusScrollRecess, colors.mountingPlate, colors.seam)
    drawRoundRect(colors.seam, Offset(48.5f, 75f), Size(6f, 77f), CornerRadius(2f))
    drawRoundRect(colors.fitting, Offset(51.5f, 86f), Size(2.5f, 48f), CornerRadius(1f))
    drawRoundRect(colors.mountingPlate, Offset(68.5f, 159.5f), Size(38f, 18f), CornerRadius(5f))
    drawRoundRect(colors.seam, Offset(68.5f, 159.5f), Size(38f, 18f), CornerRadius(5f), style = plusFineStroke)

    drawPath(plusScrollCoupling, colors.seam)
    drawRoundRect(colors.fitting, Offset(130f, 94f), Size(9f, 25f), CornerRadius(2f))
    drawRoundRect(colors.fitting, Offset(64f, 103.5f), Size(68f, 8f), CornerRadius(2f))
    drawLine(colors.plate, Offset(65f, 106f), Offset(131f, 106f), 2f)
    drawRoundRect(colors.seam, Offset(64f, 98f), Size(10f, 19f), CornerRadius(3f))
    drawRoundRect(colors.seam, Offset(116f, 100.5f), Size(6f, 14f), CornerRadius(1.5f))
    drawLine(colors.plate, Offset(119f, 102f), Offset(119f, 113f), 1.5f)
    drawPlusButtonWell(SCROLL_CLICK, colors.seam, 2.2f)
    drawPlusButtonWell(TOP, colors.frame, 2.8f)
}

private fun DrawScope.drawPlusRightKeys(colors: TourBoxIllustrationColors) {
    drawPath(plusRightSupport, colors.rim)
    drawPlusPlate(plusKeyWell, colors.plate, colors.seam)
    drawPlusPlate(plusRightPlate, colors.mountingPlate, colors.seam)
    for (control in plusRoundKeys) {
        val center = plusControlsById.getValue(control.id).center
        drawRoundRect(colors.seam, center - Offset(3.5f, 20f), Size(7f, 8f), CornerRadius(1f))
        drawCircle(colors.plate, 17.5f, center)
        drawCircle(colors.seam, 17.5f, center, style = plusFineStroke)
        drawCircle(colors.frame, 14.3f, center)
        drawCircle(colors.seam, 14.3f, center, style = plusFineStroke)
    }
    drawCircle(colors.seam, 3.1f, Offset(249f, 136f))
    drawCircle(colors.seam, 3.1f, Offset(322.5f, 112f))
    val boss = Offset(278.8f, 152.6f)
    drawCircle(colors.mountingPlate, 12.6f, boss)
    drawCircle(colors.seam, 9.1f, boss, style = Stroke(1.3f))
    drawCircle(colors.seam, 2f, boss)
    for (control in plusPaddleKeys) {
        drawPath(plusShapedKeys.getValue(control.id), colors.seam, style = Stroke(5.4f, join = StrokeJoin.Round))
    }
}

private fun DrawScope.drawPlusCenter(colors: TourBoxIllustrationColors) {
    drawPlusPlate(plusDpadPlate, colors.plate, colors.seam)
    translate(plusDpadCenter.x, plusDpadCenter.y) {
        drawPlusPlate(plusDpadSocket, colors.mountingPlate, colors.seam)
        drawCircle(colors.fitting, 10f, Offset.Zero)
        drawPlusPlate(plusDpadLinks, colors.shell, colors.fitting)
        drawCircle(colors.plate, 4.5f, Offset.Zero)
        drawCircle(colors.seam, 4.5f, Offset.Zero, style = Stroke(1.1f))
    }
    drawPlusPlate(plusKnobPlate, colors.knobPlate, colors.seam)
    drawPath(plusShapedKeys.getValue(TOUR.id), colors.seam, style = Stroke(4.8f, join = StrokeJoin.Round))
    for (control in plusWheels) {
        val face = plusControlsById.getValue(control.id)
        val radius = face.width / 2f + 3.5f
        drawCircle(colors.frame, radius, face.center)
        drawCircle(colors.seam, radius, face.center, style = plusFineStroke)
    }
    for (center in plusGuidePosts) translate(center.x, center.y) {
        drawPlusPlate(plusGuidePost, colors.shell, colors.seam)
        drawCircle(colors.seam, 2f, Offset.Zero)
    }
}

internal fun DrawScope.drawPlusShell(shell: Path, colors: TourBoxIllustrationColors, wordmark: Path) {
    drawPath(shell, colors.shell)
    clipPath(shell) {
        drawPath(shell, colors.rim, style = Stroke(14f, join = StrokeJoin.Round))
    }
    drawPath(shell, colors.ink, style = Stroke(2f, join = StrokeJoin.Round))

    drawPlusScroll(colors)
    drawPlusRightKeys(colors)
    drawPlusCenter(colors)
    for (center in plusScrewCenters) {
        drawCircle(colors.frame, 8.2f, center)
        drawCircle(colors.fitting, 5.5f, center, style = Stroke(1.1f))
        drawCircle(colors.shell, 3.2f, center)
    }
    for (center in plusMountingHoles) {
        drawCircle(colors.plate, 11.3f, center)
        drawCircle(colors.seam, 8.5f, center)
        drawCircle(colors.shell, 3.5f, center)
    }
    translate(0f, 4.5f) {
        drawPath(wordmark, colors.wordmark, style = Stroke(1.45f, cap = StrokeCap.Round))
    }
}
