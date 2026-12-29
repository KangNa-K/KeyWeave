@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.knj.keyweave.ui

import android.os.Build
import androidx.lifecycle.compose.LifecycleResumeEffect

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.East
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.West
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MouseDragTarget
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Q36MotionAxis
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.SystemActionGroup
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchVariant
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.model.hidSlot
import com.knj.keyweave.model.isGyroButtonKeyCode
import kotlin.math.roundToInt

@Composable
internal fun EditorPanel(
    modifier: Modifier,
    draft: MappingDraft,
    scopeName: String,
    device: DeviceIdentity?,
    fallback: Rule?,
    ready: Boolean,
    accessibility: AccessibilityStatus,
    keyboardReady: Boolean,
    fixedTourBoxModel: TourBoxDiagramModel?,
    padLabel: String?,
    availableGestures: Set<TriggerGesture>,
    apps: List<UiApp>,
    onChange: (MappingDraft) -> Unit,
    onCaptureWheelSelection: () -> Unit = {},
    onBack: () -> Unit,
    onAccess: (UiAccess) -> Unit,
    onLearn: (Boolean) -> Unit,
    occupiedGestures: Set<TriggerGesture> = emptySet(),
    onAddGesture: ((TriggerGesture) -> Unit)? = null,
    onSelectApp: ((UiApp) -> Unit) -> Unit,
    onRecord: (String, TouchLayout) -> Unit,
    onTestTouch: (TouchVariant) -> Unit,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    motionCheck: @Composable () -> Unit = {},
    onPickMouseDragOrigin: ((String, TouchLayout) -> Unit)? = null,
) {
    val issue = draft.issue(LocalPresetConfig.current)
    val binding = fixedTourBoxModel != null || padLabel != null
    val accessibilityReady = accessibility == AccessibilityStatus.CONNECTED
    val requiresKeyboard = draft.activeOutputs.any {
        it.kind == ActionKind.KEYS || it.kind == ActionKind.MACRO || it.kind == ActionKind.Q36_MOTION_DIAL ||
            it.kind == ActionKind.GYRO_MOUSE_DRAG
    }
    ManagementPanel(modifier.fillMaxSize()) { corners ->
        BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
            val fontScale = LocalDensity.current.fontScale
            val effectiveHeight = maxHeight.value / fontScale
            val compact = maxWidth.value / fontScale < 460f
            val scrollIssue = effectiveHeight < 240f
            val capture = if (binding && draft.kind == ActionKind.KEYS) {
                remember(draft.id, draft.outputIndex, draft.sendMode, draft.otherOutputs.size) { OutputShortcutKeyCapture() }
            } else null
            val header: @Composable () -> Unit = {
                if (binding) {
                    BindingEditorHeader(
                        draft, scopeName, fixedTourBoxModel, padLabel, availableGestures, ready,
                        draft.canUseQ36MotionDial(device), capture, onChange, onCaptureWheelSelection, onBack, onLearn,
                    )
                } else RuleEditorHeader(draft, scopeName, device, ready, onChange, onLearn)
                if (fallback != null) SupportingText("停用后继承全局 · ${fallback.outputLabel(LocalMenus.current)}", maxLines = 2)
            }

            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Keep the text field in the same composition as the viewport resizes.
                    header()
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (scrollIssue && issue != null) RuleEditorIssue(issue)
                    if (draft.sendMode == SendMode.AB || draft.sendMode == SendMode.ROTATION) {
                        SendModeEditor(draft, ready, showModes = false, onChange)
                    }
                    key(draft.id, draft.outputIndex, draft.sendMode, draft.otherOutputs.size) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!binding) SectionTitle("执行动作")
                            if ((draft.kind == ActionKind.Q36_MOTION_DIAL ||
                                    draft.kind == ActionKind.GYRO_MOUSE_DRAG || draft.kind == ActionKind.GYRO_WHEEL) &&
                                device?.transport == Transport.HID
                            ) motionCheck()
                            when (draft.kind) {
                                ActionKind.MENU, ActionKind.WHEEL, ActionKind.GYRO_WHEEL -> {
                                    val choices = LocalMenus.current.filter { it.wheel == (draft.kind != ActionKind.MENU) }
                                    if (choices.isEmpty()) SupportingText("请先在工作台的「自定义菜单」中新建${draft.kind.label}。")
                                    RuleEditorActions {
                                        choices.forEach { menu ->
                                            RuleEditorOptionChip(
                                                menu.name + if (menu.enabled) "" else " · 已停用",
                                                draft.menuId == menu.id, ready,
                                            ) { onChange(draft.copy(menuId = menu.id)) }
                                        }
                                    }
                                    if (choices.any { it.id == draft.menuId && !it.enabled }) {
                                        SupportingText("此菜单已停用，启用后才能呼出。")
                                    }
                                    if (draft.kind == ActionKind.GYRO_WHEEL) {
                                        RuleEditorActions {
                                            OutlinedTextField(
                                                value = draft.wheelSelectionButtonCode.takeIf { it != 0 }?.let(::keyLabel) ?: "未指定",
                                                onValueChange = {}, readOnly = true, enabled = ready,
                                                modifier = Modifier.weight(1f), label = { Text("内圈切换键") }, singleLine = true,
                                            )
                                            RuleEditorTonalButton("录入按键", ready, onCaptureWheelSelection)
                                            if (draft.wheelSelectionButtonCode != 0) {
                                                RuleEditorTextButton("清除", ready) {
                                                    onChange(draft.copy(wheelSelectionButtonCode = 0))
                                                }
                                            }
                                        }
                                        SupportingText("按下此键切换体感工具轮内圈分组。每条绑定可单独设置。")
                                    }
                                }
                                ActionKind.KEYS -> KeyActionEditor(draft, ready, capture, onChange)
                                ActionKind.Q36_MOTION_DIAL -> Q36MotionDialEditor(draft, ready, onChange)
                                ActionKind.GYRO_MOUSE_DRAG -> GyroMouseDragEditor(
                                    draft, apps, ready, onChange, onSelectApp, onPickMouseDragOrigin,
                                )
                                ActionKind.MACRO -> MacroEditor(draft, ready, onChange)
                                ActionKind.SYSTEM -> SystemActionOptions(draft.system, ready) {
                                    onChange(draft.copy(system = it))
                                }
                                ActionKind.TOUCH -> TouchEditor(
                                    draft, apps, ready, accessibilityReady, onChange, onSelectApp, onRecord, onTestTouch,
                                )
                                ActionKind.PASS -> SupportingText(if (draft.packageName != null) {
                                    "此应用保留原键行为，并覆盖同一触发键的全局动作。"
                                } else "保留实体按键的原有行为。")
                            }
                        }
                    }
                    val gesturesInUse = occupiedGestures + draft.gesture
                    if (draft.kind == ActionKind.KEYS && draft.sendMode == SendMode.STANDARD &&
                        gesturesInUse.any { it != TriggerGesture.PRESS }) {
                        SupportingText("已启用多手势识别，普通动作需要等待手势判定。")
                    }
                    if (draft.kind != ActionKind.Q36_MOTION_DIAL && draft.kind != ActionKind.GYRO_MOUSE_DRAG &&
                        draft.kind != ActionKind.GYRO_WHEEL &&
                        draft.kind != ActionKind.PASS
                    ) {
                        AdvancedSettings(
                            draft = draft,
                            ready = ready,
                            gestures = if (binding) availableGestures else TriggerGesture.entries.filter(draft::supportsGesture).toSet(),
                            gesturesInUse = gesturesInUse,
                            onAddGesture = onAddGesture.takeIf { draft.kind == ActionKind.KEYS && draft.sendMode == SendMode.STANDARD && !draft.rotary },
                            onChange = onChange,
                        )
                    }
                    val grantKeyboard = requiresKeyboard && !keyboardReady
                    if (draft.kind != ActionKind.PASS && (!accessibilityReady || grantKeyboard)) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        RuleEditorActions {
                            if (!accessibilityReady) RuleEditorTonalButton(accessibility.action, ready && !accessibility.waiting) {
                                onAccess(UiAccess.ACCESSIBILITY)
                            }
                            if (grantKeyboard) RuleEditorTonalButton("授权 Shizuku", ready) {
                                onAccess(UiAccess.SHIZUKU)
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                RuleEditorFooter(
                    cornerParent = corners,
                    compact = compact,
                    issue = issue.takeUnless { scrollIssue },
                    ready = ready,
                    canSave = ready && issue == null,
                    binding = binding,
                    deleteLabel = if (fallback != null) "恢复全局" else "删除映射",
                    onDelete = onDelete,
                    onBack = onBack,
                    onSave = onSave,
                )
            }
        }
    }
}

