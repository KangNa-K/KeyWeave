package com.knj.keyweave.ui

import com.knj.keyweave.runtime.POCKREF_PACKAGE

import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.knj.keyweave.model.*
import com.knj.keyweave.presets.*
import com.knj.keyweave.runtime.ruleAliases
import com.knj.keyweave.runtime.inheritedKey
import com.knj.keyweave.runtime.needsManualKey
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxDeviceIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

private typealias SavePreset = ((MappingConfig) -> MappingConfig, () -> Unit) -> Unit
private typealias LearnKey = (DeviceIdentity?, (UiLearnedInput) -> Unit) -> Unit

internal fun List<UiApp>.appLabel(pkg: String, catalog: List<PresetApp>): String {
    val software = catalog.find { pkg in it.packages }
    val label = firstOrNull { it.packageName == pkg }?.label ?: software?.name ?: pkg
    return if (software != null && software.packages.size > 1) "$label · ${pkg.channelName()}" else label
}

@Composable
internal fun PresetLibrary(
    host: UiHost, state: UiState, apps: List<UiApp>, scope: String?, selectedDevice: DeviceIdentity?,
    model: TourBoxDiagramModel, catalogError: String?, ready: Boolean,
    onApplied: (DeviceIdentity, String) -> Unit, onLearn: LearnKey, onSave: SavePreset,
    pageStatus: @Composable () -> Unit = { state.loadError?.let { ErrorMessage(it) } },
) {
    val catalog = LocalPresetApps.current
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var sharing by rememberSaveable { mutableStateOf(false) }
    val installed = remember(apps) { apps.associateBy { it.packageName } }
    val config = state.config
    if (sharing) SharedPresets(host, state, apps, scope, onApplied) { sharing = false }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("全部") }
    val categories = remember(catalog) { listOf("全部", "已安装") + catalog.map { it.category }.distinct() }
    val matches = remember(query, filter, catalog, installed, scope) {
        catalog.filter { software ->
            val names = software.aliases + software.name + software.packages.mapNotNull { installed[it]?.label }
            names.any { it.contains(query.trim(), ignoreCase = true) } && when (filter) {
                "全部" -> true
                "已安装" -> software.packages.any { it in installed }
                else -> software.category == filter
            }
        }.sortedWith(compareByDescending<PresetApp> { it.packages.any(installed::containsKey) }
            .thenByDescending { scope in it.packages })
    }
    val libraryScroll = rememberLazyListState()
    val details = rememberSaveableStateHolder()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val libraryWidth = (maxWidth * .29f).coerceIn(280.dp, 360.dp)
        val app = matches.find { it.id == selected } ?: matches.firstOrNull()?.takeIf { wide }
        WorkspaceBackHandler(enabled = !wide && app != null) { selected = null }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (wide || app == null) {
                WorkspacePageHeader(Page.PRESETS)
            }
            pageStatus()
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (wide || app == null) {
                    val size = if (wide) Modifier.width(libraryWidth) else Modifier.weight(1f)
                    ManagementPanel(size.fillMaxHeight(), padding = 12.dp) {
                        OutlinedTextField(query, {
                            query = it
                            libraryScroll.requestScrollToItem(0)
                        }, Modifier.fillMaxWidth(), singleLine = true,
                            leadingIcon = { Icon(Icons.Outlined.Search, null) },
                            placeholder = { Text("搜索软件名称或简称", maxLines = 1) },
                            shape = MaterialTheme.shapes.medium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(categories) { name ->
                                FilterChip(filter == name, {
                                    filter = name
                                    libraryScroll.requestScrollToItem(0)
                                }, { Text(name) })
                            }
                        }
                        LazyColumn(Modifier.weight(1f), state = libraryScroll,
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(matches, key = { it.id }) { software ->
                                val current = config.activeProfile.rules.lastOrNull {
                                    it.enabled && it.packageName in software.packages &&
                                        it.preset?.appId == software.id && (selectedDevice == null || it.deviceId == selectedDevice.id)
                                }?.preset
                                val status = current?.let {
                                    val label = if (it.version < software.version) "可更新" else "使用中"
                                    "$label · ${it.label.substringAfter(" · ")}"
                                }
                                PresetLibraryRow(software, software.packages.firstOrNull(installed::containsKey),
                                    app?.id == software.id, status, ready || state.loadError != null) {
                                    selected = software.id
                                }
                            }
                            item {
                                when {
                                    catalogError != null -> ErrorMessage(catalogError)
                                    catalog.isEmpty() -> LinearProgressIndicator(Modifier.fillMaxWidth())
                                    matches.isEmpty() -> SupportingText("没有匹配的预设")
                                }
                            }
                            item {
                                HorizontalDivider()
                                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("切换应用时提示当前预设", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                    Switch(config.showPresetSwitch, { show ->
                                        onSave({ it.copy(showPresetSwitch = show) }, {})
                                    }, enabled = ready)
                                }
                                FilledTonalButton(onClick = { sharing = true }, enabled = ready,
                                    modifier = Modifier.fillMaxWidth()) { Text("自定义预设与分享") }
                            }
                        }
                    }
                }
                if (app != null) {
                    ManagementPanel(Modifier.weight(1f).fillMaxHeight()) {
                        details.SaveableStateProvider("${config.activeProfileId}:${app.id}:${app.version}:${selectedDevice?.id}:$scope") {
                            PresetDetails(app, state, installed.keys, scope, selectedDevice, model, ready, wide,
                                { selected = null }, onApplied, onLearn, onSave)
                        }
                    }
                } else if (wide) {
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        if (catalog.isNotEmpty()) TextButton(onClick = {
                            query = ""
                            filter = "全部"
                        }) { Text("清除搜索和筛选") }
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetLibraryRow(
    app: PresetApp, pkg: String?, active: Boolean, status: String?, enabled: Boolean, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().semantics { selected = active },
        color = if (active) colors.primaryContainer else colors.surfaceContainer, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIcon(pkg, app.name, Modifier.size(40.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(app.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (active) colors.onPrimaryContainer else colors.onSurface)
                val install = if (pkg == null) "未安装 · 可预览" else "已安装"
                SupportingText("$install · ${app.layouts.size} 套布局")
                if (status != null) Text(status, color = colors.tertiary, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun AppIcon(pkg: String?, label: String, modifier: Modifier = Modifier.size(48.dp)) {
    val context = LocalContext.current
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, pkg) {
        value = pkg?.let { withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(it).toBitmap(128, 128).asImageBitmap() }.getOrNull()
        } }
    }
    Surface(modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
        Box(contentAlignment = Alignment.Center) {
            val icon = image
            if (icon == null) Text(label.take(1), style = MaterialTheme.typography.headlineSmall)
            else Image(icon, null, Modifier.fillMaxSize())
        }
    }
}

private fun String.channelName() = when (substringAfterLast('.')) {
    "googleplay" -> "Google Play"
    "galaxystore" -> "Galaxy Store"
    else -> this
}

@Serializable
private data class LearnedPresetKeys(val device: DeviceIdentity, val inputs: Map<String, InputControl>)

private val learnedPresetSaver = compressedDraftSaver(LearnedPresetKeys.serializer())

@Composable
private fun PresetDetails(
    app: PresetApp, state: UiState, installed: Set<String>, scope: String?, selectedDevice: DeviceIdentity?,
    model: TourBoxDiagramModel, ready: Boolean, wide: Boolean, onBack: () -> Unit, onApplied: (DeviceIdentity, String) -> Unit,
    onLearn: LearnKey, onSave: SavePreset,
) {
    val config = state.config
    var targetChoice by rememberSaveable { mutableStateOf<String?>(null) }
    val target = targetChoice ?: scope?.takeIf { it in app.packages } ?: app.packages.firstOrNull { it in installed }
        ?: app.packages.first()
    val devices = (listOfNotNull(selectedDevice, state.connectedTourBox) + state.devices.filterNot { it.needsConfirmation }
        .map { it.identity } + config.activeProfile.devices + TourBoxDeviceIdentity.genericDevices).distinctBy { it.id }
    var deviceId by rememberSaveable { mutableStateOf((selectedDevice ?: state.connectedTourBox)?.id ?: TourBoxDeviceIdentity.USB_ID) }
    var recorded by rememberSaveable(stateSaver = learnedPresetSaver) { mutableStateOf<LearnedPresetKeys?>(null) }
    val learnedDevice = recorded?.device
    val learned = recorded?.takeIf { it.device.id == deviceId }?.inputs.orEmpty()
    val device = (devices + listOfNotNull(learnedDevice)).find { it.id == deviceId }
    val hid = device == null || device.transport == Transport.HID
    val layouts = app.layouts.filter { it.hid == hid }
    var layoutId by rememberSaveable(hid) { mutableStateOf(layouts.firstOrNull()?.id) }
    val layout = layouts.firstOrNull { it.id == layoutId } ?: layouts.firstOrNull()
    @Composable
    fun DeviceSelector() {
        WorkbenchPicker("设备", (devices + listOfNotNull(learnedDevice)).distinctBy { it.id }.map {
            WorkbenchChoice(it.id, "${it.name} · ${it.transport.label()}")
        } + WorkbenchChoice("", "录入 HID 键盘"), deviceId, ready, { id ->
            if (id != null && id != deviceId) {
                deviceId = id
                recorded = null
            }
        }, icon = null)
    }
    if (layout == null) {
        if (wide) SectionTitle(app.name) else WorkbenchBackBar(app.name, true, onBack)
        DeviceSelector()
        SupportingText("该软件暂无当前设备的推荐布局。")
        return
    }
    val diagram = if (device == selectedDevice) model else TourBoxDiagramModel.detectedFromName(device?.name) ?: model
    var bindings by key(layout.id, hid) { rememberSaveable { mutableStateOf(layout.defaults) } }
    var layer by key(layout.id, hid) { rememberSaveable { mutableStateOf<String?>(null) } }
    val visibleBindings = layout.bindings.filter { hid || it.prefix == layer }
    val slots = visibleBindings.associate { it.control to it.slot }
    var mode by key(target, deviceId, layout.id) { rememberSaveable { mutableStateOf(ApplyMode.FILL) } }
    var editing by remember { mutableStateOf<String?>(null) }
    var rotary by remember { mutableStateOf<TourBoxControl?>(null) }
    var shortcuts by remember { mutableStateOf(false) }
    var linking by remember { mutableStateOf(false) }
    var reviewing by remember { mutableStateOf(false) }
    val wheel = remember(config, layout) { app.wheel(layout, config) }
    val controls = remember(diagram, hid, learned) {
        if (hid) learned else {
            val ids = tourBoxControlsFor(diagram).map { it.id }.toSet()
            TourBoxControl.entries.filter { it.id in ids }.associate { it.name to InputControl.TourBox(it.code, it.rotary) }
        }
    }
    @Composable
    fun LearnButton(slot: String) {
        FilledTonalButton(onClick = {
            onLearn(device) { input ->
                val previous = if (learnedDevice?.id == input.device.id) learned else emptyMap()
                recorded = LearnedPresetKeys(input.device, previous + (slot to input.control))
                deviceId = input.device.id
            }
        }, enabled = ready && state.accessibilityReady) { Text(controls[slot]?.label() ?: "录入按键") }
    }
    val preview = remember(config, layout, target, device, bindings, controls, mode) {
        device?.let { resolvePreset(config, app, layout, target, it, bindings, controls, wheel, mode) }
    }
    val byId = remember(app) { app.actions.associateBy { it.id } }
    val header = if (app.packages.size > 1) "${app.name} · ${target.channelName()}" else app.name
    val scroll = rememberScrollState()
    if (linking) {
        PockRefLinkDialog(state, device, diagram, ready, onLearn, onSave, { linking = false }) { captured ->
            recorded = LearnedPresetKeys(captured, emptyMap())
            deviceId = captured.id
        }
    }
    editing?.let { slot ->
        val rotaryDirection = (controls[slot.substringAfterLast('+')] as? InputControl.TourBox)?.rotary == true
        PresetActionPicker(app, config, wide, { editing = null }, tapOnly = rotaryDirection) { action ->
            bindings = bindings + (slot to action.id)
            editing = null
        }
    }
    rotary?.let { face ->
        val directions = wheelControls.getValue(face)
        val negative = if (face == TourBoxControl.SCROLL_CLICK) directions.last() else directions.first()
        val positive = directions.first { it != negative }
        PairDialog(app, wide, negative, positive, { rotary = null }) { first, second ->
            bindings = bindings + mapOf(slots.getValue(negative.name) to first, slots.getValue(positive.name) to second)
            rotary = null
        }
    }
    if (shortcuts) PersonalShortcuts(app, config, wide, ready, onSave) { shortcuts = false }
    if (reviewing && preview != null && device != null) {
        ReviewPreset(preview, mode, wide, ready, "$header · ${device.name} · ${preview.result.activeProfile.plansFor(device.id, target).active.name}", { reviewing = false }) {
            onSave(preview::apply) {
                reviewing = false
                onApplied(device, target)
            }
        }
    }
    if (wide && (editing != null || rotary != null || shortcuts || (reviewing && preview != null))) return

    if (wide) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(app.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            SupportingText("${app.actions.size} 个快捷键")
            TextButton({ shortcuts = true }, enabled = ready) { Text("个人快捷键") }
        }
    } else WorkbenchBackBar(app.name, true, onBack)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DeviceSelector()
                if (app.packages.size > 1) WorkbenchPicker("应用范围", app.packages.map { pkg ->
                    WorkbenchChoice(pkg, pkg.channelName() + if (pkg in installed) " · 已安装" else " · 未安装")
                }, target, ready, { targetChoice = it })
                if (layouts.size > 1) WorkbenchPicker("布局", layouts.map { WorkbenchChoice(it.id, it.name) },
                    layout.id, ready, { if (it != null) layoutId = it })
                if (!wide) TextButton({ shortcuts = true }, enabled = ready) { Text("个人快捷键") }
                if (app.id == "pockref") {
                    FilledTonalButton({ linking = true }, enabled = ready) {
                        Text("悬浮窗联动 · ${if (config.pockRefLink.enabled) config.pockRefLink.mode.title() else "已关闭"}")
                    }
                }
            }
            if (app.id == "pockref" && !config.pockRefLink.enabled) {
                SupportingText("悬浮窗联动已关闭，S Pen 悬停时不会切换到 PockRef 映射。")
                FilledTonalButton(onClick = {
                    onSave({ latest ->
                        latest.copy(pockRefLink = latest.pockRefLink.copy(enabled = true, mode = PockRefMode.HOVER))
                    }, {})
                }, enabled = ready) { Text("开启 S Pen 悬停联动") }
            }
            SectionTitle(if (hid) "${layout.name} · HID" else "${layout.name} · ${diagram.title}")
            if (!hid) {
                if (layout.prefixes.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(layer == null, { layer = null }, { Text("单键") })
                        layout.prefixes.forEach { prefix ->
                            FilterChip(layer == prefix, { layer = prefix }, {
                                Text("按住 ${TourBoxControl.valueOf(prefix).label()}")
                            })
                        }
                    }
                    SupportingText("先按住组合前缀，再操作其他控件。松开前缀后恢复单键。")
                }
                val labels = slots.mapNotNull { (slot, key) ->
                    val id = bindings.getValue(key)
                    val input = controls[slot] as? InputControl.TourBox ?: return@mapNotNull null
                    val action = if (id == "@wheel") OutputAction.OpenMenu(requireNotNull(wheel).id)
                        else app.stroke(byId.getValue(id), config)
                    val row = RuleRow(Rule(slot, device.id, Trigger(input), target, action))
                    TourBoxControl.valueOf(slot) to requireNotNull(listOf(row).bindingPreview(listOfNotNull(wheel)))
                }.toMap()
                val pressed = if (device.id == state.connectedTourBox?.id) state.pressedTourBoxControls
                    .mapNotNull { it.knownControl() }.toSet() else emptySet()
                CompositionLocalProvider(LocalMenus provides listOfNotNull(wheel)) {
                    TourBoxBindingDiagram(diagram, labels, editing?.let { TourBoxControl.valueOf(it.substringAfterLast('+')) }, false, ready, pressed,
                        onChoose = { control ->
                            if (control.name in layout.prefixes) {
                                layer = control.name.takeUnless { it == layer }
                            } else editing = slots[control.name]
                        }, onChooseRotary = { face ->
                            if (wheelControls.getValue(face).all { it.name in slots }) rotary = face
                        })
                }
            } else {
                SupportingText("逐项录入同一台键盘的实体键。未录入的动作会跳过。")
                layout.prefixes.forEach { prefix ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LearnButton(prefix)
                        Text("组合前缀 · 请用独立按键", Modifier.padding(start = 8.dp))
                    }
                }
            }
            SupportingText(app.hint)
            if (app.support.isNotBlank()) SupportingText(app.support)
            visibleBindings.forEach { binding ->
                val slot = binding.slot
                val id = bindings.getValue(slot)
                val name = byId[id]?.name ?: "工具轮"
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (hid && binding.prefix == null) {
                        LearnButton(binding.control)
                    } else if (hid) {
                        val prefix = controls[binding.prefix]?.label() ?: "组合前缀"
                        val key = controls[binding.control]?.label() ?: binding.control
                        Text("$prefix + $key", Modifier.weight(1f))
                    } else Text(TourBoxControl.valueOf(binding.control).label(), Modifier.weight(1f))
                    TextButton(onClick = { editing = slot }, enabled = ready, modifier = Modifier.weight(1.4f)) {
                        Text(name)
                    }
                    byId[id]?.let { action ->
                        Box(Modifier.weight(1.2f), contentAlignment = Alignment.CenterEnd) {
                            ShortcutKeys(app.stroke(action, config).keys, compact = true)
                        }
                    }
                }
            }
            if (hid && !state.accessibilityReady) SupportingText("请在工作台开启无障碍后再录入。")
            if (wheel != null && "@wheel" in bindings.values) SupportingText("工具轮 · ${wheel.items.joinToString("、") { it.name }}")
            TextButton({ bindings = layout.defaults }, enabled = ready && bindings != layout.defaults) { Text("恢复推荐布局") }
        }
        HorizontalDivider()
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            WorkbenchPicker("应用方式", ApplyMode.entries.map { WorkbenchChoice(it.name, it.label) }, mode.name, ready,
                { if (it != null) mode = ApplyMode.valueOf(it) }, icon = null)
            Button({ reviewing = true }, enabled = ready && preview != null && (!hid || learned.isNotEmpty())) { Text("预览变更") }
        }
    }
}

