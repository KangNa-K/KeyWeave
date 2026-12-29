@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.knj.keyweave.ui

import com.knj.keyweave.model.hidLabel
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.CustomDeviceMotion
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.CustomDeviceControl
import com.knj.keyweave.model.padControls
import com.knj.keyweave.model.microKeyboard
import com.knj.keyweave.model.readMicroKeys
import com.knj.keyweave.model.resolveHidKey
import com.knj.keyweave.model.normalized
import com.knj.keyweave.model.resolveCustomSignal

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.model.Transport
import com.knj.keyweave.runtime.gamepadScanCode
import com.knj.keyweave.runtime.isChordKey
import com.knj.keyweave.tourbox.TourBoxControl

internal data class MappingOverviewInput(val trigger: Trigger, val rows: List<RuleRow>) {
    val rotary: Boolean get() = (trigger.control as? InputControl.TourBox)?.rotary == true
}

internal data class MappingOverviewEntry(
    val deviceId: String,
    val physical: Trigger,
    val inputs: List<MappingOverviewInput>,
    val wheel: TourBoxControl?,
) {
    val id: String get() = "$deviceId/$physical"
    val title: String get() {
        val control = (physical.control as? InputControl.TourBox)?.knownControl()
        val label = when {
            wheel != null -> wheel.label().removeSuffix("按下") + if (wheel == TourBoxControl.SCROLL_CLICK) " · 滚动" else " · 转动"
            control != null && control in wheelControls -> control.label().removeSuffix("按下") + " · 按下"
            else -> physical.control.label()
        }
        return listOfNotNull(inputs.first().trigger.prefixControl?.label(), label).joinToString(" → ")
    }
}

internal fun DeviceIdentity.padEntry(control: InputControl.Key): MappingOverviewEntry {
    return padEntry(Trigger(control))
}

internal fun DeviceIdentity.padEntry(trigger: Trigger): MappingOverviewEntry {
    val input = trigger.physical()
    return MappingOverviewEntry(id, input.normalized(), listOf(MappingOverviewInput(input, emptyList())), null)
}

internal fun List<RuleRow>.mappingOverviewEntries(): List<MappingOverviewEntry> =
    groupBy { row ->
        val trigger = row.rule.trigger.physical().normalized()
        val control = (trigger.control as? InputControl.TourBox)?.knownControl()
        val firstDirection = wheelControls.values.firstOrNull { control in it }?.first()
        row.rule.deviceId to (firstDirection?.let { trigger.copy(control = InputControl.TourBox(it.code, it.rotary)) } ?: trigger)
    }.map { (key, rows) ->
        val (deviceId, physical) = key
        val control = (physical.control as? InputControl.TourBox)?.knownControl()
        val wheel = wheelControls.entries.firstOrNull { control in it.value }
        val representative = rows.first().rule.trigger.physical()
        val inputs = wheel?.value?.map { direction ->
            val directionControl = InputControl.TourBox(direction.code, direction.rotary)
            val directionRows = rows.filter { it.rule.trigger.control == directionControl }
            MappingOverviewInput(representative.copy(control = directionControl), directionRows)
        } ?: listOf(MappingOverviewInput(representative, rows))
        MappingOverviewEntry(deviceId, physical, inputs, wheel?.key)
    }

private val RuleRow.overviewStatus: String?
    get() = bindingStatus ?: when {
        rule.packageName == null -> null
        rule.action == OutputAction.Passthrough -> "应用专属 · 原键透传"
        else -> "应用专属"
    }

private val mappingSearchSeparator = Regex("\\s+")

