package com.knj.keyweave.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.*
import com.knj.keyweave.presets.SharedPlan
import com.knj.keyweave.presets.isSavedTemplate
import com.knj.keyweave.tourbox.TourBoxDeviceIdentity
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PlanManager(
    state: UiState,
    apps: List<UiApp>,
    selectedDevice: DeviceIdentity?,
    appScope: String?,
    busy: Boolean,
    onBack: () -> Unit,
    onApply: (MappingConfig, MappingConfig, DeviceIdentity?, String?) -> Unit,
) {
    val context = LocalContext.current
    val jobs = rememberCoroutineScope()
    val config = state.config
    val catalog = LocalPresetApps.current
    fun appName(pkg: String?) = pkg?.let { apps.appLabel(it, catalog) } ?: "全局"
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var uri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var imported by remember(uri) { mutableStateOf<SharedPlan?>(null) }
    var exportPath by rememberSaveable { mutableStateOf<String?>(null) }
    val importing = uri != null
    val ready = !busy && !working && state.loadError == null

    fun runFileAction(block: suspend () -> Unit) {
        if (!ready) return
        working = true
        error = null
        message = null
        jobs.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "文件操作失败，请重试。"
            } finally {
                working = false
            }
        }
    }

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { chosen ->
        if (chosen != null) uri = chosen
    }
    LaunchedEffect(uri) {
        val document = uri ?: return@LaunchedEffect
        try {
            imported = withContext(Dispatchers.IO) {
                require(document.scheme == "content") { "请选择本地方案文件。" }
                requireNotNull(context.contentResolver.openInputStream(document)) { "无法读取方案文件。" }
                    .use(SharedPlan::read)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            uri = null
            error = failure.message ?: "无法打开方案文件。"
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(JSON_TYPE)) { destination ->
        val file = exportPath?.let { File(context.cacheDir, it) }
        exportPath = null
        if (destination != null) runFileAction {
            context.saveSharedFile(file, destination)
            message = "方案文件已保存。"
        }
    }
    fun export(plan: SharedPlan, share: Boolean) = runFileAction {
        val file = withContext(Dispatchers.IO) { context.cacheSharedFile(plan.encode { it.label() }) }
        if (share) context.shareFile(file, "分享 KeyWeave 方案")
        else {
            exportPath = file.relativeTo(context.cacheDir).path
            val safeName = plan.name.take(60).replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
            save.launch("KeyWeave-$safeName.json")
        }
    }

    val profiles = config.profiles.filterNot { it.isSavedTemplate && it.id != config.activeProfileId }
    var profileId by rememberSaveable { mutableStateOf(config.activeProfileId) }
    val source = profiles.firstOrNull { it.id == profileId } ?: config.activeProfile
    val groups = remember(source) { source.planGroups() }
    var groupMode by rememberSaveable { mutableStateOf(selectedDevice == null) }
    val whole = groupMode || groups.isEmpty()
    var groupIndex by rememberSaveable(source.id) {
        mutableIntStateOf(groups.indexOfFirst {
            it.deviceId == selectedDevice?.id && it.packageName == appScope
        }.coerceAtLeast(0))
    }
    val group = if (whole) null else groups.getOrNull(groupIndex) ?: groups.first()
    var layoutId by rememberSaveable(source.id, groupIndex) { mutableStateOf(group?.activeId) }
    val selected = group?.plans?.find { it.id == layoutId } ?: group?.active
    val local = remember(source, group, selected) { SharedPlan.from(source, group, selected?.id) }
    val plan = if (importing) imported else local
    var rebinding by rememberSaveable(source.id, groupIndex, whole, selected?.id) { mutableStateOf(false) }
    val applying = importing || rebinding
    val preview = remember(plan, applying, config.shortcutOverrides) {
        if (applying) plan?.resolved(config) else plan?.portable { it.label() }
    }
    val devices = remember(state.devices, config.profiles) {
        val saved = TourBoxDeviceIdentity.genericDevices + config.profiles.flatMap { it.devices }
        (state.devices + saved.map { UiDevice(it, connected = false) })
            .distinctBy { it.identity.id }.filterNot { it.needsConfirmation }
    }
    val deviceNames = remember(devices) {
        buildMap {
            devices.groupBy { it.identity.name }.forEach { (name, matches) ->
                matches.forEachIndexed { index, device ->
                    put(device.identity.id, if (matches.size == 1) name else "$name #${index + 1}")
                }
            }
        }
    }
    var editedBindings by rememberSaveable(uri, source.id, groupIndex, whole, selected?.id, rebinding) {
        mutableStateOf<List<String>?>(null)
    }
    val bindings = editedBindings ?: plan?.defaultBindings().orEmpty()
    var editedName by rememberSaveable(uri, source.id, groupIndex, whole, selected?.id, rebinding) {
        mutableStateOf<String?>(null)
    }
    val name = editedName ?: plan?.name.orEmpty()
    val targets = plan?.devices?.indices?.mapNotNull { index ->
        devices.find { it.identity.id == bindings.getOrNull(index) && plan.accepts(index, it.identity) }?.identity
    }.orEmpty()
    val complete = plan != null && targets.size == plan.devices.size && name.isNotBlank()
    var result by remember(config, plan, targets, name, applying) { mutableStateOf<Result<MappingConfig>?>(null) }
    LaunchedEffect(config, plan, targets, name, applying) {
        if (applying && complete) {
            result = withContext(Dispatchers.Default) {
                runCatching { plan.importInto(config, targets, name) }
            }
        }
    }
    val title = if (plan != null && complete && applying) plan.destinationName(config, targets, name) else null
    val hasContent = preview != null && (preview.ruleCount > 0 || preview.menus.isNotEmpty() || preview.reminders.isNotEmpty())
    WorkbenchBackBar("方案管理与分享", !busy && !working, onBack)
    (state.loadError ?: error)?.let { ErrorMessage(it) }
    message?.let { SupportingText(it) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val libraryWidth = (maxWidth * .3f).coerceIn(304.dp, 384.dp)
        val previewScroll = rememberLazyListState()
        LaunchedEffect(source.id, groupIndex, whole, selected?.id, uri, rebinding) {
            if (wide) previewScroll.scrollToItem(0)
        }
        val applyPlan: @Composable () -> Unit = {
            if (plan != null) {
                val candidate = result?.getOrNull()
                Button(enabled = ready && candidate != null && hasContent, modifier = Modifier.fillMaxWidth(), onClick = {
                    val scope = plan.scopes.firstOrNull()
                    onApply(config, requireNotNull(candidate), scope?.let { targets[it.device] }, scope?.packageName)
                }) { Text(if (importing) "导入并启用" else "保存副本并启用") }
            }
        }
        val controls: @Composable () -> Unit = {
            ManagementPanel {
                if (applying) {
                    TextButton(enabled = ready, onClick = {
                        uri = null
                        rebinding = false
                        error = null
                    }) { Text("返回本地方案") }
                    if (plan == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else {
                        SectionTitle(if (plan.group) "另存为新配置组" else "添加到「${config.activeProfile.name}」")
                        OutlinedTextField(name, { editedName = it }, Modifier.fillMaxWidth(), singleLine = true,
                            enabled = ready, label = { Text(if (plan.group) "配置组名称" else "方案名称") })
                        if (title != null && title != name.trim()) SupportingText("同名，保存为「$title」")
                        plan.devices.forEachIndexed { index, transport ->
                            val choices = devices.filter { plan.accepts(index, it.identity) &&
                                (it.identity.id !in bindings || it.identity.id == bindings.getOrNull(index)) }
                            val assigned = bindings.getOrNull(index)
                            SupportingText("设备 ${index + 1} · ${transport.label()}")
                            if (choices.isEmpty()) SupportingText("请连接并确认同类设备。")
                            else WorkbenchPicker("选择本机设备", choices.map { device ->
                                val transportName = device.identity.transport.label()
                                val label = if (device.identity in TourBoxDeviceIdentity.genericDevices) {
                                    "$transportName · 全部设备通用"
                                } else {
                                    val status = if (device.connected) "已连接" else "离线"
                                    "${deviceNames.getValue(device.identity.id)} · $transportName · $status"
                                }
                                WorkbenchChoice(device.identity.id, label)
                            }, assigned, ready, { id ->
                                editedBindings = plan.devices.indices.map {
                                    if (it == index) id.orEmpty() else bindings.getOrNull(it).orEmpty()
                                }
                            }, icon = null, extraLabel = "清除绑定".takeIf { !assigned.isNullOrEmpty() },
                                onExtra = { editedBindings = bindings.mapIndexed { slot, value -> if (slot == index) "" else value } })
                        }
                        result?.exceptionOrNull()?.let { ErrorMessage(it.message ?: "请检查方案冲突。") }
                        if (!wide) applyPlan()
                    }
                } else {
                    FilledTonalButton(enabled = ready, modifier = Modifier.fillMaxWidth(), onClick = {
                        runFileAction { open.launch(arrayOf(JSON_TYPE, "text/plain", "application/octet-stream")) }
                    }) { Text("从文件导入") }
                    HorizontalDivider()
                    SectionTitle("来源配置组")
                    WorkbenchPicker("配置组", profiles.map { WorkbenchChoice(it.id, it.name) }, source.id,
                        ready, { profileId = requireNotNull(it) }, icon = null)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!whole, { groupMode = false }, { Text("单个方案") }, enabled = ready && groups.isNotEmpty())
                        FilterChip(whole, { groupMode = true }, { Text("整个配置组") }, enabled = ready)
                    }
                    if (group != null) {
                        WorkbenchPicker("设备和应用", groups.mapIndexed { index, item ->
                            val device = source.devices.first { it.id == item.deviceId }
                            WorkbenchChoice(index.toString(), "${deviceNames[device.id] ?: device.name} · ${appName(item.packageName)}")
                        }, groups.indexOf(group).toString(), ready, { groupIndex = requireNotNull(it).toInt() }, icon = null)
                        if (wide) {
                            HorizontalDivider()
                            val colors = MaterialTheme.colorScheme
                            group.plans.forEach { item ->
                                val active = selected?.id == item.id
                                Surface(selected = active, onClick = { layoutId = item.id }, enabled = ready,
                                    shape = MaterialTheme.shapes.medium,
                                    color = if (active) colors.primaryContainer else colors.surfaceContainerLow) {
                                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(item.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                                            color = if (active) colors.onPrimaryContainer else colors.onSurface)
                                        if (group.activeId == item.id) {
                                            Text("当前", color = colors.tertiary, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        } else {
                            WorkbenchPicker("方案", group.plans.map {
                                WorkbenchChoice(it.id, it.name + if (it.id == group.activeId) " · 当前" else "")
                            }, selected?.id, ready, { layoutId = it }, icon = null)
                        }
                        SupportingText("仅导出所选范围的映射和关联菜单。")
                    } else SupportingText("包含全局映射、应用方案、备用布局和自定义菜单。")
                    if (hasContent) {
                        SupportingText("文件省略设备标识和触屏轨迹。")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = ready, onClick = { export(local, false) }) { Text("导出文件") }
                            FilledTonalButton(enabled = ready, onClick = { export(local, true) }) { Text("系统分享") }
                        }
                        TextButton(enabled = ready, onClick = {
                            rebinding = true
                            message = null
                            error = null
                        }) { Text("重新绑定设备并另存") }
                    }
                }
            }
        }
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (wide) {
                Column(Modifier.width(libraryWidth).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    key(applying) {
                        LazyColumn(Modifier.weight(1f)) { item { controls() } }
                    }
                    if (applying) applyPlan()
                }
            }
            LazyColumn(Modifier.weight(1f), state = previewScroll, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!wide) item { controls() }
                if (preview != null) {
                    item {
                        ManagementPanel {
                            SectionTitle(preview.name)
                            if (!hasContent) SupportingText("当前范围暂无可分享的映射。")
                            else SupportingText("${preview.devices.size} 台设备 · ${preview.layouts.size} 套方案 · ${preview.ruleCount} 条映射 · ${preview.menus.size} 个菜单")
                            if (preview.reminders.isNotEmpty()) {
                                Text("需重新录制 ${preview.reminders.size} 个触屏动作", color = MaterialTheme.colorScheme.error)
                            }
                            if (preview.legacyReminders.isNotEmpty()) {
                                SupportingText("旧版文件只记录了部分动作的名称。请核对对应按键，重录前可能触发全局映射。")
                            }
                        }
                    }
                    items(preview.reminders) { SupportingText("待重录 · $it") }
                    preview.scopes.forEach { scope ->
                        scope.layouts.forEachIndexed { index, layout ->
                            item {
                                val status = if (index == scope.active) "" else " · 备用"
                                SectionTitle("设备 ${scope.device + 1} · ${appName(scope.packageName)} · ${layout.name}$status")
                            }
                            items(layout.rules) { rule ->
                                rule.actions.forEachIndexed { index, action ->
                                    val suffix = when (rule.sendMode) {
                                        SendMode.STANDARD -> ""
                                        SendMode.RELEASE -> " · 抬起发送"
                                        SendMode.AB -> if (index == 0) " · 按下 A" else " · 松开 B"
                                        SendMode.ROTATION -> " · 轮换 ${index + 1}"
                                    }
                                    ActionPreview(rule.trigger.label() + suffix, action, rule.enabled, preview.menus)
                                }
                            }
                        }
                    }
                    preview.menus.forEach { menu ->
                        item { SectionTitle("${if (menu.wheel) "工具轮" else "菜单"} · ${menu.name}") }
                        items(menu.items) { entry -> ActionPreview(entry.name, entry.action, entry.enabled, preview.menus) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionPreview(label: String, action: OutputAction?, enabled: Boolean, menus: List<ActionMenu>) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(label + if (enabled) "" else " · 已停用", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                if (action is OutputAction.KeyStroke) {
                    ActionOutput(action, compact = true)
                } else SupportingText(action?.label(menus) ?: "待配置")
            }
        }
        if (action is OutputAction.Macro) SupportingText(action.steps.joinToString(" → ") {
            when (it) {
                is MacroStep.Keys -> it.keys.shortcutLabel()
                is MacroStep.Wait -> "${it.millis} ms"
            }
        })
        HorizontalDivider()
    }
}