@Composable
private fun SendModeOptions(draft: MappingDraft, ready: Boolean, onChange: (MappingDraft) -> Unit) {
    RuleEditorActions {
        SendMode.entries.forEach { mode ->
            RuleEditorOptionChip(mode.label, draft.sendMode == mode, ready && draft.supportsMode(mode)) {
                if (mode != draft.sendMode) onChange(draft.withMode(mode))
            }
        }
    }
}

@Composable
private fun SendModeEditor(draft: MappingDraft, ready: Boolean, showModes: Boolean, onChange: (MappingDraft) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showModes) {
            SectionTitle("触发方式")
            SendModeOptions(draft, ready, onChange)
        }
        when (draft.sendMode) {
            SendMode.STANDARD -> Unit
            SendMode.RELEASE -> SupportingText("触发后松开按键时执行。")
            SendMode.AB -> SupportingText("按下执行 A，松开执行 B。此键由 AB 模式独占。")
            SendMode.ROTATION -> SupportingText("每次触发执行一项，最后一项执行后回到第一项。")
        }
        val items = draft.activeOutputs
        val index = draft.outputIndex
        if (items.size > 1) RuleEditorActions {
            items.forEachIndexed { position, output ->
                val name = when {
                    draft.sendMode == SendMode.ROTATION -> "第 ${position + 1} 项"
                    position == 0 -> "按下 A"
                    else -> "松开 B"
                }
                val summary = when (output.kind) {
                    ActionKind.KEYS -> output.source?.name ?: output.keys.takeIf { it.isNotEmpty() }?.shortcutLabel()
                    ActionKind.SYSTEM -> output.system.label()
                    ActionKind.MENU, ActionKind.WHEEL, ActionKind.GYRO_WHEEL ->
                        LocalMenus.current.find { it.id == output.menuId }?.name
                    ActionKind.MACRO -> "键盘宏 · ${output.macro.size} 步"
                    ActionKind.TOUCH -> "触屏 · ${output.variants.size} 种布局"
                    ActionKind.PASS, ActionKind.Q36_MOTION_DIAL, ActionKind.GYRO_MOUSE_DRAG -> output.kind.label
                }
                RuleEditorOptionChip("$name · ${summary ?: "待设置"}", position == index, ready) {
                    onChange(draft.selectOutput(position))
                }
            }
        }
        if (draft.sendMode == SendMode.ROTATION) RuleEditorActions {
            fun move(target: Int) {
                val reordered = items.toMutableList()
                reordered.add(target, reordered.removeAt(index))
                onChange(draft.selectOutput(target, reordered))
            }
            RuleEditorTonalButton("添加动作", ready) {
                onChange(draft.selectOutput(items.size, items + DraftOutput(keyMode = KeyMode.TAP)))
            }
            RuleEditorTextButton("前移", ready && index > 0) { move(index - 1) }
            RuleEditorTextButton("后移", ready && index < items.lastIndex) { move(index + 1) }
            RuleEditorTextButton("移除", ready && items.size > 2, destructive = true) {
                val remaining = items.toMutableList().apply { removeAt(index) }
                onChange(draft.selectOutput(minOf(index, remaining.lastIndex), remaining))
            }
        }
    }
}

