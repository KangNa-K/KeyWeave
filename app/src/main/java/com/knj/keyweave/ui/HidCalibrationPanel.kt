@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.knj.keyweave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.knj.keyweave.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal fun HidMode.title() = when (this) {
    HidMode.USB_BUTTONS -> "USB 直读"
    HidMode.AUTO -> "自动"
    HidMode.KEY_CODE -> "键码"
    HidMode.SCAN_CODE -> "扫描码"
}

private fun InputControl.Key.codes() = keyCode.hidLabel() ?: "扫描码 $scanCode · Android 键码 $keyCode"

private fun slotLabel(slot: Int) = PhysicalControl(slot, InputControl.Key(0)).label()

private fun HidSettings.problem(): String? = try {
    validate()
    null
} catch (failure: Exception) {
    failure.message ?: "当前识别模式下存在无效或重复的信号"
}

private enum class DiagnosticSource(val id: String, val title: String) {
    BUTTONS("buttons", "按钮测试"),
    KERNEL("kernel", "内核"),
    BLE("ble", "蓝牙 LE"),
    GYRO("gyro", "陀螺仪检测"),
}

private enum class HidPage(val title: String, val icon: ImageVector) {
    DIAGNOSTICS("诊断", Icons.Outlined.GraphicEq),
    CALIBRATION("校准", Icons.Outlined.Tune),
    MOTION("体感", Icons.Outlined.ScreenRotation),
    RUMBLE("震动反馈", Icons.Outlined.Vibration),
    SLEEP("休眠", Icons.Outlined.Bedtime),
    FIRMWARE("固件", Icons.Outlined.Memory),
}

private enum class Capture { SINGLE, SEQUENCE }

