@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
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
import com.knj.keyweave.model.InputUsageAggregate
import com.knj.keyweave.model.InputUsageKind
import com.knj.keyweave.model.HeatNormalization
import com.knj.keyweave.model.UsageLabelMode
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

private data class UnmappedInputScope(
    val packageName: String?,
    val planId: String?,
    val count: Long,
    val record: InputUsageAggregate,
)

private fun List<InputUsageAggregate>.unmappedScopes(): List<UnmappedInputScope> =
    groupBy { it.packageName to it.planId }
        .mapNotNull { (scope, items) ->
            val count = items.sumOf { (it.count - it.mappedCount).coerceAtLeast(0L) }
            if (count == 0L) null else UnmappedInputScope(
                packageName = scope.first,
                planId = scope.second,
                count = count,
                record = items.first(),
            )
        }
        .sortedWith(compareByDescending(UnmappedInputScope::count).thenBy { it.packageName.orEmpty() })

private fun InputUsageAggregate.asUsageAggregate() = UsageAggregate(
    day = day,
    deviceId = deviceId,
    deviceName = deviceName,
    controlId = controlId,
    control = control,
    gesture = kind,
    action = "输入",
    packageName = packageName,
    profileId = profileId,
    planId = planId,
    successCount = count,
    failureCount = 0,
)