@Composable
private fun MappingToolbar(
    draft: MappingDraft,
    ready: Boolean,
    onChange: (MappingDraft) -> Unit,
    content: @Composable FlowRowScope.() -> Unit,
) {
    val both = draft.kind == ActionKind.KEYS && draft.paired != null
    val label = if (both) "启用两个方向" else "启用映射"
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val showLabel = maxWidth.value / LocalDensity.current.fontScale >= 580f
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
                content = content,
            )
            Row(
                Modifier.heightIn(min = 48.dp)
                    .semantics { if (!showLabel) contentDescription = label }
                    .toggleable(value = draft.enabled, enabled = ready, role = Role.Switch) {
                        onChange(draft.copy(enabled = it))
                    },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showLabel) Text(label, style = MaterialTheme.typography.labelLarge)
                Switch(checked = draft.enabled, onCheckedChange = null, enabled = ready)
            }
        }
    }
}

@Composable
private fun BindingEditorHeader(
    draft: MappingDraft,
    scopeName: String,
    model: TourBoxDiagramModel?,
    padLabel: String?,
    availableGestures: Set<TriggerGesture>,
    ready: Boolean,
    canUseQ36MotionDial: Boolean,
    capture: OutputShortcutKeyCapture?,
    onChange: (MappingDraft) -> Unit,
    onCaptureWheelSelection: () -> Unit,
    onBack: () -> Unit,
    onLearn: (Boolean) -> Unit,
) {
    val input = requireNotNull(draft.control)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MappingToolbar(draft, ready, onChange) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onBack, enabled = ready) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回按键设置")
                }
                if (model != null && input is InputControl.TourBox) {
                    draft.tourBoxPrefix?.knownControl()?.let {
                        TourBoxControlGlyph(it, model, MaterialTheme.colorScheme.primary)
                        Text("→", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    input.knownControl()?.let { TourBoxControlGlyph(it, model, MaterialTheme.colorScheme.primary) }
                }
                Text(if (draft.original == null) "新增绑定" else "编辑绑定",
                    Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            }
            RuleEditorActionMenu(
                draft.kind, ready, draft.canPass, binding = true,
                canUseQ36MotionDial = canUseQ36MotionDial,
                canUseGyroWheel = (draft.control as? InputControl.Key)?.keyCode?.let { keyCode ->
                    keyCode != 0 && (isGyroButtonKeyCode(keyCode) || keyCode.hidSlot()?.let { it <= 128 } == true)
                } == true,
            ) { kind ->
                onChange(draft.copy(kind = kind, menuId = draft.menuId.takeIf { kind == draft.kind }))
            }
        }
        val label = listOfNotNull(padLabel, input.label()).distinct().joinToString(" · ")
        val trigger = listOfNotNull(draft.trigger?.prefixControl?.label(), label).joinToString(" → ")
        if (padLabel != null) {
            TriggerLearningActions(draft, ready, onChange, onLearn, bindingLabel = "$trigger · $scopeName")
        } else {
            SupportingText("$trigger · $scopeName", maxLines = 2)
        }
        OutlinedTextField(
            value = draft.feedbackLabel,
            onValueChange = { onChange(draft.copy(feedbackLabel = it)) },
            modifier = Modifier.fillMaxWidth(),
            enabled = ready,
            label = { Text("触发提示名称") },
            placeholder = { Text("留空时自动显示动作名称") },
            singleLine = true,
        )
        if (capture != null) {
            Text("当前输出 · ${draft.keys.shortcutLabel()}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun BindingToolbarButton(
    ready: Boolean,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = ready,
        modifier = Modifier.heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.small,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
        content = content,
    )
}

@Composable
private fun AdvancedSettings(
    draft: MappingDraft,
    ready: Boolean,
    gestures: Set<TriggerGesture>,
    gesturesInUse: Set<TriggerGesture>,
    onAddGesture: ((TriggerGesture) -> Unit)?,
    onChange: (MappingDraft) -> Unit,
) {
    var expanded by rememberSaveable(draft.id, draft.outputIndex) { mutableStateOf(false) }
    var specialOpen by rememberSaveable(draft.id, draft.outputIndex) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        RuleEditorTextButton("高级设置", ready) { expanded = !expanded }
        if (!expanded) return@Column
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (draft.kind == ActionKind.KEYS && !draft.tapOnly) {
                    val specialLabel = if (draft.keyMode == KeyMode.KEYBOARD) "关闭" else draft.keyMode.specialLabel()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("specialOutputToggle")
                            .clip(MaterialTheme.shapes.small)
                            .clickable(enabled = ready, role = Role.Button) { specialOpen = !specialOpen }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("特殊输出", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Text(
                            specialLabel,
                            Modifier.testTag("specialOutputValue"),
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Icon(
                            if (specialOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (specialOpen) "收起特殊输出" else "展开特殊输出",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (specialOpen) {
                        KeyModeOptions(draft, ready, onChange)
                        SupportingText(when (draft.keyMode) {
                            KeyMode.KEYBOARD -> "与普通键盘一致：点按、长按自动重复、松开立即停止。"
                            KeyMode.TAP -> "无论按住多久，只发送一次点按。"
                            KeyMode.HOLD -> "只保持按下状态，禁用自动重复。"
                            KeyMode.REPEAT -> "按自定义频率反复发送完整点击。"
                        })
                        if (draft.keyMode == KeyMode.REPEAT) {
                            MillisField("起始延迟（毫秒）", draft.holdDelay, 100L..2_000L, ready) {
                                onChange(draft.copy(holdDelay = it))
                            }
                            MillisField("连发间隔（毫秒）", draft.repeatInterval, 50L..1_000L, ready) {
                                onChange(draft.copy(repeatInterval = it))
                            }
                        }
                    }
                }
                if (onAddGesture != null) {
                    val addable = listOf(TriggerGesture.PRESS, TriggerGesture.DOUBLE, TriggerGesture.LONG_PRESS).filter {
                        it !in gesturesInUse && draft.supportsGesture(it)
                    }
                    if (addable.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("额外动作", style = MaterialTheme.typography.titleSmall)
                        addable.forEach { gesture ->
                            RuleEditorTextButton("添加${gesture.addActionLabel()}动作", ready) {
                                onAddGesture(gesture)
                            }
                        }
                    }
                } else if (draft.kind != ActionKind.KEYS || gestures.size > 1) {
                    SectionTitle("手势")
                    RuleEditorActions {
                        TriggerGesture.entries.forEach { gesture ->
                            RuleEditorOptionChip(
                                gesture.label(), draft.gesture == gesture,
                                ready && gesture in gestures && draft.supportsGesture(gesture),
                            ) { onChange(draft.copy(gesture = gesture)) }
                        }
                    }
                }
                if (draft.kind != ActionKind.Q36_MOTION_DIAL) {
                    SectionTitle("触发方式")
                    SendModeOptions(draft, ready, onChange)
                    when (draft.sendMode) {
                        SendMode.STANDARD -> Unit
                        SendMode.RELEASE -> SupportingText("触发后松开按键时执行。")
                        SendMode.AB -> SupportingText("按下执行 A，松开执行 B。此键由 AB 模式独占。")
                        SendMode.ROTATION -> SupportingText("每次触发执行一项，最后一项执行后回到第一项。")
                    }
                }
            }
        }
    }
}

internal fun TriggerGesture.addActionLabel(): String = when (this) {
    TriggerGesture.PRESS -> "按下"
    TriggerGesture.DOUBLE -> "双击"
    TriggerGesture.LONG_PRESS -> "长按"
}

@Composable
private fun RuleEditorHeader(
    draft: MappingDraft,
    scopeName: String,
    device: DeviceIdentity?,
    ready: Boolean,
    onChange: (MappingDraft) -> Unit,
    onLearn: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MappingToolbar(draft, ready, onChange) {
            Column(Modifier.align(Alignment.CenterVertically), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (draft.original == null) "新建映射" else "编辑映射",
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                )
                SupportingText("适用范围 · $scopeName", maxLines = 2)
            }
            RuleEditorActionMenu(draft.kind, ready, draft.canPass, canUseQ36MotionDial = draft.canUseQ36MotionDial(device)) { kind ->
                onChange(draft.copy(kind = kind, menuId = draft.menuId.takeIf { kind == draft.kind }))
            }
        }
        draft.trigger?.let { trigger ->
            val control = (trigger.control as? InputControl.TourBox)?.knownControl()
            val model = TourBoxDiagramModel.detectedFromName(device?.name)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (control != null && model != null) {
                        trigger.tourBoxPrefix?.knownControl()?.let { prefix ->
                            TourBoxControlGlyph(prefix, model, MaterialTheme.colorScheme.primary)
                        }
                        TourBoxControlGlyph(control, model, MaterialTheme.colorScheme.primary)
                    }
                    Column {
                        Text(trigger.label(), style = MaterialTheme.typography.titleMedium)
                        SupportingText(device?.name ?: "已保存设备", maxLines = 2)
                    }
                }
            }
        }
        TriggerLearningActions(draft, ready, onChange, onLearn)
    }
}

