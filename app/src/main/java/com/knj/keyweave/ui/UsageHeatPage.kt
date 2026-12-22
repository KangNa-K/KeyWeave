@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.HidMode
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.UsageAggregate
import com.knj.keyweave.model.UsageFilter
import com.knj.keyweave.model.UsageRange
import com.knj.keyweave.model.padControls
import com.knj.keyweave.model.plansFor
import com.knj.keyweave.model.resolveCustomSignal
import com.knj.keyweave.model.usageControlId
import com.knj.keyweave.tourbox.TourBoxControl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private data class ControlUsage(
    val id: String,
    val label: String,
    val deviceId: String,
    val deviceName: String,
    val total: Long,
    val failures: Long,
)

@Composable
internal fun UsageHeatToggleButton(active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (active) colors.secondaryContainer else Color.Transparent,
            contentColor = colors.onSurfaceVariant,
        ),
    ) {
        Icon(
            Icons.Outlined.Whatshot,
            contentDescription = if (active) "隐藏使用热力" else "显示使用热力",
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun UsageHeatPage(
    host: UiHost,
    state: UiState,
    profile: Profile,
    apps: List<UiApp>,
    devices: List<DeviceIdentity>,
    initialDeviceId: String? = null,
    initialPackage: String? = null,
    fromWorkbench: Boolean = false,
    tourBoxModel: TourBoxDiagramModel? = null,
    onEditMapping: (UsageAggregate) -> Unit,
) {
    key(profile.id, initialDeviceId, initialPackage, fromWorkbench) {
        UsageHeatContent(
            host, state, profile, apps, devices, initialDeviceId, initialPackage, fromWorkbench,
            tourBoxModel, onEditMapping, onUsageHeat = null,
        )
    }
}

@Composable
internal fun UsageHeatWorkbench(
    host: UiHost,
    state: UiState,
    profile: Profile,
    devices: List<DeviceIdentity>,
    deviceId: String?,
    packageName: String?,
    tourBoxModel: TourBoxDiagramModel? = null,
    apps: List<UiApp> = emptyList(),
    onEditMapping: ((UsageAggregate) -> Unit)? = null,
    onUsageHeat: () -> Unit = {},
) {
    key(profile.id, deviceId, packageName) {
        UsageHeatContent(
            host, state, profile, apps, devices, deviceId, packageName, fromWorkbench = true,
            tourBoxModel = tourBoxModel, onEditMapping = onEditMapping, onUsageHeat = onUsageHeat,
        )
    }
}

// Plan IDs such as "default" are local to a device and app scope.
private fun UsageAggregate.planKey(): String? =
    planId?.let { "$deviceId\u0000${packageName.orEmpty()}\u0000$it" }

private fun UsageAggregate.matchesScope(scope: String?): Boolean = when (scope) {
    null -> true
    GLOBAL_SCOPE -> packageName == null
    else -> packageName == scope
}

@Composable
private fun UsageHeatContent(
    host: UiHost,
    state: UiState,
    profile: Profile,
    apps: List<UiApp>,
    devices: List<DeviceIdentity>,
    initialDeviceId: String?,
    initialPackage: String?,
    fromWorkbench: Boolean,
    tourBoxModel: TourBoxDiagramModel?,
    onEditMapping: ((UsageAggregate) -> Unit)?,
    onUsageHeat: (() -> Unit)?,
) {
    var range by rememberSaveable { mutableStateOf(UsageRange.DAYS_7) }
    var deviceId by rememberSaveable { mutableStateOf(initialDeviceId) }
    var scopePackage by rememberSaveable {
        mutableStateOf(initialPackage ?: GLOBAL_SCOPE.takeIf { fromWorkbench })
    }
    var planKey by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var showDetails by rememberSaveable { mutableStateOf(!fromWorkbench) }
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var retry by remember { mutableIntStateOf(0) }
    var rows by remember(host, range, retry) { mutableStateOf<List<UsageAggregate>?>(null) }
    var error by remember(host, range, retry) { mutableStateOf<String?>(null) }

    LaunchedEffect(host, range, retry) {
        try {
            rows = host.queryUsageStats(UsageFilter(range = range, profileId = profile.id))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message?.takeIf(String::isNotBlank) ?: "读取使用统计失败。"
        }
    }

    val currentProfile = state.config.profiles.firstOrNull { it.id == profile.id } ?: profile
    val records = rows.orEmpty()
    val scoped = remember(records, deviceId, scopePackage) {
        records.filter { (deviceId == null || it.deviceId == deviceId) && it.matchesScope(scopePackage) }
    }
    val filtered = remember(scoped, planKey) {
        if (planKey == null) scoped else scoped.filter { it.planKey() == planKey }
    }
    val deviceNames = remember(devices, records) {
        records.associate { it.deviceId to it.deviceName } + devices.associate { it.id to it.name }
    }
    val appNames = remember(apps) { apps.associate { it.packageName to it.label } }
    val scopeName = when (val pkg = scopePackage) {
        null -> "全部范围"
        GLOBAL_SCOPE -> "全局"
        else -> appNames[pkg] ?: pkg
    }
    val planChoices = remember(scoped, currentProfile, deviceId, scopePackage, deviceNames, appNames) {
        scoped.distinctBy { it.planKey() }.mapNotNull { row ->
            val id = row.planKey() ?: return@mapNotNull null
            val group = currentProfile.plansFor(row.deviceId, row.packageName)
            val name = group.plans.firstOrNull { it.id == row.planId }?.name ?: "已移除的方案"
            val label = buildList {
                if (deviceId == null) add(deviceNames[row.deviceId] ?: row.deviceName)
                if (scopePackage == null) add(row.packageName?.let { appNames[it] ?: it } ?: "全局")
                add(name)
            }.joinToString(" · ")
            WorkbenchChoice(id, label)
        }
    }
    fun modelFor(device: DeviceIdentity) = tourBoxModel.takeIf {
        device.transport != Transport.HID && (device.id == initialDeviceId || initialDeviceId == null)
    }
    val names = remember(devices, state.config, tourBoxModel) {
        buildMap {
            devices.forEach { putAll(usageControlNames(it, state.config, modelFor(it))) }
        }
    }
    val controls = remember(filtered, names, deviceNames) {
        filtered.groupBy(UsageAggregate::controlId).map { (id, items) ->
            val first = items.first()
            ControlUsage(
                id = id,
                label = names[id] ?: first.control,
                deviceId = first.deviceId,
                deviceName = deviceNames[first.deviceId] ?: first.deviceName,
                total = items.sumOf(UsageAggregate::total),
                failures = items.sumOf(UsageAggregate::failureCount),
            )
        }.sortedByDescending(ControlUsage::total)
    }
    val selected = controls.firstOrNull { it.id == selectedId } ?: controls.firstOrNull()
    val selectedRows = remember(filtered, selected?.id) {
        filtered.filter { it.controlId == selected?.id }
    }
    val editableRows = remember(selectedRows, currentProfile, devices, onEditMapping != null) {
        if (onEditMapping == null || devices.none { it.id == selected?.deviceId }) {
            emptyList()
        } else {
            val rules = currentProfile.rules.associateBy { it.id }
            selectedRows.filter { row ->
                val rule = rules[row.ruleId] ?: return@filter false
                val group = currentProfile.plansFor(row.deviceId, row.packageName)
                group.owns(rule) && (row.planId == null || row.planId == group.activeId)
            }.distinctBy(UsageAggregate::ruleId)
        }
    }
    val diagramDevice = remember(devices, deviceId, selected?.deviceId, tourBoxModel) {
        val target = selected?.deviceId ?: deviceId
        when {
            target != null -> devices.firstOrNull { it.id == target }
            fromWorkbench && tourBoxModel != null ->
                DeviceIdentity("workbench/tourbox", tourBoxModel.title, Transport.TOURBOX_USB)
            else -> null
        }
    }
    val hasDiagram = diagramDevice != null && (diagramDevice.transport != Transport.HID ||
        state.config.padDiagram(diagramDevice) != null ||
        state.config.customDevices.any { diagramDevice.id in it.boundDeviceIds })
    val diagramRows = remember(filtered, diagramDevice) { filtered.filter { it.deviceId == diagramDevice?.id } }

    fun resetSelection() {
        selectedId = null
        showDetails = !fromWorkbench
        scope.launch { listState.scrollToItem(0) }
    }
    fun selectControl(id: String) {
        val index = controls.indexOfFirst { it.id == id }
        if (index < 0) return
        selectedId = id
        showDetails = true
        // The filter header occupies the first list item. Keep nearby ranks visible when possible.
        val layout = listState.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.key == id }
        if (item == null || item.offset < 0 || item.offset > layout.viewportEndOffset / 2) {
            scope.launch { listState.animateScrollToItem(index + 1) }
        }
    }

    val statistics: @Composable (Modifier) -> Unit = { modifier ->
        ManagementPanel(modifier.testTag("usageHeatStatistics"), padding = 12.dp) {
            if (rows == null && error == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item(key = "filters") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("按键使用次数", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                TextButton(onClick = { filtersOpen = !filtersOpen }) {
                                    Text(if (filtersOpen) "收起筛选" else "筛选")
                                }
                            }
                            UsageFilterChoices(
                                label = "时间",
                                choices = UsageRange.entries.map { it to usageRangeLabel(it) },
                                selected = range,
                                onSelected = { range = it },
                            )
                            val planName = planChoices.firstOrNull { it.id == planKey }?.label
                                ?: if (planKey == null) "全部方案" else "所选方案暂无记录"
                            val deviceName = deviceId?.let { deviceNames[it] ?: it } ?: "全部设备"
                            if (filtersOpen) {
                                val packages = records.asSequence()
                                    .filter { deviceId == null || it.deviceId == deviceId }
                                    .mapNotNull(UsageAggregate::packageName).distinct().sorted().toList()
                                UsagePicker("设备", "全部设备", deviceId, deviceNames.map { WorkbenchChoice(it.key, it.value) }) {
                                    deviceId = it
                                    scopePackage = null
                                    planKey = null
                                    resetSelection()
                                }
                                UsagePicker("映射范围", "全部范围", scopePackage,
                                    listOf(WorkbenchChoice(GLOBAL_SCOPE, "全局")) + packages.map {
                                        WorkbenchChoice(it, appNames[it] ?: it)
                                    }, scopeName,
                                ) {
                                    scopePackage = it
                                    planKey = null
                                    resetSelection()
                                }
                                UsagePicker("方案", "全部方案", planKey, planChoices, planName) {
                                    planKey = it
                                    resetSelection()
                                }
                            } else {
                                SupportingText("$deviceName · $scopeName · $planName", maxLines = 2)
                            }
                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        }
                    }
                    val message = error
                    when {
                        message != null -> item {
                            ErrorMessage(message)
                            TextButton(onClick = { retry++ }) { Text("重试") }
                        }
                        controls.isEmpty() -> item {
                            Text("还没有使用记录", style = MaterialTheme.typography.titleSmall)
                            SupportingText(
                                if (records.isNotEmpty() || state.config.feedbackSettings.statisticsEnabled)
                                    "${usageRangeLabel(range)}没有匹配的记录，请调整时间或筛选条件。"
                                else "在设置中开启「记录本地使用统计」后，完成的映射操作会显示在这里。",
                            )
                        }
                        else -> {
                            val maximum = controls.first().total.coerceAtLeast(1L)
                            items(controls, key = ControlUsage::id) { control ->
                                val active = selected?.id == control.id
                                UsageRankRow(control, maximum, active, expanded = active && showDetails, showDevice = deviceId == null) {
                                    if (active && showDetails) showDetails = false else selectControl(control.id)
                                }
                                if (active && showDetails) {
                                    UsageControlDetails(control, selectedRows, editableRows, appNames, onEditMapping)
                                }
                            }
                        }
                    }
                    item { SupportingText("统计数据仅保存在本机。") }
                }
            }
        }
    }

    if (!hasDiagram && onUsageHeat == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            statistics(Modifier.widthIn(max = 840.dp).fillMaxSize())
        }
        return
    }
    var expanded by remember { mutableStateOf(true) }
    val close: (() -> Unit)? = if (onUsageHeat != null) ({ expanded = false }) else null
    if (close != null) WorkspaceBackHandler(onBack = close)
    BindingWorkbenchPanes(
        expanded = expanded,
        modifier = Modifier.testTag("usageHeatWorkbench"),
        animateOnEnter = onUsageHeat != null,
        onDismiss = close,
        onCollapsed = onUsageHeat,
        detailContent = statistics,
    ) { modifier, wide, diagramWidth ->
        val scopeLabel = when (scopePackage) {
            null -> "全部范围"
            GLOBAL_SCOPE -> "全局映射"
            else -> scopeName
        }
        val subtitle = "${usageRangeLabel(range)} · $scopeLabel"
        if (diagramDevice != null && hasDiagram) {
            key(diagramDevice.id) {
                UsageDeviceHeatDiagram(
                    device = diagramDevice,
                    config = state.config,
                    aggregates = diagramRows,
                    tourBoxModel = modelFor(diagramDevice),
                    selectedControlId = selected?.id,
                    // Keep the diagram at its settled width while the statistics pane slides in.
                    // The parent width is animated, and passing it directly would rescale the
                    // device artwork once at the start and again when the pane settles.
                    modifier = modifier.width(diagramWidth).testTag("usageHeatDevicePanel"),
                    title = if (onUsageHeat != null) "使用热力" else null,
                    subtitle = subtitle,
                    centerDiagram = wide,
                    onSelectControl = ::selectControl,
                    onUsageHeat = close,
                )
            }
        } else {
            ManagementPanel(modifier.testTag("usageHeatDevicePanel")) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("使用热力", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (close != null) UsageHeatToggleButton(active = true, enabled = true, onClick = close)
                }
                SupportingText(subtitle)
                Text("没有可显示的设备图", style = MaterialTheme.typography.titleSmall)
                SupportingText("请选择已配置设备图的设备。")
            }
        }
    }
}

