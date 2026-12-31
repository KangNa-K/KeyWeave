package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Anchors are relative to the physical keys. Give the inner shoulders and bottom
// buttons their own lanes outside the neighbouring keycaps.
private class Callout(
    val slot: Int,
    dx: Float = 0f,
    dy: Float = 0f,
    val lane: Float? = null,
    val title: String? = null,
) {
    val offset = Offset(dx, dy)
    val group = when (slot) {
        in 1..8 -> 0
        in 9..12 -> 2
        else -> 1
    }
}

private val microLeft = listOf(
    Callout(11, lane = -22f), Callout(9, lane = -8f),
    Callout(13, dy = -13f, lane = 40f, title = "− 减号"),
    Callout(1, dx = -16f, title = "↑ 上"), Callout(3, dx = -18f, title = "← 左"),
    Callout(4, dy = 12f, title = "→ 右"), Callout(2, dx = -16f, title = "↓ 下"),
    Callout(15, dy = 17f, lane = 210f),
)

private val microRight = listOf(
    Callout(12, lane = -22f), Callout(10, lane = -8f),
    Callout(14, dy = -13f, lane = 40f, title = "+ 加号"),
    Callout(7, dx = 21f), Callout(5, dx = 21f),
    Callout(8, dy = 21f), Callout(6, dx = 21f),
    Callout(16, dy = 17f, lane = 210f),
)

private val q36Left = listOf(
    Callout(11, lane = -22f), Callout(9, lane = -8f),
    Callout(1, dx = -12f, title = "↑ 摇杆上"), Callout(3, dx = -12f, title = "← 摇杆左"),
    Callout(15, dx = -21f, dy = 14f, title = "L3 下压"), Callout(2, dx = -12f, title = "↓ 摇杆下"),
    Callout(4, dx = 10f, dy = 8f, lane = 186f, title = "→ 摇杆右"), Callout(13, dy = 14f, lane = 211f, title = "− 减号"),
)
private val q36Right = listOf(
    Callout(12, lane = -22f), Callout(10, lane = -8f),
    Callout(8, dx = 21f), Callout(6, dx = 21f), Callout(7, dy = 21f, lane = 146f), Callout(5, dx = 21f),
    Callout(14, dy = 14f, lane = 192f, title = "+ 加号"), Callout(16, dy = 16f, lane = 212f),
)

// In a clockwise grip the shoulders face right. Route each column in screen order.
private val microVerticalLeft = listOf(
    Callout(3, dy = 14f), Callout(2, dy = 17f), Callout(4, dy = 14f), Callout(15, dy = 17f),
    Callout(16, dy = 17f), Callout(8, dy = 20f), Callout(6, dy = 20f), Callout(5, dy = 20f),
)
private val microVerticalRight = listOf(
    Callout(9), Callout(1, dy = -16f), Callout(11), Callout(13, dy = -13f, title = "− 减号"),
    Callout(14, dy = -13f, title = "+ 加号"), Callout(12), Callout(7, dy = -20f), Callout(10),
)
private val q36VerticalLeft = listOf(
    Callout(3, dy = 12f), Callout(15, dx = -18f, dy = 14f, title = "L3 下压"),
    Callout(2, dx = 10f, dy = 11f), Callout(13, dy = 14f, title = "− 减号"),
    Callout(16, dy = 16f), Callout(14, dy = 14f, title = "+ 加号"), Callout(5, dy = 20f), Callout(6, dy = 20f),
)
private val q36VerticalRight = listOf(
    Callout(9), Callout(1, dy = -12f), Callout(11), Callout(4, dx = 10f, dy = -10f),
    Callout(7, dy = -20f), Callout(12), Callout(8, dy = -20f), Callout(10),
)