@Composable
internal fun UsageHeatToggleButton(
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    showLabel: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val description = if (active) "隐藏使用热力" else "显示使用热力"
    if (showLabel) {
        TextButton(
            modifier = Modifier.semantics {
                contentDescription = description
                stateDescription = if (active) "已显示" else "已隐藏"
            },
            onClick = onClick,
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            colors = ButtonDefaults.textButtonColors(
                containerColor = if (active) colors.secondaryContainer else Color.Transparent,
                contentColor = colors.onSurfaceVariant,
            ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Outlined.Whatshot, null, Modifier.size(20.dp))
                Text("热度", maxLines = 1, softWrap = false)
            }
        }
    } else {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = if (active) colors.secondaryContainer else Color.Transparent,
                contentColor = colors.onSurfaceVariant,
            ),
        ) {
            Icon(Icons.Outlined.Whatshot, contentDescription = description, modifier = Modifier.size(20.dp))
        }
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
    onCreateMapping: ((InputUsageAggregate) -> Unit)? = null,
    onEditMapping: (UsageAggregate) -> Unit,
) {
    key(profile.id, initialDeviceId, initialPackage, fromWorkbench) {
        UsageHeatContent(
            host, state, profile, apps, devices, initialDeviceId, initialPackage, fromWorkbench,
            tourBoxModel, onEditMapping, onCreateMapping, onUsageHeat = null,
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
    onCreateMapping: ((InputUsageAggregate) -> Unit)? = null,
    onUsageHeat: () -> Unit = {},
) {
    key(profile.id, deviceId, packageName) {
        UsageHeatContent(
            host, state, profile, apps, devices, deviceId, packageName, fromWorkbench = true,
            tourBoxModel = tourBoxModel, onEditMapping = onEditMapping,
            onCreateMapping = onCreateMapping, onUsageHeat = onUsageHeat,
        )
    }
}

// Plan IDs such as "default" are local to a device and app scope.
private fun UsageAggregate.planKey(): String? =
    planId?.let { "$deviceId\u0000${packageName.orEmpty()}\u0000$it" }

private fun InputUsageAggregate.planKey(): String? =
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
    onCreateMapping: ((InputUsageAggregate) -> Unit)?,
    onUsageHeat: (() -> Unit)?,
) {
    var range by rememberSaveable { mutableStateOf(state.config.appearance.defaultUsageRange) }
    var customStart by rememberSaveable { mutableStateOf(java.time.LocalDate.now().minusDays(6).toString()) }
    var customEnd by rememberSaveable { mutableStateOf(java.time.LocalDate.now().toString()) }
    var deviceId by rememberSaveable { mutableStateOf(initialDeviceId) }
    var scopePackage by rememberSaveable {
        mutableStateOf(initialPackage ?: GLOBAL_SCOPE.takeIf { fromWorkbench })
    }
    var planKey by rememberSaveable { mutableStateOf<String?>(null) }
    var inputKind by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var showDetails by rememberSaveable { mutableStateOf(state.config.appearance.usageDetailsExpanded && !fromWorkbench) }
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var retry by remember { mutableIntStateOf(0) }
    var mappedRows by remember(host, range, customStart, customEnd, retry) { mutableStateOf<List<UsageAggregate>?>(null) }
    var inputRows by remember(host, range, customStart, customEnd, retry) { mutableStateOf<List<InputUsageAggregate>?>(null) }
    var allInputRows by remember(host, retry) { mutableStateOf<List<InputUsageAggregate>?>(null) }
    var error by remember(host, range, customStart, customEnd, retry) { mutableStateOf<String?>(null) }

    LaunchedEffect(host, range, customStart, customEnd, retry, profile.id, state.config.appearance.heatNormalization) {
        try {
            val filter = UsageFilter(
                range = range,
                profileId = profile.id,
                startDay = customStart.takeIf { range == UsageRange.CUSTOM },
                endDay = customEnd.takeIf { range == UsageRange.CUSTOM },
            )
            mappedRows = host.queryUsageStats(filter)
            inputRows = host.queryInputUsageStats(filter)
            if (state.config.appearance.heatNormalization == HeatNormalization.ALL_HISTORY && range != UsageRange.ALL) {
                val historyFilter = UsageFilter(UsageRange.ALL, profileId = profile.id)
                try {
                    allInputRows = host.queryInputUsageStats(historyFilter)
                } catch (_: Exception) {
                    allInputRows = inputRows
                }
            } else {
                allInputRows = null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message?.takeIf(String::isNotBlank) ?: "读取使用统计失败。"
        }
    }

    val currentProfile = state.config.profiles.firstOrNull { it.id == profile.id } ?: profile
    val filteredMappedRows = mappedRows.orEmpty()
    val filteredInputRows = inputRows.orEmpty()
    val viewInputRows = remember(filteredInputRows, inputKind) {
        filteredInputRows.filter { inputKind == null || it.kind == inputKind }
    }
    val inputScope = remember(viewInputRows, deviceId, scopePackage, planKey) {
        viewInputRows.filter { row ->
            (deviceId == null || row.deviceId == deviceId) &&
                (scopePackage == null || row.packageName == scopePackage || scopePackage == GLOBAL_SCOPE && row.packageName == null) &&
                (planKey == null || row.planKey() == planKey)
        }
    }
    val records = viewInputRows.map(InputUsageAggregate::asUsageAggregate)
    val historyRecords = (allInputRows ?: filteredInputRows)
        .filter { inputKind == null || it.kind == inputKind }
        .map(InputUsageAggregate::asUsageAggregate)
    val rowsLoaded = mappedRows != null && inputRows != null
    val scoped = remember(records, deviceId, scopePackage) {
        records.filter { (deviceId == null || it.deviceId == deviceId) && it.matchesScope(scopePackage) }
    }
    val filtered = remember(scoped, planKey) {
        if (planKey == null) scoped else scoped.filter { it.planKey() == planKey }
    }
    val normalizationScoped = remember(historyRecords, deviceId, scopePackage, planKey) {
        historyRecords.filter { (deviceId == null || it.deviceId == deviceId) && it.matchesScope(scopePackage) }
            .let { rows -> if (planKey == null) rows else rows.filter { it.planKey() == planKey } }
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
    val mappedRowsInScope = remember(filteredMappedRows, deviceId, scopePackage, planKey) {
        filteredMappedRows.filter { row ->
            (deviceId == null || row.deviceId == deviceId) &&
                (scopePackage == null || row.matchesScope(scopePackage)) &&
                (planKey == null || row.planKey() == planKey)
        }
    }
    val controls = remember(filtered, mappedRowsInScope, names, deviceNames) {
        val mappedByControl = mappedRowsInScope.groupBy(UsageAggregate::controlId)
        filtered.groupBy(UsageAggregate::controlId).map { (id, items) ->
            val first = items.first()
            ControlUsage(
                id = id,
                label = names[id] ?: first.control,
                deviceId = first.deviceId,
                deviceName = deviceNames[first.deviceId] ?: first.deviceName,
                total = items.sumOf(UsageAggregate::total),
                failures = mappedByControl[id].orEmpty().sumOf(UsageAggregate::failureCount),
            )
        }.sortedByDescending(ControlUsage::total)
    }
    val inputControlIds = remember(controls) { controls.mapTo(mutableSetOf(), ControlUsage::id) }
    val historicalMappingControls = remember(mappedRowsInScope, inputControlIds, names, deviceNames) {
        mappedRowsInScope.asSequence()
            .filterNot { it.controlId in inputControlIds }
            .groupBy(UsageAggregate::controlId)
            .map { (id, items) ->
                val first = items.first()
                ControlUsage(
                    id = id,
                    label = names[id] ?: first.control,
                    deviceId = first.deviceId,
                    deviceName = deviceNames[first.deviceId] ?: first.deviceName,
                    total = items.sumOf(UsageAggregate::total),
                    failures = items.sumOf(UsageAggregate::failureCount),
                )
            }
            .sortedByDescending(ControlUsage::total)
    }
    val selectableControls = controls + historicalMappingControls
    val selected = selectableControls.firstOrNull { it.id == selectedId } ?: selectableControls.firstOrNull()
    val selectedRows = remember(filteredMappedRows, selected?.id, deviceId, scopePackage, planKey) {
        filteredMappedRows.filter { row ->
            row.controlId == selected?.id &&
                (deviceId == null || row.deviceId == deviceId) &&
                (scopePackage == null || row.matchesScope(scopePackage)) &&
                (planKey == null || row.planKey() == planKey)
        }
    }
    val selectedInputRows = remember(inputScope, selected?.id) {
        inputScope.filter { it.controlId == selected?.id }
    }
    val diagramUsageRows = remember(filtered, mappedRowsInScope, inputKind) {
        if (inputKind != null) {
            filtered
        } else {
            val inputControlIds = filtered.mapTo(mutableSetOf(), UsageAggregate::controlId)
            filtered + mappedRowsInScope.filterNot { it.controlId in inputControlIds }
        }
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
    val diagramRows = remember(diagramUsageRows, diagramDevice) {
        diagramUsageRows.filter { it.deviceId == diagramDevice?.id }
    }
    val normalizationRows = remember(
        normalizationScoped, filtered, mappedRowsInScope, diagramDevice,
        state.config.appearance.heatNormalization, range, inputKind,
    ) {
        val source = if (state.config.appearance.heatNormalization == HeatNormalization.ALL_HISTORY && range != UsageRange.ALL) {
            normalizationScoped
        } else filtered
        val inputControlIds = source.mapTo(mutableSetOf(), UsageAggregate::controlId)
        val legacyRows = if (inputKind == null) mappedRowsInScope.filterNot { it.controlId in inputControlIds } else emptyList()
        (source + legacyRows).filter { it.deviceId == diagramDevice?.id }
    }

    fun resetSelection() {
        selectedId = null
        showDetails = !fromWorkbench
        scope.launch { listState.scrollToItem(0) }
    }
    fun selectControl(id: String) {
        val index = selectableControls.indexOfFirst { it.id == id }
        if (index < 0) return
        selectedId = id
        showDetails = true
        // The filter header occupies the first list item. Keep nearby ranks visible when possible.
        val layout = listState.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.key == id }
        if (item == null || item.offset < 0 || item.offset > layout.viewportEndOffset / 2) {
            val historyHeaderOffset = if (index >= controls.size && historicalMappingControls.isNotEmpty()) 1 else 0
            scope.launch { listState.animateScrollToItem(index + 1 + historyHeaderOffset) }
        }
    }

    val statistics: @Composable (Modifier) -> Unit = { modifier ->
        ManagementPanel(modifier.testTag("usageHeatStatistics"), padding = 12.dp) {
            if (!rowsLoaded && error == null) {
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
                                Text("输入热力", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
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
                            if (range == UsageRange.CUSTOM) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = customStart,
                                        onValueChange = { customStart = it },
                                        modifier = Modifier.weight(1f),
                                        label = { Text("开始日期") },
                                        placeholder = { Text("yyyy-MM-dd") },
                                        singleLine = true,
                                    )
                                    OutlinedTextField(
                                        value = customEnd,
                                        onValueChange = { customEnd = it },
                                        modifier = Modifier.weight(1f),
                                        label = { Text("结束日期") },
                                        placeholder = { Text("yyyy-MM-dd") },
                                        singleLine = true,
                                    )
                                }
                            }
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
                                val inputKinds = InputUsageKind.entries.map { kind ->
                                    WorkbenchChoice(kind.name, inputKindLabel(kind))
                                }
                                UsagePicker(
                                    "输入类型",
                                    "全部类型",
                                    inputKind,
                                    inputKinds,
                                    fallback = inputKind?.let { selected ->
                                        InputUsageKind.entries.firstOrNull { it.name == selected }?.let(::inputKindLabel)
                                    },
                                ) {
                                    inputKind = it
                                    resetSelection()
                                }
                            } else {
                                SupportingText("$deviceName · $scopeName · $planName", maxLines = 2)
                            }
                            val inputTotal = inputScope.sumOf(InputUsageAggregate::count)
                            val mappedInputTotal = inputScope.sumOf(InputUsageAggregate::mappedCount)
                            val actionTotal = filteredMappedRows
                                .filter { deviceId == null || it.deviceId == deviceId }
                                .filter { scopePackage == null || it.matchesScope(scopePackage) }
                                .filter { planKey == null || it.planKey() == planKey }
                                .sumOf(UsageAggregate::total)
                            val failureTotal = filteredMappedRows
                                .filter { deviceId == null || it.deviceId == deviceId }
                                .filter { scopePackage == null || it.matchesScope(scopePackage) }
                                .filter { planKey == null || it.planKey() == planKey }
                                .sumOf(UsageAggregate::failureCount)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                SupportingText("输入 $inputTotal")
                                SupportingText("已映射 $mappedInputTotal")
                                SupportingText("动作 $actionTotal")
                                SupportingText("失败 $failureTotal")
                            }
                            InputHourDistribution(inputScope, range, customStart, customEnd)
                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        }
                    }
                    val message = error
                    when {
                        message != null -> item {
                            ErrorMessage(message)
                            TextButton(onClick = { retry++ }) { Text("重试") }
                        }
                        controls.isEmpty() && historicalMappingControls.isEmpty() -> item {
                            Text("还没有使用记录", style = MaterialTheme.typography.titleSmall)
                            SupportingText(
                                if (records.isNotEmpty() || state.config.feedbackSettings.statisticsEnabled)
                                    "${usageRangeLabel(range)}没有匹配的记录，请调整时间或筛选条件。"
                                else "在设置中开启「记录本地使用统计」后，输入热力和映射结果会显示在这里。",
                            )
                        }
                        else -> {
                            if (controls.isNotEmpty()) {
                                val maximum = controls.first().total.coerceAtLeast(1L)
                                items(controls, key = ControlUsage::id) { control ->
                                    val active = selected?.id == control.id
                                    UsageRankRow(control, maximum, active, expanded = active && showDetails, showDevice = deviceId == null) {
                                        if (active && showDetails) showDetails = false else selectControl(control.id)
                                    }
                                    if (active && showDetails) {
                                        UsageControlDetails(
                                            control, selectedRows, editableRows, selectedInputRows, currentProfile,
                                            devices, appNames, onEditMapping, onCreateMapping,
                                        )
                                    }
                                }
                            }
                            if (historicalMappingControls.isNotEmpty()) {
                                item(key = "historicalMappingHeader") {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                                        Text("历史映射统计", style = MaterialTheme.typography.titleSmall)
                                        SupportingText("当前筛选下没有输入记录的控件，保留其已有映射统计。")
                                    }
                                }
                                val maximum = historicalMappingControls.first().total.coerceAtLeast(1L)
                                items(historicalMappingControls, key = ControlUsage::id) { control ->
                                    val active = selected?.id == control.id
                                    UsageRankRow(control, maximum, active, expanded = active && showDetails, showDevice = deviceId == null) {
                                        if (active && showDetails) showDetails = false else selectControl(control.id)
                                    }
                                    if (active && showDetails) {
                                        UsageControlDetails(
                                            control, selectedRows, editableRows, selectedInputRows, currentProfile,
                                            devices, appNames, onEditMapping, onCreateMapping,
                                        )
                                    }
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
                    normalizationAggregates = normalizationRows,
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
                usageLabelText(item.total, maximum)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Icon(
                    if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "收起使用明细" else "展开使用明细",
                    modifier = Modifier.padding(start = 6.dp).size(18.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
            if (item.failures > 0) {
                val failureText = usageLabelText(item.failures, item.total)
                SupportingText(if (failureText == null) "失败" else "失败 $failureText")
            }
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
    inputRows: List<InputUsageAggregate>,
    profile: Profile,
    devices: List<DeviceIdentity>,
    appNames: Map<String, String>,
    onEditMapping: ((UsageAggregate) -> Unit)?,
    onCreateMapping: ((InputUsageAggregate) -> Unit)?,
) {
    val actions = remember(rows) { rows.rankBy(UsageAggregate::action) }
    val gestures = remember(rows) { rows.rankBy(UsageAggregate::gesture) }
    val actionMaximum = actions.maxOfOrNull { it.second } ?: 1L
    val gestureMaximum = gestures.maxOfOrNull { it.second } ?: 1L
    val unmappedScopes = inputRows.unmappedScopes()
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("${control.label} · 使用明细", style = MaterialTheme.typography.titleSmall)
        val totalText = usageLabelText(control.total, control.total)
        val failureText = usageLabelText(control.failures, control.total)
        SupportingText(
            buildString {
                append("触发")
                totalText?.let { append(" $it") }
                if (control.failures > 0) {
                    append(" · 失败")
                    failureText?.let { append(" $it") }
                }
            },
        )
        HorizontalDivider()
        Text("动作排行", style = MaterialTheme.typography.titleSmall)
        actions.forEach { (name, count) ->
            val label = usageLabelText(count, actionMaximum)
            Text(if (label == null) name else "$name · $label", style = MaterialTheme.typography.bodyMedium)
        }
        HorizontalDivider()
        Text("手势统计", style = MaterialTheme.typography.titleSmall)
        gestures.forEach { (name, count) ->
            val label = usageLabelText(count, gestureMaximum)
            Text(if (label == null) name else "$name · $label", style = MaterialTheme.typography.bodyMedium)
        }
        if (onEditMapping != null) {
            editableRows.forEach { row ->
                if (editableRows.size > 1) {
                    val scope = row.packageName?.let { appNames[it] ?: it } ?: "全局"
                    SupportingText("$scope · ${row.gesture}")
                }
                TextButton(onClick = { onEditMapping(row) }) { Text("编辑「${row.action}」映射") }
            }
        }
        if (onCreateMapping != null) {
            if (unmappedScopes.isNotEmpty()) {
                HorizontalDivider()
                Text("未映射输入", style = MaterialTheme.typography.titleSmall)
                unmappedScopes.forEach { inputScope ->
                    val planGroup = profile.plansFor(control.deviceId, inputScope.packageName)
                    val planId = inputScope.planId
                    val planName = planGroup.plans.firstOrNull { it.id == planId }?.name
                        ?: if (planId == null && planGroup.plans.size == 1) planGroup.active.name else "历史方案"
                    val canCreate = devices.any { it.id == control.deviceId } &&
                        (planId == planGroup.activeId || planId == null && planGroup.plans.size == 1)
                    val appName = inputScope.packageName?.let { appNames[it] ?: it } ?: "全局"
                    SupportingText("$appName · $planName · ${inputScope.count} 次")
                    if (canCreate) {
                        TextButton(onClick = { onCreateMapping(inputScope.record) }) { Text("新建映射") }
                    } else {
                        SupportingText("切换到当前方案后可创建映射。")
                    }
                }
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
        actionSummary = usageLabelText(count).orEmpty(),
        selected = selected,
        height = height,
        enabled = enabled,
        modifier = modifier,
        onClick = onClick,
    ) { color ->
        usageLabelText(count)?.let { Text(it, color = color, style = MaterialTheme.typography.bodySmall) }
    }
}

private const val GLOBAL_SCOPE = "__keyweave_global_scope__"

private fun usageRangeLabel(range: UsageRange): String = range.label

private fun inputKindLabel(kind: InputUsageKind): String = when (kind) {
    InputUsageKind.PRESS -> "普通按键"
    InputUsageKind.ROTARY_STEP -> "旋钮步进"
    InputUsageKind.DIRECTION_STEP -> "方向步进"
    InputUsageKind.MENU_SELECTION -> "菜单选择"
}

private data class InputTrendPoint(val label: String, val count: Long)

private fun inputTrendPoints(
    rows: List<InputUsageAggregate>,
    range: UsageRange,
    customStart: String,
    customEnd: String,
    today: java.time.LocalDate,
): List<InputTrendPoint> {
    if (range == UsageRange.TODAY) return emptyList()
    val countsByDay = rows.groupBy(InputUsageAggregate::day)
        .mapValues { (_, items) -> items.sumOf(InputUsageAggregate::count) }
    if (range == UsageRange.YEAR_1) {
        return (11L downTo 0L).map { offset ->
            val month = java.time.YearMonth.from(today).minusMonths(offset)
            InputTrendPoint("${month.monthValue}月", countsByDay.entries
                .filter { runCatching { java.time.YearMonth.from(java.time.LocalDate.parse(it.key)) }.getOrNull() == month }
                .sumOf { it.value })
        }
    }
    val start = when (range) {
        UsageRange.TODAY, UsageRange.YEAR_1 -> return emptyList()
        UsageRange.DAYS_7 -> today.minusDays(6)
        UsageRange.DAYS_30 -> today.minusDays(29)
        UsageRange.CUSTOM -> runCatching { java.time.LocalDate.parse(customStart) }.getOrNull()
            ?: return emptyList()
        UsageRange.ALL -> countsByDay.keys.minOfOrNull { java.time.LocalDate.parse(it) } ?: return emptyList()
    }
    val end = when (range) {
        UsageRange.TODAY, UsageRange.DAYS_7, UsageRange.DAYS_30, UsageRange.YEAR_1 -> today
        UsageRange.CUSTOM -> runCatching { java.time.LocalDate.parse(customEnd) }.getOrNull() ?: return emptyList()
        UsageRange.ALL -> countsByDay.keys.maxOfOrNull { java.time.LocalDate.parse(it) } ?: return emptyList()
    }
    if (start > end) return emptyList()
    val dayCount = java.time.temporal.ChronoUnit.DAYS.between(start, end).toInt() + 1
    val bucketCount = minOf(dayCount, 31)
    return (0 until bucketCount).map { index ->
        val firstDayOffset = index * dayCount / bucketCount
        val lastDayOffset = ((index + 1) * dayCount / bucketCount - 1).coerceAtLeast(firstDayOffset)
        val firstDay = start.plusDays(firstDayOffset.toLong())
        var count = 0L
        for (offset in firstDayOffset..lastDayOffset) {
            count += countsByDay[start.plusDays(offset.toLong()).toString()] ?: 0L
        }
        InputTrendPoint("${firstDay.monthValue}/${firstDay.dayOfMonth}", count)
    }
}

@Composable
private fun InputHourDistribution(
    rows: List<InputUsageAggregate>,
    range: UsageRange,
    customStart: String,
    customEnd: String,
) {
    val counts = remember(rows) { rows.groupBy(InputUsageAggregate::hour).mapValues { (_, items) -> items.sumOf(InputUsageAggregate::count) } }
    val maximum = counts.values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("24 小时输入分布", style = MaterialTheme.typography.bodySmall)
        Row(
            Modifier.fillMaxWidth().height(44.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            repeat(24) { hour ->
                val count = counts[hour] ?: 0L
                val barHeight = if (count == 0L) 2.dp else (4f + 34f * count / maximum).dp
                Box(Modifier.weight(1f).height(44.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().height(barHeight)
                            .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                            .background(if (count == 0L) MaterialTheme.colorScheme.surfaceVariant else usageHeatAccent()),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("00", "06", "12", "18", "24").forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
        }
        InputDailyTrend(rows, range, customStart, customEnd)
    }
}

@Composable
private fun InputDailyTrend(rows: List<InputUsageAggregate>, range: UsageRange, customStart: String, customEnd: String) {
    val today = java.time.LocalDate.now()
    val points = remember(rows, range, customStart, customEnd, today) {
        inputTrendPoints(rows, range, customStart, customEnd, today)
    }
    val maximum = points.maxOfOrNull(InputTrendPoint::count)?.coerceAtLeast(1L) ?: 1L
    if (points.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${usageRangeLabel(range)}输入趋势", style = MaterialTheme.typography.bodySmall)
        Row(
            Modifier.fillMaxWidth().height(50.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            points.forEach { point ->
                val barHeight = if (point.count == 0L) 2.dp else (4f + 38f * point.count / maximum).dp
                Box(Modifier.weight(1f).height(50.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth(.6f).height(barHeight)
                            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                            .background(if (point.count == 0L) MaterialTheme.colorScheme.surfaceVariant else usageHeatAccent()),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val labels = listOf(0, points.size / 2, points.lastIndex).distinct()
            labels.forEach { index -> Text(points[index].label, style = MaterialTheme.typography.labelSmall) }
        }
        InputActivityCalendar(rows, customEnd.takeIf { range == UsageRange.CUSTOM })
    }
}

@Composable
private fun InputActivityCalendar(rows: List<InputUsageAggregate>, requestedEnd: String?) {
    val latestDay = remember(rows, requestedEnd) {
        runCatching { requestedEnd?.let(java.time.LocalDate::parse) }.getOrNull()
            ?: rows.maxOfOrNull { java.time.LocalDate.parse(it.day) }
            ?: java.time.LocalDate.now()
    }
    val counts = remember(rows) {
        rows.groupBy(InputUsageAggregate::day).mapValues { (_, items) -> items.sumOf(InputUsageAggregate::count) }
    }
    val maximum = counts.values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("28 天活跃日历", style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            (27L downTo 0L).forEach { offset ->
                val day = latestDay.minusDays(offset)
                val count = counts[day.toString()] ?: 0L
                Box(
                    Modifier.size(12.dp).clip(RoundedCornerShape(3.dp))
                        .background(usageHeatFill(MaterialTheme.colorScheme.surfaceVariant, usageHeatAccent(),
                            usageHeatLevel(count, maximum))),
                )
            }
        }
    }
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
    normalizationAggregates: List<UsageAggregate> = aggregates,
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
    val normalizationCounts = remember(normalizationAggregates) {
        usageHeatCounts(normalizationAggregates.map { it.controlId to it.total })
    }
    fun count(signal: InputControl): Long = counts[usageControlId(device.id, signal)] ?: 0L
    fun normalizationCount(signal: InputControl): Long = normalizationCounts[usageControlId(device.id, signal)] ?: 0L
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
    val normalizationPadCounts = padControls.mapValues { (_, signal) -> normalizationCount(signal) }
    val normalizationTourBoxCounts = tourBoxControls.mapValues { (_, signal) -> normalizationCount(signal) }
    val normalizationTourBoxDisplayCounts = tourBoxHeatCounts(normalizationTourBoxCounts)
    val normalizationCustomCounts = usageHeatCounts(customControls.flatMap { (id, slots) ->
        slots.values.distinct().map { id to (normalizationCounts[it] ?: 0L) }
    })
    val heatMaximum = (normalizationPadCounts.values + normalizationTourBoxDisplayCounts.values +
        normalizationCustomCounts.values).maxOrNull()?.coerceAtLeast(1L) ?: 1L
    val selectedPad = padControls.entries.firstOrNull { usageControlId(device.id, it.value) == selectedControlId }?.key
    val selectedTourBox = tourBoxControls.entries.firstOrNull { usageControlId(device.id, it.value) == selectedControlId }?.key
    val selectedCustom = customControls.entries.firstOrNull { selectedControlId in it.value.values }
    val selectedSlot = selectedCustom?.value?.entries?.firstOrNull { it.value == selectedControlId }?.key
    val deviceTitle = tourBox?.title ?: device.name

    CompositionLocalProvider(
        LocalUsageMaximum provides heatMaximum,
    ) {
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
        UsageHeatLegend(diagramMaximum, config.appearance.usageLabelMode)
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
                        usageCounts = customSlotCounts.takeIf { config.appearance.usageLabelMode != UsageLabelMode.COLOR_ONLY },
                        heatLevels = usageHeatLevels(customCounts, config.appearance.heatSensitivity.exponent, heatMaximum),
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
                        usageCounts = padCounts.takeIf { config.appearance.usageLabelMode != UsageLabelMode.COLOR_ONLY },
                        heatLevels = usageHeatLevels(padCounts, config.appearance.heatSensitivity.exponent, heatMaximum),
                        onSelect = { keyId -> choose(padControls[keyId]) },
                    )
                    tourBox != null -> TourBoxBindingDiagram(
                        model = tourBox,
                        actions = emptyMap(),
                        selected = selectedTourBox,
                        onlyEmpty = false,
                        enabled = true,
                        viewportHeight = viewportHeight,
                        usageCounts = tourBoxCounts.takeIf { config.appearance.usageLabelMode != UsageLabelMode.COLOR_ONLY },
                        heatLevels = usageHeatLevels(tourBoxDisplayCounts, config.appearance.heatSensitivity.exponent, heatMaximum),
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
}

@Composable
private fun UsageHeatLegend(maximum: Long, labelMode: UsageLabelMode) {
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
                            usageHeatFill(scheme.surfaceVariant, usageHeatAccent(), .01f),
                            usageHeatFill(scheme.surfaceVariant, usageHeatAccent(), 1f),
                        ),
                    ),
                ),
        )
        SupportingText("触发多")
        if (labelMode != UsageLabelMode.COLOR_ONLY && maximum > 0L) {
            SupportingText(if (labelMode == UsageLabelMode.COUNT) "最多 $maximum 次" else "最多 100%")
        }
    }
}