@Composable
private fun PockRefLinkDialog(
    state: UiState, initialDevice: DeviceIdentity?, diagram: TourBoxDiagramModel, ready: Boolean,
    onLearn: LearnKey, onSave: SavePreset, close: () -> Unit, onCaptured: (DeviceIdentity) -> Unit,
) {
    val config = state.config
    var draft by remember { mutableStateOf(config.pockRefLink) }
    var device by remember { mutableStateOf(initialDevice) }
    var key by remember { mutableStateOf(initialDevice?.let { draft.takeover[it.id] }) }
    val current = device
    val control = key
    val effectiveKey = control ?: current?.let { draft.inheritedKey(it) }
    val conflicts = remember(config.activeProfile, current, effectiveKey) {
        if (current == null || effectiveKey == null) 0 else {
            val ids = current.ruleAliases() + current.id + config.activeProfile.devices.filter {
                current.id in it.ruleAliases()
            }.map { it.id }
            val normalized = effectiveKey.normalized()
            config.activeProfile.rules.count {
                it.enabled && it.deviceId in ids && (it.trigger.control.normalized() == normalized ||
                    it.trigger.prefixControl?.normalized() == normalized)
            }
        }
    }
    KeyWeaveAlertDialog(
        size = DialogSize.Details,
        onDismissRequest = { if (ready) close() },
        title = "PockRef 悬浮窗联动",
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("启用联动", Modifier.weight(1f))
                    Switch(draft.enabled, { draft = draft.copy(enabled = it) }, enabled = ready)
                }
                SupportingText("请安装支持联动的 PockRef，开启 KeyWeave 无障碍服务，并为设备应用 PockRef 预设。")
                if (draft.enabled) {
                    when {
                        config.paused -> ErrorMessage("映射已暂停，请先恢复映射。")
                        !state.accessibilityReady -> ErrorMessage("无障碍服务未连接。")
                        config.activeProfile.rules.none {
                            it.enabled && it.packageName == POCKREF_PACKAGE &&
                                (current == null || it.deviceId == current.id || it.deviceId in current.ruleAliases())
                        } -> ErrorMessage("当前方案缺少此设备的 PockRef 映射，请先应用预设。")
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PockRefMode.entries.forEach { mode ->
                        FilterChip(draft.mode == mode, { draft = draft.copy(mode = mode) },
                            { Text(mode.title()) }, enabled = ready)
                    }
                }
                SupportingText(when (draft.mode) {
                    PockRefMode.HOVER -> "指针悬停在悬浮窗内时使用 PockRef 映射，移出后恢复。"
                    PockRefMode.RECENT -> "根据最近操作的窗口切换映射。"
                    PockRefMode.MANUAL -> "仅在按住临时接管键时使用 PockRef 映射。"
                })
                if (draft.mode == PockRefMode.HOVER) {
                    LinkDelay("进入延时", draft.enterMs, ready) { draft = draft.copy(enterMs = it) }
                    LinkDelay("离开延时", draft.exitMs, ready) { draft = draft.copy(exitMs = it) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("接管时高亮提示", Modifier.weight(1f))
                    Switch(draft.highlight, { draft = draft.copy(highlight = it) }, enabled = ready)
                }
                HorizontalDivider()
                SectionTitle("临时接管键")
                SupportingText(current?.let { "${it.name} · ${it.transport.label()}" } ?: "录入后识别 HID 设备")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (current == null || current.transport == Transport.HID) {
                        FilledTonalButton(onClick = {
                            onLearn(current) { input ->
                                device = input.device
                                key = input.control
                            }
                        }, enabled = ready && state.accessibilityReady) {
                            Text(control?.let { "${it.label()} · 重新录入" } ?: "录入 HID 按键")
                        }
                    } else {
                        val choices = remember(diagram) {
                            val ids = tourBoxControlsFor(diagram).map { it.id }.toSet()
                            TourBoxControl.entries.filter { !it.rotary && it.id in ids }
                                .map { WorkbenchChoice(it.name, it.label()) }
                        }
                        WorkbenchPicker(control?.label() ?: "选择 TourBox 按键", choices,
                            (control as? InputControl.TourBox)?.knownControl()?.name, ready, { name ->
                                if (name != null) key = InputControl.TourBox(TourBoxControl.valueOf(name).code)
                            }, icon = null)
                    }
                    if (control != null) TextButton({ key = null }, enabled = ready) { Text("清除") }
                }
                if ((current == null || current.transport == Transport.HID) && !state.accessibilityReady) {
                    SupportingText("请开启无障碍服务后录入按键。")
                }
                if (conflicts > 0) {
                    ErrorMessage("该键已被 $conflicts 条启用的映射占用，接管时可能影响原映射。")
                }
                if (control == null && effectiveKey != null) {
                    SupportingText("沿用连接方式的接管键 · ${effectiveKey.label()}")
                }
                if (effectiveKey == null && draft.mode == PockRefMode.MANUAL) {
                    SupportingText("当前设备需要设置接管键才能手动接管。")
                } else if (draft.mode != PockRefMode.MANUAL) {
                    SupportingText("按住时临时使用 PockRef 映射，松开后恢复自动切换。")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = ready && !draft.needsManualKey(effectiveKey), onClick = {
                val settings = draft
                onSave({ latest ->
                    val keys = latest.pockRefLink.takeover
                    val updated = when {
                        current == null -> keys
                        control == null -> keys - current.id
                        else -> keys + (current.id to control)
                    }
                    latest.copy(pockRefLink = settings.copy(takeover = updated))
                }, {
                    if (initialDevice == null && current != null && control != null) onCaptured(current)
                    close()
                })
            }) { Text("保存") }
        },
        dismissButton = { TextButton(close, enabled = ready) { Text("取消") } },
    )
}