private val q37Left = listOf(
    Callout(11, lane = -22f), Callout(9, lane = -8f),
    Callout(26, dx = -9f, dy = -8f, lane = 46f), Callout(13, dx = -13f, lane = 56f, title = "− 减号"),
    Callout(1, dx = -10f, dy = 7f), Callout(3, dx = -10f), Callout(4, dy = 10f), Callout(2, dx = -10f),
    Callout(17, dx = -9f, dy = 2f), Callout(19, dx = -6f), Callout(15, dy = 11f),
    Callout(20, dy = 8f, lane = 180f), Callout(18, dy = 6f, lane = 204f),
)
private val q37Right = listOf(
    Callout(12, lane = -22f), Callout(10, lane = -8f),
    Callout(14, dy = -8f, lane = 44f, title = "+ 加号"), Callout(8, dx = 13f),
    Callout(7, dx = 10f, dy = -10f, lane = 76f), Callout(6, dx = 13f),
    Callout(16, dx = 8f, lane = 109f), Callout(5, dx = 13f),
    Callout(21, dx = 9f, dy = 2f), Callout(24, dx = 6f), Callout(25, dy = 11f),
    Callout(23, dy = 8f, lane = 180f), Callout(22, dy = 6f, lane = 204f),
)
private val q37VerticalLeft = listOf(
    Callout(3, dy = 10f), Callout(2, dy = 10f),
    Callout(19, dy = 8f), Callout(18, dx = -9f), Callout(15, dx = 7f, dy = 9f),
    Callout(17, dx = 14f), Callout(20, dy = 8f),
    Callout(23, dy = 8f), Callout(22, dx = -9f), Callout(25, dx = 7f, dy = 9f),
    Callout(21, dx = 14f), Callout(24, dy = 8f), Callout(5, dy = 13f),
)
private val q37VerticalRight = listOf(
    Callout(9, dx = -14f), Callout(1, dy = -10f), Callout(4, dy = -10f), Callout(11),
    Callout(26, dx = -7f, dy = 10f, lane = 154f), Callout(13, dy = -7f, title = "− 减号"),
    Callout(14, dy = -7f, title = "+ 加号"), Callout(16, dx = 8f, lane = 260f), Callout(12),
    Callout(7, dy = -13f), Callout(8, dy = -13f), Callout(10, dx = 12f), Callout(6, dy = -13f),
)