@Composable
private fun MappingSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier,
    onSearch: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyMedium
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.semantics { contentDescription = "搜索映射" },
        singleLine = true,
        textStyle = style.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
    ) { input ->
        Box {
            // Inset only the background so the entire 48 dp row accepts taps.
            Box(Modifier.matchParentSize().padding(vertical = 4.dp).background(colors.surfaceContainerHigh, CircleShape))
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, null, Modifier.padding(start = 16.dp, end = 10.dp).size(20.dp),
                    tint = colors.onSurfaceVariant)
                Box(Modifier.weight(1f).padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("搜索映射", Modifier.clearAndSetSemantics {}, color = colors.onSurfaceVariant,
                            style = style, maxLines = 1)
                    }
                    input()
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Default.Close, "清除搜索", Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun MappingOverview(
    entries: List<MappingOverviewEntry>,
    devices: Map<String, DeviceIdentity>,
    selectedId: String?,
    ready: Boolean,
    captureReady: Boolean,
    capturing: Boolean,
    recentInput: UiHidSignal? = null,
    recentPress: UiHidSignal? = recentInput,
    pad: DeviceIdentity? = null,
    diagram: DeviceDiagram.Pad? = pad?.padDiagram,
    settings: HidSettings = HidSettings(),
    customTemplate: CustomDeviceTemplate? = null,
    hidDevice: DeviceIdentity? = pad,
    editingKey: InputControl.Key? = null,
    physicalSelectionEnabled: Boolean = true,
    customMotion: CustomDeviceMotion = CustomDeviceMotion(),
    searchEnabled: Boolean = pad == null && customTemplate == null,
    readerStatus: String = "",
    intro: PadLaunchIntro? = null,
    editorContent: (@Composable (Modifier) -> Unit)? = null,
    onSelect: (String?) -> Unit,
    onCapture: () -> Unit,
    onBinding: (String, Trigger, RuleRow?) -> Unit,
    deviceSettings: Map<String, HidSettings> = emptyMap(),
    physicalEntry: MappingOverviewEntry? = null,
    onPhysicalEntry: ((MappingOverviewEntry) -> Unit)? = null,
    chordCaptureReady: Boolean = false,
    onCaptureChord: (() -> Unit)? = null,
    onCustomControl: (CustomDeviceControl, CustomSignalSlot) -> Unit = { _, _ -> },
    onCalibratePad: (Int, String) -> Unit = { _, _ -> },
    usageHeatActive: Boolean = false,
    onUsageHeat: () -> Unit = {},
) {
    val rotation = diagram?.rotation() ?: PadRotation.Normal
    fun keyTitle(slot: Int) = requireNotNull(diagram).displayKey(slot, rotation).title
    val controls = remember(pad, settings, diagram) {
        pad?.padControls(settings).orEmpty().filterKeys { it in diagram?.keysBySlot.orEmpty() }
    }
    val positions = controls.entries.associate { it.value.keyCode to it.key }
    fun signalPosition(signal: InputControl.Key): Int? =
        pad?.resolveHidKey(settings, signal)?.let { positions[it.keyCode] }

    fun position(entry: MappingOverviewEntry): Int? {
        if (entry.deviceId != pad?.id || entry.physical.prefixControl != null) return null
        val key = entry.physical.control as? InputControl.Key ?: return null
        return positions[key.keyCode]
    }
    fun title(entry: MappingOverviewEntry): String {
        if (entry.deviceId != pad?.id) return entry.title
        val control = entry.physical.control as? InputControl.Key ?: return entry.title
        val slot = positions[control.keyCode] ?: return entry.title
        val prefix = entry.physical.prefix ?: return "${keyTitle(slot)} · ${entry.title}"
        val prefixLabel = positions[prefix.keyCode]?.let(::keyTitle) ?: prefix.label()
        return "$prefixLabel → ${keyTitle(slot)}"
    }
    var pending by remember(pad, settings, diagram) { mutableStateOf<Int?>(null) }
    var query by rememberSaveable(searchEnabled) { mutableStateOf("") }
    var searchOpen by rememberSaveable(searchEnabled) { mutableStateOf(false) }
    var focusSearch by remember(searchEnabled) { mutableStateOf(false) }
    var searchFocused by remember(searchEnabled) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val searchRequester = remember { FocusRequester() }
    val groups = remember(entries) { entries.groupBy { it.deviceId } }
    val menus = LocalMenus.current
    val showPad = pad != null && diagram != null && customTemplate == null && query.isBlank()
    val canCalibratePad = diagram != null && diagram != DeviceDiagram.Micro
    val showCustom = customTemplate != null && query.isBlank()
    // Empty controls can be selected, but only persisted rules belong in search and counts.
    val bindings = remember(entries, pad, controls) {
        if (pad == null) emptyMap() else {
            val saved = entries.mapNotNull { entry -> position(entry)?.let { it to entry } }.toMap()
            controls.mapValues { (slot, control) -> saved[slot] ?: pad.padEntry(control) }
        }
    }
    val previews = remember(bindings, menus) {
        bindings.mapNotNull { (slot, entry) ->
            entry.inputs.flatMap { it.rows }.bindingPreview(menus)?.let { slot to it }
        }.toMap()
    }
    var localPhysicalEntry by remember(hidDevice?.id) { mutableStateOf<MappingOverviewEntry?>(null) }
    var lastPhysicalSequence by remember(hidDevice?.id) { mutableStateOf(recentPress?.sequence) }
    LaunchedEffect(recentPress?.sequence, hidDevice?.id) {
        val signal = recentPress ?: return@LaunchedEffect
        if (signal.sequence == lastPhysicalSequence) return@LaunchedEffect
        lastPhysicalSequence = signal.sequence
        if (!physicalSelectionEnabled || searchFocused || !ready || !captureReady || editorContent != null ||
            !signal.down || signal.repeat
        ) return@LaunchedEffect
        val device = (hidDevice ?: devices[signal.deviceId].takeIf { searchEnabled })
            ?.takeIf { it.transport == Transport.HID && it.id == signal.deviceId } ?: return@LaunchedEffect
        val inputSettings = if (hidDevice != null) settings else deviceSettings[device.id] ?: HidSettings()

        val control = device.resolveCustomSignal(inputSettings, signal.key)?.takeIf { it.isChordKey() }
            ?: return@LaunchedEffect
        val held = signal.heldKeys.mapNotNull { device.resolveCustomSignal(inputSettings, it) }
            .filter { it.isChordKey() }
            .distinctBy { it.keyCode }
        if (held.none { it.keyCode == control.keyCode }) return@LaunchedEffect
        val prefixes = held.filterNot { it.keyCode == control.keyCode }
        val selectsSingleKey = diagram == DeviceDiagram.Q36Pro || diagram is DeviceDiagram.JoyCon
        if (prefixes.size != 1 && !(prefixes.isEmpty() && selectsSingleKey)) return@LaunchedEffect

        val trigger = Trigger(control, prefix = prefixes.singleOrNull())
        val entry = device.padEntry(trigger)
        if (onPhysicalEntry == null) {
            localPhysicalEntry = entry
            onSelect(entry.id)
        } else {
            onPhysicalEntry(entry)
        }
    }
    val selected = selectedId?.let { id ->
        bindings.values.firstOrNull { it.id == id }
            ?: entries.firstOrNull { it.id == id }
            ?: (physicalEntry ?: localPhysicalEntry)?.takeIf { it.id == id }
    }
    var browserOpen by rememberSaveable(pad?.id) { mutableStateOf(false) }
    val browsing = pad != null && browserOpen && selected == null && editorContent == null
    val expanded = browsing || selected != null || editorContent != null
    var onlyEmpty by rememberSaveable(pad?.id, expanded) { mutableStateOf(false) }
    val browserList = rememberLazyListState()
    LaunchedEffect(selectedId, selected, editorContent != null) {
        if (selected != null || editorContent != null) browserOpen = false
        if (selectedId != null && selected == null && editorContent == null) onSelect(null)
    }
    val visibleGroups = remember(groups, devices, query, menus, bindings, rotation, showPad, pad) {
        // The pad browser already lists unmapped positions under “其他绑定”.
        if (showPad) return@remember groups - pad.id
        val terms = query.trim().split(mappingSearchSeparator).filter { it.isNotEmpty() }
        groups.mapValues { (deviceId, group) ->
            group.filter { entry ->
                if (terms.isEmpty()) return@filter position(entry) == null
                val labels = listOf(devices[deviceId]?.name ?: "未知设备", title(entry)) + entry.inputs.flatMap { input ->
                    input.rows.flatMap { row ->
                        listOfNotNull(row.rule.trigger.label(), row.displayRule.outputLabel(menus), row.overviewStatus)
                    }
                }
                terms.all { term -> labels.any { it.contains(term, ignoreCase = true) } }
            }
        }.filterValues { it.isNotEmpty() }
    }
    fun updateQuery(value: String) {
        if (query.trim() != value.trim()) listState.requestScrollToItem(0)
        query = value
    }

    fun showBindings(empty: Boolean) {
        focusManager.clearFocus()
        keyboard?.hide()
        updateQuery("")
        searchOpen = false
        pending = null
        onlyEmpty = empty
        browserOpen = true
        browserList.requestScrollToItem(0)
        if (selected != null) onSelect(null)
    }
    fun dismissPane() {
        browserOpen = false
        onSelect(null)
    }
    WorkspaceBackHandler(enabled = ready && browsing, onBack = ::dismissPane)

    BindingWorkbenchPanes(
        expanded = expanded,
        modifier = Modifier.imePadding(),
        onDismiss = if (ready) ::dismissPane else null,
        detailContent = { modifier ->
            // Keep the outgoing content in place until the drawer has settled.
            var lastDetail by remember { mutableStateOf(selected) }
            var lastEditor by remember { mutableStateOf(editorContent) }
            var lastOnlyEmpty by remember { mutableStateOf(onlyEmpty) }
            SideEffect {
                if (expanded) {
                    lastDetail = selected
                    lastEditor = editorContent
                    lastOnlyEmpty = onlyEmpty
                }
            }
            val detail = if (expanded) selected else lastDetail
            val editor = if (expanded) editorContent else lastEditor
            if (editor != null) {
                editor(modifier)
            } else if (detail != null) {
                val interactive = ready && selected != null
                ManagementPanel(modifier) { corners ->
                    BindingDetailHeader(title(detail), interactive, "返回映射总览", onBack = ::dismissPane)
                    key(detail.id) {
                        LazyColumn(Modifier.fillMaxSize(), userScrollEnabled = interactive) {
                            if (pad == null && customTemplate == null && detail.physical.prefix != null) {
                                devices[detail.deviceId]?.let { device ->
                                    item { SupportingText(device.name) }
                                }
                            }
                            detail.inputs.forEach { input ->
                                val group = input.trigger.control.label().takeIf { detail.wheel != null }
                                if (group != null) item { SectionTitle(group) }
                                val byGesture = input.rows.associateBy { it.rule.trigger.gesture }
                                val available = TriggerGesture.entries.filterNot { input.rotary && it == TriggerGesture.LONG_PRESS }
                                val present = available.filter { it in byGesture }
                                val blankPress = present.isEmpty()
                                if (blankPress) item {
                                    BindingActionSlot(TriggerGesture.PRESS, null, interactive, group, corners) {
                                        onBinding(detail.deviceId, input.trigger.copy(gesture = TriggerGesture.PRESS), null)
                                    }
                                } else present.forEachIndexed { index, gesture ->
                                    val row = byGesture[gesture]
                                    item {
                                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 8.dp))
                                        BindingActionSlot(gesture, row, interactive, group, corners, row?.overviewStatus) {
                                            onBinding(detail.deviceId, input.trigger.copy(gesture = gesture), row)
                                        }
                                    }
                                }
                                if (present.any { it != TriggerGesture.PRESS }) item {
                                    SupportingText("已启用多手势识别，普通动作需要等待手势判定。")
                                }
                                available.filterNot { it in byGesture || (blankPress && it == TriggerGesture.PRESS) }
                                    .forEach { gesture ->
                                        item {
                                            val description = listOfNotNull(group, gesture.label(), "添加绑定").joinToString(" · ")
                                            TextButton(
                                                onClick = {
                                                    onBinding(detail.deviceId, input.trigger.copy(gesture = gesture), null)
                                                },
                                                enabled = interactive,
                                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                                    .semantics { contentDescription = description },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                            ) {
                                                Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                                                Text("添加${gesture.addActionLabel()}动作", Modifier.padding(start = 6.dp))
                                            }
                                        }
                                    }
                            }
                        }
                    }
                }
            } else if (pad != null && diagram != null) {
                val interactive = ready && browsing
                ManagementPanel(modifier) {
                    BindingOverviewBack(interactive, ::dismissPane)
                    LazyColumn(Modifier.weight(1f), state = browserList, userScrollEnabled = interactive) {
                        padBindingRows(
                            diagram, rotation, bindings, previews, entries.filter { it.deviceId == pad.id && position(it) == null },
                            if (expanded) onlyEmpty else lastOnlyEmpty, interactive, onSelect,
                        )
                    }
                    HardwareCaptureButton(interactive && captureReady, capturing, onClick = onCapture)
                }
            }
        },
    ) { modifier, _, diagramWidth ->
        val panelPadding = 16.dp
        ManagementPanel(modifier, padding = panelPadding, intro = intro) {
            BoxWithConstraints(Modifier.fillMaxWidth().revealWorkspace(intro)) {
                val width = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val inlineSearch = width >= 640f
                val searchExpanded = searchOpen || query.isNotEmpty()
                val chordAction = onCaptureChord
                val captureBelowTitle = chordAction != null && width < 720f
                val search: @Composable (Modifier) -> Unit = { fieldModifier ->
                    MappingSearchField(query, ::updateQuery, fieldModifier.focusRequester(searchRequester)
                        .onFocusChanged { searchFocused = it.isFocused }) {
                        focusManager.clearFocus()
                        keyboard?.hide()
                    }
                }
                val captureActions: @Composable () -> Unit = {
                    HardwareCaptureButton(ready && captureReady, capturing, compact = chordAction == null && width < 295f,
                        onClick = onCapture)
                    if (chordAction != null) {
                        HardwareCaptureButton(ready && chordCaptureReady, capturing = false, idleLabel = "添加组合键") {
                            focusManager.clearFocus()
                            keyboard?.hide()
                            chordAction()
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("映射总览", Modifier.weight(1f).semantics { heading() },
                            style = if (width < 295f) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (showPad) PadRotationButton(diagram)
                        if (searchEnabled) {
                            if (inlineSearch) search(Modifier.width(280.dp)) else {
                                IconButton(onClick = {
                                    searchOpen = !searchExpanded
                                    focusSearch = searchOpen
                                    if (!searchOpen) {
                                        updateQuery("")
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                    }
                                }) {
                                    Icon(if (searchExpanded) Icons.Default.Close else Icons.Default.Search,
                                        contentDescription = if (searchExpanded) "关闭搜索" else "搜索映射")
                                }
                            }
                        }
                        if (showPad || showCustom) UsageHeatToggleButton(usageHeatActive, ready, onUsageHeat)
                        when {
                            pad == null -> if (!captureBelowTitle) captureActions()
                            !expanded -> AllBindingsButton(ready, compact = width < 360f) { showBindings(false) }
                            else -> EmptyBindingsFilter(onlyEmpty, bindings.size - previews.size,
                                ready && editorContent == null, compact = width < 360f) { showBindings(!onlyEmpty) }
                        }
                    }
                    if (captureBelowTitle) {
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            captureActions()
                        }
                    }
                    recentInput?.let { signal ->
                        val scan = signal.key.scanCode.takeIf { it > 0 }?.let { " · 扫描码 $it" }.orEmpty()
                        val position = signalPosition(signal.key)
                        val label = position?.let { keyTitle(it) } ?: signal.key.label()
                        SupportingText("最近输入 · $label$scan")
                    }
                    if (showPad) {
                        val slot = pending
                        val status = when {
                            diagram == DeviceDiagram.Micro && slot == 15 && !pad.microKeyboard -> "星键 · D 档实测未上报独立信号。"
                            slot != null && canCalibratePad ->
                                if (captureReady) "${keyTitle(slot)} · 请按一下设备上的对应按键完成校准。"
                                else "请连接设备并开启无障碍后再校准。"
                            slot != null -> "${keyTitle(slot)} · 请在「设备与连接 → 诊断与校准」中选择此键并录入信号。"
                            diagram == DeviceDiagram.Q36Pro && captureReady -> "点击待校准键位，再按一下设备上的对应按键。"
                            canCalibratePad && captureReady -> "点击待校准键位，再操作设备上的对应控件。"
                            canCalibratePad -> "连接设备并开启无障碍后，点击待校准键位即可校准。"
                            pad.microKeyboard -> "K 档 · 板载键盘输出。请切到 D 档重新连接以读取手柄键位。"
                            pad.readMicroKeys(settings) -> readerStatus
                            else -> "在设备校准中选择自动模式以读取手柄键位。"
                        }
                        if (status.isNotBlank()) SupportingText("${diagram.title} · $status")
                    }
                    if (searchEnabled && searchExpanded && !inlineSearch) search(Modifier.fillMaxWidth())
                }
                LaunchedEffect(focusSearch) {
                    if (focusSearch) {
                        searchRequester.requestFocus()
                        keyboard?.show()
                        focusSearch = false
                    }
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val compact = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f) < 545f
                val viewportHeight = maxHeight
                LazyColumn(Modifier.fillMaxSize().selectableGroup(), state = listState) {
                    if (showPad) item(key = "pad/${pad.id}") {
                        val pressed = recentInput?.let { signal ->
                            val scans = signal.heldScans.ifEmpty { if (signal.down) setOf(signal.key.scanCode) else emptySet() }
                            scans.mapNotNull { scan -> signalPosition(signal.key.copy(scanCode = scan)) }.toSet()
                        }.orEmpty()
                        Box(
                            // Center the same diagram and callouts throughout the pane transition.
                            Modifier.fillMaxWidth().wrapContentWidth()
                                .width(diagramWidth - panelPadding * 2)
                                .heightIn(min = if (visibleGroups.isEmpty()) viewportHeight else 0.dp),
                            contentAlignment = Alignment.Center) {
                            PadBindingDiagram(
                                diagram = diagram,
                                actions = previews, selected = selected?.let(::position) ?: pending,
                                pressed = pressed, controls = controls.keys, keyboard = pad.microKeyboard,
                                enabled = ready, viewportHeight = viewportHeight, intro = intro, onlyEmpty = onlyEmpty,
                            ) { slot ->
                                focusManager.clearFocus()
                                keyboard?.hide()
                                pending = slot.takeIf { it !in controls && it != pending }
                                val binding = bindings[slot]
                                if (binding != null || editorContent == null) onSelect(binding?.id)
                                if (canCalibratePad && slot !in controls && editorContent == null) {
                                    onCalibratePad(slot, keyTitle(slot))
                                }
                            }
                        }
                    }
                    if (showCustom) item(key = "custom/" + customTemplate.id) {
                        val signal = editingKey ?: selected?.physical?.control as? InputControl.Key
                        val selectedSlot = remember(customTemplate, hidDevice, settings, signal) {
                            if (hidDevice == null || signal == null) null else {
                                customTemplate.controls.firstNotNullOfOrNull { control ->
                                    CustomSignalSlot.entries.firstOrNull { slot ->
                                        val raw = control.signal(slot) ?: return@firstOrNull false
                                        hidDevice.resolveCustomSignal(settings, raw)?.normalized() == signal.normalized()
                                    }?.let { control.id to it }
                                }
                            }
                        }
                        CustomBindingDiagram(
                            template = customTemplate,
                            device = hidDevice,
                            settings = settings,
                            selectedControlId = selectedSlot?.first,
                            selectedSlot = selectedSlot?.second,
                            entries = entries.filter { it.deviceId in customTemplate.boundDeviceIds },
                            motion = customMotion,
                            recentInput = recentInput?.takeIf { it.deviceId in customTemplate.boundDeviceIds },
                            enabled = ready,
                            onCustomControl = onCustomControl,
                            // Let the list measure and scroll through every binding label.
                            modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp),
                        )
                    }
                    if (!showPad && !showCustom && visibleGroups.isEmpty()) item(key = "empty") {
                        Column(Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(if (entries.isEmpty()) "暂无映射" else "没有匹配的映射",
                                style = MaterialTheme.typography.titleMedium)
                            if (entries.isEmpty()) SupportingText("录入实体按键后，为它添加要执行的动作。")
                            else TextButton(onClick = { updateQuery(""); focusManager.clearFocus(); keyboard?.hide() }) {
                                Text("清除搜索")
                            }
                        }
                    }
                    visibleGroups.forEach { (deviceId, group) ->
                        val device = devices[deviceId]
                        item(key = "device/$deviceId") {
                            val counted = groups.getValue(deviceId)
                            val count = counted.sumOf { entry -> entry.inputs.sumOf { it.rows.size } }
                            MappingDeviceHeader(device?.name ?: "未知设备", count)
                        }
                        items(group, key = { "input/${it.id}" }) { entry ->
                            MappingOverviewRow(entry, title(entry), device, compact, selected?.id == entry.id, ready) {
                                focusManager.clearFocus()
                                keyboard?.hide()
                                pending = null
                                onSelect(entry.id)
                            }
                            HorizontalDivider(Modifier.padding(horizontal = 8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MappingDeviceHeader(name: String, count: Int) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(name, Modifier.weight(1f, fill = false).semantics { heading() },
            style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("$count", Modifier.background(colors.surfaceContainerHigh, MaterialTheme.shapes.extraSmall)
            .padding(horizontal = 7.dp, vertical = 3.dp).clearAndSetSemantics { contentDescription = "$count 条映射" },
            style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
    HorizontalDivider(Modifier.padding(horizontal = 8.dp))
}

@Composable
private fun MappingOverviewRow(
    entry: MappingOverviewEntry,
    title: String,
    device: DeviceIdentity?,
    compact: Boolean,
    selected: Boolean,
    ready: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val statusColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
    val physical = entry.inputs.first().trigger
    val control = physical.control
    val knownTourBox = (control as? InputControl.TourBox)?.knownControl()
    val model = TourBoxDiagramModel.detectedFromName(device?.name) ?: TourBoxDiagramModel.ELITE
    val trigger: @Composable (Modifier) -> Unit = { modifier ->
        val key = control as? InputControl.Key
        if (key != null && physical.prefixControl == null && key.keyCode != KeyEvent.KEYCODE_UNKNOWN &&
            gamepadScanCode(key.keyCode) == null && key.keyCode.hidLabel() == null) {
            Box(modifier) { Keycap(key.keyCode, compact = true) }
        } else {
            Text(title, modifier, style = MaterialTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    val menus = LocalMenus.current
    val previews = entry.inputs.mapNotNull { input -> input.rows.bindingPreview(menus)?.let { input to it } }
    val outputs: @Composable (Modifier) -> Unit = { modifier ->
        FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            previews.forEach { (input, preview) ->
                val direction = (input.trigger.control as? InputControl.TourBox)?.knownControl()?.directionSymbol()
                val gesture = preview.first.rule.trigger.gesture.takeUnless { it == TriggerGesture.PRESS }?.label()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOfNotNull(direction, gesture).joinToString(" ").takeIf { it.isNotEmpty() }?.let { label ->
                        Text(label, style = MaterialTheme.typography.labelMedium, color = statusColor)
                    }
                    Box(Modifier.weight(1f, fill = false)) {
                        val output = preview.first.displayAction
                        if (output is OutputAction.KeyStroke) RuleOutput(preview.first.displayRule, compact = true)
                        else Text(preview.first.displayRule.outputLabel(menus), style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                    if (preview.additional > 0) Text("+${preview.additional}", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    val status = previews.mapNotNull { (input, preview) ->
        val row = preview.first
        row.overviewStatus?.let { text ->
            val direction = (input.trigger.control as? InputControl.TourBox)?.knownControl()?.directionSymbol()
            listOfNotNull(direction, text).joinToString(" ")
        }
    }.distinct().joinToString("  ")
    val statusLabel: @Composable (Modifier) -> Unit = { modifier ->
        Text(status, modifier, style = MaterialTheme.typography.bodySmall, color = statusColor,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Surface(
        modifier = Modifier.fillMaxWidth().selectable(selected, enabled = ready, role = Role.Button, onClick = onClick),
        shape = MaterialTheme.shapes.small,
        color = if (selected) colors.primaryContainer else colors.surfaceContainer,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
    ) {
        Row(Modifier.heightIn(min = 56.dp).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(32.dp).background(colors.surfaceContainerHigh, MaterialTheme.shapes.extraSmall),
                contentAlignment = Alignment.Center) {
                if (knownTourBox != null && tourBoxControlsFor(model).any { it.id == knownTourBox.id }) {
                    TourBoxControlGlyph(knownTourBox, model, statusColor)
                } else Icon(if (control is InputControl.TourBox) Icons.Outlined.Tune else Icons.Outlined.Keyboard,
                    contentDescription = null, modifier = Modifier.size(20.dp), tint = statusColor)
            }
            if (compact) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    trigger(Modifier)
                    outputs(Modifier.fillMaxWidth())
                    if (status.isNotEmpty()) statusLabel(Modifier)
                }
            } else {
                trigger(Modifier.weight(3f))
                outputs(Modifier.weight(4f))
                statusLabel(Modifier.weight(2f))
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = statusColor)
        }
    }
}
