package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.CustomControlKind
import com.knj.keyweave.model.CustomDeviceControl
import com.knj.keyweave.model.CustomDeviceMotion
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.InputControl

private data class CustomBindingLabel(
    val control: CustomDeviceControl,
    val slot: CustomSignalSlot,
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
) {
    val menus = LocalMenus.current
    val heatMode = usageCounts != null || heatLevels.isNotEmpty()
    val labels = remember(template, entries, menus, usageCounts, selectedControlId, selectedSlot) {
        template.controls.flatMap { control ->
            val slots = when (control.kind) {
                CustomControlKind.BUTTON, CustomControlKind.KEY -> listOf(CustomSignalSlot.PRESS)
                CustomControlKind.WHEEL, CustomControlKind.KNOB, CustomControlKind.DIAL ->
                    listOf(CustomSignalSlot.PRESS, CustomSignalSlot.POSITIVE, CustomSignalSlot.NEGATIVE)
            }
            slots.map { slot ->
                val signal = control.signal(slot)
                val rows = entries.filter { it.physical.control == signal }
                    .flatMap { entry -> entry.inputs.flatMap { it.rows } }
                CustomBindingLabel(
                    control, slot, rows.bindingPreview(menus),
                    usageCount = usageCounts?.let { it[control.id]?.get(slot) ?: 0L },
                    selected = control.id == selectedControlId && slot == selectedSlot,
                )
            }
        }
    }
    val left = labels.filter { it.control.x + it.control.width / 2f < .5f }
        .sortedWith(compareBy({ it.control.y }, { it.control.id }, { it.slot.ordinal }))
    val right = labels.filter { it !in left }
        .sortedWith(compareBy({ it.control.y }, { it.control.id }, { it.slot.ordinal }))
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val rowHeight = 60.dp * fontScale
    val labelWidth = 220.dp * fontScale
    val gap = if (fontScale > 1.2f) 12.dp else 16.dp

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val availableWidth = maxWidth
        val imageWidth = (availableWidth - labelWidth * 2 - gap * 2).coerceIn(1.dp, 500.dp)
        if (imageWidth < 180.dp) {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CustomDeviceDiagram(
                    template = template, motion = motion,
                    selectedControlId = selectedControlId, heatLevels = heatLevels, heatMode = heatMode,
                    pressedSignals = recentInput?.heldKeys.orEmpty(), motionSignal = recentInput,
                    modifier = Modifier.width(availableWidth.coerceAtMost(500.dp)),
                    onSelect = onCustomControl,
                )
                labels.forEach { label -> CustomBindingLabelRow(label, rowHeight, enabled, onCustomControl) }
            }
        } else {
            Row(
                Modifier.align(Alignment.Center).width(imageWidth + (labelWidth + gap) * 2),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RowLabels(left, labelWidth, rowHeight, enabled, onCustomControl)
                CustomDeviceDiagram(
                    template = template, motion = motion,
                    selectedControlId = selectedControlId, heatLevels = heatLevels, heatMode = heatMode,
                    pressedSignals = recentInput?.heldKeys.orEmpty(), motionSignal = recentInput,
                    modifier = Modifier.width(imageWidth),
                    onSelect = onCustomControl,
                )
                RowLabels(right, labelWidth, rowHeight, enabled, onCustomControl)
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
        selected = false,
        height = height,
        enabled = enabled,
        modifier = Modifier,
        onClick = { onCustomControl(label.control, label.slot) },
    ) { color ->
        if (preview != null) {
            Text(preview.description, color = color, style = MaterialTheme.typography.bodySmall, maxLines = 2)
        }
    }
}
