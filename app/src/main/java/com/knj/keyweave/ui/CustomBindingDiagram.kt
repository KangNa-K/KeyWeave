package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.CustomControlKind
import com.knj.keyweave.model.CustomDeviceControl
import com.knj.keyweave.model.CustomDeviceMotion
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.normalized
import com.knj.keyweave.model.resolveCustomSignal
import kotlinx.coroutines.delay

private data class CustomBindingLabel(
    val control: CustomDeviceControl,
    val slot: CustomSignalSlot,
    val hasSignal: Boolean,
    val preview: BindingPreview?,
    val usageCount: Long?,
    val selected: Boolean,
)

@Composable
internal fun CustomBindingDiagram(
    template: CustomDeviceTemplate,
    entries: List<MappingOverviewEntry>,
    motion: CustomDeviceMotion,
    recentInput: UiHidSignal?,
    enabled: Boolean,
    onCustomControl: (CustomDeviceControl, CustomSignalSlot) -> Unit,
    modifier: Modifier = Modifier,
    usageCounts: Map<String, Map<CustomSignalSlot, Long>>? = null,
    heatLevels: Map<String, Float> = emptyMap(),
    selectedControlId: String? = null,
    selectedSlot: CustomSignalSlot? = null,
    settings: HidSettings = HidSettings(),
    device: DeviceIdentity? = null,
) {
    val menus = LocalMenus.current
    val heatMode = usageCounts != null || heatLevels.isNotEmpty()
    val labels = remember(template, entries, menus, usageCounts, settings, device) {
        val bindings = entries.filter { it.physical.prefixControl == null }.groupBy { it.physical.control }
        template.controls.flatMap { control ->
            val slots = when (control.kind) {
                CustomControlKind.BUTTON, CustomControlKind.KEY -> listOf(CustomSignalSlot.PRESS)
                CustomControlKind.WHEEL, CustomControlKind.KNOB, CustomControlKind.DIAL ->
                    listOf(CustomSignalSlot.PRESS, CustomSignalSlot.POSITIVE, CustomSignalSlot.NEGATIVE)
            }
            slots.map { slot ->
                val signal = control.signal(slot)?.let { key ->
                    if (device != null) device.resolveCustomSignal(settings, key) else settings.resolve(key)
                }
                val rows = signal?.let { bindings[it.normalized()] }.orEmpty().flatMap { entry ->
                    entry.inputs.flatMap { it.rows }
                }
                CustomBindingLabel(
                    control, slot, hasSignal = signal != null, preview = rows.bindingPreview(menus),
                    usageCount = usageCounts?.let { it[control.id]?.get(slot) ?: 0L },
                    selected = false,
                )
            }
        }
    }
    // A rotary detent can arrive with no held keys, or be followed immediately by key-up.
    var detent by remember(template.id, heatMode) { mutableStateOf<UiHidSignal?>(null) }
    val signal = recentInput.takeUnless { heatMode }
    LaunchedEffect(signal) {
        if (signal != null && (signal.steps != 0 || signal.down)) detent = signal
    }
    LaunchedEffect(detent) {
        if (detent != null) {
            delay(110)
            detent = null
        }
    }
    val activeLabels = labels.map { label ->
        val chosen = label.control.id == selectedControlId && label.slot == (selectedSlot ?: CustomSignalSlot.PRESS)
        val pressed = signal?.heldKeys.orEmpty().any { label.control.slotFor(it) == label.slot } ||
            detent?.let { label.control.slotFor(it.key) == label.slot } == true
        if (chosen || pressed) label.copy(selected = true) else label
    }
    val (left, right) = activeLabels.sortedBy { it.control.y + it.control.height / 2f }
        .partition { it.control.x + it.control.width / 2f < .5f }
    val leaders = rememberDiagramLeaders(activeLabels.any { it.selected })
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val rowHeight = 60.dp * fontScale

    @Composable
    fun Diagram(width: Dp) {
        CustomDeviceDiagram(
            template = template, motion = motion,
            selectedControlId = selectedControlId, heatLevels = heatLevels, heatMode = heatMode,
            pressedSignals = signal?.heldKeys.orEmpty(), motionSignal = signal,
            modifier = Modifier.width(width),
            onSelect = { control, slot -> if (enabled) onCustomControl(control, slot) },
        )
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val availableWidth = maxWidth
        val labelWidth = (availableWidth * .24f).coerceIn(136.dp * fontScale, 220.dp * fontScale)
        val gap = ((availableWidth - 640.dp) * .1f + 16.dp).coerceIn(16.dp, 32.dp)
        val imageWidth = (availableWidth - labelWidth * 2 - gap * 2).coerceIn(1.dp, 500.dp)
        if (imageWidth < 180.dp) {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Diagram(availableWidth.coerceAtMost(500.dp))
                activeLabels.forEach { label -> CustomBindingLabelRow(label, rowHeight, enabled, onCustomControl) }
            }
        } else {
            val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
            Row(
                Modifier.align(Alignment.Center).width(imageWidth + (labelWidth + gap) * 2).drawWithCache {
                    val width = minOf(imageWidth.toPx(), size.height * template.aspectRatio)
                    val height = width / template.aspectRatio
                    val imageLeft = (size.width - width) / 2f
                    val imageTop = (size.height - height) / 2f
                    val gapPx = gap.toPx()
                    val labelWidthPx = labelWidth.roundToPx().toFloat()
                    val rowHeightPx = rowHeight.roundToPx()
                    fun routes(column: List<CustomBindingLabel>, onLeft: Boolean) = column.mapIndexed { index, label ->
                        val control = label.control
                        val edge = if (onLeft) labelWidthPx else size.width - labelWidthPx
                        val direction = if (onLeft) 1f else -1f
                        val rowY = size.height / 2f + (index + .5f - column.size / 2f) * rowHeightPx
                        val lane = edge + gapPx * direction * (.3f + .4f * (index + .5f) / column.size)
                        val anchor = Offset(
                            imageLeft + width * (control.x + control.width / 2f) -
                                direction * .4f * minOf(width * control.width, height * control.height),
                            imageTop + height * (control.y + control.height / 2f),
                        )
                        val path = Path().apply {
                            moveTo(anchor.x, anchor.y)
                            lineTo(lane, anchor.y)
                            lineTo(lane - direction * gapPx * .16f, rowY)
                            lineTo(edge, rowY)
                        }
                        Triple(label, path, anchor)
                    }
                    val lines = (routes(left, true) + routes(right, false)).sortedBy { it.first.selected }
                    onDrawWithContent {
                        drawContent()
                        for ((label, path, anchor) in lines) {
                            leaders.draw(this, path, anchor, label.selected)
                        }
                    }
                },
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RowLabels(if (ltr) left else right, labelWidth, rowHeight, enabled, onCustomControl)
                Diagram(imageWidth)
                RowLabels(if (ltr) right else left, labelWidth, rowHeight, enabled, onCustomControl)
            }
        }
    }
}