@Composable
private fun UsagePicker(
    label: String,
    all: String,
    selected: String?,
    choices: List<WorkbenchChoice>,
    fallback: String? = selected,
    onPick: (String?) -> Unit,
) {
    val options = buildList {
        add(WorkbenchChoice(null, all))
        addAll(choices)
        if (selected != null && fallback != null && choices.none { it.id == selected }) {
            add(WorkbenchChoice(selected, fallback))
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 12.dp))
        WorkbenchPicker(
            label = label,
            choices = options,
            selected = selected,
            enabled = options.size > 1,
            onPick = { if (it != selected) onPick(it) },
            modifier = Modifier.weight(1f).testTag("usageFilter:$label"),
            icon = null,
            narrow = true,
        )
    }
}

@Composable
private fun UsageRankRow(
    item: ControlUsage,
    maximum: Long,
    active: Boolean,
    expanded: Boolean,
    showDevice: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag("usageHeatRow:${item.id}")
            .semantics { selected = active },
        color = if (active) colors.primaryContainer else colors.surfaceContainer,
        shape = MaterialTheme.shapes.small,
    ) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.label, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                    if (showDevice) SupportingText(item.deviceName, maxLines = 1)
                }
                Text("${item.total} 次", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Icon(
                    if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "收起使用明细" else "展开使用明细",
                    modifier = Modifier.padding(start = 6.dp).size(18.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
            if (item.failures > 0) SupportingText("失败 ${item.failures} 次")
            LinearProgressIndicator(
                progress = { item.total.toFloat() / maximum },
                modifier = Modifier.fillMaxWidth(),
                color = if (active) colors.primary else colors.secondary,
                drawStopIndicator = {},
            )
        }
    }
}

