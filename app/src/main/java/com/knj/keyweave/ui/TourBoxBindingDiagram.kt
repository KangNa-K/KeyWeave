package com.knj.keyweave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxControl.*
import kotlin.math.abs

private val tourBoxWheelNames = mapOf(
    SCROLL_CLICK to "Scroll",
    KNOB_CLICK to "Knob",
    DIAL_CLICK to "Dial",
)
private val leftControls = listOf(SIDE, SCROLL_CLICK, KNOB_CLICK, TOUR, DIAL_CLICK)
private val rightControls = listOf(TOP, C1, C2, TALL, SHORT)
private val directionTitles = mapOf(DPAD_UP to "↑ 上", DPAD_DOWN to "↓ 下", DPAD_LEFT to "← 左", DPAD_RIGHT to "→ 右")

private data class TourBoxBindingLabel(
    val control: TourBoxControl,
    val title: String,
    val anchor: Offset,
    val actions: List<BindingPreview>,
    val selected: Boolean,
    val pairedDirections: Boolean = false,
    val activeDirection: TourBoxControl? = null,
    val missingDirection: TourBoxControl? = null,
    val anchors: List<Offset> = listOf(anchor),
    val combination: Boolean = false,
) {
    val key: String get() = if (pairedDirections) "turn:${control.id}" else control.id
    val revealGroup: Int get() = when (control.landing) {
        TourBoxLanding.KNOB, TourBoxLanding.DIAL, TourBoxLanding.SCROLL -> 0
        TourBoxLanding.CENTER, TourBoxLanding.PAIR -> 1
        else -> 2
    }
}

internal class LeaderTrace {
    private val measure = PathMeasure()
    private val segment = Path()

    fun trace(path: Path, progress: Float): Path {
        measure.setPath(path, false)
        segment.reset()
        measure.getSegment(0f, measure.length * progress, segment, true)
        return segment
    }
}