private fun PockRefMode.title() = when (this) {
    PockRefMode.HOVER -> "悬停"
    PockRefMode.RECENT -> "最近操作"
    PockRefMode.MANUAL -> "手动"
}

@Composable
private fun LinkDelay(label: String, millis: Int, ready: Boolean, onChange: (Int) -> Unit) {
    Text("$label · $millis 毫秒")
    Slider(value = millis.toFloat(), onValueChange = { onChange(kotlin.math.round(it).toInt()) },
        enabled = ready, valueRange = 0f..PockRefLinkSettings.MAX_DELAY_MS.toFloat(),
        steps = PockRefLinkSettings.MAX_DELAY_MS / 50 - 1)
}

@Composable
private fun PresetStep(
    wide: Boolean, close: () -> Unit, title: String, text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit, dismissButton: (@Composable () -> Unit)? = null,
) {
    if (!wide) {
        KeyWeaveAlertDialog(close, title, text, confirmButton, dismissButton, DialogSize.Details)
        return
    }
    WorkspaceBackHandler(onBack = close)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(title)
        Box(Modifier.weight(1f).fillMaxWidth()) { text() }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            dismissButton?.invoke()
            confirmButton()
        }
    }
}

@Composable
private fun PresetActionPicker(
    app: PresetApp, config: MappingConfig, wide: Boolean, close: () -> Unit,
    tapOnly: Boolean = false, select: (AppShortcut) -> Unit,
) {
    if (!wide) {
        AppActionPicker(app, close, tapOnly, select)
        return
    }
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    val actions = remember(app, tapOnly) { app.actions.filter { !tapOnly || it.mode == KeyMode.TAP } }
    val groups = remember(actions) { actions.map { it.category }.distinct() }
    val strokes = remember(actions, config.shortcutOverrides[app.id]) {
        actions.associate { it.id to app.stroke(it, config) }
    }
    val matches = remember(actions, strokes, query, category) {
        val needle = query.trim()
        actions.filter {
            (category == null || category == it.category) && (it.name.contains(needle, true) ||
                it.category.contains(needle, true) || strokes.getValue(it.id).keys.shortcutLabel()
                    .replace(" ", "").contains(needle.replace(" ", ""), true))
        }
    }
    WorkspaceBackHandler(onBack = close)
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true,
            placeholder = { Text("搜索动作、分类或快捷键") }, leadingIcon = { Icon(Icons.Outlined.Search, null) })
        TextButton(close) { Text("取消") }
    }
    if (groups.size > 1) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { FilterChip(category == null, { category = null }, { Text("全部") }) }
            items(groups) { group ->
                FilterChip(category == group, { category = group }, { Text(group) })
            }
        }
    }
    key(query, category) {
        LazyColumn {
            if (matches.isEmpty()) item { SupportingText("没有匹配的动作") }
            items(matches, key = { it.id }) { action ->
                val stroke = strokes.getValue(action.id)
                Surface(onClick = { select(action) }, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(action.name, style = MaterialTheme.typography.titleSmall)
                            SupportingText("${action.category} · ${stroke.mode.label()}")
                        }
                        ShortcutKeys(stroke.keys, compact = true)
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun PairDialog(app: PresetApp, wide: Boolean, negative: TourBoxControl, positive: TourBoxControl,
                       close: () -> Unit, apply: (String, String) -> Unit) {
    var reversed by remember { mutableStateOf(false) }
    val actions = app.actions.associateBy { it.id }
    PresetStep(wide, close, title = "双向动作", text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(reversed, { reversed = it })
                Text("反转方向")
            }
            app.pairs.forEach { pair ->
                val first = if (reversed) pair.positive else pair.negative
                val second = if (reversed) pair.negative else pair.positive
                TextButton({ apply(first, second) }) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(pair.name)
                        SupportingText("${negative.label()} · ${actions.getValue(first).name}")
                        SupportingText("${positive.label()} · ${actions.getValue(second).name}")
                    }
                }
            }
        }
    }, confirmButton = { TextButton(close) { Text("取消") } })
}