@Composable
internal fun HidDialog(
    host: UiHost, state: UiState, device: DeviceIdentity, connected: Boolean,
    initialGyroMenuId: String? = null, initiallyShowGyro: Boolean = false,
    rumbleAvailable: Boolean = false, rumbleStatus: String? = null,
    dismiss: () -> Unit,
) {
    val original = remember { state.config.hidSettings[device.id] ?: HidSettings() }
    var draft by remember { mutableStateOf(if (initialGyroMenuId == null) original else
        original.copy(gyro = original.gyro.copy(wheelMenuId = initialGyroMenuId))) }
    var migrate by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val diagram = state.config.padDiagram(device)
    val firstSlot = diagram?.keys?.first()?.id ?: 1
    var target by remember(diagram) { mutableIntStateOf(firstSlot) }
    var capture by remember(connected) { mutableStateOf<Capture?>(null) }
    var gyroCapture by remember(connected) { mutableStateOf(false) }
    var q36Busy by remember(connected) { mutableStateOf(false) }
    var q36Status by remember(connected) { mutableStateOf<String?>(null) }
    var source by remember(connected) { mutableStateOf<DiagnosticSource?>(null) }
    var tested by remember(connected) { mutableStateOf(false) }
    var confirmed by remember(connected) { mutableStateOf(false) }
    val direct = draft.mode == HidMode.USB_BUTTONS
    val activeUsb = original.mode == HidMode.USB_BUTTONS
    var report by remember(connected) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val problem = remember(draft) { draft.problem() }
    val editing = !saving && !q36Busy && capture == null && !gyroCapture
    val isQ36K = device.isQ36ProKMode()
    val isJoyCon = device.joyConLayout() != null
    val lastSlot = if (diagram != null && target <= 16) 16 else if (target <= 128) 128 else 176

    fun advance() {
        if (diagram is DeviceDiagram.JoyCon && target in diagram.keysBySlot) {
            val next = diagram.keys.firstOrNull { it.id > target }
            if (next != null) target = next.id else capture = null
        } else if (target < lastSlot) {
            target++
        } else {
            capture = null
        }
    }

    // Permission prompts can pause the activity while the observer is still negotiating access.
    LifecycleStartEffect(host, device, source) {
        val active = source
        var listening = true
        val observer = if (active == null) null else try {
            host.observeHid(device, active.id) { text ->
                scope.launch {
                    if (listening && source == active) {
                        report = text
                        if (active == DiagnosticSource.BUTTONS && text.startsWith("K")) tested = true
                    }
                }
            }
        } catch (failure: Exception) {
            report = failure.message ?: "无法启动诊断"
            source = null
            null
        }
        onStopOrDispose {
            listening = false
            runCatching { observer?.close() }
        }
    }
    LifecycleStartEffect(connected) {
        onStopOrDispose {
            source = null
            capture = null
            report = ""
        }
    }

    LaunchedEffect(capture, target, host) {
        val operation = capture ?: return@LaunchedEffect
        val slot = target
        try {
            val signal = host.learnSignal(device.id)
            ensureActive()
            if (capture != operation || target != slot) return@LaunchedEffect
            val others = draft.bindings.filterNot { it.slot == slot }
            val duplicate = others.firstOrNull { binding ->
                val previous = binding.signal
                if (previous.scanCode > 0 && signal.scanCode > 0) {
                    previous.scanCode == signal.scanCode
                } else {
                    previous.keyCode == signal.keyCode
                }
            }
            val candidate = draft.copy(bindings = (others + PhysicalControl(slot, signal)).sortedBy { it.slot })
            error = if (duplicate != null) "信号重复，已用于${duplicate.label()}" else candidate.problem()
            if (error == null) draft = candidate
            if (error == null && operation == Capture.SEQUENCE) advance() else capture = null
        } catch (cancelled: CancellationException) {
            ensureActive()
            capture = null
        } catch (failure: Exception) {
            ensureActive()
            error = failure.message ?: "录入失败，请重试"
            capture = null
        }
    }

    LaunchedEffect(gyroCapture, host) {
        if (!gyroCapture) return@LaunchedEffect
        try {
            val signal = host.learnSignal(device.id)
            ensureActive()
            if (!isGyroButtonKeyCode(signal.keyCode) || signal.keyCode == 0) {
                error = "无法识别该按键的实体键码，请重试。"
            } else {
                draft = draft.copy(gyro = draft.gyro.copy(wheelButtonCode = signal.keyCode))
                error = null
            }
            gyroCapture = false
        } catch (cancelled: CancellationException) {
            ensureActive()
            gyroCapture = false
        } catch (failure: Exception) {
            ensureActive()
            error = failure.message ?: "按键录入失败，请重试"
            gyroCapture = false
        }
    }

    fun save() {
        if (saving || capture != null || problem != null) return
        source = null
        val settings = draft
        val migrateMappings = migrate
        saving = true
        error = null
        scope.launch {
            try {
                host.updateConfig { latest ->
                    check((latest.hidSettings[device.id] ?: HidSettings()) == original) {
                        "设备设置已更改，请重新打开校准面板。"
                    }
                    latest.withHidSettings(device, settings, migrateMappings)
                }
                dismiss()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "保存失败，请重试"
            } finally {
                saving = false
            }
        }
    }

    fun readQ36Config() {
        if (q36Busy) return
        q36Busy = true
        q36Status = "正在从手柄读取体感配置…"
        scope.launch {
            try {
                val settings = host.readQ36Motion(device) { status -> q36Status = status }
                draft = draft.copy(q36Motion = settings)
                q36Status = "已读取 K 档固件参数"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                q36Status = failure.message ?: "读取 Q36 体感配置失败"
            } finally {
                q36Busy = false
            }
        }
    }

    fun saveQ36Config() {
        if (q36Busy || !draft.q36Motion.configured) {
            q36Status = "请先从手柄读取体感配置"
            return
        }
        q36Busy = true
        q36Status = "正在保存到手柄，并重新读取校验…"
        scope.launch {
            try {
                val verified = host.writeQ36Motion(device, draft.q36Motion) { status -> q36Status = status }
                draft = draft.copy(q36Motion = verified)
                q36Status = "已保存到手柄，并通过回读校验"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                q36Status = failure.message ?: "保存 Q36 体感配置失败"
            } finally {
                q36Busy = false
            }
        }
    }

    val supportsSleep = device.supportsJoyConSleep
    val pages = remember(initiallyShowGyro, isQ36K, isJoyCon, supportsSleep) {
        HidPage.entries.filter { page ->
            when (page) {
                HidPage.DIAGNOSTICS, HidPage.CALIBRATION -> !initiallyShowGyro
                HidPage.FIRMWARE -> isQ36K
                HidPage.RUMBLE -> isJoyCon
                HidPage.SLEEP -> supportsSleep
                else -> true
            }
        }
    }
    var page by remember { mutableStateOf(pages.first()) }
    var showMoreDiagnostics by remember { mutableStateOf(false) }
    val gyro = draft.gyro
    val live = state.hidSignal?.takeIf { connected && it.deviceId == device.id }
    fun updateGyro(value: GyroSettings) {
        draft = draft.copy(gyro = value)
        error = null
    }
    fun toggleSource(option: DiagnosticSource) {
        source = if (source == option) null else option
        report = when (source) {
            null -> ""
            DiagnosticSource.GYRO -> "正在检测，请倾斜手柄…"
            else -> "等待诊断数据…"
        }
    }
    fun chooseSlot(slot: Int) {
        target = slot
        error = null
    }

    Dialog(onDismissRequest = { if (!saving) dismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        JoyConDialogInput()
        Surface(
            Modifier.dialogSize(DialogSize.Settings),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            BoxWithConstraints {
                val wide = maxWidth >= 700.dp
                val inset = if (wide) 24.dp else 16.dp
                // In landscape the IME can leave less height than the tabs and action bar alone.
                val inlineActions = WindowInsets.isImeVisible && maxHeight < 220.dp
                val actions: @Composable () -> Unit = {
                    TextButton(enabled = !saving, onClick = dismiss) { Text("取消") }
                    Button(enabled = editing && problem == null && (!direct || activeUsb || confirmed) && (draft != original || migrate), onClick = ::save) {
                        Text(if (saving) "保存中…" else "保存")
                    }
                }
                DialogBodyWithActions(inlineActions, actions = {
                    if (inlineActions) {
                        Row(Modifier.padding(end = inset), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            actions()
                        }
                    } else {
                        HorizontalDivider()
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = inset, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f)) {
                                val message = error ?: problem
                                when {
                                    gyroCapture -> TextButton(onClick = { gyroCapture = false }) { Text("停止录入") }
                                    message != null -> Text(message, color = MaterialTheme.colorScheme.error, maxLines = 3)
                                    direct && !activeUsb && !confirmed -> SupportingText("请在诊断页验证 USB 按钮")
                                    wide && !initiallyShowGyro -> SupportingText("${draft.mode.title()} · 已校准 ${draft.bindings.size} 项")
                                }
                            }
                            actions()
                        }
                    }
                }) {
                    if (!inlineActions) Row(
                        Modifier.fillMaxWidth().padding(horizontal = inset, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(device.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = if (wide) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
                        if (wide && device.vendorId != 0) SupportingText("VID ${device.vendorId} · PID ${device.productId}")
                    }
                    if (!inlineActions) PrimaryTabRow(selectedTabIndex = pages.indexOf(page), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        pages.forEach { item ->
                            Tab(
                                selected = item == page,
                                enabled = editing && !(direct && item == HidPage.CALIBRATION),
                                onClick = {
                                    if (page != item) {
                                        source = null
                                        report = ""
                                        error = null
                                        page = item
                                    }
                                },
                                selectedContentColor = MaterialTheme.colorScheme.primary,
                                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ) {
                                Row(
                                    Modifier.heightIn(min = 48.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (wide) Icon(item.icon, null, Modifier.size(20.dp))
                                    Text(item.title, style = MaterialTheme.typography.titleSmall)
                                }
                            }
                        }
                    }
                    val scroll = key(page) { rememberScrollState() }
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)
                            .padding(horizontal = inset, vertical = if (inlineActions) 4.dp else 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (!connected) Text("设备已断开，重新连接后可继续录入。", color = MaterialTheme.colorScheme.error)
                        when (page) {
                            HidPage.DIAGNOSTICS -> {
                                if (connected && device.isFirstGenerationJoyCon) {
                                    JoyConBatteryDiagnostics(host, device, state.keyboardReady)
                                }
                                HidColumns(wide, first = {
                                    SectionTitle("实时输入")
                                    LiveSignal(device, draft, live)
                                    if (diagram is DeviceDiagram.JoyCon && connected) {
                                        state.hidReaderStatus[device.id]?.let { SupportingText(it) }
                                    }
                                    if (device.isMicro) {
                                        SupportingText(if (device.microKeyboard) "K 档仅提供键盘输出，切到 D 档并重连可读取手柄键位。"
                                            else state.hidReaderStatus[device.id] ?: "请启用自动模式、无障碍及 Shizuku")
                                    }
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        DiagnosticChip(DiagnosticSource.BUTTONS, source, connected && editing && !activeUsb, ::toggleSource)
                                        TextButton(enabled = editing, onClick = {
                                            showMoreDiagnostics = !showMoreDiagnostics
                                            if (!showMoreDiagnostics &&
                                                (source == DiagnosticSource.KERNEL || source == DiagnosticSource.BLE)) {
                                                source = null
                                                report = ""
                                            }
                                        }) {
                                            Text("更多诊断")
                                            Icon(if (showMoreDiagnostics) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                                contentDescription = if (showMoreDiagnostics) "收起" else "展开")
                                        }
                                    }
                                    if (showMoreDiagnostics) {
                                        if (!wide && device.vendorId != 0) SupportingText("VID ${device.vendorId} · PID ${device.productId}")
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            DiagnosticChip(DiagnosticSource.KERNEL, source, connected && editing, ::toggleSource)
                                            DiagnosticChip(DiagnosticSource.BLE, source, connected && editing, ::toggleSource)
                                        }
                                    }
                                    if (activeUsb) {
                                        val ready = state.accessibilityReady && !state.config.paused
                                        SupportingText(if (ready) state.usbButtonStatus[device.id] ?: "等待 USB 连接"
                                            else "请开启无障碍服务并恢复映射后连接 USB")
                                        OutlinedButton(enabled = connected && editing && ready,
                                            onClick = { host.reconnectUsb(device.id) }) { Text("重新连接并授权 USB") }
                                    }
                                    if (report.isNotBlank()) SupportingText(report)
                                }) {
                                    SectionTitle("信号识别方式")
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        HidMode.entries.forEach { mode ->
                                            FilterChip(
                                                selected = draft.mode == mode, enabled = editing,
                                                onClick = { draft = draft.copy(mode = mode); error = null },
                                                label = { Text(mode.title()) },
                                            )
                                        }
                                    }
                                    SupportingText(when (draft.mode) {
                                        HidMode.AUTO -> "优先使用校准结果。连接 Shizuku 后可录入拨盘和滚轮，滚动仍会传给前台应用。"
                                        HidMode.SCAN_CODE -> "扫描码可能随板载快捷键改变。切回自动模式可使用校准结果。"
                                        HidMode.KEY_CODE -> "按 Android 键码识别。切回自动模式可使用校准结果。"
                                        HidMode.USB_BUTTONS -> "直读仅使用 USB 按钮编号。切回自动模式可校准按键和旋钮。"
                                    })
                                    if (direct && !activeUsb) {
                                        SupportingText("点击「按钮测试」，修改板载快捷键前后各按一次，确认 K 编号稳定且无原键输出。")
                                        val canConfirm = tested && editing
                                        Row(
                                            Modifier.fillMaxWidth().toggleable(confirmed, enabled = canConfirm, role = Role.Checkbox) {
                                                confirmed = it
                                            },
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Checkbox(confirmed, onCheckedChange = null, enabled = canConfirm)
                                            Text("已验证编号稳定，且没有原键输出")
                                        }
                                    }
                                    if (isQ36K && !direct) {
                                        HorizontalDivider(Modifier.padding(top = 4.dp))
                                        Q36Takeover(draft.q36InputEnabled, editing) { draft = draft.copy(q36InputEnabled = it) }
                                    }
                                }
                            }
                            HidPage.CALIBRATION -> {
                                if (draft.mode != HidMode.AUTO) SupportingText("切换到自动模式后，校准的 K 键和旋钮映射才会生效。")
                                val recordingControls: @Composable ColumnScope.() -> Unit = {
                                    val name = if (diagram != null && target in diagram.keysBySlot) {
                                        "${diagram.displayKey(target, diagram.rotation()).title} · K$target"
                                    } else slotLabel(target)
                                    SectionTitle(if (capture == null) "当前 · $name" else "请操作 $name")
                                    val current = draft.bindings.find { it.slot == target }
                                    SupportingText(current?.signal?.codes() ?: "尚未校准")
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (capture == null) {
                                            FilledTonalButton(enabled = connected && editing, onClick = {
                                                error = null
                                                capture = Capture.SINGLE
                                            }) { Text("单项录入") }
                                            OutlinedButton(enabled = connected && editing, onClick = {
                                                error = null
                                                capture = Capture.SEQUENCE
                                            }) { Text("从此逐项录入") }
                                            if (current != null) TextButton(enabled = editing, onClick = {
                                                draft = draft.copy(bindings = draft.bindings - current)
                                                error = null
                                            }) { Text("清除本项") }
                                        } else {
                                            TextButton(onClick = { capture = null }) { Text("停止录入") }
                                            if (capture == Capture.SEQUENCE) TextButton(onClick = { advance() }) { Text("跳过") }
                                        }
                                    }
                                }
                                HidColumns(wide, first = {
                                    LiveSignal(device, draft, live)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(target <= 128, { chooseSlot(firstSlot) }, enabled = editing, label = { Text("按键") })
                                        FilterChip(target > 128, { chooseSlot(129) }, enabled = editing, label = { Text("旋钮") })
                                        if (diagram != null && target <= 128) PadRotationButton(diagram)
                                    }
                                    if (!wide) recordingControls()
                                    if (diagram != null && target <= 128) {
                                        val rotation = diagram.rotation()
                                        PadDeviceDiagram(
                                            diagram, target, draft.bindings.map { it.slot }.toSet(),
                                            setOfNotNull(live?.takeIf { it.down }?.slot(device, draft)),
                                            onSelect = ::chooseSlot, enabled = editing,
                                            modifier = Modifier.align(Alignment.CenterHorizontally)
                                                .widthIn(max = (if (wide) 248.dp else 192.dp) * rotation.ratio(diagram.viewport())),
                                            rotation = rotation,
                                        )
                                    }
                                }) {
                                    if (wide) recordingControls()
                                    SlotPicker(target, draft.bindings, live?.takeIf { it.down }?.slot(device, draft), editing, ::chooseSlot)
                                    Row(
                                        Modifier.fillMaxWidth().toggleable(migrate, enabled = editing, role = Role.Checkbox) { migrate = it },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(migrate, onCheckedChange = null, enabled = editing)
                                        Text("同时迁移此设备已保存的映射", Modifier.padding(8.dp))
                                    }
                                }
                            }
                            HidPage.MOTION -> {
                                MotionSettings(
                                    device, gyro, isQ36K, draft.q36Motion, state.config.activeProfile.menus,
                                    detecting = source == DiagnosticSource.GYRO,
                                    status = report.ifBlank { state.gyroStatus[device.id].orEmpty() },
                                    wide = wide, connected = connected, editing = editing,
                                    onDetect = { toggleSource(DiagnosticSource.GYRO) },
                                    onCapture = { gyroCapture = true },
                                    onChange = ::updateGyro,
                                )
                                if (initiallyShowGyro && isQ36K && !direct) {
                                    Q36Takeover(draft.q36InputEnabled, editing) { draft = draft.copy(q36InputEnabled = it) }
                                }
                            }
                            HidPage.RUMBLE -> {
                                if (connected && rumbleAvailable && draft.joyConRumble.enabled) {
                                    LifecycleStartEffect(host, device) {
                                        onStopOrDispose { host.cancelJoyConRumbleTest(device) }
                                    }
                                }
                                JoyConRumblePanel(
                                    settings = draft.joyConRumble,
                                    connected = connected,
                                    available = rumbleAvailable,
                                    status = rumbleStatus,
                                    editing = editing,
                                    onChange = { settings ->
                                        draft = draft.copy(joyConRumble = settings)
                                        error = null
                                    },
                                    onTest = { repeat -> host.testJoyConRumble(device, draft.joyConRumble, repeat) },
                                )
                            }
                            HidPage.SLEEP -> {
                                val directBle = device.isJoyCon2Ble
                                val status = when {
                                    !connected -> "手柄未连接"
                                    original.joyConSleep != draft.joyConSleep -> "保存后应用休眠设置"
                                    !draft.joyConSleep.enabled -> null
                                    !directBle && state.config.paused -> "映射已暂停，恢复后重新计时"
                                    !directBle && !state.accessibilityReady -> "请启用 KeyWeave 无障碍服务"
                                    !directBle && !state.keyboardReady -> state.keyboardStatus ?: "请连接 Shizuku"
                                    !directBle && draft.mode == HidMode.USB_BUTTONS -> "请切换到蓝牙手柄输入模式"
                                    else -> state.joyConSleepStatus[device.id] ?: "正在检测 Joy-Con 蓝牙连接"
                                }
                                JoyConSleepPanel(draft.joyConSleep, status, editing) { settings ->
                                    draft = draft.copy(joyConSleep = settings)
                                    error = null
                                }
                            }
                            HidPage.FIRMWARE -> FirmwareSettings(
                                draft.q36Motion, q36Status, connected && editing, ::readQ36Config, ::saveQ36Config,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JoyConBatteryDiagnostics(host: UiHost, device: DeviceIdentity, bridgeReady: Boolean) {
    SectionTitle("电池诊断")
    if (!bridgeReady) {
        SupportingText("连接 Shizuku 后可读取手柄电压和档位")
        return
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var sample by remember(host, device) { mutableStateOf<JoyConBatterySample?>(null) }
    var reading by remember(host, device) { mutableStateOf(true) }
    var refresh by remember(host, device) { mutableIntStateOf(0) }
    var continuousSampling by remember(host, device) { mutableStateOf(false) }
    LaunchedEffect(host, device, lifecycle, refresh) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            reading = true
            try {
                sample = host.readJoyConBatterySample(device)
            } finally {
                reading = false
            }
        }
    }
    LaunchedEffect(host, device, lifecycle, continuousSampling) {
        if (!continuousSampling) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                delay(60_000L)
                if (!reading) refresh++
            }
        }
    }
    val battery = sample
    if (battery != null) {
        val level = battery.level?.let { "${it.label()}（${it.ordinal}/4）" } ?: "未知"
        val voltage = battery.voltageMillivolts?.let { "约 $it mV" } ?: "暂不可读"
        val charging = if (battery.charging) "充电中" else "未充电"
        SupportingText("原始档位 · $level · $charging")
        SupportingText("电池电压 · $voltage")
    } else {
        SupportingText(if (reading) "正在读取电池数据…" else "暂未读取到电池数据")
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { refresh++ }, enabled = !reading) { Text("刷新电池数据") }
        FilterChip(
            selected = continuousSampling,
            onClick = { continuousSampling = !continuousSampling },
            label = { Text("连续采样（每分钟）") },
        )
    }
}