@Composable
private fun UsageControlDetails(
    control: ControlUsage,
    rows: List<UsageAggregate>,
    editableRows: List<UsageAggregate>,
    appNames: Map<String, String>,
    onEditMapping: ((UsageAggregate) -> Unit)?,
) {
    val actions = remember(rows) { rows.rankBy(UsageAggregate::action) }
    val gestures = remember(rows) { rows.rankBy(UsageAggregate::gesture) }
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("${control.label} · 使用明细", style = MaterialTheme.typography.titleSmall)
        SupportingText("触发 ${control.total} 次 · 失败 ${control.failures} 次")
        HorizontalDivider()
        Text("动作排行", style = MaterialTheme.typography.titleSmall)
        actions.forEach { (name, count) -> Text("$name · $count 次", style = MaterialTheme.typography.bodyMedium) }
        HorizontalDivider()
        Text("手势统计", style = MaterialTheme.typography.titleSmall)
        gestures.forEach { (name, count) -> Text("$name · $count 次", style = MaterialTheme.typography.bodyMedium) }
        if (onEditMapping != null) {
            editableRows.forEach { row ->
                if (editableRows.size > 1) {
                    val scope = row.packageName?.let { appNames[it] ?: it } ?: "全局"
                    SupportingText("$scope · ${row.gesture}")
                }
                TextButton(onClick = { onEditMapping(row) }) { Text("编辑「${row.action}」映射") }
            }
        }
    }
}