@Composable
private fun ReviewPreset(preview: PresetPreview, mode: ApplyMode, wide: Boolean, ready: Boolean, target: String, close: () -> Unit, apply: () -> Unit) {
    val copying = mode == ApplyMode.COPY
    val changes = if (copying) preview.changes.filter { it.after != null } else preview.changes
    val added = changes.count { it.before == null }
    val removed = changes.count { it.after == null }
    val replaced = changes.size - added - removed
    PresetStep(wide, { if (ready) close() }, title = "预览变更 · ${mode.label}", text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(target, style = MaterialTheme.typography.titleSmall)
            val summary = if (copying) "新方案 ${changes.size} 条映射 · 保留原方案"
                else "新增 $added · 替换 $replaced · 移除 $removed"
            SupportingText("$summary · 跳过 ${preview.skipped.size} · 冲突 ${preview.conflicts.size}")
            if (removed > 0 && mode == ApplyMode.REPLACE) {
                Text("下列 $removed 条旧映射将在此设备的当前应用范围内移除。", color = MaterialTheme.colorScheme.error)
            }
            preview.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            preview.conflicts.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
            preview.skipped.forEach { SupportingText("跳过 · $it") }
            changes.forEach { change ->
                val before = change.before?.takeUnless { copying }?.action?.label(preview.original.activeProfile.menus)
                val after = change.after?.action?.label(preview.result.activeProfile.menus)
                val trigger = requireNotNull(change.after ?: change.before).trigger.label()
                val note = change.reason.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
                HorizontalDivider()
                Text("$trigger$note", style = MaterialTheme.typography.titleSmall,
                    color = if (after == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                SupportingText(listOfNotNull(before, after).joinToString(" → "))
            }
        }
    }, confirmButton = {
        Button(apply, enabled = ready && preview.canApply) {
            Text(when (mode) {
                ApplyMode.REPLACE -> "确认替换"
                ApplyMode.COPY -> "新建并应用"
                ApplyMode.FILL -> if (preview.canApply) "应用此预设" else "没有可新增的键位"
            })
        }
    }, dismissButton = { TextButton(close, enabled = ready) { Text("返回") } })
}

