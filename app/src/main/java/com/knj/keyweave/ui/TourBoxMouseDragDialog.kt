@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.knj.keyweave.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MouseDragTarget
import com.knj.keyweave.model.TourBoxMouseDragBinding
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchPoint
import com.knj.keyweave.model.conflictMessage
import com.knj.keyweave.model.modifierLabel
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxWheel
import kotlin.math.roundToInt

@Composable
internal fun TourBoxMouseDragDialog(
    draft: TourBoxMouseDragBinding,
    existing: List<TourBoxMouseDragBinding>,
    initialPackage: String?,
    appName: (String) -> String,
    accessibilityReady: Boolean,
    keyboardReady: Boolean,
    busy: Boolean,
    error: String?,
    onDraftChange: (TourBoxMouseDragBinding) -> Unit,
    onSelectApp: (((UiApp) -> Unit) -> Unit),
    onPickOrigin: (String, TouchLayout) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val isExisting = existing.any { it.id == draft.id }
    val conflict = draft.conflictMessage(existing)
    val androidSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
    val modifierControl = TourBoxControl.entries.firstOrNull { it.code == draft.modifier.code && !it.rotary }
    val modifierLabel = modifierControl?.label() ?: "按钮 ${draft.modifier.code.toString(16).uppercase()}"
    val shortcut = "$modifierLabel + ${wheelTitle(draft.wheel)}"
    var targetPackage by rememberSaveable(draft.id) {
        mutableStateOf(draft.anchors.firstOrNull()?.packageName ?: initialPackage)
    }
    var modifierExpanded by rememberSaveable { mutableStateOf(false) }
    var stepsExpanded by rememberSaveable { mutableStateOf(false) }

    KeyWeaveFormDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = if (isExisting) "编辑模拟鼠标拖拽" else "新增模拟鼠标拖拽",
        size = DialogSize.Details,
        confirmButton = {
            Button(onClick = onSave, enabled = !busy && conflict == null) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(if (busy) "取消拾取" else "取消") }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().testTag("mouseDragEditor").verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SupportingText("按住修饰键转动旋钮，松开修饰键结束。当前组合：$shortcut")
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    SupportingText("正在等待目标应用并等待你轻点起点。取消后可继续编辑。")
                }
                error?.let { ErrorMessage(it) }

                Text("按住键", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { modifierExpanded = true },
                        enabled = !busy,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(modifierLabel)
                            Text("▾")
                        }
                    }
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = modifierExpanded,
                    onDismissRequest = { modifierExpanded = false },
                ) {
                    TourBoxControl.entries.filterNot { it.rotary }.forEach { control ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(control.label()) },
                            onClick = {
                                modifierExpanded = false
                                onDraftChange(draft.copy(modifier = InputControl.TourBox(control.code)))
                            },
                        )
                    }
                }

                Text("旋钮", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TourBoxWheel.entries.forEach { wheel ->
                        FilterChip(
                            selected = draft.wheel == wheel,
                            enabled = !busy,
                            onClick = { onDraftChange(draft.copy(wheel = wheel)) },
                            label = { Text(wheelTitle(wheel)) },
                        )
                    }
                }

                Text("拖拽方式", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MouseDragTarget.entries.forEach { target ->
                        FilterChip(
                            selected = draft.target == target,
                            enabled = !busy,
                            onClick = { onDraftChange(draft.copy(target = target)) },
                            label = { Text(target.label) },
                        )
                    }
                }
                SupportingText(
                    if (draft.target.isCanvas) "画布拖动使用鼠标中键。" else "滑块拖动使用鼠标左键。",
                )

                Text("每格移动", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { stepsExpanded = true },
                        enabled = !busy,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${draft.stepsPerDetent} 格")
                            Text("▾")
                        }
                    }
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = stepsExpanded,
                    onDismissRequest = { stepsExpanded = false },
                ) {
                    (1..8).forEach { steps ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("$steps 格 · ${6 * steps}dp") },
                            onClick = {
                                stepsExpanded = false
                                onDraftChange(draft.copy(stepsPerDetent = steps))
                            },
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("反向拖动", style = MaterialTheme.typography.titleSmall)
                        SupportingText("开启后，顺时针与逆时针的移动方向互换。")
                    }
                    Switch(
                        checked = draft.reverseDirection,
                        enabled = !busy,
                        onCheckedChange = { onDraftChange(draft.copy(reverseDirection = it)) },
                    )
                }

                HorizontalDivider()
                Text("每个应用单独保存起点", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold)
                SupportingText(
                    "先选择目标应用，再切到该应用并轻点控件位置作为固定起点。窗口布局或尺寸变化超出触屏动作兼容范围时，需要重新拾取。",
                )
                if (!androidSupported) {
                    ErrorMessage("模拟鼠标拖拽需要 Android 14 或更新版本。")
                }
                if (!keyboardReady) {
                    SupportingText("开始拖拽需要连接 Shizuku。现在仍可保存绑定和拾取起点。")
                }
                if (!accessibilityReady) {
                    SupportingText("拾取起点和前台定位需要连接无障碍服务。")
                } else if (androidSupported && keyboardReady) {
                    SupportingText("已满足运行条件。在 CSP 等目标应用中按住 $modifierLabel 并转动 ${wheelTitle(draft.wheel)}。")
                }

                Text("目标应用", style = MaterialTheme.typography.titleSmall)
                if (targetPackage == null) {
                    OutlinedButton(
                        onClick = { onSelectApp { app -> targetPackage = app.packageName } },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text("选择目标应用") }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(appName(targetPackage!!), style = MaterialTheme.typography.bodyLarge)
                            SupportingText(targetPackage!!)
                        }
                        TextButton(
                            onClick = { onSelectApp { app -> targetPackage = app.packageName } },
                            enabled = !busy,
                        ) { Text("更换应用") }
                    }
                }

                val configuredPackages = draft.anchors.map { it.packageName }.distinct()
                if (configuredPackages.isNotEmpty()) {
                    Text("已保存起点的应用", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        configuredPackages.forEach { packageName ->
                            FilterChip(
                                selected = targetPackage == packageName,
                                enabled = !busy,
                                onClick = { targetPackage = packageName },
                                label = { Text(appName(packageName)) },
                            )
                        }
                    }
                }

                val selectedPackage = targetPackage
                if (selectedPackage == null) {
                    SupportingText("选择目标应用后，可分别为竖屏、横屏和两种分屏保存起点。")
                } else {
                    TouchLayout.entries.forEach { layout ->
                        val anchor = draft.anchors.firstOrNull {
                            it.packageName == selectedPackage && it.layout == layout
                        }
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(layout.label(), style = MaterialTheme.typography.titleSmall)
                                if (anchor == null) {
                                    SupportingText("尚未拾取起点")
                                } else {
                                    SupportingText(
                                        "X ${(anchor.point.x * 100).roundToInt()}% · Y ${(anchor.point.y * 100).roundToInt()}% · " +
                                            "${anchor.referenceWidthPx}×${anchor.referenceHeightPx}px",
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    FilledTonalButton(
                                        onClick = { onPickOrigin(selectedPackage, layout) },
                                        enabled = !busy && accessibilityReady,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) { Text(if (anchor == null) "拾取起点" else "重新拾取") }
                                    if (anchor != null) {
                                        TextButton(
                                            onClick = {
                                                onDraftChange(draft.copy(anchors = draft.anchors - anchor))
                                            },
                                            enabled = !busy,
                                        ) { Text("移除") }
                                    }
                                }
                            }
                        }
                    }
                }

                if (draft.anchors.isEmpty()) {
                    SupportingText("保存前尚未拾取任何应用的起点；在对应应用中触发时会提示重新拾取。")
                }
                conflict?.let { ErrorMessage(it) }
                if (isExisting) {
                    HorizontalDivider()
                    TextButton(onClick = onDelete, enabled = !busy) { Text("删除鼠标拖拽绑定") }
                }
            }
        },
    )
}