@Composable
private fun TriggerLearningActions(
    draft: MappingDraft,
    ready: Boolean,
    onChange: (MappingDraft) -> Unit,
    onLearn: (Boolean) -> Unit,
    bindingLabel: String? = null,
) {
    @Composable
    fun LearnButton(label: String, prefix: Boolean) {
        if (bindingLabel == null) {
            RuleEditorTonalButton(label, ready) { onLearn(prefix) }
        } else {
            RuleEditorTextButton(label, ready) { onLearn(prefix) }
        }
    }

    val hasPrefix = draft.trigger?.prefixControl != null
    val buttons: @Composable FlowRowScope.() -> Unit = {
        LearnButton(if (draft.control == null) "录入触发键" else "重新录入", prefix = false)
        if (draft.control != null && draft.sendMode != SendMode.AB) {
            LearnButton(if (hasPrefix) "更换前缀" else "添加组合前缀", prefix = true)
        }
        if (hasPrefix && draft.sendMode != SendMode.AB) {
            RuleEditorTextButton("移除前缀", ready) { onChange(draft.copy(prefix = null, tourBoxPrefix = null)) }
        }
    }
    if (bindingLabel == null) {
        RuleEditorActions(buttons)
    } else {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            SupportingText(bindingLabel, maxLines = 2)
            FlowRow(horizontalArrangement = Arrangement.End, content = buttons)
        }
    }
    if (hasPrefix) {
        SupportingText("先按住前缀键，再按触发键。规则生效时会占用前缀键。")
    }
}

@Composable
private fun RuleEditorActionMenu(
    selected: ActionKind,
    ready: Boolean,
    canPass: Boolean,
    binding: Boolean = false,
    entry: Boolean = false,
    canUseQ36MotionDial: Boolean = false,
    canUseGyroWheel: Boolean = false,
    onSelect: (ActionKind) -> Unit,
) {
    fun label(kind: ActionKind) = if (binding && kind == ActionKind.KEYS) "快捷键" else kind.label
    val kinds = ActionKind.entries.filter { kind ->
        (canPass || kind != ActionKind.PASS) && (!entry || kind !in listOf(ActionKind.WHEEL, ActionKind.MENU)) &&
            (kind != ActionKind.Q36_MOTION_DIAL || !entry && canUseQ36MotionDial) &&
            (kind != ActionKind.GYRO_WHEEL || binding && !entry && canUseGyroWheel) &&
            (kind != ActionKind.GYRO_MOUSE_DRAG || !entry)
    }
    var expanded by remember(ready) { mutableStateOf(false) }
    Box {
        val toolbar = binding && !entry
        val buttonContent: @Composable RowScope.() -> Unit = {
            Text(label(selected), Modifier.weight(1f, fill = false).padding(end = 4.dp))
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = "动作类型",
                modifier = Modifier.size(if (toolbar) 18.dp else 20.dp),
            )
        }
        if (toolbar) {
            BindingToolbarButton(ready, onClick = { expanded = true }, content = buttonContent)
        } else {
            FilledTonalButton(
                onClick = { expanded = true },
                enabled = ready,
                modifier = Modifier.heightIn(min = 48.dp),
                shape = MaterialTheme.shapes.small,
                contentPadding = RuleEditorButtonPadding,
                content = buttonContent,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            kinds.forEach { kind ->
                DropdownMenuItem(
                    text = { Text(label(kind)) },
                    trailingIcon = if (kind == selected) {
                        { Icon(Icons.Default.Check, contentDescription = "当前动作类型") }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelect(kind)
                    },
                )
            }
        }
    }
}

