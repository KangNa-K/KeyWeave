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
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.constrainWidth
import com.knj.keyweave.model.Profile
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

internal data class WorkbenchChoice(val id: String?, val label: String, val removal: ChoiceRemoval? = null)

@Composable
internal fun MappingWorkbenchToolbar(
    state: UiState,
    profile: Profile?,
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
    onMenus: () -> Unit,
    onPresets: () -> Unit,
    onPause: () -> Unit,
    onAccess: () -> Unit,
    onDevices: () -> Unit,
    onSettings: () -> Unit,
) {
    val effectiveWidth = width / LocalDensity.current.fontScale.coerceAtLeast(1f)
    val compactTablet = tourBox && effectiveWidth in 960f..<1050f
    val singleRow = effectiveWidth >= 1050f || compactTablet
    val narrow = effectiveWidth < 625f
    ManagementPanel(modifier, padding = if (singleRow && !compactTablet) 14.dp else 6.dp) {
        val controls: @Composable RowScope.() -> Unit = {
            WorkbenchPicker(
                "设备", devices, selectedDevice, ready, onDevice, extraLabel = "设备检查与试按", onExtra = onDevices,
                onTourBoxModelPicker = onModelPicker.takeIf { tourBox },
                connected = deviceConnected, icon = null, onRemove = onRemoveDevice,
                modifier = Modifier.weight(1.6f, fill = !singleRow).widthIn(max = 255.dp),
                narrow = narrow,
            )
            VerticalDivider(Modifier.height(24.dp))
            WorkbenchPicker("全局", scopes, selectedScope, ready, onScope, extraLabel = "选择应用", onExtra = onChooseApp,
                onRemove = onRemoveScope,
                narrow = narrow, modifier = Modifier.weight(.9f, fill = !singleRow).widthIn(max = 174.dp))
            VerticalDivider(Modifier.height(24.dp))
            WorkbenchPicker("方案", plans?.plans.orEmpty().map { WorkbenchChoice(it.id, it.name) }, plans?.activeId, ready,
                onPick = { it?.let(onPlan) }, icon = Icons.Outlined.Layers, narrow = narrow,
                onPlanAction = onPlanAction,
                modifier = Modifier.weight(1f, fill = !singleRow).widthIn(max = 165.dp))
        }
        val actions: @Composable RowScope.() -> Unit = {
            val colors = MaterialTheme.colorScheme
            val paused = state.config.paused
            val status = when {
                !state.accessibilityReady -> state.accessibility.action
                paused -> if (narrow) "已暂停" else "映射已暂停"
                else -> if (narrow) "运行中" else "映射运行中"
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ToolbarAction("软件预设", Icons.Outlined.Apps, effectiveWidth >= 455f && !compactTablet, ready && profile != null, onPresets)
                ToolbarAction("自定义菜单", Icons.AutoMirrored.Outlined.List, !narrow, ready && profile != null, onMenus)
                ToolbarAction("设置与更新", Icons.Outlined.Settings, !narrow, ready, onSettings)
            }
            if (!narrow) VerticalDivider(Modifier.height(24.dp))
            FilledTonalButton(
                onClick = if (state.accessibilityReady) onPause else onAccess,
                enabled = ready && !state.accessibility.waiting,
                modifier = (if (singleRow) Modifier else Modifier.weight(1f, fill = false)).semantics {
                    if (state.accessibilityReady) onClick(if (paused) "恢复映射" else "暂停映射", null)
                },
                colors = ButtonDefaults.filledTonalButtonColors(colors.surfaceContainerHigh, colors.onSurfaceVariant),
                contentPadding = PaddingValues(horizontal = if (narrow) 10.dp else 16.dp, vertical = 8.dp),
            ) {
                Text(status, Modifier.weight(1f, fill = false))
                if (state.accessibilityReady) {
                    Icon(if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, null,
                        Modifier.padding(start = 6.dp).size(20.dp))
                }
            }
        }
        if (singleRow) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically, content = controls)
                actions()
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (narrow) Arrangement.SpaceBetween else Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically) {
                actions()
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, content = controls)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolbarAction(
    label: String,
    icon: ImageVector,
    showLabel: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    if (!showLabel) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = { PlainTooltip { Text(label) } },
            state = rememberTooltipState(),
        ) {
            IconButton(onClick, enabled = enabled, colors = IconButtonDefaults.iconButtonColors(
                contentColor = colors.onSurfaceVariant,
            )) { Icon(icon, label, Modifier.size(20.dp)) }
        }
        return
    }
    TextButton(onClick, enabled = enabled, colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant)) {
        Icon(icon, null, Modifier.size(20.dp))
        Text(label, Modifier.padding(start = 6.dp), maxLines = 1)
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
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(modifier) {
        Surface(onClick = { expanded = true }, enabled = enabled, color = Color.Transparent,
            shape = MaterialTheme.shapes.small, contentColor = colors.onSurface,
            modifier = Modifier.semantics {
                if (connected != null) stateDescription = if (connected) "设备已连接" else "设备未连接"
            }) {
            Row(Modifier.heightIn(min = 48.dp).padding(horizontal = if (narrow) 4.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (narrow) 3.dp else 7.dp)) {
                if (connected != null) {
                    val indicator = if (connected) colors.tertiary else colors.outline
                    Box(Modifier.size(16.dp).background(indicator.copy(alpha = .14f), CircleShape),
                        contentAlignment = Alignment.Center) {
                        Box(Modifier.size(8.dp).background(indicator, CircleShape))
                    }
                } else if (!narrow && icon != null) {
                    Icon(icon, null, Modifier.size(19.dp), tint = colors.onSurfaceVariant)
                }
                Text(choices.firstOrNull { it.id == selected }?.label ?: label,
                    modifier = Modifier.weight(1f, fill = false),
                    style = if (narrow) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
                    fontWeight = if (icon == null) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Outlined.ExpandMore, null, Modifier.size(17.dp), tint = colors.onSurfaceVariant)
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
                    DropdownMenuItem(text = { Text(choice.label) }, onClick = pick, trailingIcon = {
                        if (onPlanAction != null && selected == choice.id) Icon(Icons.Outlined.Check, "当前方案")
                    })
                }
            }
            if (onPlanAction != null) {
                if (choices.isEmpty()) {
                    DropdownMenuItem(text = { Text(PlanAction.SHARE.label) }, onClick = {
                        expanded = false
                        onPlanAction(PlanAction.SHARE)
                    })
                } else {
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
