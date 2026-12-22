@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.knj.keyweave.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.knj.keyweave.model.resolveCustomSignal
import com.knj.keyweave.model.usageControlId
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import com.knj.keyweave.tourbox.TourBoxControl
import kotlinx.coroutines.CancellationException

private data class ControlUsage(
    val id: String,
    val label: String,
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
    onEditMapping: (UsageAggregate) -> Unit,
) {
    var range by rememberSaveable { mutableStateOf(UsageRange.DAYS_7) }
    var deviceId by rememberSaveable { mutableStateOf<String?>(null) }
    var scopePackage by rememberSaveable { mutableStateOf<String?>(null) }
    var planId by rememberSaveable { mutableStateOf<String?>(null) }
    var rows by remember(profile.id) { mutableStateOf<List<UsageAggregate>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(host, profile.id, range) {
        loading = true
        error = null
        try {
            rows = host.queryUsageStats(UsageFilter(range = range, profileId = profile.id))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message?.takeIf(String::isNotBlank) ?: "读取使用统计失败。"
        } finally {
            loading = false
        }
    }

    val deviceChoices = remember(rows) {
        rows.distinctBy(UsageAggregate::deviceId).map { it.deviceId to it.deviceName }
    }
    val packageChoices = remember(rows, deviceId) {
        rows.filter { deviceId == null || it.deviceId == deviceId }
            .mapNotNull(UsageAggregate::packageName).distinct().sorted()
    }
    val planChoices = remember(rows, deviceId, scopePackage, profile) {
        rows.filter {
            (deviceId == null || it.deviceId == deviceId) &&
                (scopePackage == null || if (scopePackage == GLOBAL_SCOPE) it.packageName == null else it.packageName == scopePackage)
        }.mapNotNull(UsageAggregate::planId).distinct().map { id ->
            val name = profile.scopedPlans.asSequence().flatMap { it.plans.asSequence() }
                .firstOrNull { it.id == id }?.name ?: "默认方案"
            id to name
        }
    }
    val filteredRows = remember(rows, deviceId, scopePackage, planId) {
        rows.filter {
            (deviceId == null || it.deviceId == deviceId) &&
                (scopePackage == null || if (scopePackage == GLOBAL_SCOPE) it.packageName == null else it.packageName == scopePackage) &&
                (planId == null || it.planId == planId)
        }
    }
    val controls = remember(filteredRows) {
        filteredRows.groupBy(UsageAggregate::controlId).map { (id, items) ->
            ControlUsage(
                id = id,
                label = items.first().control,
                deviceName = items.first().deviceName,
                total = items.sumOf(UsageAggregate::total),
                failures = items.sumOf(UsageAggregate::failureCount),
            )
        }.sortedByDescending(ControlUsage::total)
    }
    var selectedControlId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(controls, selectedControlId) {
        if (selectedControlId !in controls.map(ControlUsage::id)) {
            selectedControlId = controls.firstOrNull()?.id
        }
    }
    val selectedRows = remember(filteredRows, selectedControlId) {
        filteredRows.filter { it.controlId == selectedControlId }
    }
    val heatDevices = remember(devices, filteredRows, state.config) {
        filteredRows.map { it.deviceId }.distinct().mapNotNull { id ->
            devices.firstOrNull { it.id == id }
        }.filter { device ->
            device.transport != Transport.HID || state.config.padDiagram(device) != null ||
                state.config.customDevices.any { device.id in it.boundDeviceIds }
        }
    }
    val currentProfile = state.config.profiles.firstOrNull { it.id == profile.id } ?: profile
    val currentRuleIds = remember(currentProfile) { currentProfile.rules.mapTo(mutableSetOf()) { it.id } }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 840.dp
        val diagramHeight = if (wide) (maxHeight - 200.dp).coerceIn(280.dp, 480.dp) else 320.dp
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Panel {
                SupportingText("按已完成的映射动作统计，数据仅保存在本机。")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    UsageFilterChoices("时间", UsageRange.entries.map { option ->
                        option to when (option) {
                            UsageRange.TODAY -> "今天"
                            UsageRange.DAYS_7 -> "近 7 天"
                            UsageRange.DAYS_30 -> "近 30 天"
                            UsageRange.ALL -> "全部时间"
                        }
                    }, range) { range = it }
                    UsageFilterChoices("设备", listOf(null to "全部设备") + deviceChoices, deviceId) {
                        deviceId = it
                        scopePackage = null
                        planId = null
                        selectedControlId = null
                    }
                    UsageFilterChoices("映射范围", listOf(null to "全部范围", GLOBAL_SCOPE to "全局") + packageChoices.map { pkg ->
                        pkg to (apps.firstOrNull { it.packageName == pkg }?.label ?: pkg)
                    }, scopePackage) {
                        scopePackage = it
                        planId = null
                        selectedControlId = null
                    }
                    UsageFilterChoices("方案", listOf(null to "全部方案") + planChoices, planId) {
                        planId = it
                        selectedControlId = null
                    }
                }
            }

            if (loading) {
                Panel { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            } else if (error != null) {
                Panel { ErrorMessage(error!!) { error = null } }
            } else if (controls.isEmpty()) {
                Panel {
                    Text("还没有使用记录", style = MaterialTheme.typography.titleMedium)
                    SupportingText("开启设置中的「记录本地使用统计」后，完成的映射操作会显示在这里。")
                }
            } else {
                val diagrams = @Composable {
                    heatDevices.forEach { device ->
                        UsageDeviceHeatDiagram(
                            device = device,
                            maxDiagramHeight = diagramHeight,
                            config = state.config,
                            aggregates = filteredRows.filter { it.deviceId == device.id },
                            selectedControlId = selectedControlId,
                            onSelectControl = { controlId -> selectedControlId = controlId },
                        )
                    }
                }
                val statistics = @Composable {
                    Panel {
                        SectionTitle("控件热度")
                        val maximum = controls.maxOfOrNull(ControlUsage::total)?.coerceAtLeast(1L) ?: 1L
                        controls.forEach { item ->
                            val selected = item.id == selectedControlId
                            Surface(
                                onClick = { selectedControlId = item.id },
                                modifier = Modifier.fillMaxWidth(),
                                color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceContainer,
                                shape = MaterialTheme.shapes.small,
                            ) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(item.label, Modifier.weight(1f), fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                                        Text("${item.total} 次${if (item.failures > 0) " · 失败 ${item.failures}" else ""}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    LinearProgressIndicator(
                                        progress = { item.total.toFloat() / maximum },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                        }
                    }

                    if (selectedRows.isNotEmpty()) {
                        val actions = selectedRows.groupBy(UsageAggregate::action)
                            .mapValues { (_, items) -> items.sumOf(UsageAggregate::total) }
                            .toList().sortedByDescending { it.second }
                        val gestures = selectedRows.groupBy(UsageAggregate::gesture)
                            .mapValues { (_, items) -> items.sumOf(UsageAggregate::total) }
                            .toList().sortedByDescending { it.second }
                        Panel {
                            SectionTitle("${controls.firstOrNull { it.id == selectedControlId }?.label.orEmpty()} · 使用明细")
                            SupportingText("触发 ${selectedRows.sumOf(UsageAggregate::total)} 次 · 失败 ${selectedRows.sumOf(UsageAggregate::failureCount)} 次")
                            HorizontalDivider()
                            Text("动作排行", style = MaterialTheme.typography.titleSmall)
                            actions.forEach { (name, count) -> Text("$name · $count 次", style = MaterialTheme.typography.bodyMedium) }
                            HorizontalDivider()
                            Text("手势统计", style = MaterialTheme.typography.titleSmall)
                            gestures.forEach { (name, count) -> Text("$name · $count 次", style = MaterialTheme.typography.bodyMedium) }
                            selectedRows.filter { it.ruleId in currentRuleIds }
                                .distinctBy(UsageAggregate::ruleId).forEach { aggregate ->
                                TextButton(onClick = { onEditMapping(aggregate) }) {
                                    Text("编辑「${aggregate.action}」映射")
                                }
                            }
                        }
                    }
                }
                if (wide) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (heatDevices.isNotEmpty()) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                diagrams()
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            statistics()
                        }
                    }
                } else {
                    diagrams()
                    statistics()
                }
            }
        }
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
    onUsageHeat: () -> Unit = {},
) {
    var expanded by remember { mutableStateOf(true) }
    val close = { expanded = false }
    var range by rememberSaveable(profile.id, deviceId, packageName) { mutableStateOf(UsageRange.DAYS_7) }
    var rows by remember(profile.id) { mutableStateOf<List<UsageAggregate>>(emptyList()) }
    var loading by remember(profile.id) { mutableStateOf(true) }
    var error by remember(profile.id) { mutableStateOf<String?>(null) }
    var selectedControlId by rememberSaveable(profile.id, deviceId, packageName) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(host, profile.id, range) {
        loading = true
        error = null
        try {
            rows = host.queryUsageStats(UsageFilter(range = range, profileId = profile.id))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message?.takeIf(String::isNotBlank) ?: "读取使用统计失败。"
        } finally {
            loading = false
        }
    }

    val filteredRows = remember(rows, deviceId, packageName) {
        rows.filter { (deviceId == null || it.deviceId == deviceId) && it.packageName == packageName }
    }
    val names = remember(devices, state.config, tourBoxModel) {
        devices.flatMap { usageControlNames(it, state.config, tourBoxModel).entries }
            .associate { it.key to it.value }
    }
    val controls = remember(filteredRows, names) {
        filteredRows.groupBy(UsageAggregate::controlId).map { (id, items) ->
            ControlUsage(
                id = id,
                label = names[id] ?: items.first().control,
                deviceName = items.first().deviceName,
                total = items.sumOf(UsageAggregate::total),
                failures = items.sumOf(UsageAggregate::failureCount),
            )
        }.sortedByDescending(ControlUsage::total)
    }
    LaunchedEffect(controls, selectedControlId) {
        if (controls.none { it.id == selectedControlId }) selectedControlId = controls.firstOrNull()?.id
    }
    val selectControl: (String) -> Unit = { id ->
        val index = controls.indexOfFirst { it.id == id }
        if (index >= 0) {
            selectedControlId = id
            scope.launch { listState.animateScrollToItem(index) }
        }
    }
    val heatDevices = remember(devices, filteredRows, deviceId, state.config, tourBoxModel) {
        val recordedIds = filteredRows.mapTo(mutableSetOf()) { it.deviceId }
        val candidates = devices.filter { device ->
            (if (deviceId != null) device.id == deviceId else recordedIds.isEmpty() || device.id in recordedIds) &&
                (device.transport != Transport.HID || state.config.padDiagram(device) != null ||
                    state.config.customDevices.any { device.id in it.boundDeviceIds })
        }
        if (candidates.isEmpty() && deviceId == null && tourBoxModel != null) {
            listOf(DeviceIdentity("workbench/tourbox", tourBoxModel.title, Transport.TOURBOX_USB))
        } else candidates
    }

    BackHandler(onBack = close)
    BindingWorkbenchPanes(
        expanded = expanded,
        modifier = Modifier.testTag("usageHeatWorkbench"),
        animateOnEnter = true,
        onDismiss = close,
        onCollapsed = onUsageHeat,
        detailContent = { modifier ->
            ManagementPanel(modifier.testTag("usageHeatStatistics")) {
                Text("按键使用次数", style = MaterialTheme.typography.titleMedium)
                UsageFilterChoices(
                    label = "时间",
                    choices = UsageRange.entries.map { option ->
                        option to usageRangeLabel(option)
                    },
                    selected = range,
                    onSelected = { range = it },
                )
                when {
                    loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    error != null -> ErrorMessage(error!!) { error = null }
                    controls.isEmpty() -> {
                        Text("还没有使用记录", style = MaterialTheme.typography.titleSmall)
                        SupportingText("${usageRangeLabel(range)}没有匹配当前设备和映射范围的记录。开启设置中的「记录本地使用统计」后，完成的映射操作会显示在这里。")
                    }
                    else -> {
                        val maximum = controls.maxOf(ControlUsage::total).coerceAtLeast(1L)
                        LazyColumn(
                            Modifier.weight(1f).fillMaxWidth(),
                            state = listState,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            items(controls, key = ControlUsage::id) { item ->
                                val selected = item.id == selectedControlId
                                Surface(
                                    onClick = { selectedControlId = item.id },
                                    modifier = Modifier.fillMaxWidth().testTag("usageHeatRow:${item.id}")
                                        .semantics { this.selected = selected },
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainer,
                                    shape = MaterialTheme.shapes.small,
                                ) {
                                    Column(
                                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text(item.label, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                                                if (deviceId == null && heatDevices.size > 1) SupportingText(item.deviceName)
                                            }
                                            Text(
                                                "${item.total} 次",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        if (item.failures > 0) SupportingText("失败 ${item.failures} 次")
                                        LinearProgressIndicator(
                                            progress = { item.total.toFloat() / maximum },
                                            modifier = Modifier.fillMaxWidth(),
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                            drawStopIndicator = {},
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
    ) { modifier, wide, _ ->
        val subtitle = "${usageRangeLabel(range)} · ${if (packageName == null) "全局映射" else "当前应用映射"}"
        if (heatDevices.size == 1) {
            UsageDeviceHeatDiagram(
                device = heatDevices.single(),
                maxDiagramHeight = 500.dp,
                config = state.config,
                aggregates = filteredRows,
                tourBoxModel = tourBoxModel,
                selectedControlId = selectedControlId,
                modifier = modifier.testTag("usageHeatDevicePanel"),
                fillHeight = true,
                title = "使用热力",
                subtitle = subtitle,
                centerDiagram = wide,
                onSelectControl = selectControl,
                onUsageHeat = close,
            )
        } else if (heatDevices.isNotEmpty()) {
            Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                heatDevices.forEach { device ->
                    UsageDeviceHeatDiagram(
                        device = device,
                        maxDiagramHeight = 500.dp,
                        config = state.config,
                        aggregates = filteredRows.filter { it.deviceId == device.id },
                        tourBoxModel = tourBoxModel.takeIf { device.transport != Transport.HID },
                        selectedControlId = selectedControlId,
                        subtitle = subtitle,
                        onSelectControl = selectControl,
                        onUsageHeat = close,
                    )
                }
            }
        } else {
            ManagementPanel(modifier.testTag("usageHeatDevicePanel")) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("使用热力", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    UsageHeatToggleButton(active = true, enabled = true, onClick = close)
                }
                SupportingText(subtitle)
                Text("没有可显示的设备图", style = MaterialTheme.typography.titleSmall)
                SupportingText("请选择已配置设备图的设备。")
            }
        }
    }
}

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
    maxDiagramHeight: Dp,
    config: MappingConfig,
    aggregates: List<UsageAggregate>,
    modifier: Modifier = Modifier,
    tourBoxModel: TourBoxDiagramModel? = null,
    selectedControlId: String? = null,
    fillHeight: Boolean = false,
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
                    Text("$deviceTitle · $subtitle", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (onUsageHeat != null) UsageHeatToggleButton(active = true, enabled = true, onClick = onUsageHeat)
        }
        UsageHeatLegend(diagramMaximum)
        val viewportModifier = if (fillHeight) Modifier.weight(1f).fillMaxWidth() else Modifier.fillMaxWidth()
        BoxWithConstraints(viewportModifier) {
            val viewportHeight = if (fillHeight) maxHeight else maxDiagramHeight
            val contentModifier = if (fillHeight) {
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .heightIn(min = if (centerDiagram) viewportHeight else 0.dp)
            } else Modifier.fillMaxWidth()
            Column(
                contentModifier,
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