@Composable
private fun RuleEditorFooter(
    cornerParent: NestedCorners,
    compact: Boolean,
    issue: String?,
    ready: Boolean,
    canSave: Boolean,
    binding: Boolean,
    deleteLabel: String,
    onDelete: (() -> Unit)?,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    val save = cornerParent.child(MaterialTheme.shapes.small)
    val delete: @Composable () -> Unit = {
        if (onDelete != null) {
            val button = cornerParent.child(MaterialTheme.shapes.small)
            RuleEditorTextButton(deleteLabel, ready, destructive = true,
                modifier = button.modifier, shape = button.shape, onClick = onDelete)
        }
    }
    val actions: @Composable () -> Unit = {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RuleEditorTextButton(if (binding) "取消" else "关闭", ready, onClick = onBack)
            Button(
                onClick = onSave,
                enabled = canSave,
                modifier = save.modifier.heightIn(min = 48.dp),
                shape = save.shape,
                contentPadding = RuleEditorButtonPadding,
            ) { Text(if (binding) "保存" else "保存映射") }
        }
    }
    if (compact) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (issue != null) RuleEditorIssue(issue)
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = if (onDelete == null) Arrangement.End else Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                delete()
                actions()
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            delete()
            Box(Modifier.weight(1f)) {
                if (issue != null) RuleEditorIssue(issue)
            }
            actions()
        }
    }
}

@Composable
private fun RuleEditorIssue(issue: String) {
    Text(issue, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun SystemActionOptions(
    selected: SystemAction,
    enabled: Boolean,
    apiLevel: Int = Build.VERSION.SDK_INT,
    onSelect: (SystemAction) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SystemActionGroup.entries.forEach { group ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(group.displayName, style = MaterialTheme.typography.titleSmall)
                RuleEditorActions {
                    SystemAction.entries.filter { it.group == group }.forEach { action ->
                        val available = action.isAvailableOn(apiLevel)
                        val label = if (available) {
                            action.displayName
                        } else {
                            "${action.displayName} · 需 ${action.minimumAndroidVersionLabel()}"
                        }
                        RuleEditorOptionChip(label, selected == action, enabled && available) {
                            onSelect(action)
                        }
                    }
                }
            }
        }
    }
}

private val RuleEditorButtonPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)

@Composable
private fun RuleEditorActions(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

@Composable
private fun RuleEditorTonalButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.small,
        contentPadding = RuleEditorButtonPadding,
    ) { Text(label) }
}

@Composable
private fun RuleEditorTextButton(
    label: String,
    enabled: Boolean = true,
    destructive: Boolean = false,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.small,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = shape,
        colors = ButtonDefaults.textButtonColors(contentColor = if (destructive) colors.error else colors.primary),
        contentPadding = RuleEditorButtonPadding,
    ) { Text(label) }
}

@Composable
private fun RuleEditorOptionChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = selected,
        enabled = enabled,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.small,
        border = null,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.surfaceContainerHigh,
            selectedContainerColor = colors.primaryContainer,
            selectedLabelColor = colors.onPrimaryContainer,
        ),
    )
}

@Composable
private fun FlowRowScope.ShortcutSourceButtons(draft: MappingDraft, ready: Boolean, onChange: (MappingDraft) -> Unit) {
    Box(Modifier.align(Alignment.CenterVertically)) {
        SoftwareActionButton(draft.packageName, ready, draft.tapOnly) {
            onChange(MappingDraft.withAction(draft, it))
        }
    }
    if (draft.sendMode == SendMode.STANDARD && draft.oppositeTrigger != null && draft.deviceId != null) {
        Box(Modifier.align(Alignment.CenterVertically)) { RotaryPairButton(draft, ready, onChange) }
    }
}

@Composable
private fun KeyModeOptions(draft: MappingDraft, ready: Boolean, onChange: (MappingDraft) -> Unit) {
    RuleEditorActions {
        KeyMode.entries.filter(draft::supportsKeyMode).forEach { mode ->
            RuleEditorOptionChip(mode.specialLabel(), draft.keyMode == mode, ready) {
                onChange(draft.copy(keyMode = mode))
            }
        }
    }
}

