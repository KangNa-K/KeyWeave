package com.knj.keyweave.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Battery0Bar
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.constrainWidth
import com.knj.keyweave.model.DeviceBattery
import com.knj.keyweave.model.ScopedPlans
import androidx.compose.material.icons.outlined.Check
import kotlin.math.roundToInt

internal enum class PlanAction(val label: String) {
    CREATE("新建方案"), COPY("复制当前方案"), RENAME("重命名"), SHARE("方案管理与分享"),
    CONVERT_TO_KEYBOARD("批量转换为普通键盘"), DELETE("删除方案"),
}

internal enum class ChoiceRemoval(val label: String, val description: String) {
    APP("删除", "删除应用映射"),
    DEVICE("移除", "移除历史设备"),
}

internal data class WorkbenchChoice(
    val id: String?,
    val label: String,
    val removal: ChoiceRemoval? = null,
    val detail: (() -> String)? = null,
    val battery: DeviceBattery? = null,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MappingWorkbenchToolbar(
    state: UiState,
    devices: List<WorkbenchChoice>,
    selectedDevice: String?,
    scopes: List<WorkbenchChoice>,
    selectedScope: String?,
    ready: Boolean,
    width: Float,
    modifier: Modifier = Modifier,
    tourBox: Boolean = false,
    deviceConnected: Boolean? = null,
    onModelPicker: () -> Unit,
    onDevice: (String?) -> Unit,
    onRemoveDevice: (String) -> Unit,
    plans: ScopedPlans?,
    onPlan: (String) -> Unit,
    onPlanAction: (PlanAction) -> Unit,
    onScope: (String?) -> Unit,
    onRemoveScope: (String) -> Unit,
    onChooseApp: () -> Unit,
    onPause: () -> Unit,
    onAccess: () -> Unit,
) {
    val effectiveWidth = width / LocalDensity.current.fontScale.coerceAtLeast(1f)
    val singleRow = effectiveWidth >= 700f
    val narrow = effectiveWidth < 545f
    ManagementPanel(modifier, padding = WorkspaceHeaderPadding) {
        val scopeAndPlan: @Composable RowScope.() -> Unit = {
            WorkbenchPicker("全局", scopes, selectedScope, ready, onScope, extraLabel = "选择应用", onExtra = onChooseApp,
                onRemove = onRemoveScope, narrow = narrow,
                modifier = Modifier.weight(1f, fill = !singleRow).widthIn(max = 220.dp))
            VerticalDivider(Modifier.height(20.dp))
            val planWidth = Modifier.weight(1f, fill = !singleRow).widthIn(max = 220.dp)
            if (plans == null) {
                TextButton(
                    onClick = { onPlanAction(PlanAction.SHARE) },
                    enabled = ready && state.config.profiles.any { it.id == state.config.activeProfileId },
                    modifier = planWidth,
                ) {
                    Text(PlanAction.SHARE.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                WorkbenchPicker("方案", plans.plans.map { WorkbenchChoice(it.id, it.name) }, plans.activeId, ready,
                    onPick = { it?.let(onPlan) }, icon = Icons.Outlined.Layers, narrow = narrow,
                    onPlanAction = onPlanAction, selectedDescription = "当前方案", modifier = planWidth)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (singleRow) 6.dp else 0.dp)) {
            WorkspaceMenuButton()
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WorkbenchPicker(
                    "设备", devices, selectedDevice, ready, onDevice,
                    onTourBoxModelPicker = onModelPicker.takeIf { tourBox },
                    connected = deviceConnected, icon = null, onRemove = onRemoveDevice, devicePicker = true,
                    modifier = Modifier.weight(1.6f, fill = !singleRow).widthIn(max = 380.dp), narrow = narrow,
                )
                if (singleRow) {
                    VerticalDivider(Modifier.height(20.dp))
                    scopeAndPlan()
                }
            }
            val colors = MaterialTheme.colorScheme
            val paused = state.config.paused
            val running = state.accessibilityReady && !paused
            val status = when {
                !state.accessibilityReady -> state.accessibility.action
                paused -> if (narrow) "已暂停" else "映射已暂停"
                else -> if (narrow) "运行中" else "映射运行中"
            }
            FilledTonalButton(
                onClick = if (state.accessibilityReady) onPause else onAccess,
                enabled = ready && !state.accessibility.waiting,
                modifier = Modifier.widthIn(max = (width.dp * .42f).coerceAtMost(220.dp)).semantics {
                    if (state.accessibilityReady) onClick(if (paused) "恢复映射" else "暂停映射", null)
                },
                colors = ButtonDefaults.filledTonalButtonColors(
                    if (running) colors.tertiary.copy(alpha = .12f) else colors.surfaceContainerHigh,
                    if (running) colors.tertiary else colors.onSurfaceVariant,
                ),
                contentPadding = PaddingValues(horizontal = if (narrow) 8.dp else 14.dp, vertical = 8.dp),
            ) {
                Text(status, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (state.accessibilityReady) {
                    Icon(if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, null,
                        Modifier.padding(start = 6.dp).size(18.dp))
                }
            }
        }
        if (!singleRow) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, content = scopeAndPlan)
        }
        if (selectedDevice == null) {
            val batteryDevices = devices.filter { it.battery != null }
            if (batteryDevices.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    batteryDevices.forEach { device ->
                        SupportingText("${device.label} · 电量 ${device.battery.batteryLabel()}")
                    }
                }
            }
        }
    }
}