// Paired rails face inward. Route the upper buttons through the gaps between
// the sticks and face buttons, and the lower ones below Capture and Home.
private val joyConLeft = listOf(
    Callout(11), Callout(9), Callout(13, dx = -15f),
    Callout(17, dx = -10f), Callout(19, dx = -12f), Callout(15, dx = -13f, dy = 12f),
    Callout(18, dx = -10f), Callout(20, dy = 12f, lane = 230f), Callout(27, dy = 30f, lane = 246f),
    Callout(1, dx = -21f), Callout(3, dx = -21f), Callout(2, dx = -21f),
    Callout(4, dy = 21f, lane = 399f), Callout(26, dx = -16f), Callout(28, lane = 464f),
)
private val joyConRight = listOf(
    Callout(12), Callout(10), Callout(14, dx = 15f),
    Callout(7, dx = 21f), Callout(5, dx = 21f), Callout(6, dx = 21f), Callout(8, dy = 21f, lane = 246f),
    Callout(30, dy = 30f, lane = 260f),
    Callout(21, dx = 10f), Callout(24, dx = 12f), Callout(25, dx = 13f, dy = 12f),
    Callout(22, dx = 10f), Callout(23, dy = 12f, lane = 388f), Callout(16, dx = 20f), Callout(29, lane = 464f),
)
private val joyConLeftSingle = listOf(
    Callout(9), Callout(17, dx = -10f), Callout(19, dx = -12f), Callout(15, dx = -13f, dy = 12f), Callout(18, dx = -10f),
    Callout(1, dx = -21f), Callout(3, dx = -21f), Callout(2, dx = -21f),
) to listOf(
    Callout(11), Callout(13, dx = 15f, lane = 102f), Callout(20, dx = 12f, lane = 112f),
    Callout(27, dx = 4f), Callout(4, dx = 21f), Callout(26, dx = 16f, lane = 366f), Callout(28, dx = 4f),
)
private val joyConRightSingle = listOf(
    Callout(12), Callout(14, dx = -15f, lane = 102f), Callout(8, dx = -21f, lane = 112f),
    Callout(30, dx = -4f), Callout(23, dx = -12f), Callout(16, dx = -20f, lane = 366f), Callout(29, dx = -4f),
) to listOf(
    Callout(10), Callout(7, dx = 21f), Callout(5, dx = 21f), Callout(6, dx = 21f),
    Callout(21, dx = 10f), Callout(24, dx = 12f), Callout(25, dx = 13f, dy = 12f), Callout(22, dx = 10f),
)
// With the shoulders pointing right, each rail runs horizontally. Its ends
// lead to opposite columns, keeping both routes clear of the controller face.
private val joyConLeftVertical = listOf(
    Callout(18, dy = 12f, lane = -89f), Callout(1, dx = -21f, lane = -73f),
    // Leave the printed character between the two pairs of leaders when rotated.
    Callout(3, dx = -15f, dy = 15f, lane = -19f), Callout(2, dx = -15f, dy = 15f, lane = -54f),
    Callout(26, dx = 16f, lane = 30f), Callout(4, dx = 15f, dy = 15f, lane = 33f),
    Callout(28, dy = 42f),
) to listOf(
    Callout(9, dx = -10f, dy = 8f), Callout(19, dy = -12f), Callout(15, dx = -15f), Callout(17, dy = -12f),
    Callout(20, dy = -12f), Callout(11, dx = -12f), Callout(13, dy = -5f, lane = 26f), Callout(27, dy = -42f),
)
private val joyConRightVertical = listOf(
    Callout(29, dy = 42f),
    // Pass the stick leaders outside Home and the C key on Joy-Con 2.
    Callout(21, dx = -10f, lane = -76f), Callout(23, dy = 12f, lane = -27f),
    Callout(16, dx = 14f, dy = 14f, lane = 22f),
    Callout(22, dy = 12f), Callout(25, dx = 15f), Callout(24, dy = 12f), Callout(6, dy = 21f, lane = 80f),
) to listOf(
    Callout(30, dy = -42f),
    Callout(14, dx = -12f, lane = -26f), Callout(12, dx = 7f), Callout(8, dx = 12f, dy = -17f),
    Callout(7, dy = -21f), Callout(10), Callout(5, dx = 15f, dy = -15f),
)

private val padSections = listOf(
    "方向键" to 1..4, "按键" to 5..8, "肩键" to 9..12, "功能键" to 13..16,
    "左摇杆方向" to 17..20, "右摇杆方向" to 21..24, "其他功能键" to 25..26,
    "侧键" to 27..30,
)