private fun UiHidSignal.slot(device: DeviceIdentity, settings: HidSettings): Int? {
    key.keyCode.hidSlot()?.let { return it }
    val auto = settings.copy(mode = HidMode.AUTO)
    val control = device.resolveHidKey(auto, key)
    return control?.keyCode?.hidSlot()
        ?: device.padControls(auto).entries.firstOrNull { it.value.keyCode == control?.keyCode }?.key
}

@Composable
private fun DiagnosticChip(
    option: DiagnosticSource,
    active: DiagnosticSource?,
    enabled: Boolean,
    onToggle: (DiagnosticSource) -> Unit,
) {
    FilterChip(
        selected = active == option,
        enabled = enabled,
        onClick = { onToggle(option) },
        label = { Text(if (active == option) "停止${option.title}" else option.title) },
    )
}

@Composable
private fun LiveSignal(device: DeviceIdentity, settings: HidSettings, live: UiHidSignal?) {
    val status = when {
        live == null -> "等待按键或旋钮信号"
        live.key.isRotation -> "转动"
        !live.down -> "松开"
        live.repeat -> "重复"
        else -> "按下"
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (live?.down == true) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(listOfNotNull(live?.slot(device, settings)?.let(::slotLabel), status).joinToString(" · "))
            if (live != null) Text(live.key.codes(), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Q36Takeover(enabled: Boolean, editing: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(enabled, enabled = editing, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("接管 Q36 按键", Modifier.weight(1f))
        Switch(enabled, onCheckedChange = null, enabled = editing)
    }
    SupportingText("读取 L3 和原始按键。未映射按键的板载键鼠功能和宏需在 KeyWeave 中配置。")
}

@Composable
private fun HidColumns(
    wide: Boolean,
    first: @Composable ColumnScope.() -> Unit,
    second: @Composable ColumnScope.() -> Unit,
) {
    if (wide) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), content = first)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), content = second)
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            first()
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            second()
        }
    }
}