@Composable
internal fun WorkbenchBackBar(title: String, enabled: Boolean, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconButton(onClick = onBack, enabled = enabled) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun WorkbenchPicker(
    label: String,
    choices: List<WorkbenchChoice>,
    selected: String?,
    enabled: Boolean,
    onPick: (String?) -> Unit,
    modifier: Modifier = Modifier,
    extraLabel: String? = null,
    onExtra: () -> Unit = {},
    icon: ImageVector? = Icons.Outlined.Public,
    narrow: Boolean = false,
    onTourBoxModelPicker: (() -> Unit)? = null,
    connected: Boolean? = null,
    onRemove: ((String) -> Unit)? = null,
    onPlanAction: ((PlanAction) -> Unit)? = null,
    selectedDescription: String? = null,
    devicePicker: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val selectedChoice = choices.firstOrNull { it.id == selected }
    Box(modifier) {
        Surface(onClick = { expanded = true }, enabled = enabled, color = Color.Transparent,
            shape = MaterialTheme.shapes.small, contentColor = colors.onSurface,
            modifier = Modifier.semantics {
                if (connected != null) stateDescription = if (connected) "设备已连接" else "设备未连接"
            }) {
            val inset = if (narrow) 4.dp else 10.dp
            val gap = if (narrow) 3.dp else 7.dp
            val name = selectedChoice?.label ?: label
            Row(
                Modifier.heightIn(min = 48.dp).padding(horizontal = inset),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                if (connected != null) {
                    val indicator = if (connected) colors.tertiary else colors.outline
                    Box(
                        Modifier.size(16.dp).testTag("workbenchDeviceConnection")
                            .background(indicator.copy(alpha = .14f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(8.dp).background(indicator, CircleShape))
                    }
                } else if (!narrow && icon != null) {
                    Icon(icon, null, Modifier.size(19.dp), tint = colors.onSurfaceVariant)
                }
                Text(
                    name, Modifier.weight(1f, fill = false)
                        .then(if (devicePicker) Modifier.testTag("workbenchDeviceName") else Modifier),
                    style = if (narrow && !devicePicker) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
                    fontWeight = if (icon == null) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    Icons.Outlined.ExpandMore, null, Modifier.size(17.dp)
                        .then(if (devicePicker) Modifier.testTag("workbenchDeviceExpand") else Modifier),
                    tint = colors.onSurfaceVariant,
                )
                if (devicePicker && selectedChoice?.battery != null) {
                    WorkbenchBatteryIndicator(selectedChoice.battery)
                }
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            var revealed by remember(expanded) { mutableStateOf<String?>(null) }
            choices.forEach { choice ->
                val pick = {
                    expanded = false
                    onPick(choice.id)
                }
                if (choice.id != null && choice.removal != null && onRemove != null) {
                    key(choice.id) {
                        SwipeableChoiceItem(choice.label, choice.removal, revealed == choice.id,
                            onReveal = { revealed = if (it) choice.id else null },
                            onPick = pick,
                            onRemove = {
                                expanded = false
                                onRemove(choice.id)
                            },
                        )
                    }
                } else {
                    DropdownMenuItem(text = {
                        Column {
                            Text(choice.label)
                            choice.detail?.let { detail -> SupportingText(remember(choice) { detail() }) }
                            choice.battery?.let { SupportingText("电量 ${it.batteryLabel()}") }
                        }
                    }, onClick = pick, trailingIcon = {
                        if (selected == choice.id && selectedDescription != null) {
                            Icon(Icons.Outlined.Check, selectedDescription)
                        }
                    })
                }
            }
            if (onPlanAction != null) {
                HorizontalDivider()
                PlanAction.entries.forEach { action ->
                    DropdownMenuItem(text = { Text(action.label) },
                        enabled = action != PlanAction.DELETE || choices.size > 1,
                        onClick = {
                            expanded = false
                            onPlanAction(action)
                        })
                }
            }
            if (onTourBoxModelPicker != null) {
                HorizontalDivider()
                DropdownMenuItem(text = { Text("选择按键图型号") }, onClick = {
                    expanded = false
                    onTourBoxModelPicker()
                })
            }
            if (extraLabel != null) {
                HorizontalDivider()
                DropdownMenuItem(text = { Text(extraLabel) }, onClick = { expanded = false; onExtra() })
            }
        }
    }
}

@Composable
private fun WorkbenchBatteryIndicator(battery: DeviceBattery) {
    val colors = MaterialTheme.colorScheme
    val percent = battery.percent
    val color = when {
        (percent != null && percent <= 10) ||
            battery.joyConLevel in listOf(DeviceBattery.JoyConLevel.EMPTY, DeviceBattery.JoyConLevel.CRITICAL) ||
            battery.tourBoxLevel == DeviceBattery.TourBoxLevel.CRITICAL -> colors.error
        (percent != null && percent <= 20) || battery.joyConLevel == DeviceBattery.JoyConLevel.LOW ||
            battery.tourBoxLevel == DeviceBattery.TourBoxLevel.LOW ->
            if (isManagementDarkTheme()) Color(0xFFFFB25E) else Color(0xFF9B4C08)
        else -> colors.onSurfaceVariant
    }
    val charging = battery.chargeState == DeviceBattery.ChargeState.CHARGING
    Row(
        Modifier.semantics { contentDescription = "电量 ${battery.batteryLabel()}" }
            .background(colors.surfaceContainerHigh, CircleShape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(Modifier.size(16.dp).testTag("workbenchDeviceBatteryIcon"), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Battery0Bar, null, Modifier.size(16.dp).rotate(90f), tint = color)
            if (charging) Icon(Icons.Outlined.Bolt, null, Modifier.size(7.dp), tint = color)
        }
        Text(
            battery.batteryReadingLabel(),
            modifier = Modifier.testTag("workbenchDeviceBattery"),
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
            color = color,
            maxLines = 1,
        )
    }
}

@Composable
private fun SwipeableChoiceItem(
    label: String,
    removal: ChoiceRemoval,
    revealed: Boolean,
    onReveal: (Boolean) -> Unit,
    onPick: () -> Unit,
    onRemove: () -> Unit,
) {
    val actionWidth = 64.dp
    val widthPx = with(LocalDensity.current) { actionWidth.toPx() }
    var drag by remember { mutableStateOf<Float?>(null) }
    val offset by animateFloatAsState(
        targetValue = drag ?: if (revealed) -widthPx else 0f,
        animationSpec = if (drag != null) snap() else tween(160),
        label = removal.description,
    )
    Box(Modifier.fillMaxWidth().clipToBounds().draggable(
        orientation = Orientation.Horizontal,
        state = rememberDraggableState { delta ->
            drag = ((drag ?: offset) + delta).coerceIn(-widthPx, 0f)
        },
        onDragStarted = {
            drag = offset
            if (!revealed) onReveal(false)
        },
        onDragStopped = {
            onReveal((drag ?: offset) < -widthPx / 2)
            drag = null
        },
    )) {
        DropdownMenuItem(
            text = { Text(label, maxLines = 1, overflow = TextOverflow.StartEllipsis) },
            modifier = Modifier.layout { measurable, constraints ->
                // Keep the popup width stable as the delete button takes up space.
                val available = if (constraints.hasBoundedWidth) {
                    (constraints.maxWidth + offset.roundToInt()).coerceAtLeast(0)
                } else constraints.maxWidth
                val item = measurable.measure(constraints.copy(minWidth = 0, maxWidth = available))
                layout(constraints.constrainWidth(item.width), item.height) { item.place(0, 0) }
            }.semantics {
                customActions = listOf(CustomAccessibilityAction(removal.description) {
                    onRemove()
                    true
                })
            },
            onClick = { if (revealed) onReveal(false) else onPick() },
        )
        if (offset < 0f) {
            Box(Modifier.matchParentSize(), contentAlignment = androidx.compose.ui.AbsoluteAlignment.CenterRight) {
                Box(
                    Modifier.absoluteOffset { IntOffset((widthPx + offset).roundToInt(), 0) }
                        .width(actionWidth).fillMaxHeight().background(MaterialTheme.colorScheme.error)
                        .clickable(enabled = revealed, onClick = onRemove),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(removal.label, color = MaterialTheme.colorScheme.onError)
                }
            }
        }
    }
}