@Composable
private fun PersonalShortcuts(
    app: PresetApp, config: MappingConfig, wide: Boolean, ready: Boolean, save: SavePreset, close: () -> Unit,
) {
    var selection by remember { mutableStateOf<AppShortcut?>(null) }
    var picking by remember { mutableStateOf(false) }
    var replacement by remember { mutableStateOf<List<Int>?>(null) }
    val action = selection
    if (action == null) {
        PresetActionPicker(app, config, wide, close) { selection = it }
        return
    }
    val current = app.stroke(action, config).keys
    if (picking) {
        KeyPicker(current, { picking = false }) {
            picking = false
            replacement = it
        }
        if (!wide) return
    }
    val update = remember(config, replacement) { replacement?.let { config.changeShortcut(app, action, it) } }
    PresetStep(wide, { if (ready) close() }, title = "${app.name} · ${action.name}", text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SupportingText("软件默认 · ${action.keys.shortcutLabel()}")
            Text("我的设置 · ${current.shortcutLabel()}")
            if (update == null) {
                TextButton({ picking = true }) { Text("重新录入") }
                TextButton({ replacement = action.keys }, enabled = current != action.keys) { Text("恢复默认") }
            } else {
                Text("改为 ${requireNotNull(replacement).shortcutLabel()}")
                Text("将同步更新 ${update.affected.size} 项")
                update.affected.forEach { SupportingText(it) }
            }
        }
    }, confirmButton = {
        if (update != null) Button({
            save({ latest ->
                check(latest == config) { "配置已更新，请重新确认。" }
                update.result
            }, close)
        }, enabled = ready) { Text("确认更新") }
    }, dismissButton = { TextButton(close, enabled = ready) { Text("取消") } })
}