private fun List<UsageAggregate>.rankBy(label: (UsageAggregate) -> String): List<Pair<String, Long>> =
    groupBy(label).map { (name, items) -> name to items.sumOf(UsageAggregate::total) }
        .sortedByDescending { it.second }

internal fun usageControlNames(
    device: DeviceIdentity,
    config: MappingConfig,
    tourBoxModel: TourBoxDiagramModel? = null,
): Map<String, String> {
    val settings = config.hidSettings[device.id] ?: HidSettings()
    val template = config.customDevices.firstOrNull { device.id in it.boundDeviceIds }
    if (template != null) {
        return template.controls.flatMap { control ->
            CustomSignalSlot.entries.mapNotNull { slot ->
                control.signal(slot)?.let { device.resolveCustomSignal(settings, it) }?.let { signal ->
                    usageControlId(device.id, signal) to "${control.label} · ${slot.title(control.kind)}"
                }
            }
        }.toMap()
    }
    if (device.transport != Transport.HID) {
        val model = tourBoxModel ?: TourBoxDiagramModel.detectedFromName(device.name) ?: TourBoxDiagramModel.ELITE
        return tourBoxControlsFor(model).associate { geometry ->
            val control = tourBoxControlsById.getValue(geometry.id)
            usageControlId(device.id, InputControl.TourBox(control.code, control.rotary)) to control.label()
        }
    }
    val diagram = config.padDiagram(device) ?: return emptyMap()
    return device.padControls(settings).mapNotNull { (slot, signal) ->
        diagram.keys.firstOrNull { it.id == slot }?.let { key -> usageControlId(device.id, signal) to key.title }
    }.toMap()
}