@Composable
private fun MotionSettings(
    device: DeviceIdentity, gyro: GyroSettings, isQ36K: Boolean, firmware: Q36MotionSettings, menus: List<ActionMenu>,
    detecting: Boolean, status: String, wide: Boolean, connected: Boolean, editing: Boolean,
    onDetect: () -> Unit, onCapture: () -> Unit, onChange: (GyroSettings) -> Unit,
) {
    HidColumns(wide, first = {
        SectionTitle(if (isQ36K) "Q36 体感控制" else "陀螺仪控制")
        if (isQ36K) {
            SupportingText("保持 K 档，倾斜手柄检测实际体感输入。")
            SupportingText(if (firmware.configured) "已读取固件参数 · ${firmware.mappingTargetLabel()}"
                else "可在固件页读取 K 档参数。")
        } else {
            Row(
                Modifier.fillMaxWidth().toggleable(gyro.enabled, enabled = connected && editing, role = Role.Switch) {
                    onChange(gyro.copy(enabled = it))
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("启用陀螺仪控制", Modifier.weight(1f))
                Switch(gyro.enabled, onCheckedChange = null, enabled = connected && editing)
            }
        }
        SupportingText(status.ifBlank { if (isQ36K) "尚未确认倾斜产生的运动事件" else "尚未检测手柄运动数据" })
        OutlinedButton(enabled = connected && editing, onClick = onDetect) {
            Text(if (isQ36K) {
                if (detecting) "停止体感检测" else "检测体感输入"
            } else {
                if (detecting) "停止陀螺仪检测" else "检测陀螺仪"
            })
        }
        SupportingText("先单独倾斜，再操作摇杆和按键，确认运动数值会随倾斜变化。")
        HorizontalDivider()
        Text("灵敏度 ${String.format("%.2f", gyro.sensitivity)}", style = MaterialTheme.typography.labelLarge)
        Slider(gyro.sensitivity, { onChange(gyro.copy(sensitivity = it)) }, enabled = editing,
            valueRange = .25f..3f, steps = 10)
        Text("死区 ${String.format("%.2f", gyro.deadZoneRadiansPerSecond)}${if (isQ36K) "" else " rad/s"}",
            style = MaterialTheme.typography.labelLarge)
        Slider(gyro.deadZoneRadiansPerSecond, { onChange(gyro.copy(deadZoneRadiansPerSecond = it)) },
            enabled = editing, valueRange = .02f..1f, steps = 18)
        HorizontalDivider()
        SectionTitle("握持方向")
        val isJoyCon = device.joyConLayout() != null
        val grip = gyro.gripCalibration.withDeviceDefault(device)
        val grips = if (isJoyCon) {
            linkedMapOf(3 to "竖直", 0 to "顺时针横握", 1 to "倒置", 2 to "逆时针横握")
        } else {
            linkedMapOf(0 to "横向", 1 to "顺时针竖直", 2 to "倒置", 3 to "逆时针竖直")
        }
        val gripLabel = when {
            !isJoyCon -> gyro.gripCalibration.label
            !gyro.gripCalibration.calibrated -> "默认竖直"
            else -> grips.getValue(grip.rotationQuarterTurns)
        }
        SupportingText(if (isJoyCon) "Joy-Con 默认按竖直握持识别倾斜方向。可按实际握持调整，设置按设备保存。"
            else "选择常用握持方向。工具轮的上方始终对应屏幕上方，设置按设备保存。未校准时沿用设备图方向。")
        Text("当前握持：$gripLabel", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            grips.forEach { (rotation, label) ->
                FilterChip(
                    selected = grip.rotationQuarterTurns == rotation,
                    enabled = connected && editing,
                    onClick = {
                        onChange(gyro.copy(
                            gripCalibration = gyro.gripCalibration.copy(
                                calibrated = true,
                                rotationQuarterTurns = rotation,
                            ),
                        ))
                    },
                    label = { Text(label) },
                )
            }
        }
        SupportingText("请先选择与当前握持一致的方向。加速度计可用时，工具轮会同时用重力方向修正陀螺仪漂移。")
    }) {
        SectionTitle("工具轮")
        SupportingText("按住并倾斜手柄选择，松开执行。回到中立位置会清除候选，松开可取消。")
        val wheels = menus.filter { it.enabled && it.wheel }
        if (wheels.isEmpty()) SupportingText("请先在菜单管理中创建并启用环形工具轮。")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            wheels.forEach { menu ->
                FilterChip(gyro.wheelMenuId == menu.id, enabled = editing,
                    onClick = { onChange(gyro.copy(wheelMenuId = menu.id)) }, label = { Text(menu.name) })
            }
        }
        if (isQ36K) SupportingText("已绑定到所选工具轮的按键会自动识别。")
        var showManualWheelKey by remember { mutableStateOf(gyro.wheelButtonCode != 0) }
        if (isQ36K && !showManualWheelKey) {
            TextButton(enabled = editing, onClick = { showManualWheelKey = true }) { Text("手动指定按住键") }
        } else {
            GyroKeyCodeField("工具轮按住键码", gyro.wheelButtonCode, connected && editing, onCapture,
                maxCode = 0x22ff) {
                    onChange(gyro.copy(wheelButtonCode = it))
            }
        }
    }
}