@Composable
private fun KeyActionEditor(draft: MappingDraft, ready: Boolean, capture: OutputShortcutKeyCapture?,
                            onChange: (MappingDraft) -> Unit) {
    if (draft.sendMode == SendMode.STANDARD && (draft.paired != null || draft.oppositeTrigger != null)) {
        RotaryPairEditor(draft, ready, onChange)
    }
    if (draft.paired == null) draft.source?.let { ShortcutName(it) }
    var keyboardPicker by rememberSaveable(draft.id, draft.outputIndex) { mutableStateOf(false) }
    KeyControl(draft.keys, ready && capture?.isCapturing != true) { onChange(draft.editKeys(it)) }
    RuleEditorActions {
        if (capture != null) {
            ShortcutCaptureButtons(draft.keys, ready, capture) { onChange(draft.editKeys(it)) }
        } else {
            RuleEditorTonalButton("键盘录入", ready) { keyboardPicker = true }
        }
        ShortcutSourceButtons(draft, ready && capture?.isCapturing != true, onChange)
    }
    if (capture == null && keyboardPicker) {
        KeyPicker(draft.keys, onDismiss = { keyboardPicker = false }, title = "设置快捷键") { chosen ->
            onChange(draft.editKeys(chosen))
            keyboardPicker = false
        }
    }
    if (draft.rotary) SupportingText("旋钮的每次转动发送一次点按。")
    if (capture != null) {
        if (capture.isCapturing) SupportingText("按下并松开要录入的实体按键或组合键。")
        capture.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun RotaryPairEditor(draft: MappingDraft, ready: Boolean, onChange: (MappingDraft) -> Unit) {
    val pending = draft.paired
    if (pending != null) {
        val other = pending.trigger.control.label()
        Text(pending.name, style = MaterialTheme.typography.titleSmall)
        SupportingText("${draft.control?.label()} · ${draft.action().label()}")
        SupportingText("$other · ${pending.stroke.label()}")
        val previous = pending.original
        if (previous != null && (previous.action != pending.stroke || previous.sendMode != SendMode.STANDARD)) {
            SupportingText("保存将替换$other 的${previous.sendMode.label}及全部动作，改为标准点按。")
        } else SupportingText("保存时同时更新两个方向。")
        RuleEditorActions {
            RuleEditorTonalButton("反转方向", ready && draft.oppositeTrigger == pending.trigger) {
                onChange(draft.reversePair())
            }
            RuleEditorTextButton("只保存当前方向", ready) { onChange(draft.copy(paired = null)) }
        }
        return
    }

    // Saved pairs are ordinary rules. Stage a swap only when the user requests one.
    val source = draft.source ?: return
    val config = LocalPresetConfig.current
    val opposite = draft.oppositeRule(config) ?: return
    if (opposite.sendMode != SendMode.STANDARD) return
    val stroke = opposite.action as? OutputAction.KeyStroke ?: return
    val other = stroke.source ?: return
    if (other.appId != source.appId || opposite.id == draft.id) return
    val app = LocalPresetApps.current.find { it.id == source.appId } ?: return
    val pair = app.pairs.find {
        (it.negative == source.actionId && it.positive == other.actionId) ||
            (it.positive == source.actionId && it.negative == other.actionId)
    } ?: return
    SupportingText("${pair.name} · ${opposite.trigger.control.label()} · ${stroke.label()}")
    RuleEditorTextButton("反转方向", ready) {
        val saved = PairedDirection(pair.name, opposite.deviceId, opposite.packageName, opposite.trigger, opposite, stroke)
        onChange(draft.reversePair(saved))
    }
}

@Composable
private fun ShortcutCaptureButtons(
    keys: List<Int>, ready: Boolean, capture: OutputShortcutKeyCapture, onChange: (List<Int>) -> Unit,
) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    OutputShortcutWindowKeyCapture(
        capturing = capture.isCapturing && ready,
        onKeyEvent = { event ->
            val handled = capture.record(event)
            if (handled && capture.capturedKeys.isNotEmpty()) onChange(capture.capturedKeys)
            handled
        },
        onCaptureFocusLost = capture::stopForFocusLoss,
    )
    TextButton(enabled = ready, onClick = {
        if (capture.isCapturing) capture.cancel() else {
            focus.clearFocus()
            keyboard?.hide()
            capture.begin()
        }
    }) {
        Icon(Icons.Outlined.Keyboard, null, Modifier.size(20.dp))
        Text(if (capture.isCapturing) "停止录入" else "键盘录入", Modifier.padding(start = 6.dp))
    }
    if (keys.isNotEmpty()) IconButton(enabled = ready, onClick = {
        capture.cancel()
        onChange(emptyList())
    }) {
        Icon(Icons.Outlined.Close, "清除快捷键", Modifier.size(20.dp))
    }
}

@Composable
private fun KeyControl(
    keys: List<Int>,
    ready: Boolean,
    label: String? = null,
    direction: ImageVector? = null,
    showEditIcon: Boolean = true,
    onChange: (List<Int>) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val title = if (label == null) "设置快捷键" else "$label · 设置快捷键"
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .clip(MaterialTheme.shapes.medium).background(colors.surfaceContainerLow)
            .clickable(enabled = ready, role = Role.Button, onClickLabel = title) { open = true }
            .alpha(if (ready) 1f else .38f)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (label != null) {
                Row(
                    Modifier.padding(end = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (direction != null) {
                        Icon(direction, null, Modifier.size(20.dp), tint = colors.primary)
                    }
                    Text(label, style = MaterialTheme.typography.titleSmall)
                }
            }
            if (keys.isEmpty()) {
                Text("选择按键", style = MaterialTheme.typography.labelLarge, color = colors.primary)
            } else {
                ShortcutKeys(keys)
            }
        }
        if (showEditIcon) Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp), tint = colors.primary)
    }
    if (open) KeyPicker(keys, onDismiss = { open = false }, title = title) { chosen ->
        onChange(chosen)
        open = false
    }
}

@Composable
internal fun JoyConMotionCheck(host: UiHost, device: DeviceIdentity?, keyboardReady: Boolean) {
    if (device == null) {
        SupportingText("连接支持体感输入的 HID 设备后可检测体感输入。")
        return
    }
    var status by remember(device) { mutableStateOf("") }
    LifecycleResumeEffect(device, keyboardReady) {
        val probe = try {
            host.observeHid(device, "gyroCheck") { status = it }
        } catch (failure: Exception) {
            status = failure.message ?: "无法检测 HID 设备体感输入"
            null
        }
        onPauseOrDispose { probe?.close() }
    }
    if (status.isNotBlank()) SupportingText(status)
}

@Composable
internal fun Q36MotionDialEditor(draft: MappingDraft, ready: Boolean, onChange: (MappingDraft) -> Unit) {
    val axes = Q36MotionAxis.entries
    SectionTitle("倾斜方向")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        axes.forEachIndexed { index, axis ->
            SegmentedButton(
                selected = draft.axis == axis,
                onClick = { onChange(draft.copy(axis = axis)) },
                enabled = ready,
                shape = SegmentedButtonDefaults.itemShape(index, axes.size, MaterialTheme.shapes.small),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    activeBorderColor = MaterialTheme.colorScheme.primary,
                    inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    inactiveBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
            ) { Text(axis.selectorLabel) }
        }
    }
    val horizontal = draft.axis == Q36MotionAxis.HORIZONTAL
    val negative = if (horizontal) Icons.Outlined.West else Icons.Outlined.ArrowUpward
    val positive = if (horizontal) Icons.Outlined.East else Icons.Outlined.ArrowDownward
    KeyControl(draft.leftKeys, ready, draft.axis.negativeTiltLabel, negative, showEditIcon = false) {
        onChange(draft.copy(leftKeys = it))
    }
    KeyControl(draft.rightKeys, ready, draft.axis.positiveTiltLabel, positive, showEditIcon = false) {
        onChange(draft.copy(rightKeys = it))
    }
    SupportingText("按住按钮或保持摇杆方向，倾斜手柄发送快捷键。松开按钮或摇杆回中即停。")
}