@Composable
private fun RowLabels(
    labels: List<CustomBindingLabel>,
    width: Dp,
    rowHeight: Dp,
    enabled: Boolean,
    onCustomControl: (CustomDeviceControl, CustomSignalSlot) -> Unit,
) {
    Column(Modifier.width(width)) {
        labels.forEach { label -> CustomBindingLabelRow(label, rowHeight, enabled, onCustomControl) }
    }
}

@Composable
private fun CustomBindingLabelRow(
    label: CustomBindingLabel,
    height: Dp,
    enabled: Boolean,
    onCustomControl: (CustomDeviceControl, CustomSignalSlot) -> Unit,
) {
    val title = label.control.label + " · " + label.slot.title(label.control.kind)
    val count = label.usageCount
    if (count != null) {
        UsageHeatLabelRow(
            title = title, count = count, selected = label.selected, height = height, enabled = enabled,
            onClick = { onCustomControl(label.control, label.slot) },
        )
        return
    }
    val preview = label.preview
    BindingDiagramLabelRow(
        title = title,
        name = title,
        actionSummary = preview?.description.orEmpty(),
        selected = label.selected,
        height = height,
        enabled = enabled,
        modifier = Modifier,
        unavailable = if (label.hasSignal) null else "待录入",
        onClick = { onCustomControl(label.control, label.slot) },
    ) { color ->
        if (preview != null) CompactBinding(preview, label.selected, color)
    }
}