internal fun LazyListScope.padBindingRows(
    diagram: DeviceDiagram.Pad,
    rotation: PadRotation,
    bindings: Map<Int, MappingOverviewEntry>,
    previews: Map<Int, BindingPreview>,
    other: List<MappingOverviewEntry>,
    onlyEmpty: Boolean,
    ready: Boolean,
    onSelect: (String) -> Unit,
) {
    if (bindings.isEmpty() && (onlyEmpty || other.isEmpty())) {
        item { SupportingText("请先在「设备与连接」中校准按键") }
    } else if (onlyEmpty && bindings.size == previews.size) {
        item { SupportingText("没有空键") }
    }
    for ((section, range) in padSections) {
        val slots = range.filter { it in diagram.keysBySlot && it in bindings && (!onlyEmpty || it !in previews) }
        if (slots.isEmpty()) continue
        item { BindingSection(if (diagram == DeviceDiagram.Q36Pro && range.first == 1) "摇杆方向" else section) }
        items(slots, key = { it }) { slot ->
            val entry = bindings.getValue(slot)
            val preview = previews[slot]
            BindingRow(if (slot in 1..4) "${rotation.arrow(slot)} ${diagram.displayKey(slot, rotation).title} · ${entry.title}" else entry.title,
                preview?.description ?: "未绑定", preview != null, ready, { onSelect(entry.id) }) {
                val ink = MaterialTheme.colorScheme.onSurfaceVariant
                when {
                    slot in 1..4 -> Text(rotation.arrow(slot), color = ink)
                    diagram == DeviceDiagram.Micro && slot in 15..16 -> MicroKeyIcon(slot, ink)
                    else -> Text(diagram.displayKey(slot, rotation).title, style = MaterialTheme.typography.labelLarge, color = ink)
                }
            }
        }
    }
    if (!onlyEmpty && other.isNotEmpty()) {
        item { BindingSection("其他绑定") }
        items(other, key = { it.id }) { entry ->
            val preview = entry.inputs.flatMap { it.rows }.bindingPreview(LocalMenus.current)
            BindingRow(entry.title, preview?.description, true, ready, { onSelect(entry.id) }) {
                Icon(Icons.Outlined.Keyboard, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun PadBindingDiagram(
    diagram: DeviceDiagram.Pad,
    actions: Map<Int, BindingPreview>,
    selected: Int?,
    pressed: Set<Int>,
    controls: Set<Int>,
    keyboard: Boolean,
    enabled: Boolean,
    viewportHeight: Dp,
    intro: PadLaunchIntro?,
    onlyEmpty: Boolean,
    onSelect: (Int) -> Unit,
) {
    PadBindingDiagram(
        diagram = diagram, actions = actions, selected = selected, pressed = pressed,
        controls = controls, keyboard = keyboard, enabled = enabled,
        viewportHeight = viewportHeight, intro = intro, onlyEmpty = onlyEmpty,
        usageCounts = null, onSelect = onSelect,
    )
}

@Composable
internal fun PadBindingDiagram(
    diagram: DeviceDiagram.Pad,
    actions: Map<Int, BindingPreview>,
    selected: Int?,
    pressed: Set<Int>,
    controls: Set<Int>,
    keyboard: Boolean,
    enabled: Boolean,
    viewportHeight: Dp,
    intro: PadLaunchIntro?,
    onlyEmpty: Boolean,
    usageCounts: Map<Int, Long>? = null,
    heatLevels: Map<Int, Float> = emptyMap(),
    onSelect: (Int) -> Unit,
) {
    val micro = diagram == DeviceDiagram.Micro
    val heatMode = usageCounts != null || heatLevels.isNotEmpty()
    val rotation = diagram.rotation()
    val (left, right) = when {
        diagram is DeviceDiagram.JoyCon && !diagram.hasRight -> if (rotation.vertical) joyConLeftVertical else joyConLeftSingle
        diagram is DeviceDiagram.JoyCon && !diagram.hasLeft -> if (rotation.vertical) joyConRightVertical else joyConRightSingle
        diagram is DeviceDiagram.JoyCon && rotation.vertical ->
            (joyConLeftVertical.first + joyConRightVertical.first) to (joyConLeftVertical.second + joyConRightVertical.second)
        diagram is DeviceDiagram.JoyCon -> joyConLeft to joyConRight
        diagram == DeviceDiagram.Q37ProStickTop && rotation.vertical ->
            q37VerticalLeft.sortedBy { callout ->
                rotation.rotate(diagram.keysBySlot.getValue(callout.slot).center + callout.offset - diagram.viewport().center).y
            } to q37VerticalRight.sortedBy { callout ->
                rotation.rotate(diagram.keysBySlot.getValue(callout.slot).center + callout.offset - diagram.viewport().center).y
            }
        diagram == DeviceDiagram.Q37ProStickTop ->
            q37Left.sortedBy { diagram.keysBySlot.getValue(it.slot).center.y + it.offset.y } to
                q37Right.sortedBy { diagram.keysBySlot.getValue(it.slot).center.y + it.offset.y }
        diagram.q37ProLayout != null && rotation.vertical -> q37VerticalLeft to q37VerticalRight
        diagram.q37ProLayout != null -> q37Left to q37Right
        rotation.vertical && micro -> microVerticalLeft to microVerticalRight
        rotation.vertical -> q36VerticalLeft to q36VerticalRight
        micro -> microLeft to microRight
        else -> q36Left to q36Right
    }
    val reversed = rotation == PadRotation.Inverted || rotation == PadRotation.Left
    val leftKeys = if (reversed) right.asReversed() else left
    val rightKeys = if (reversed) left.asReversed() else right
    val orderedLeftKeys = if (diagram is DeviceDiagram.JoyCon) {
        leftKeys.sortedBy { callout ->
            rotation.rotate(diagram.keysBySlot.getValue(callout.slot).center + callout.offset - diagram.viewport().center).y
        }
    } else leftKeys
    val orderedRightKeys = if (diagram is DeviceDiagram.JoyCon) {
        rightKeys.sortedBy { callout ->
            rotation.rotate(diagram.keysBySlot.getValue(callout.slot).center + callout.offset - diagram.viewport().center).y
        }
    } else rightKeys
    val rowCount = maxOf(orderedLeftKeys.size, orderedRightKeys.size)
    val leaders = rememberDiagramLeaders(selected != null || pressed.isNotEmpty())
    val filterEmpty = onlyEmpty && !heatMode
    val emptySlots = if (filterEmpty) controls - actions.keys else emptySet()
    val density = LocalDensity.current
    val fontScale = density.fontScale.coerceAtLeast(1f)
    val rowHeight = with(density) {
        val pixels = viewportHeight.roundToPx() / rowCount
        val minimum = 48.dp * fontScale
        val maximum = maxOf(72.dp, minimum)
        pixels.coerceIn(minimum.roundToPx(), maximum.roundToPx()).toDp()
    }
    fun highlighted(slot: Int) = slot == selected || slot in pressed

    @Composable
    fun Labels(column: List<Callout>, modifier: Modifier) {
        Column(modifier) {
            for (callout in column) {
                val slot = callout.slot
                val title = if (slot in 1..4) "${rotation.arrow(slot)} ${diagram.displayKey(slot, rotation).title}"
                    else callout.title ?: diagram.displayKey(slot, rotation).title
                val reveal = if (intro == null) Modifier else Modifier.graphicsLayer {
                    alpha = intro.frame.labelAlpha(callout.group)
                }
                val labelModifier = reveal.testTag("${diagram.key}Label:$slot")
                if (usageCounts != null) {
                    UsageHeatLabelRow(
                        title = title, count = usageCounts[slot] ?: 0L,
                        selected = highlighted(slot), height = rowHeight, enabled = enabled,
                        modifier = labelModifier, onClick = { onSelect(slot) },
                    )
                } else {
                    val preview = actions[slot]
                    val unavailable = when {
                        slot in controls -> null
                        micro && slot == 15 && !keyboard -> "未上报"
                        else -> "待校准"
                    }
                    BindingDiagramLabelRow(
                        title = title,
                        actionSummary = preview?.description.orEmpty(),
                        leadingIcon = if (micro && slot in 15..16) ({ color -> MicroKeyIcon(slot, color) }) else null,
                        selected = highlighted(slot), height = rowHeight, enabled = enabled,
                        modifier = labelModifier, unavailable = unavailable,
                        onlyEmpty = filterEmpty && unavailable == null,
                        onClick = { onSelect(slot) },
                    ) { color ->
                        if (preview != null) CompactBinding(preview, highlighted(slot), color)
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // Keep the leader lines continuous while the detail pane changes the available width.
        val gap = if (diagram is DeviceDiagram.JoyCon) (maxWidth * .075f).coerceIn(24.dp, 80.dp)
            else ((maxWidth - 720.dp) * .225f + 18.dp).coerceIn(18.dp, 36.dp)
        val labelWidth = (maxWidth * .22f).coerceIn(136.dp * fontScale, 220.dp * fontScale)
        val viewport = diagram.viewport(showShoulderLabels = false)
        val ratio = rotation.ratio(viewport)
        val imageWidth = minOf(maxWidth - (gap + labelWidth) * 2, rowHeight * rowCount * ratio, rowHeight * 10, 600.dp)
        val minimumWidth = when {
            ratio < .5f -> 96.dp
            rotation.vertical -> 180.dp
            else -> 240.dp
        }
        if (imageWidth < minimumWidth) {
            val singleColumn = maxWidth < 252.dp * fontScale
            val maxImageWidth = if (diagram is DeviceDiagram.JoyCon) minOf(420.dp, 420.dp * ratio)
                else if (rotation.vertical) 280.dp else 420.dp
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                PadDeviceDiagram(diagram, selected, actions.keys, pressed, onSelect,
                    Modifier.widthIn(max = maxImageWidth), enabled = enabled, intro = intro, rotation = rotation,
                    highlightedKeys = emptySlots, heatLevels = heatLevels, heatMode = heatMode)
                if (singleColumn) {
                    Labels(orderedLeftKeys + orderedRightKeys, Modifier.fillMaxWidth())
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Labels(orderedLeftKeys, Modifier.weight(1f))
                        Labels(orderedRightKeys, Modifier.weight(1f))
                    }
                }
            }
            return@BoxWithConstraints
        }

        val width = imageWidth + (labelWidth + gap) * 2
        Box(Modifier.width(width).height(rowHeight * rowCount).drawWithCache {
            val unit = imageWidth.toPx() / (if (rotation.vertical) viewport.height else viewport.width)
            fun project(point: Offset) = size.center + rotation.rotate(point - viewport.center) * unit
            val trace = if (intro == null) null else LeaderTrace()
            fun routes(column: List<Callout>, left: Boolean) = column.mapIndexed { row, callout ->
                val anchor = project(diagram.keysBySlot.getValue(callout.slot).center + callout.offset)
                val laneY = if (diagram is DeviceDiagram.JoyCon) anchor.y else callout.lane?.let { lane ->
                    val point = if (rotation.vertical) Offset(lane, 0f) else Offset(0f, lane)
                    project(point).y
                } ?: anchor.y
                val labelX = if (left) labelWidth.toPx() else size.width - labelWidth.toPx()
                val labelY = rowHeight.toPx() * (row + .5f + (rowCount - column.size) / 2f)
                val gutter = gap.toPx() * if (left) 1f else -1f
                val middle = column.lastIndex / 2f
                val bendX = labelX + gutter * (.26f + .49f * kotlin.math.abs(row - middle) / middle)
                val path = Path().apply {
                    moveTo(anchor.x, anchor.y)
                    lineTo(anchor.x, laneY)
                    if (diagram is DeviceDiagram.JoyCon) {
                        val trunkX = labelX + gutter
                        lineTo(trunkX, laneY)
                        lineTo(trunkX, labelY)
                    } else {
                        lineTo(bendX, laneY)
                        lineTo(bendX - gutter * .12f, labelY)
                    }
                    lineTo(labelX, labelY)
                }
                Triple(callout, path, anchor)
            }
            val lines = (routes(orderedLeftKeys, true) + routes(orderedRightKeys, false)).sortedBy { highlighted(it.first.slot) }
            onDrawWithContent {
                drawContent()
                val frame = intro?.frame
                for ((callout, path, anchor) in lines) {
                    val progress = frame?.leaderProgress(callout.group) ?: 1f
                    if (progress <= 0f) continue
                    val active = highlighted(callout.slot)
                    val visible = if (trace != null && progress < 1f) trace.trace(path, progress) else path
                    leaders.draw(this, visible, anchor, active, dimmed = filterEmpty && callout.slot !in emptySlots)
                }
            }
        }) {
            PadDeviceDiagram(diagram, selected, actions.keys, pressed, onSelect,
                Modifier.align(Alignment.Center).width(imageWidth).testTag("${diagram.key}Device"), showShoulderLabels = false,
                enabled = enabled, intro = intro, rotation = rotation,
                highlightedKeys = emptySlots, heatLevels = heatLevels, heatMode = heatMode)
            Labels(orderedLeftKeys, Modifier.align(AbsoluteAlignment.CenterLeft).width(labelWidth))
            Labels(orderedRightKeys, Modifier.align(AbsoluteAlignment.CenterRight).width(labelWidth))
        }
    }
}