@Composable
internal fun TourBoxBindingDiagram(
    model: TourBoxDiagramModel,
    actions: Map<TourBoxControl, BindingPreview>,
    selected: TourBoxControl?,
    onlyEmpty: Boolean,
    enabled: Boolean,
    pressedControls: Set<TourBoxControl> = emptySet(),
    additionalSelection: TourBoxControl? = null,
    combinationMode: Boolean = false,
    combinationSummary: BindingPreview? = null,
    onChoose: (TourBoxControl) -> Unit,
    onChooseRotary: (TourBoxControl) -> Unit,
    intro: TourBoxLaunchIntro? = null,
    viewportHeight: Dp = Dp.Infinity,
    usageCounts: Map<TourBoxControl, Long>? = null,
    heatLevels: Map<TourBoxControl, Float> = emptyMap(),
    heroControls: Set<TourBoxControl> = emptySet(),
) {
    val geometry = remember(model) { tourBoxControlsFor(model).associateBy { it.id } }
    val heatMode = usageCounts != null || heatLevels.isNotEmpty()
    val showCombination = combinationMode && !heatMode
    val dimBoundControls = onlyEmpty && !heatMode
    val emptyControls = if (dimBoundControls) {
        TourBoxControl.entries.filterTo(mutableSetOf()) { it.id in geometry && it !in actions }
    } else emptySet()
    fun buttonLabel(control: TourBoxControl): TourBoxBindingLabel? {
        val key = geometry[control.id] ?: return null
        val title = directionTitles[control] ?: tourBoxWheelNames[control]?.let { "$it · 按下" }
            ?: control.label()
        val anchorHeight = when (control) {
            SIDE -> .30f
            KNOB_CLICK, DIAL_CLICK -> .38f
            else -> .5f
        }
        return TourBoxBindingLabel(
            control, title, Offset(key.x + key.width / 2f, key.y + key.height * anchorHeight),
            listOfNotNull(actions[control]), selected == control || control in pressedControls,
        )
    }

    val normalLeft = buildList {
        for (control in leftControls) {
            val press = buttonLabel(control) ?: continue
            add(press)
            val wheelName = tourBoxWheelNames[control] ?: continue
            val directions = wheelControls.getValue(control).filter { it.id in geometry }
            if (directions.isEmpty()) continue
            val activeDirection = directions.firstOrNull { it in pressedControls } ?: selected?.takeIf { it in directions }
            val face = geometry.getValue(control.id)
            val turn = if (control == SCROLL_CLICK) "滚动" else "转动"
            val anchor = when (control) {
                SCROLL_CLICK -> Offset(face.x + face.width / 2f, face.y + face.height * .82f)
                KNOB_CLICK -> Offset(face.x - 6.5f, face.y + face.height / 2f + 3.5f)
                else -> Offset(face.x - 7f, face.y + face.height / 2f + 6.5f)
            }
            add(TourBoxBindingLabel(
                control, "$wheelName · $turn", anchor,
                directions.mapNotNull(actions::get), selected = activeDirection != null,
                pairedDirections = true, activeDirection = activeDirection,
                missingDirection = directions.singleOrNull { it in emptyControls },
            ))
        }
    }
    val normalRight = rightControls.mapNotNull(::buttonLabel)
    val normalDirections = directionTitles.keys.mapNotNull(::buttonLabel)
    val combinationLabel = if (showCombination && selected != null && additionalSelection != null) {
        val prefix = geometry[additionalSelection.id]
        val trigger = geometry[selected.id]
        if (prefix != null && trigger != null) TourBoxBindingLabel(
            selected,
            "${additionalSelection.label()} → ${selected.label()}",
            Offset((prefix.x + prefix.width / 2f + trigger.x + trigger.width / 2f) / 2f,
                (prefix.y + prefix.height / 2f + trigger.y + trigger.height / 2f) / 2f),
            listOfNotNull(combinationSummary),
            selected = true,
            anchors = listOf(
                Offset(prefix.x + prefix.width / 2f, prefix.y + prefix.height / 2f),
                Offset(trigger.x + trigger.width / 2f, trigger.y + trigger.height / 2f),
            ),
            combination = true,
        ) else null
    } else null
    val left = if (showCombination) listOfNotNull(combinationLabel) else normalLeft
    val right = if (showCombination) emptyList() else normalRight
    val directions = if (showCombination) emptyList() else normalDirections
    val directionAnchor = directions.takeIf { it.isNotEmpty() }?.let { group ->
        Offset(group.map { it.anchor.x }.average().toFloat(), group.maxOf { it.anchor.y })
    }

    val colors = MaterialTheme.colorScheme
    val leaders = rememberDiagramLeaders(selected != null || pressedControls.isNotEmpty())
    val density = LocalDensity.current
    val fontScale = density.fontScale.coerceAtLeast(1f)
    val rows = maxOf(left.size, right.size + directions.size)
    val slotHeight = when {
        showCombination -> 80.dp * fontScale
        rows == 0 || viewportHeight == Dp.Infinity -> 60.dp * fontScale
        else -> with(density) {
            // Use whole pixels so the last row and its leader stay aligned after rounding.
            val rowPixels = viewportHeight.roundToPx() / rows
            rowPixels.coerceIn((48.dp * fontScale).roundToPx(), (60.dp * fontScale).roundToPx()).toDp()
        }
    }
    val labelContent: @Composable (TourBoxBindingLabel, Int) -> Unit = { label, group ->
        val reveal = if (intro == null) Modifier else Modifier.graphicsLayer { alpha = intro.frame.labelAlpha(group) }
        when {
            usageCounts == null -> TourBoxBindingLabelRow(label, slotHeight, dimBoundControls, enabled, reveal) {
                if (!label.combination) {
                    if (label.pairedDirections) onChooseRotary(label.control) else onChoose(label.control)
                }
            }
            label.pairedDirections -> {
                val rotations = wheelControls.getValue(label.control).filter { it.id in geometry }
                Row(reveal.testTag("tourBoxLabel:${label.key}")) {
                    for (direction in rotations) {
                        UsageHeatLabelRow(
                            title = "${direction.directionSymbol()} ${tourBoxWheelNames.getValue(label.control)}",
                            count = usageCounts[direction] ?: 0L,
                            selected = selected == direction || direction in pressedControls,
                            height = slotHeight,
                            enabled = enabled,
                            modifier = Modifier.weight(1f).testTag("tourBoxLabel:${direction.id}"),
                            onClick = { onChoose(direction) },
                        )
                    }
                }
            }
            else -> UsageHeatLabelRow(
                title = label.title,
                count = usageCounts[label.control] ?: 0L,
                selected = label.selected,
                height = slotHeight,
                enabled = enabled,
                modifier = reveal.testTag("tourBoxLabel:${label.key}"),
                onClick = { onChoose(label.control) },
            )
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth().testTag("tourBoxBindingDiagram")) {
        val availableWidth = if (constraints.hasBoundedWidth) maxWidth else 988.dp * fontScale
        val gap = ((availableWidth - 640.dp) * .1f + 16.dp).coerceIn(16.dp, 32.dp)
        val labelWidth = (availableWidth * .24f).coerceIn(136.dp * fontScale, 220.dp * fontScale)
        val maxImageWidth = (viewportHeight * (tourBoxViewportWidth / tourBoxViewportHeight)).coerceIn(500.dp, 600.dp)
        val imageWidth = (availableWidth - labelWidth * 2 - gap * 2).coerceAtMost(maxImageWidth)

        if (imageWidth < 180.dp) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                val fitWidth = (viewportHeight * (tourBoxViewportWidth / tourBoxViewportHeight))
                    .coerceIn(216.dp, 360.dp)
                TourBoxDeviceImage(model, selected, enabled,
                    Modifier.widthIn(max = fitWidth).testTag("tourBoxDiagramDevice"),
                    pressedControls, additionalSelection, intro,
                    onChooseControl = onChoose, highlightedControls = emptyControls, heatLevels = heatLevels,
                    heatMode = heatMode, heroControls = heroControls)
                val labels = left + right + directions
                labels.forEachIndexed { index, label -> labelContent(label, index * 3 / labels.size) }
            }
        } else {
            val imageHeight = imageWidth * (tourBoxViewportHeight / tourBoxViewportWidth)
            val leftHeight = slotHeight * left.size
            val rightHeight = slotHeight * (right.size + directions.size)
            val height = maxOf(imageHeight, leftHeight, rightHeight)
            val width = imageWidth + (labelWidth + gap) * 2
            val trace = if (intro == null) null else remember { LeaderTrace() }
            Box(Modifier.align(Alignment.Center).width(width).height(height).drawWithContent {
                drawContent()
                val frame = intro?.frame
                if (frame != null && frame.directionProgress == 0f) return@drawWithContent
                val imageLeft = (labelWidth + gap).toPx()
                val imageTop = (size.height - imageHeight.toPx()) / 2f
                val imageRight = imageLeft + imageWidth.toPx()
                val step = slotHeight.toPx()

                fun imagePoint(anchor: Offset) = Offset(
                    imageLeft + anchor.x / tourBoxViewportWidth * imageWidth.toPx(),
                    imageTop + anchor.y / tourBoxViewportHeight * imageHeight.toPx(),
                )

                fun drawLeader(path: Path, anchor: Offset?, highlight: Boolean, dimmed: Boolean, progress: Float = 1f) {
                    if (progress <= 0f) return
                    val visible = if (trace != null && progress < 1f) trace.trace(path, progress) else path
                    val endpoint = anchor.takeIf { highlight || progress >= 1f }
                    leaders.draw(this, visible, endpoint, highlight, dimmed)
                }

                fun drawColumn(column: List<TourBoxBindingLabel>, onLeft: Boolean, highlight: Boolean) {
                    val columnHeight = if (onLeft) leftHeight else rightHeight
                    val top = (size.height - columnHeight.toPx()) / 2f
                    val edge = if (onLeft) imageLeft else imageRight
                    val labelEdge = edge + gap.toPx() * if (onLeft) -1f else 1f
                    val bendX = (labelEdge + edge) / 2f
                    column.forEachIndexed { row, label ->
                        if (label.selected == highlight) {
                            val y = top + step * (row + .5f)
                            val anchors = label.anchors.map(::imagePoint)
                            if (anchors.size == 1) {
                                val anchor = anchors.single()
                                val track = (row + 1f) / (column.size + 1f)
                                val bend = edge + (labelEdge - edge) * (.18f + .58f * (1f - abs(track * 2f - 1f)))
                                val path = Path().apply {
                                    moveTo(anchor.x, anchor.y)
                                    val routeY = when (label.control) {
                                        TOP -> anchor.y - imageHeight.toPx() * .085f
                                        C1 -> anchor.y - imageHeight.toPx() * .067f
                                        TALL -> anchor.y - imageHeight.toPx() * .075f
                                        else -> anchor.y
                                    }
                                    if (routeY != anchor.y) lineTo(anchor.x, routeY)
                                    lineTo(bend, routeY)
                                    lineTo(bend + (labelEdge - edge) * .12f, y)
                                    lineTo(labelEdge, y)
                                }
                                val dimmed = dimBoundControls && label.actions.isNotEmpty() && label.missingDirection == null
                                drawLeader(path, anchor, highlight, dimmed,
                                    frame?.leaderProgress(label.revealGroup) ?: 1f)
                            } else {
                                val branches = anchors.sortedWith(compareBy<Offset> { it.y }.thenBy { if (onLeft) it.x else -it.x })
                                val branchSpacing = 10.dp.toPx()
                                var branchY = Float.NEGATIVE_INFINITY
                                val path = Path().apply {
                                    branches.forEach { anchor ->
                                        branchY = maxOf(anchor.y, branchY + branchSpacing)
                                        moveTo(anchor.x, anchor.y)
                                        lineTo(anchor.x, branchY)
                                        lineTo(bendX, branchY)
                                    }
                                    moveTo(bendX, minOf(y, branches.first().y))
                                    lineTo(bendX, maxOf(y, branchY))
                                    moveTo(bendX, y)
                                    lineTo(labelEdge, y)
                                }
                                drawLeader(path, Offset(bendX, y), highlight, dimBoundControls && label.actions.isNotEmpty())
                                if (highlight) anchors.forEach { drawCircle(colors.primary, 2.75.dp.toPx(), it) }
                            }
                        }
                    }
                }

                fun drawDirections(point: Offset, highlight: Boolean) {
                    val anchor = imagePoint(point)
                    val firstY = (size.height - rightHeight.toPx()) / 2f + step * (right.size + .5f)
                    val lastY = firstY + step * directions.lastIndex
                    val outsideY = imageTop + imageHeight.toPx()
                    val labelEdge = imageRight + gap.toPx()
                    val bendX = labelEdge - 4.dp.toPx()
                    val junctionY = outsideY.coerceIn(firstY, lastY)
                    val progress = frame?.directionProgress ?: 1f
                    val spread = ((progress - .5f) / .4f).coerceIn(0f, 1f)
                    val top = junctionY + (firstY - junctionY) * spread
                    val bottom = junctionY + (lastY - junctionY) * spread
                    if (!highlight) {
                        val path = Path().apply {
                            moveTo(anchor.x, anchor.y)
                            lineTo(anchor.x, outsideY)
                            lineTo(bendX, outsideY)
                            lineTo(bendX, junctionY)
                            if (spread > 0f) {
                                moveTo(bendX, top)
                                lineTo(bendX, bottom)
                            }
                        }
                        drawLeader(path, anchor, false, dimBoundControls && directions.all { it.actions.isNotEmpty() }, progress * 2f)
                    }
                    directions.forEachIndexed { row, label ->
                        if (label.selected == highlight) {
                            val y = firstY + step * row
                            val reach = if (y < junctionY) junctionY - firstY else lastY - junctionY
                            val distance = if (reach > 0f) abs(y - junctionY) / reach else 0f
                            val branch = ((progress - (.5f + .4f * distance)) * 10f).coerceIn(0f, 1f)
                            if (branch == 0f) return@forEachIndexed
                            val path = Path().apply {
                                if (highlight) {
                                    moveTo(anchor.x, anchor.y)
                                    lineTo(anchor.x, outsideY)
                                    lineTo(bendX, outsideY)
                                    lineTo(bendX, y)
                                } else {
                                    moveTo(bendX, y)
                                }
                                lineTo(labelEdge, y)
                            }
                            drawLeader(path, anchor.takeIf { highlight }, highlight,
                                dimBoundControls && label.actions.isNotEmpty(), branch)
                        }
                    }
                }

                for (highlight in listOf(false, true)) {
                    drawColumn(left, onLeft = true, highlight = highlight)
                    drawColumn(right, onLeft = false, highlight = highlight)
                    if (directionAnchor != null) drawDirections(directionAnchor, highlight)
                }
            }) {
                Box(Modifier.align(AbsoluteAlignment.CenterLeft).absolutePadding(left = labelWidth + gap).width(imageWidth)) {
                    TourBoxDeviceImage(model, selected, enabled,
                        Modifier.testTag("tourBoxDiagramDevice"),
                        pressedControls, additionalSelection, intro,
                        onChooseControl = onChoose, highlightedControls = emptyControls, heatLevels = heatLevels,
                        heatMode = heatMode, heroControls = heroControls)
                }
                Column(Modifier.align(AbsoluteAlignment.CenterLeft).width(labelWidth)) {
                    left.forEach { labelContent(it, it.revealGroup) }
                }
                Column(Modifier.align(AbsoluteAlignment.CenterRight).width(labelWidth)) {
                    right.forEach { labelContent(it, it.revealGroup) }
                    directions.forEach { labelContent(it, it.revealGroup) }
                }
            }
        }
    }
}