private val GyroMouseDragSpeeds = listOf(80, 160, 260, 400, 600)

@Composable
internal fun GyroMouseDragEditor(
    draft: MappingDraft,
    apps: List<UiApp>,
    ready: Boolean,
    onChange: (MappingDraft) -> Unit,
    onSelectApp: ((UiApp) -> Unit) -> Unit,
    onPickMouseDragOrigin: ((String, TouchLayout) -> Unit)?,
) {
    SectionTitle("拖动目标")
    RuleEditorActions {
        MouseDragTarget.entries.forEach { target ->
            RuleEditorOptionChip(target.label, draft.target == target, ready) {
                onChange(draft.copy(target = target))
            }
        }
    }
    SupportingText(if (draft.target.isCanvas) "画布拖动使用鼠标中键。" else "滑块拖动使用鼠标左键。")

    SectionTitle("移动速度")
    RuleEditorActions {
        GyroMouseDragSpeeds.forEach { speed ->
            RuleEditorOptionChip("$speed px/弧度", draft.mouseDragSpeed == speed, ready) {
                onChange(draft.copy(mouseDragSpeed = speed))
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("反向拖动", style = MaterialTheme.typography.titleSmall)
            SupportingText("反转体感倾斜与鼠标移动的对应方向。")
        }
        Switch(
            checked = draft.mouseDragReverse,
            enabled = ready,
            onCheckedChange = { onChange(draft.copy(mouseDragReverse = it)) },
        )
    }

    val selectedPackage = draft.anchorPackage ?: draft.packageName
    Text("拖动起点", style = MaterialTheme.typography.titleSmall)
    if (selectedPackage == null) {
        RuleEditorTonalButton("选择目标应用", ready) {
            onSelectApp { app -> onChange(draft.copy(anchorPackage = app.packageName)) }
        }
    } else {
        val appName = apps.firstOrNull { it.packageName == selectedPackage }?.label ?: selectedPackage
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(appName, style = MaterialTheme.typography.bodyLarge)
                SupportingText(selectedPackage)
            }
            RuleEditorTextButton("更换应用", ready) {
                onSelectApp { app -> onChange(draft.copy(anchorPackage = app.packageName)) }
            }
        }
    }

    val configuredPackages = draft.anchors.map { it.packageName }.distinct()
    if (configuredPackages.size > 1) {
        SupportingText("已保存起点的应用")
        RuleEditorActions {
            configuredPackages.forEach { packageName ->
                val appName = apps.firstOrNull { it.packageName == packageName }?.label ?: packageName
                RuleEditorOptionChip(
                    appName,
                    selectedPackage == packageName,
                    ready,
                ) { onChange(draft.copy(anchorPackage = packageName)) }
            }
        }
    }

    if (selectedPackage == null) {
        SupportingText("选择目标应用后，可分别为每种窗口布局保存体感鼠标起点。")
    } else {
        TouchLayout.entries.forEach { layout ->
            val anchor = draft.anchors.firstOrNull {
                it.packageName == selectedPackage && it.layout == layout
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(layout.label(), style = MaterialTheme.typography.titleSmall)
            SupportingText(
                if (anchor == null) "尚未拾取起点" else
                    "X ${(anchor.point.x * 100).roundToInt()}% · Y ${(anchor.point.y * 100).roundToInt()}% · " +
                        "${anchor.referenceWidthPx}×${anchor.referenceHeightPx}px",
            )
            RuleEditorActions {
                RuleEditorTonalButton(
                    if (anchor == null) "拾取起点" else "重新拾取",
                    ready && onPickMouseDragOrigin != null,
                ) { onPickMouseDragOrigin?.invoke(selectedPackage, layout) }
                if (anchor != null) {
                    RuleEditorTextButton("移除", ready) {
                        onChange(draft.copy(anchors = draft.anchors - anchor))
                    }
                }
            }
        }
        if (onPickMouseDragOrigin == null) {
            SupportingText("当前页面未接入起点拾取回调。")
        }
    }
}

@Composable
private fun MillisField(title: String, value: String, range: LongRange, ready: Boolean, onChange: (String) -> Unit) {
    val valid = value.toLongOrNull()?.let { it in range } == true
    OutlinedTextField(
        value = value, onValueChange = { input -> if (input.length <= 5 && input.all { it in '0'..'9' }) onChange(input) },
        enabled = ready, modifier = Modifier.fillMaxWidth(), label = { Text(title) }, isError = !valid,
        supportingText = { Text("${range.first}–${range.last}") }, singleLine = true,
        shape = MaterialTheme.shapes.small,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun MacroEditor(draft: MappingDraft, ready: Boolean, onChange: (MappingDraft) -> Unit,
                        packageName: String? = draft.packageName) {
    val steps = draft.macro
    SupportingText("${steps.size} / $MAX_MACRO_STEPS 步 · 等待 ${draft.macroWait()} / $MAX_MACRO_WAIT 毫秒")
    fun update(index: Int, step: DraftStep) {
        onChange(draft.copy(macro = steps.toMutableList().apply { set(index, step) }))
    }
    fun move(from: Int, to: Int) {
        onChange(draft.copy(macro = steps.toMutableList().apply { add(to, removeAt(from)) }))
    }
    steps.forEachIndexed { index, step ->
        key(step.id) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}. ${if (step is DraftStep.Keys) "按键" else "等待"}", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall)
                IconButton(onClick = { move(index, index - 1) }, enabled = ready && index > 0) {
                    Icon(Icons.Outlined.ArrowUpward, contentDescription = "上移第 ${index + 1} 步")
                }
                IconButton(onClick = { move(index, index + 1) }, enabled = ready && index < steps.lastIndex) {
                    Icon(Icons.Outlined.ArrowDownward, contentDescription = "下移第 ${index + 1} 步")
                }
                IconButton(onClick = {
                    onChange(draft.copy(macro = steps.toMutableList().apply { removeAt(index) }))
                }, enabled = ready) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除第 ${index + 1} 步")
                }
            }
            when (step) {
                is DraftStep.Keys -> {
                    step.source?.let { ShortcutName(it) }
                    SoftwareActionButton(packageName, ready, tapOnly = true) { stroke ->
                        update(index, step.copy(keys = stroke.keys, source = stroke.source))
                    }
                    KeyControl(step.keys, ready) { update(index, step.editKeys(it)) }
                }
                is DraftStep.Wait -> MillisField("等待（毫秒）", step.millis, 0L..MAX_STEP_WAIT, ready) {
                    update(index, step.copy(millis = it))
                }
            }
        }
    }
    RuleEditorActions {
        val canAdd = ready && steps.size < MAX_MACRO_STEPS
        SoftwareActionButton(packageName, canAdd, tapOnly = true, label = "添加软件动作") { stroke ->
            onChange(draft.copy(macro = steps + DraftStep.Keys(stroke.keys, source = stroke.source)))
        }
        RuleEditorTonalButton("添加按键", canAdd) {
            onChange(draft.copy(macro = steps + DraftStep.Keys(emptyList())))
        }
        RuleEditorTonalButton("添加等待", canAdd) {
            onChange(draft.copy(macro = steps + DraftStep.Wait("100")))
        }
    }
}