@Composable
internal fun TourBoxMouseDragManagerDialog(
    bindings: List<TourBoxMouseDragBinding>,
    appName: (String) -> String,
    enabled: Boolean,
    onAdd: () -> Unit,
    onEdit: (TourBoxMouseDragBinding) -> Unit,
    onClose: () -> Unit,
) {
    KeyWeaveFormDialog(
        onDismissRequest = onClose,
        title = "TourBox 鼠标拖拽",
        size = DialogSize.Details,
        confirmButton = { Button(onClick = onAdd, enabled = enabled) { Text("新增绑定") } },
        dismissButton = { TextButton(onClick = onClose) { Text("完成") } },
        text = {
            Column(
                Modifier.fillMaxWidth().testTag("mouseDragManager").verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SupportingText("按住指定按键并转动对应旋钮，松开按键结束拖动。每个目标应用单独保存起点。")
                if (bindings.isEmpty()) {
                    SupportingText("还没有鼠标拖拽绑定。")
                }
                bindings.forEach { binding ->
                    Card(
                        onClick = { if (enabled) onEdit(binding) },
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth().testTag("mouseDragBinding:${binding.id}"),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text("${binding.modifierLabel()} + ${wheelTitle(binding.wheel)}", fontWeight = FontWeight.Bold)
                            Text(binding.target.label, style = MaterialTheme.typography.bodyMedium)
                            val packages = binding.anchors.map { appName(it.packageName) }.distinct()
                            SupportingText(if (packages.isEmpty()) "尚未设置应用起点" else packages.joinToString("、"))
                        }
                    }
                }
            }
        },
    )
}

private fun wheelTitle(wheel: TourBoxWheel): String = when (wheel) {
    TourBoxWheel.SCROLL -> "Scroll"
    TourBoxWheel.KNOB -> "Knob"
    TourBoxWheel.DIAL -> "Dial"
}

internal fun MouseDragTargetShortLabel(target: MouseDragTarget): String = target.label