@Composable
private fun TourBoxBindingLabelRow(
    label: TourBoxBindingLabel,
    height: Dp,
    onlyEmpty: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val name = if (label.control in directionTitles && !label.combination) label.control.label() else label.title
    val actions = label.actions.joinToString("，") { preview ->
        val direction = if (label.pairedDirections) preview.first.rule.trigger.control.label() + " " else ""
        direction + preview.description
    }
    BindingDiagramLabelRow(
        title = label.title, name = name, actionSummary = actions, selected = label.selected,
        height = height, enabled = enabled, modifier = modifier.testTag("tourBoxLabel:${label.key}"),
        onlyEmpty = onlyEmpty && label.missingDirection == null, combination = label.combination, onClick = onClick,
    ) { actionColor ->
        val colors = MaterialTheme.colorScheme
        @Composable
        fun Binding(preview: BindingPreview) {
            val direction = if (label.pairedDirections) {
                (preview.first.rule.trigger.control as? InputControl.TourBox)?.knownControl()
            } else null
            val accent = if (label.pairedDirections) direction != null && direction == label.activeDirection else label.selected
            CompactBinding(preview, accent, if (label.pairedDirections && accent) colors.primary else actionColor,
                direction?.directionSymbol())
        }

        if (label.missingDirection != null && label.actions.size == 1) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.weight(1f)) { Binding(label.actions.single()) }
                Text("${label.missingDirection.directionSymbol()} +", style = MaterialTheme.typography.labelMedium,
                    color = colors.primary)
            }
        } else if (label.actions.size == 1) {
            Binding(label.actions.single())
        } else if (label.actions.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.weight(1f, fill = false)) { Binding(label.actions.first()) }
                Text("/", style = MaterialTheme.typography.labelMedium, color = actionColor)
                Box(Modifier.weight(1f, fill = false)) { Binding(label.actions.last()) }
            }
        }
    }
}