@Composable
internal fun MenuEntryActionEditor(
    draft: MappingDraft,
    apps: List<UiApp>,
    ready: Boolean,
    access: Boolean,
    onChange: (MappingDraft) -> Unit,
    onSelectApp: ((UiApp) -> Unit) -> Unit,
    onRecord: (String, TouchLayout) -> Unit,
    onTestTouch: (TouchVariant) -> Unit,
) {
    RuleEditorActionMenu(draft.kind, ready, canPass = false, binding = true, entry = true) {
        onChange(draft.copy(kind = it))
    }
    when (draft.kind) {
        ActionKind.KEYS -> {
            SoftwareActionButton(packageName = null, enabled = ready, tapOnly = true) {
                onChange(MappingDraft.withAction(draft, it))
            }
            draft.source?.let { ShortcutName(it) }
            KeyControl(draft.keys, ready) { onChange(draft.editKeys(it)) }
        }
        ActionKind.MACRO -> MacroEditor(draft, ready, onChange, packageName = null)
        ActionKind.SYSTEM -> SystemActionOptions(draft.system, ready) {
            onChange(draft.copy(system = it))
        }
        ActionKind.TOUCH -> {
            if (draft.packageName != null) RuleEditorTextButton("更换目标应用", ready) {
                onSelectApp { app ->
                    if (app.packageName != draft.packageName) {
                        onChange(draft.copy(packageName = app.packageName, variants = emptyList()))
                    }
                }
            }
            TouchEditor(draft, apps, ready, access, onChange, onSelectApp, onRecord, onTestTouch)
        }
        else -> Unit
    }
}

@Composable
private fun TouchEditor(
    draft: MappingDraft,
    apps: List<UiApp>,
    ready: Boolean,
    access: Boolean,
    onChange: (MappingDraft) -> Unit,
    onSelectApp: ((UiApp) -> Unit) -> Unit,
    onRecord: (String, TouchLayout) -> Unit,
    onTestTouch: (TouchVariant) -> Unit,
) {
    val target = draft.packageName
    if (target == null) {
        if (draft.original == null) {
            RuleEditorTonalButton("选择目标应用", ready) {
                onSelectApp { app -> onChange(draft.copy(packageName = app.packageName)) }
            }
        } else SupportingText("请在目标应用的映射范围内新建触屏动作。")
        return
    }
    val targetName = apps.firstOrNull { it.packageName == target }?.label ?: target
    SupportingText("录制应用 · $targetName")
    if (!access) SupportingText("无障碍服务连接后即可录制或试运行。")
    TouchLayout.entries.forEach { layout ->
        var showingPreview by rememberSaveable(target, layout) { mutableStateOf(false) }
        val variant = draft.variants.firstOrNull { it.packageName == target && it.layout == layout }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(layout.label(), style = MaterialTheme.typography.titleSmall)
        if (variant != null) SupportingText("已录制 ${variant.steps.size} 个手势")
        RuleEditorActions {
            RuleEditorTonalButton(if (variant == null) "开始录制" else "重新录制", ready && access) {
                onRecord(target, layout)
            }
            if (variant != null) {
                RuleEditorTonalButton("试运行", ready && access) { onTestTouch(variant) }
                RuleEditorTextButton(if (showingPreview) "收起预览" else "预览轨迹") {
                    showingPreview = !showingPreview
                }
                RuleEditorTextButton("移除", ready) {
                    showingPreview = false
                    onChange(draft.copy(variants = draft.variants - variant))
                }
            }
        }
        if (showingPreview && variant != null) TouchTrace(variant)
    }
}

@Composable
private fun TouchTrace(variant: TouchVariant) {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxWidth().height(132.dp).background(colors.surfaceContainerHigh, MaterialTheme.shapes.small).padding(12.dp)) {
        val aspect = variant.referenceWidthPx.toFloat() / variant.referenceHeightPx
        val width = minOf(size.width, size.height * aspect)
        val height = minOf(size.height, size.width / aspect)
        val origin = Offset((size.width - width) / 2, (size.height - height) / 2)
        drawRect(colors.surface, topLeft = origin, size = androidx.compose.ui.geometry.Size(width, height))
        variant.steps.forEach { step ->
            val points = step.points.map { origin + Offset(it.x * width, it.y * height) }
            points.zipWithNext().forEach { (first, second) ->
                drawLine(colors.primary, first, second, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            }
            points.firstOrNull()?.let { drawCircle(colors.primary, radius = 3.dp.toPx(), center = it) }
        }
    }
    variant.steps.forEachIndexed { index, step ->
        val gesture = if (step.points.size == 1) "点击" else "滑动"
        val wait = if (step.delayBeforeMs > 0L) " · 等待 ${step.delayBeforeMs} 毫秒" else ""
        SupportingText("${index + 1}. $gesture · ${step.durationMs} 毫秒$wait")
    }
}