@Composable
internal fun UsageHeatLabelRow(
    title: String,
    count: Long,
    selected: Boolean,
    height: Dp,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    BindingDiagramLabelRow(
        title = title,
        actionSummary = "$count 次",
        selected = selected,
        height = height,
        enabled = enabled,
        modifier = modifier,
        onClick = onClick,
    ) { color ->
        Text("$count 次", color = color, style = MaterialTheme.typography.bodySmall)
    }
}

private const val GLOBAL_SCOPE = "__keyweave_global_scope__"

private fun usageRangeLabel(range: UsageRange): String = when (range) {
    UsageRange.TODAY -> "今天"
    UsageRange.DAYS_7 -> "近 7 天"
    UsageRange.DAYS_30 -> "近 30 天"
    UsageRange.ALL -> "全部时间"
}

@Composable
private fun <T> UsageFilterChoices(
    label: String,
    choices: List<Pair<T, String>>,
    selected: T,
    onSelected: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { (value, title) ->
                FilterChip(selected == value, { onSelected(value) }, label = { Text(title) })
            }
        }
    }
}

@Composable
private fun UsageDeviceHeatDiagram(
    device: DeviceIdentity,
    config: MappingConfig,
    aggregates: List<UsageAggregate>,
    modifier: Modifier = Modifier,
    tourBoxModel: TourBoxDiagramModel? = null,
    selectedControlId: String? = null,
    title: String? = null,
    subtitle: String? = null,
    centerDiagram: Boolean = false,
    onSelectControl: (String) -> Unit,
    onUsageHeat: (() -> Unit)? = null,
) {
    val templateForDevice = config.customDevices.firstOrNull { device.id in it.boundDeviceIds }
    val pad = if (templateForDevice == null) config.padDiagram(device) else null
    val tourBox = if (templateForDevice == null && device.transport != Transport.HID) {
        tourBoxModel ?: TourBoxDiagramModel.detectedFromName(device.name) ?: TourBoxDiagramModel.ELITE
    } else null
    val settings = config.hidSettings[device.id] ?: HidSettings()
    val padControls = remember(pad, device, settings) {
        val visibleSlots = pad?.keys.orEmpty().mapTo(mutableSetOf()) { it.id }
        device.padControls(settings).filterKeys { it in visibleSlots }
    }
    val tourBoxControls = remember(tourBox) {
        tourBox?.let { model ->
            tourBoxControlsFor(model).map { tourBoxControlsById.getValue(it.id) }
                .associateWith { InputControl.TourBox(it.code, it.rotary) }
        }.orEmpty()
    }
    val customControls = remember(templateForDevice, device, settings) {
        templateForDevice?.controls.orEmpty().associate { control ->
            control.id to CustomSignalSlot.entries.mapNotNull { slot ->
                val signal = control.signal(slot)?.let { device.resolveCustomSignal(settings, it) }
                signal?.let { slot to usageControlId(device.id, it) }
            }.toMap()
        }
    }
    val counts = remember(aggregates) { usageHeatCounts(aggregates.map { it.controlId to it.total }) }
    fun count(signal: InputControl): Long = counts[usageControlId(device.id, signal)] ?: 0L
    fun choose(signal: InputControl?) {
        val id = usageControlId(device.id, signal ?: return)
        if (id in counts) onSelectControl(id)
    }
    val padCounts = padControls.mapValues { (_, signal) -> count(signal) }
    val tourBoxCounts = tourBoxControls.mapValues { (_, signal) -> count(signal) }
    val tourBoxDisplayCounts = tourBoxHeatCounts(tourBoxCounts)
    val chooseTourBox: (TourBoxControl) -> Unit = { control ->
        val target = if ((tourBoxCounts[control] ?: 0L) > 0L) control else {
            tourBoxCounts.filterKeys { it.rotary && it.faceControl() == control }
                .maxByOrNull { it.value }?.takeIf { it.value > 0L }?.key
        }
        target?.let { choose(tourBoxControls[it]) }
    }
    val customSlotCounts = customControls.mapValues { (_, slots) -> slots.mapValues { (_, id) -> counts[id] ?: 0L } }
    val customCounts = usageHeatCounts(customControls.flatMap { (id, slots) ->
        slots.values.distinct().map { id to (counts[it] ?: 0L) }
    })
    val diagramMaximum = (padCounts.values + tourBoxDisplayCounts.values + customCounts.values).maxOrNull() ?: 0L
    val selectedPad = padControls.entries.firstOrNull { usageControlId(device.id, it.value) == selectedControlId }?.key
    val selectedTourBox = tourBoxControls.entries.firstOrNull { usageControlId(device.id, it.value) == selectedControlId }?.key
    val selectedCustom = customControls.entries.firstOrNull { selectedControlId in it.value.values }
    val selectedSlot = selectedCustom?.value?.entries?.firstOrNull { it.value == selectedControlId }?.key
    val deviceTitle = tourBox?.title ?: device.name

    ManagementPanel(modifier, padding = 12.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title ?: deviceTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Text(if (title == null) subtitle else "$deviceTitle · $subtitle", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (onUsageHeat != null) UsageHeatToggleButton(active = true, enabled = true, onClick = onUsageHeat)
        }
        UsageHeatLegend(diagramMaximum)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val viewportHeight = maxHeight
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .heightIn(min = if (centerDiagram) viewportHeight else 0.dp),
                verticalArrangement = if (centerDiagram) Arrangement.Center else Arrangement.Top,
            ) {
                when {
                    templateForDevice != null -> CustomBindingDiagram(
                        template = templateForDevice,
                        entries = emptyList(),
                        motion = templateForDevice.effectiveMotion(config.customDeviceMotion),
                        recentInput = null,
                        enabled = true,
                        usageCounts = customSlotCounts,
                        heatLevels = usageHeatLevels(customCounts),
                        selectedControlId = selectedCustom?.key,
                        selectedSlot = selectedSlot,
                        onCustomControl = { control, slot ->
                            customControls[control.id]?.get(slot)?.takeIf { it in counts }?.let(onSelectControl)
                        },
                    )
                    pad != null -> PadBindingDiagram(
                        diagram = pad,
                        actions = emptyMap(),
                        selected = selectedPad,
                        pressed = emptySet(),
                        controls = padControls.keys,
                        keyboard = settings.mode != HidMode.USB_BUTTONS,
                        enabled = true,
                        viewportHeight = viewportHeight,
                        intro = null,
                        onlyEmpty = false,
                        usageCounts = padCounts,
                        heatLevels = usageHeatLevels(padCounts),
                        onSelect = { keyId -> choose(padControls[keyId]) },
                    )
                    tourBox != null -> TourBoxBindingDiagram(
                        model = tourBox,
                        actions = emptyMap(),
                        selected = selectedTourBox,
                        onlyEmpty = false,
                        enabled = true,
                        viewportHeight = viewportHeight,
                        usageCounts = tourBoxCounts,
                        heatLevels = usageHeatLevels(tourBoxDisplayCounts),
                        onChoose = chooseTourBox,
                        onChooseRotary = { face ->
                            tourBoxCounts.filterKeys { it.rotary && it.faceControl() == face }
                                .maxByOrNull { it.value }?.key?.let { choose(tourBoxControls[it]) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun UsageHeatLegend(maximum: Long) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SupportingText("触发少")
        Box(
            Modifier
                .size(width = 72.dp, height = 10.dp)
                .clip(RoundedCornerShape(50))
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            usageHeatFill(scheme.surfaceVariant, scheme.primary, .01f),
                            usageHeatFill(scheme.surfaceVariant, scheme.primary, 1f),
                        ),
                    ),
                ),
        )
        SupportingText("触发多")
        if (maximum > 0L) {
            SupportingText("最多 $maximum 次")
        }
    }
}