@Composable
private fun JoyConSleepPanel(
    settings: JoyConSleepSettings,
    status: String?,
    editing: Boolean,
    onChange: (JoyConSleepSettings) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().toggleable(settings.enabled, enabled = editing, role = Role.Switch) {
            onChange(settings.copy(enabled = it))
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("自动休眠", Modifier.weight(1f))
        Switch(settings.enabled, onCheckedChange = null, enabled = editing)
    }
    if (settings.enabled) {
        Text("闲置多久后休眠", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JoyConSleepSettings.durations.forEach { duration ->
                FilterChip(
                    selected = settings.idleMinutes == duration,
                    onClick = { onChange(settings.copy(idleMinutes = duration)) },
                    label = { Text("$duration 分钟") },
                    enabled = editing,
                )
            }
        }
    }
    SupportingText("这只手柄闲置达到设定时间后会自动休眠。按下手柄按键可尝试重新连接。")
    if (status != null) SupportingText(status)
}

@Composable
private fun JoyConRumblePanel(
    settings: JoyConRumbleSettings,
    connected: Boolean,
    available: Boolean,
    status: String?,
    editing: Boolean,
    onChange: (JoyConRumbleSettings) -> Unit,
    onTest: (repeat: Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("震动反馈")
        Row(
            Modifier.fillMaxWidth().toggleable(settings.enabled, enabled = editing, role = Role.Switch) { enabled ->
                onChange(settings.copy(enabled = enabled))
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("启用震动反馈", Modifier.weight(1f))
            Switch(settings.enabled, onCheckedChange = null, enabled = editing)
        }
        SupportingText("映射成功输出时震动。每只手柄单独保存设置。")

        Text("震动模式", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(JoyConRumbleMode.CRISP to "清脆刻度", JoyConRumbleMode.CUSTOM to "自定义").forEach { (mode, label) ->
                FilterChip(
                    selected = settings.mode == mode,
                    enabled = editing,
                    onClick = { onChange(settings.copy(mode = mode)) },
                    label = { Text(label) },
                )
            }
        }

        Text("震动强度", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                JoyConRumbleIntensity.LIGHT to "轻柔",
                JoyConRumbleIntensity.MEDIUM to "适中",
                JoyConRumbleIntensity.STRONG to "强烈",
            ).forEach { (intensity, label) ->
                FilterChip(
                    selected = settings.intensity == intensity,
                    enabled = editing,
                    onClick = { onChange(settings.copy(intensity = intensity)) },
                    label = { Text(label) },
                )
            }
        }

        if (settings.mode == JoyConRumbleMode.CUSTOM) {
            Text("震动时长 " + settings.durationMs + " ms", style = MaterialTheme.typography.labelLarge)
            Slider(
                value = settings.durationMs.toFloat(),
                onValueChange = { duration -> onChange(settings.copy(durationMs = duration.roundToInt())) },
                enabled = editing,
                valueRange = JoyConRumbleSettings.MIN_DURATION_MS.toFloat()..JoyConRumbleSettings.MAX_DURATION_MS.toFloat(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SupportingText(JoyConRumbleSettings.MIN_DURATION_MS.toString() + " ms")
                SupportingText(JoyConRumbleSettings.MAX_DURATION_MS.toString() + " ms")
            }
        }

        val canTest = settings.enabled && connected && available && editing
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(enabled = canTest, onClick = { onTest(false) }) { Text("测试单击") }
            FilledTonalButton(enabled = canTest, onClick = { onTest(true) }) { Text("测试连发") }
        }
        val statusMessage = when {
            !connected -> "手柄未连接 · 无法测试震动"
            !status.isNullOrBlank() -> status
            available -> "已连接 · 震动可用"
            else -> "已连接 · 震动不可用"
        }
        Text(
            text = statusMessage,
            color = if (connected && available) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.error
            },
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun FirmwareSettings(
    settings: Q36MotionSettings, status: String?, editing: Boolean,
    onRead: () -> Unit, onWrite: () -> Unit,
) {
    SectionTitle("Q36 Pro K 档固件配置")
    SupportingText("读取手柄的板载参数。体感输入可在体感页检测，底部「保存」会将参数备份到 KeyWeave。")
    if (settings.configured) {
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (settings.manufacturerName.isNotEmpty() || settings.firmwareRevision.isNotEmpty()) {
                    SupportingText(listOf(settings.manufacturerName, settings.firmwareRevision).filter { it.isNotEmpty() }.joinToString(" · "))
                }
                Text("${settings.mappingTargetLabel()} · ${settings.openWayLabel()} · ${settings.gyroDirectionLabel()}")
                SupportingText("${settings.sensorAxisLabel()} · 灵敏度 ${settings.sensitivity} · 比例 ${settings.ratio}/${settings.ratio} · 死区 ${settings.deadZone}")
                SupportingText("水平翻转 ${if (settings.horizontalFlip) "开启" else "关闭"} · 垂直翻转 ${if (settings.verticalFlip) "开启" else "关闭"}")
            }
        }
    } else {
        SupportingText("尚未读取 Q36 固件体感参数")
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = editing, onClick = onRead) { Text("从手柄读取") }
        FilledTonalButton(enabled = editing && settings.configured, onClick = onWrite) { Text("保存到手柄") }
    }
    status?.let { SupportingText(it) }
    SupportingText("保存到手柄后会自动回读校验。")
}