@Composable
internal fun BindingDiagramLabelRow(
    title: String,
    actionSummary: String,
    selected: Boolean,
    height: Dp,
    enabled: Boolean,
    modifier: Modifier,
    name: String = title,
    leadingIcon: (@Composable (Color) -> Unit)? = null,
    unavailable: String? = null,
    onlyEmpty: Boolean = false,
    combination: Boolean = false,
    onClick: () -> Unit,
    binding: @Composable (Color) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val titleStyle = type.titleSmall.copy(
        fontSize = 15.sp,
        lineHeight = 19.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
    )
    val empty = actionSummary.isEmpty()
    val actionColor = when {
        selected -> colors.onPrimaryContainer
        onlyEmpty && empty -> colors.primary
        onlyEmpty || empty -> colors.onSurfaceVariant
        else -> colors.onSurface
    }
    val shape = MaterialTheme.shapes.medium
    val background = when {
        selected -> Modifier.background(colors.primaryContainer).border(1.dp, colors.primary, shape)
        onlyEmpty && empty -> Modifier.background(colors.primary.copy(alpha = .08f))
        onlyEmpty -> Modifier.alpha(.48f)
        else -> Modifier
    }
    val verticalPadding = if (combination) 4.dp else ((height - 48.dp) / 2).coerceIn(0.dp, 2.dp)
    Column(
        modifier = modifier.fillMaxWidth().height(height).padding(vertical = verticalPadding)
            .clip(shape).then(background)
            .then(if (combination) Modifier else Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick))
            .clearAndSetSemantics {
                this.selected = selected
                contentDescription = "$name，${actionSummary.ifEmpty { unavailable ?: "未绑定" }}"
            }
            .padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            leadingIcon?.invoke(actionColor)
            Text(title, Modifier.weight(1f), style = titleStyle,
                maxLines = if (combination) 2 else 1, overflow = TextOverflow.Ellipsis, color = actionColor)
            if (unavailable != null) {
                val warning = if (isManagementDarkTheme()) Color(0xFFFFC568) else Color(0xFF925200)
                Text(unavailable, style = type.labelMedium, color = warning, maxLines = 1)
            } else if (empty && !combination) {
                val accent = if (selected || onlyEmpty) colors.primary else colors.outline
                Icon(Icons.Outlined.Add, null,
                    Modifier.size(18.dp).border(1.dp, accent.copy(alpha = .55f), CircleShape).padding(2.dp),
                    tint = accent)
            }
        }
        binding(actionColor)
    }
}