private fun Q36MotionSettings.mappingTargetLabel() = when {
    leftJoystick && rightJoystick -> "左右摇杆"
    leftJoystick -> "左摇杆"
    rightJoystick -> "右摇杆"
    else -> "目标键 0x${mappingTarget.toString(16).padStart(2, '0').uppercase()}"
}

private fun Q36MotionSettings.openWayLabel() = when (openWay) {
    0 -> "固件持续上报"
    else -> "按键开启"
}

private fun Q36MotionSettings.gyroDirectionLabel() = when (gyroDirection) {
    0 -> "正向"
    else -> "反向"
}

private fun Q36MotionSettings.sensorAxisLabel() = when (sensorAxis) {
    0 -> "Y 轴"
    else -> "Z 轴"
}

@Composable
private fun GyroKeyCodeField(
    label: String,
    keyCode: Int,
    enabled: Boolean,
    onCapture: () -> Unit,
    maxCode: Int = 1024,
    onChange: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            keyCode.toString(),
            { text -> text.toIntOrNull()?.takeIf { it in 0..maxCode && isGyroButtonKeyCode(it) }?.let(onChange) },
            modifier = Modifier.weight(1f), enabled = enabled, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
        OutlinedButton(enabled = enabled, onClick = onCapture) { Text("按键录入") }
    }
}

@Composable
private fun SlotPicker(
    target: Int, bindings: List<PhysicalControl>, pressedSlot: Int?, enabled: Boolean, select: (Int) -> Unit,
) {
    val buttons = target <= 128
    val start = if (buttons) 1 else 129
    val size = if (buttons) 8 else 3
    val page = (target - start) / size
    val first = start + page * size
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(enabled = enabled && page > 0, onClick = { select(first - size) }) { Text("上一组") }
        Text(if (buttons) "按键 $first–${first + size - 1}" else "旋钮 ${page + 1}")
        TextButton(enabled = enabled && page < 15, onClick = { select(first + size) }) { Text("下一组") }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (slot in first until first + size) {
            val binding = bindings.find { it.slot == slot }
            val active = slot == pressedSlot
            FilterChip(
                selected = target == slot, enabled = enabled, onClick = { select(slot) },
                label = {
                    val name = if (buttons) slot.toString() else slotLabel(slot)
                    Text(when {
                        active -> "$name · 按下"
                        binding != null -> "$name ✓"
                        else -> name
                    })
                },
            )
        }
    }
}
