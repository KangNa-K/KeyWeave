@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.knj.keyweave.ui

import com.knj.keyweave.model.allRules
import com.knj.keyweave.model.PendingRule
import com.knj.keyweave.model.HidDiagram
import com.knj.keyweave.model.pendingTasks

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.Json
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.CustomDeviceMotion
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.padControls
import com.knj.keyweave.model.GestureSettings
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.MappingPlan
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.PlanBarPosition
import com.knj.keyweave.model.PlanBarSettings
import com.knj.keyweave.model.PlanBarSize
import com.knj.keyweave.model.ActionFeedbackSettings
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.isMicro
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxHapticSetting
import com.knj.keyweave.tourbox.TourBoxHapticSpeed
import com.knj.keyweave.tourbox.TourBoxHapticStrength
import com.knj.keyweave.tourbox.TourBoxWheel
import kotlin.math.roundToInt

@Composable
internal fun DevicesPage(
    capturing: Boolean,
    captureDeviceId: String?,
    state: UiState,
    profile: Profile?,
    tourBoxModel: TourBoxDiagramModel,
    onTourBoxModelPicker: () -> Unit,
    ready: Boolean,
    onAccess: (UiAccess) -> Unit,
    onDeviceAction: (UiDeviceAction, String?) -> Unit,
    onLearn: (DeviceIdentity, Boolean) -> Unit,
    customDevices: List<CustomDeviceTemplate> = emptyList(),
    onCreateCustomDevice: () -> Unit = {},
    onEditCustomDevice: (CustomDeviceTemplate) -> Unit = {},
    onCustomMotionEnabled: (Boolean) -> Unit = {},
    onHidDiagram: (DeviceIdentity, HidDiagram?) -> Unit = { _, _ -> },
    onToggleDeviceDiagram: (DeviceDiagram, DeviceIdentity?) -> Unit = { _, _ -> },
    quickStart: @Composable () -> Unit,
    onConfigureTourBox: (TourBoxControl) -> Unit,
) {
    val live = state.devices.filter { it.connected || it.needsConfirmation }
    val liveTourBox = live.firstOrNull { it.connected && it.identity.transport != Transport.HID }
        ?.identity?.takeIf { state.tourBoxConnected }
    val disconnected = (state.devices.filterNot { it.connected || it.needsConfirmation }.map { it.identity } +
        profile?.devices.orEmpty()).distinctBy { it.id }.filterNot { device -> live.any { it.identity.id == device.id } }
    BoxWithConstraints(Modifier.fillMaxSize().padding(vertical = 12.dp)) {
        val twoColumns = maxWidth >= 840.dp && maxWidth.value / LocalDensity.current.fontScale >= 760f
        val spacing = Arrangement.spacedBy(12.dp)
        val inspectionDevices = remember(live, profile?.devices, customDevices) {
            (live.filter { it.connected }.map { it.identity } + live.filter { it.needsConfirmation }.map { it.identity } +
                profile?.devices.orEmpty())
                .distinctBy { it.id }
        }
        var selectedInspectionId by rememberSaveable { mutableStateOf<String?>(null) }
        val preferredInspectionDevice = live.firstOrNull {
            it.connected && customDevices.any { template -> it.identity.id in template.boundDeviceIds }
        }?.identity ?: live.firstOrNull {
            it.connected && state.config.padDiagram(it.identity) != null
        }?.identity ?: live.firstOrNull { it.connected }?.identity ?: inspectionDevices.firstOrNull()
        val liveInspectionIds = live.mapTo(mutableSetOf()) { it.identity.id }
        LaunchedEffect(inspectionDevices.map { it.id }, liveInspectionIds, preferredInspectionDevice?.id) {
            if (selectedInspectionId !in inspectionDevices.map { it.id } ||
                (selectedInspectionId !in liveInspectionIds && preferredInspectionDevice?.id in liveInspectionIds)
            ) {
                selectedInspectionId = preferredInspectionDevice?.id
            }
        }
        val inspectionDevice = inspectionDevices.firstOrNull { it.id == selectedInspectionId }
            ?: preferredInspectionDevice
        val otherLive = live.filterNot { it.identity.id == liveTourBox?.id || it.identity.id == inspectionDevice?.id }
        val inspectionPad = inspectionDevice?.let { state.config.padDiagram(it) }
        val inspectionTemplate = inspectionDevice?.let { device ->
            customDevices.firstOrNull { device.id in it.boundDeviceIds }
        }
        val inspectionDiagram = when {
            inspectionDevice == null -> null
            inspectionDevice.transport != Transport.HID ->
                DeviceDiagram.TourBox(tourBoxModel)
            inspectionTemplate != null -> DeviceDiagram.Custom(inspectionTemplate)
            else -> inspectionPad
        }
        val floatingDiagramButton: @Composable () -> Unit = {
            inspectionDiagram?.let { diagram ->
                FloatingDeviceDiagramButton(
                    diagram = diagram,
                    visibleDiagramKey = state.visibleDiagramKey,
                    visibleDiagramDeviceId = state.visibleDiagramDeviceId,
                    deviceId = inspectionDevice?.id,
                    enabled = ready,
                    accessibilityReady = state.accessibilityReady,
                    onToggle = { onToggleDeviceDiagram(diagram, inspectionDevice) },
                    onRequestAccessibility = { onAccess(UiAccess.ACCESSIBILITY) },
                )
            }
        }
        val inspectionSettings = inspectionDevice?.let { state.config.hidSettings[it.id] ?: HidSettings() } ?: HidSettings()
        val diagram = @Composable {
            DeviceInspectionPanel(
                device = inspectionDevice,
                devices = inspectionDevices,
                customTemplate = inspectionTemplate,
                model = tourBoxModel,
                pad = inspectionPad,
                customMotion = state.config.customDeviceMotion,
                onModelPicker = onTourBoxModelPicker,
                pressedTourBox = state.pressedTourBoxControls,
                pressedKeys = state.hidSignal?.takeIf { it.deviceId == inspectionDevice?.id }?.heldKeys.orEmpty(),
                hidSignal = state.hidSignal?.takeIf { it.deviceId == inspectionDevice?.id },
                mappedPadKeys = inspectionDevice?.padControls(inspectionSettings).orEmpty(),
                ready = ready,
                hasProfile = profile != null,
                onDeviceSelected = { selectedInspectionId = it },
                onConfigureTourBox = onConfigureTourBox,
                onLearn = { inspectionDevice?.let { onLearn(it, false) } },
                floatingDiagramButton = floatingDiagramButton,
                diagramPicker = { compact ->
                    if (inspectionDevice?.transport == Transport.HID && inspectionTemplate == null) {
                        HidDiagramPicker(inspectionDevice, state.config, ready, showHint = !compact,
                            modifier = Modifier.testTag("inspectionDiagramPicker")) {
                            onHidDiagram(inspectionDevice, it)
                        }
                    }
                },
            )
        }
        val devices: LazyListScope.() -> Unit = {
            if (profile != null) item(key = "quick-start") { quickStart() }
            item(key = "devices") {
                ManagementPanel {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            SectionTitle("设备连接")
                            SupportingText("${live.count { it.connected }} 台已连接 · ${live.count { it.needsConfirmation }} 台待确认")
                        }
                    }
                    if (profile == null && !state.accessibilityReady) {
                        FilledTonalButton(
                            onClick = { onAccess(UiAccess.ACCESSIBILITY) }, enabled = ready && !state.accessibility.waiting,
                        ) { Text(state.accessibility.action) }
                    }
                    if (state.hasTourBoxKeyboard || state.bleDiagnostics != null || state.tourBoxConnecting ||
                        live.any { it.identity.transport != Transport.HID }
                    ) {
                        HorizontalDivider()
                        SectionTitle(liveTourBox?.name ?: "TourBox")
                        TourBoxConnectionControls(state, liveTourBox, ready, onDeviceAction) {
                            if (liveTourBox != null) {
                                HardwareCaptureButton(
                                    enabled = ready && profile != null,
                                    capturing = capturing && captureDeviceId == liveTourBox.id,
                                ) { onLearn(liveTourBox, false) }
                            }
                        }
                    }
                }
            }
            item(key = "custom-device-list") {
                ManagementPanel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            SectionTitle("自定义设备")
                            if (customDevices.isNotEmpty()) SupportingText("${customDevices.size} 个已保存")
                        }
                        if (customDevices.isNotEmpty()) {
                            Text("动效")
                            Switch(state.config.customDeviceMotion.enabled, onCustomMotionEnabled, enabled = ready)
                        }
                    }
                    customDevices.forEach { template ->
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = ready) { onEditCustomDevice(template) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(template.name, style = MaterialTheme.typography.titleSmall)
                                SupportingText("${template.controls.size} 个控件")
                            }
                            TextButton(onClick = { onEditCustomDevice(template) }, enabled = ready) { Text("编辑") }
                        }
                    }
                    FilledTonalButton(onClick = onCreateCustomDevice, enabled = ready) { Text("创建自定义设备") }
                }
            }
            if (otherLive.isNotEmpty()) item { SectionTitle("已识别设备") }
            if (live.isEmpty() && profile == null) item {
                EmptyPanel("暂无已识别设备", "键盘或手柄请通过 USB 或 Android 蓝牙设置连接。")
            }
            items(otherLive, key = { "live/${it.identity.id}" }) { device ->
                DeviceCard(
                    device = device.identity,
                    status = when {
                        device.needsConfirmation -> "待按键确认"
                        device.connected -> "已连接"
                        else -> "未连接"
                    },
                    enabled = ready && (device.connected || device.needsConfirmation) && profile != null,
                    confirm = device.needsConfirmation,
                    capturing = capturing && captureDeviceId == device.identity.id,
                    onAction = { onLearn(device.identity, device.needsConfirmation) },
                    diagramPicker = {
                        if (device.identity.transport == Transport.HID &&
                            customDevices.none { device.identity.id in it.boundDeviceIds }) {
                            HidDiagramPicker(device.identity, state.config, ready) { onHidDiagram(device.identity, it) }
                        }
                    },
                )
            }
            if (!twoColumns) item(key = "tourbox") { diagram() }
            if (disconnected.isNotEmpty()) item { SectionTitle("当前方案已保存") }
            items(disconnected, key = { "saved/${it.id}" }) { device ->
                DeviceCard(device, "未连接", enabled = false, diagramPicker = {
                    if (device.transport == Transport.HID && customDevices.none { device.id in it.boundDeviceIds }) {
                        HidDiagramPicker(device, state.config, ready) { onHidDiagram(device, it) }
                    }
                })
            }
        }
        Row(Modifier.fillMaxSize(), horizontalArrangement = spacing) {
            LazyColumn(Modifier.weight(1f), verticalArrangement = spacing, content = devices)
            if (twoColumns && inspectionDevice != null) Box(Modifier.weight(1f)) { diagram() }
        }
    }
}

@Composable
private fun DeviceInspectionPanel(
    device: DeviceIdentity?,
    devices: List<DeviceIdentity>,
    customTemplate: CustomDeviceTemplate?,
    model: TourBoxDiagramModel,
    pad: DeviceDiagram.Pad?,
    mappedPadKeys: Map<Int, InputControl.Key>,
    customMotion: CustomDeviceMotion,
    onModelPicker: () -> Unit,
    pressedTourBox: Set<InputControl.TourBox>,
    pressedKeys: Set<InputControl.Key>,
    hidSignal: UiHidSignal?,
    ready: Boolean,
    hasProfile: Boolean,
    onDeviceSelected: (String) -> Unit,
    onConfigureTourBox: (TourBoxControl) -> Unit,
    onLearn: () -> Unit,
    floatingDiagramButton: @Composable () -> Unit,
    diagramPicker: @Composable (Boolean) -> Unit,
) {
    var selectedPadSlot by rememberSaveable(device?.id) { mutableStateOf<Int?>(null) }
    when {
        device != null && device.transport in setOf(Transport.TOURBOX_USB, Transport.TOURBOX_BLE) -> {
            TourBoxDiagramPanel(
                device = device,
                model = model,
                onModelPicker = onModelPicker,
                pressed = pressedTourBox,
                ready = ready,
                hasProfile = hasProfile,
                onConfigure = onConfigureTourBox,
                floatingDiagramButton = floatingDiagramButton,
                devicePicker = {
                    DeviceInspectionPicker(devices, device, ready, onDeviceSelected)
                },
            )
        }
        device != null && customTemplate != null -> {
            InspectionPanelScaffold(
                title = "设备图",
                device = device,
                devices = devices,
                ready = ready,
                onDeviceSelected = onDeviceSelected,
                diagramAspectRatio = customTemplate.aspectRatio,
                floatingDiagramButton = floatingDiagramButton,
            ) { diagramModifier ->
                CustomDeviceDiagram(
                    template = customTemplate,
                    motion = customMotion,
                    pressedSignals = pressedKeys,
                    motionSignal = hidSignal,
                    editable = false,
                    modifier = diagramModifier,
                )
            }
        }
        device != null && device.transport == Transport.HID -> {
            if (pad != null) {
                val rotation = pad.rotation()
                InspectionPanelScaffold(
                    title = "设备图",
                    device = device,
                    devices = devices,
                    ready = ready,
                    onDeviceSelected = onDeviceSelected,
                    diagramAspectRatio = rotation.ratio(legendViewport),
                    diagramPicker = diagramPicker,
                    floatingDiagramButton = floatingDiagramButton,
                    selectedLabel = selectedPadSlot?.takeIf { it in 1..pad.keys.size }?.let { slot ->
                        "${pad.displayKey(slot, rotation).title} · K$slot"
                    },
                ) { diagramModifier ->
                    PadDeviceDiagram(
                        diagram = pad,
                        selected = selectedPadSlot,
                        mapped = mappedPadKeys.keys,
                        pressed = mappedPadKeys.filterValues { it in pressedKeys }.keys,
                        onSelect = { selectedPadSlot = it },
                        modifier = diagramModifier,
                        enabled = true,
                        rotation = rotation,
                    )
                }
            } else {
                GenericHidInspectionPanel(device, devices, ready, hasProfile, onDeviceSelected, onLearn, hidSignal,
                    diagramPicker)
            }
        }
        else -> EmptyPanel("暂无可展示的设备图", "连接设备后，这里会显示对应的检查图和型号信息。")
    }
}

@Composable
private fun InspectionPanelScaffold(
    title: String,
    device: DeviceIdentity,
    devices: List<DeviceIdentity>,
    ready: Boolean,
    onDeviceSelected: (String) -> Unit,
    selectedLabel: String? = null,
    diagramAspectRatio: Float? = null,
    diagramPicker: @Composable (Boolean) -> Unit = {},
    floatingDiagramButton: @Composable () -> Unit = {},
    content: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val boundedHeight = constraints.hasBoundedHeight
        val inlineDiagramPicker = boundedHeight && maxWidth >= 520.dp && maxHeight < 420.dp
        ManagementPanel {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                DeviceInspectionPicker(devices, device, ready, onDeviceSelected)
                if (inlineDiagramPicker) diagramPicker(true)
            }
            val diagramArea = if (boundedHeight) Modifier.weight(1f, fill = false) else Modifier
            BoxWithConstraints(
                diagramArea.fillMaxWidth().heightIn(max = 460.dp),
                contentAlignment = Alignment.Center,
            ) {
                val diagramModifier = if (diagramAspectRatio != null) {
                    Modifier.width(minOf(maxWidth, 420.dp, maxHeight * diagramAspectRatio))
                } else {
                    Modifier.fillMaxWidth()
                }
                content(diagramModifier.testTag("inspectionDiagram"))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    SupportingText(selectedLabel ?: "${device.name} · 当前设备的按键位置")
                }
                floatingDiagramButton()
            }
            if (!inlineDiagramPicker) diagramPicker(false)
        }
    }
}

@Composable
private fun FloatingDeviceDiagramButton(
    diagram: DeviceDiagram,
    visibleDiagramKey: String?,
    visibleDiagramDeviceId: String?,
    deviceId: String?,
    enabled: Boolean,
    accessibilityReady: Boolean,
    onToggle: () -> Unit,
    onRequestAccessibility: () -> Unit,
) {
    val visible = visibleDiagramKey == diagram.key && visibleDiagramDeviceId == deviceId
    val accessibilityLabel = when {
        visible -> "关闭悬浮设备图"
        accessibilityReady -> "显示悬浮设备图"
        else -> "打开无障碍设置以显示悬浮设备图"
    }
    val buttonLabel = when {
        visible -> "隐藏悬浮图"
        accessibilityReady -> "悬浮显示"
        else -> "无障碍设置"
    }
    TextButton(
        onClick = { if (accessibilityReady) onToggle() else onRequestAccessibility() },
        enabled = enabled,
        modifier = Modifier.testTag("floatingDeviceDiagramButton"),
    ) {
        Icon(
            imageVector = if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
            contentDescription = accessibilityLabel,
            tint = if (visible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(4.dp))
        Text(buttonLabel)
    }
}

@Composable
private fun DeviceInspectionPicker(
    devices: List<DeviceIdentity>,
    selected: DeviceIdentity,
    enabled: Boolean,
    onSelected: (String) -> Unit,
) {
    var expanded by remember(selected.id) { mutableStateOf(false) }
    Box {
        TextButton(
            onClick = { expanded = true },
            enabled = enabled && devices.size > 1,
            modifier = Modifier.widthIn(max = 170.dp),
        ) {
            Text(selected.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            devices.forEach { device ->
                DropdownMenuItem(
                    text = { Text(device.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        expanded = false
                        onSelected(device.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun GenericHidInspectionPanel(
    device: DeviceIdentity,
    devices: List<DeviceIdentity>,
    ready: Boolean,
    hasProfile: Boolean,
    onDeviceSelected: (String) -> Unit,
    onLearn: () -> Unit,
    hidSignal: UiHidSignal?,
    diagramPicker: @Composable (Boolean) -> Unit,
) {
    InspectionPanelScaffold("普通 HID 设备", device, devices, ready, onDeviceSelected,
        diagramPicker = diagramPicker) {
        Surface(
            it.heightIn(min = 200.dp, max = 460.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Outlined.Keyboard, contentDescription = null, modifier = Modifier.size(48.dp))
                Text("普通 HID 设备", style = MaterialTheme.typography.titleMedium)
                SupportingText("设备外形各异，没有统一按键图。录入一个实体按键后即可查看和配置它。")
                hidSignal?.let { SupportingText("最近输入 · ${it.key.label()}") }
                HardwareCaptureButton(ready && hasProfile, false, idleLabel = "从此设备录入", onClick = onLearn)
            }
        }
    }
}

@Composable
private fun DeviceCard(
    device: DeviceIdentity,
    status: String,
    enabled: Boolean,
    confirm: Boolean = false,
    capturing: Boolean = false,
    onAction: (() -> Unit)? = null,
    diagramPicker: @Composable () -> Unit = {},
) {
    ManagementPanel { corners ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val key = corners.child(RoundedCornerShape(12.dp))
            Surface(modifier = key.modifier, shape = key.shape, color = MaterialTheme.colorScheme.surfaceVariant) {
                Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Keyboard, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleMedium)
                SupportingText("${device.transport.label()} · $status")
            }
        }
        if (onAction != null) {
            if (confirm) FilledTonalButton(onClick = onAction, enabled = enabled) { Text("确认设备") }
            else HardwareCaptureButton(enabled, capturing, onClick = onAction)
        }
        diagramPicker()
    }
}

@Composable
private fun HidDiagramPicker(
    device: DeviceIdentity,
    config: MappingConfig,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    showHint: Boolean = true,
    onSelect: (HidDiagram?) -> Unit,
) {
    var expanded by remember(device.id) { mutableStateOf(false) }
    val selected = config.hidDiagrams[device.id]
    val title = when (selected) {
        HidDiagram.Q36_PRO -> "Q36 Pro"
        HidDiagram.Q37_PRO -> "Q37 Pro"
        null -> "自动识别"
    }
    Box(modifier) {
        TextButton(onClick = { expanded = true }, enabled = enabled) {
            Text("设备图 · $title")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("自动识别") }, onClick = {
                expanded = false
                onSelect(null)
            })
            DropdownMenuItem(text = { Text("Q36 Pro") }, onClick = {
                expanded = false
                onSelect(HidDiagram.Q36_PRO)
            })
            DropdownMenuItem(text = { Text("Q37 Pro") }, onClick = {
                expanded = false
                onSelect(HidDiagram.Q37_PRO)
            })
        }
    }
    if (selected != null && showHint) SupportingText("切换连接模式后，按键需分别校准。")
}

private enum class SettingsTab(val title: String, val icon: ImageVector) {
    GENERAL("常规", Icons.Outlined.Settings),
    OPERATION("操作", Icons.Outlined.Tune),
    CONFIGURATION("配置", Icons.Outlined.Folder),
    DIAGNOSTICS("诊断", Icons.Outlined.MonitorHeart),
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsPage(
    host: UiHost,
    state: UiState,
    active: Profile?,
    ready: Boolean,
    onProfile: (String) -> Unit,
    onResolveReminder: (PendingRule) -> Unit,
    onCreateProfile: () -> Unit,
    onShareProfile: () -> Unit,
    onPause: () -> Unit,
    onAccess: (UiAccess) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onGestureSettings: (GestureSettings) -> Unit,
    onFeedbackSettings: (ActionFeedbackSettings) -> Unit,
    onClearUsage: () -> Unit,
    onExportUsage: () -> Unit,
    onUsageHeat: () -> Unit,
    onHaptics: (TourBoxWheel, TourBoxHapticSetting) -> Unit,
    planBarDevice: DeviceIdentity?,
    planBarPackage: String?,
    planBarPlans: List<MappingPlan>,
    onPlanBarSettings: (PlanBarSettings) -> Unit,
    updates: com.knj.keyweave.update.AppUpdateController,
    onClose: () -> Unit = {},
) {
    val accessPanel: @Composable () -> Unit = {
        SettingsPanel {
            SectionTitle("服务与权限")
            val description = when (state.accessibility) {
                AccessibilityStatus.CONNECTING -> "开关已开启，正在等待系统连接。"
                AccessibilityStatus.DISCONNECTED -> "开关已开启，服务尚未连接。请先检查后台限制，仍未恢复再重新开关服务。"
                AccessibilityStatus.UNKNOWN -> "无法读取开关状态，请到系统设置检查。"
                else -> "接收外设按键、执行系统动作和触屏回放"
            }
            AccessRow("无障碍", description, state.accessibilityReady, ready && !state.accessibility.waiting,
                state.accessibility.action) {
                onAccess(UiAccess.ACCESSIBILITY)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val batteryHint = if (state.backgroundRestricted) "后台运行受限，请将电池用量设为「不受限制」。"
                else "若清理后台后映射失效，可将电池用量设为「不受限制」。"
            AccessRow("后台运行", batteryHint, false, ready, "电池设置") {
                onAccess(UiAccess.BATTERY)
            }
            if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
                SupportingText("三星设备还可在「智能管理器」中允许 KeyWeave 自启动，并将它移出休眠应用列表。")
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            AccessRow("Shizuku", "向目标应用发送按键与键盘宏", state.keyboardReady, ready) {
                onAccess(UiAccess.SHIZUKU)
            }
            state.keyboardStatus?.let { SupportingText(it) }
        }
    }
    val diagnosticPanel: @Composable () -> Unit = {
        HidCalibrationPanel(host, state)
        CompatibilityMatrix(state, active)
        SettingsPanel {
            SectionTitle("最近一次输入")
            val diagnostic = state.diagnostic
            if (diagnostic == null) {
                SupportingText("尚未收到输入。请在目标应用按一下外设按钮。")
            } else {
                DiagnosticDetails(diagnostic, active)
            }
            DiagnosticLine("TourBox", state.tourBoxStatus)
            state.coexistenceWarning?.let { ErrorMessage(it) }
            var handoff by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { handoff = !handoff }) { Text(if (handoff) "收起并装说明" else "与 CSPDeck 并装") }
            if (handoff) {
                SupportingText("开始使用前，先在 CSPDeck 停用同一设备的映射并释放 TourBox 连接。切回 CSPDeck 前，暂停本应用并断开 TourBox，再恢复原映射。")
            }
        }
    }
    val profilePanel: @Composable () -> Unit = {
        SettingsPanel {
            SectionTitle("配置组")
            SupportingText("切换配置组会同时切换所有设备、应用方案和自定义菜单。")
            state.config.profiles.forEach { profile ->
                val selected = active?.id == profile.id
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(profile.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        SupportingText("${profile.allRules.size} 条映射 · ${profile.pendingTasks.size} 条待处理")
                    }
                    if (selected) StatusLabel("当前配置组") else FilledTonalButton(onClick = { onProfile(profile.id) }, enabled = ready) {
                        Text("启用")
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onCreateProfile, enabled = ready) { Text("新建配置组") }
                FilledTonalButton(onClick = onShareProfile, enabled = ready) { Text("方案管理与分享") }
                FilledTonalButton(onClick = onPause, enabled = ready) {
                    Text(if (state.config.paused) "恢复映射" else "暂停映射")
                }
            }
        }
    }
    val planBarPanel: @Composable () -> Unit = {
        val device = planBarDevice
        if (active != null && device != null && planBarPackage != null) {
            val settings = active.planBars.firstOrNull {
                it.deviceId == device.id && it.packageName == planBarPackage
            } ?: PlanBarSettings(packageName = planBarPackage, deviceId = device.id)
            PlanBarSettingsPanel(settings, planBarPlans, ready, onPlanBarSettings)
        } else {
            SettingsPanel {
                SectionTitle("方案栏")
                SupportingText("请先在工作台选择设备和方案范围。")
                SupportingText("方案栏设置按设备和应用范围分别保存。")
            }
        }
    }
    val configPanel: @Composable () -> Unit = {
        SettingsPanel {
            SectionTitle("备份与数据")
            SupportingText("支持 KeyWeave 备份和 CSPDeck 旧配置。")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onImport, enabled = ready) { Text("导入配置") }
                FilledTonalButton(onClick = onExport, enabled = ready) { Text("导出配置") }
            }
        }
    }
    val pendingPanel: @Composable () -> Unit = {
        active?.pendingTasks?.takeIf { it.isNotEmpty() }?.let { pending ->
            SettingsPanel {
                SectionTitle("当前方案待处理")
                pending.forEachIndexed { index, rule ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(rule.label, style = MaterialTheme.typography.titleSmall)
                        SupportingText(rule.reason)
                        if (index < active.pending.size && rule.rawJson.isEmpty()) {
                            TextButton(onClick = { onResolveReminder(rule) }, enabled = ready) { Text("标记已处理") }
                        }
                    }
                }
            }
        }
    }

    var page by rememberSaveable { mutableStateOf(SettingsTab.GENERAL) }
    val pageStates = rememberSaveableStateHolder()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fontScale = LocalDensity.current.fontScale
        val wide = maxWidth >= 700.dp && maxWidth.value / fontScale >= 640f
        val inset = if (wide) 24.dp else 16.dp
        val spacing = Arrangement.spacedBy(16.dp)
        val gesturePanel = @Composable { GestureSettingsPanel(state.config.gestureSettings, ready, onGestureSettings) }
        val feedbackPanel = @Composable {
            ActionFeedbackSettingsPanel(state.config.feedbackSettings, ready, onFeedbackSettings,
                onClearUsage, onExportUsage, onUsageHeat)
        }
        val hapticsPanel = @Composable {
            TourBoxHapticsPanel(state.config.tourBoxHaptics, ready, state.hapticWriteFailed, onHaptics)
        }
        Column(Modifier.fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = page.ordinal, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                SettingsTab.entries.forEach { item ->
                    Tab(
                        selected = page == item,
                        onClick = { page = item },
                        selectedContentColor = MaterialTheme.colorScheme.primary,
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (wide) Icon(item.icon, null, Modifier.size(20.dp))
                            Text(item.title, style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
            pageStates.SaveableStateProvider("${page.name}:${active?.id}:${planBarDevice?.id}:$planBarPackage") {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = inset, vertical = 16.dp),
                    verticalArrangement = spacing,
                ) {
                    when (page) {
                        SettingsTab.GENERAL -> {
                            UpdatePanel(updates)
                            accessPanel()
                        }
                        SettingsTab.OPERATION -> {
                            if (wide) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = spacing) {
                                    Box(Modifier.weight(1f)) { gesturePanel() }
                                    Box(Modifier.weight(1f)) { hapticsPanel() }
                                }
                            } else {
                                gesturePanel()
                                hapticsPanel()
                            }
                            feedbackPanel()
                            planBarPanel()
                        }
                        SettingsTab.CONFIGURATION -> {
                            profilePanel()
                            pendingPanel()
                            configPanel()
                        }
                        SettingsTab.DIAGNOSTICS -> diagnosticPanel()
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(horizontal = inset, vertical = 12.dp),
                horizontalArrangement = Arrangement.End) {
                Button(onClick = onClose, enabled = ready) { Text("完成") }
            }
        }
    }
}

@Composable
internal fun SettingsPanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

private data class CompatibilityRow(
    val device: String,
    val mode: String,
    val code: String,
    val emulator: String,
    val current: String,
)

@Composable
private fun CompatibilityMatrix(state: UiState, active: Profile?) {
    val devices = (state.devices + active?.devices.orEmpty().map { UiDevice(it, connected = false) })
        .distinctBy { it.identity.id }
    val connectedHid = devices.any { it.connected && it.identity.transport == Transport.HID }
    val micro = devices.firstOrNull { it.identity.isMicro }
    val q36 = devices.firstOrNull { state.config.padDiagram(it.identity) == DeviceDiagram.Q36Pro }
    val rows = listOf(
        CompatibilityRow(
            device = "TourBox",
            mode = "USB / BLE",
            code = "已接入",
            emulator = "已覆盖",
            current = if (state.tourBoxConnected) "已连接" else "未连接",
        ),
        CompatibilityRow(
            device = "普通 HID",
            mode = "USB / BLE",
            code = "已接入",
            emulator = "已覆盖",
            current = if (connectedHid) "已连接" else "未发现",
        ),
        CompatibilityRow(
            device = "Micro",
            mode = "HID 游戏手柄",
            code = "已接入",
            emulator = "已覆盖",
            current = when {
                micro == null -> "未发现"
                micro.connected -> "已连接"
                else -> "已记录"
            },
        ),
        CompatibilityRow(
            device = "Q36 Pro",
            mode = "HID K 档",
            code = "已接入",
            emulator = "已覆盖",
            current = when {
                q36 == null -> "未发现"
                q36.connected -> "已连接"
                else -> "已记录"
            },
        ),
        CompatibilityRow(
            device = "陀螺仪",
            mode = "HID 体感",
            code = "已接入",
            emulator = "已覆盖",
            current = if (state.gyroStatus.isEmpty()) "待检测" else "已检测",
        ),
        CompatibilityRow(
            device = "自定义设备",
            mode = "HID 绑定",
            code = "已接入",
            emulator = "已覆盖",
            current = if (state.config.customDevices.isEmpty()) "未配置" else "已配置",
        ),
    )
    SettingsPanel {
        SectionTitle("兼容性矩阵")
        SupportingText("按设备类型记录代码接入、模拟器覆盖和当前连接状态。")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val tableWidth = maxOf(maxWidth, 560.dp * LocalDensity.current.fontScale)
            Column(Modifier.horizontalScroll(rememberScrollState()).width(tableWidth),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("设备", Modifier.weight(1.2f), style = MaterialTheme.typography.labelMedium)
                    Text("连接方式", Modifier.weight(1.1f), style = MaterialTheme.typography.labelMedium)
                    Text("代码", Modifier.weight(.75f), style = MaterialTheme.typography.labelMedium)
                    Text("模拟器", Modifier.weight(.75f), style = MaterialTheme.typography.labelMedium)
                    Text("当前", Modifier.weight(.9f), style = MaterialTheme.typography.labelMedium)
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                rows.forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(row.device, Modifier.weight(1.2f), style = MaterialTheme.typography.bodyMedium)
                        Text(row.mode, Modifier.weight(1.1f), style = MaterialTheme.typography.bodySmall)
                        Text(row.code, Modifier.weight(.75f), style = MaterialTheme.typography.bodySmall)
                        Text(row.emulator, Modifier.weight(.75f), style = MaterialTheme.typography.bodySmall)
                        Text(row.current, Modifier.weight(.9f), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionFeedbackSettingsPanel(
    settings: ActionFeedbackSettings,
    ready: Boolean,
    onChanged: (ActionFeedbackSettings) -> Unit,
    onClearUsage: () -> Unit,
    onExportUsage: () -> Unit,
    onUsageHeat: () -> Unit,
) {
    var duration by rememberSaveable(settings.durationMs) { mutableStateOf(settings.durationMs.toFloat()) }
    val previewText = buildList {
        if (settings.showActionName) add("画笔")
        if (settings.showShortcut) add("Ctrl + B")
    }.joinToString(" · ")
    SettingsPanel {
        SectionTitle("操作提示与使用统计")
        SupportingText("提示显示在绘画区域右上角，采用键织当前主题并允许手写笔和触控穿透。")
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Text(
                "预览 · $previewText",
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PlanBarSwitch("显示执行结果", settings.enabled, ready) { onChanged(settings.copy(enabled = it)) }
        PlanBarSwitch("显示动作名称", settings.showActionName, ready) {
            onChanged(settings.copy(showActionName = it))
        }
        PlanBarSwitch("显示快捷键", settings.showShortcut, ready) {
            onChanged(settings.copy(showShortcut = it))
        }
        Text("停留时间 · ${duration.toInt()} 毫秒", style = MaterialTheme.typography.titleSmall)
        Slider(
            value = duration,
            onValueChange = { duration = (it / 100f).roundToInt() * 100f },
            onValueChangeFinished = { onChanged(settings.copy(durationMs = duration.toInt())) },
            valueRange = 400f..5_000f,
            steps = 45,
            enabled = ready,
        )
        HorizontalDivider()
        PlanBarSwitch("记录本地使用统计", settings.statisticsEnabled, ready) {
            onChanged(settings.copy(statisticsEnabled = it))
        }
        SupportingText("仅记录设备、控件、动作和执行结果，不记录输入文本、按键序列或触屏轨迹。")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onUsageHeat, enabled = ready && settings.statisticsEnabled) { Text("打开使用热力") }
            TextButton(onClick = onExportUsage, enabled = ready && settings.statisticsEnabled) { Text("导出统计") }
            TextButton(onClick = onClearUsage, enabled = ready) { Text("清空统计") }
        }
    }
}

@Composable
internal fun PlanBarSettingsPanel(
    settings: PlanBarSettings,
    plans: List<MappingPlan>,
    ready: Boolean,
    onSave: (PlanBarSettings) -> Unit,
) {
    val byId = plans.associateBy { it.id }
    val ids = byId.keys.toList()
    val draftSaver = remember {
        Saver<PlanBarSettings, String>(
            save = { Json.encodeToString(it) },
            restore = { Json.decodeFromString<PlanBarSettings>(it) },
        )
    }
    var draft by rememberSaveable(settings, ids, stateSaver = draftSaver) {
        mutableStateOf(settings.copy(
            order = (settings.order + ids).distinct().filter { it in byId },
            hidden = settings.hidden.intersect(byId.keys),
        ))
    }
    SettingsSecondaryPanel("方案栏", "为当前设备和应用范围配置触摸切换") {
        var advanced by rememberSaveable { mutableStateOf(false) }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 620.dp && maxWidth.value / LocalDensity.current.fontScale >= 560f
            FlowRow(
                maxItemsInEachRow = if (wide) 2 else 1,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PlanBarOptionCard("方案顺序与显示", Modifier.weight(1f)) {
                    if (ids.isEmpty()) SupportingText("当前范围暂无方案")
                    draft.order.forEachIndexed { index, id ->
                        val name = byId.getValue(id).name
                        val hidden = id in draft.hidden
                        fun move(target: Int) {
                            val order = draft.order.toMutableList()
                            order.add(target, order.removeAt(index))
                            draft = draft.copy(order = order)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${index + 1}", Modifier.padding(end = 10.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (hidden) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface)
                            IconButton(onClick = { move(index - 1) }, enabled = ready && index > 0) {
                                Icon(Icons.Default.ExpandLess, "上移$name")
                            }
                            IconButton(onClick = { move(index + 1) }, enabled = ready && index < draft.order.lastIndex) {
                                Icon(Icons.Default.ExpandMore, "下移$name")
                            }
                            IconButton(enabled = ready && (hidden || draft.hidden.size < ids.size - 1), onClick = {
                                draft = draft.copy(hidden = if (hidden) draft.hidden - id else draft.hidden + id)
                            }) {
                                Icon(if (hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    if (hidden) "显示$name" else "隐藏$name", Modifier.size(20.dp))
                            }
                        }
                    }
                    HorizontalDivider()
                    PlanBarSwitch("显示悬浮方案栏", draft.enabled, ready) { draft = draft.copy(enabled = it) }
                    PlanBarSwitch("触感反馈", draft.haptics, ready) { draft = draft.copy(haptics = it) }
                    PlanBarSwitch("默认折叠", draft.collapsed, ready) { draft = draft.copy(collapsed = it) }
                }
                PlanBarOptionCard("外观与位置", Modifier.weight(1f)) {
                    PlanBarSegments("方向", listOf("纵向", "横向"), if (draft.horizontal) 1 else 0, ready) {
                        draft = draft.copy(horizontal = it == 1)
                    }
                    PlanBarSegments("按钮大小", listOf("小", "中", "大"), draft.size.ordinal, ready) {
                        draft = draft.copy(size = PlanBarSize.entries[it])
                    }
                    PlanBarSlider("不透明度", draft.opacity, ready, .2f..1f) { draft = draft.copy(opacity = it) }
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { advanced = !advanced }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("高级位置", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Icon(if (advanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            if (advanced) "收起" else "展开")
                    }
                    if (advanced) {
                        PlanBarPositionRow("竖屏", draft.portrait, draft.horizontal, ready) {
                            draft = draft.copy(portrait = it)
                        }
                        PlanBarPositionRow("横屏", draft.landscape, draft.horizontal, ready) {
                            draft = draft.copy(landscape = it)
                        }
                    }
                }
            }
        }
        FilledTonalButton(onClick = { onSave(draft) }, enabled = ready, modifier = Modifier.align(Alignment.End)) {
            Text("保存")
        }
    }
}

@Composable
private fun PlanBarOptionCard(title: String, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(title, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun PlanBarSwitch(label: String, checked: Boolean, ready: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onChange, enabled = ready)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PlanBarSegments(label: String, choices: List<String>, selected: Int, ready: Boolean, onSelect: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        SingleChoiceSegmentedButtonRow(Modifier.weight(2.4f)) {
            choices.forEachIndexed { index, choice ->
                SegmentedButton(
                    selected = selected == index,
                    onClick = { onSelect(index) },
                    enabled = ready,
                    shape = SegmentedButtonDefaults.itemShape(index, choices.size),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = .16f),
                        activeContentColor = MaterialTheme.colorScheme.primary,
                        activeBorderColor = MaterialTheme.colorScheme.primary,
                    ),
                    icon = {},
                ) { Text(choice, style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

@Composable
private fun PlanBarSlider(
    label: String,
    value: Float,
    ready: Boolean,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    onChange: (Float) -> Unit,
) {
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text("${(value * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary)
    }
    Slider(value = value, onValueChange = onChange, enabled = ready, valueRange = range)
}

@Composable
private fun PlanBarPositionRow(
    label: String,
    position: PlanBarPosition,
    horizontal: Boolean,
    ready: Boolean,
    onChange: (PlanBarPosition) -> Unit,
) {
    val edges = if (horizontal) listOf("顶部", "底部") else listOf("左侧", "右侧")
    PlanBarSegments(label, edges, if (position.end) 1 else 0, ready) { onChange(position.copy(end = it == 1)) }
    PlanBarSlider(if (horizontal) "距左侧" else "距顶部", position.fraction, ready) {
        onChange(position.copy(fraction = it))
    }
}

@Composable
private fun SettingsSecondaryPanel(title: String, summary: String, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SectionTitle(title)
                    if (!expanded) SupportingText(summary)
                }
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (expanded) {
                Column(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun GestureSettingsPanel(
    settings: GestureSettings,
    ready: Boolean,
    onChanged: (GestureSettings) -> Unit,
) {
    var doubleInterval by rememberSaveable(settings.doubleClickIntervalMs) {
        mutableStateOf(settings.doubleClickIntervalMs.toFloat())
    }
    var longPressThreshold by rememberSaveable(settings.longPressThresholdMs) {
        mutableStateOf(settings.longPressThresholdMs.toFloat())
    }
    SettingsPanel {
        SectionTitle("按压识别")
        SupportingText("TourBox 按钮和外接键盘支持按下、双击与长按识别。设备只报告数字按下／松开状态，不提供按压力度。")
        Text("双击间隔 · ${doubleInterval.toInt()} 毫秒", style = MaterialTheme.typography.titleSmall)
        Slider(
            value = doubleInterval,
            onValueChange = { doubleInterval = snapGestureValue(it, 100f, 800f) },
            onValueChangeFinished = {
                onChanged(settings.copy(doubleClickIntervalMs = doubleInterval.toLong()))
            },
            valueRange = 100f..800f,
            steps = 13,
            enabled = ready,
        )
        Text("长按阈值 · ${longPressThreshold.toInt()} 毫秒", style = MaterialTheme.typography.titleSmall)
        Slider(
            value = longPressThreshold,
            onValueChange = { longPressThreshold = snapGestureValue(it, 200f, 1_200f) },
            onValueChangeFinished = {
                onChanged(settings.copy(longPressThresholdMs = longPressThreshold.toLong()))
            },
            valueRange = 200f..1_200f,
            steps = 19,
            enabled = ready,
        )
        SupportingText("持续输出会在第一次按下时立即生效。短时普通动作会等待双击间隔确认，同一按键的第一次短按会执行持续输出的普通动作。")
    }
}

@Composable
private fun TourBoxHapticsPanel(
    settings: Map<TourBoxWheel, TourBoxHapticSetting>,
    ready: Boolean,
    writeFailed: Boolean,
    onChanged: (TourBoxWheel, TourBoxHapticSetting) -> Unit,
) {
    SettingsPanel {
        SectionTitle("TourBox 滚轮震动")
        SupportingText("分别设置滚轮的震动强度和间距。Elite 与 Elite Plus 的 USB／蓝牙连接支持此项。")
        if (writeFailed) ErrorMessage("震动设置没有写入设备，按键映射仍可使用。重新连接后会再次应用。")
        TourBoxWheel.entries.forEach { wheel ->
            TourBoxHapticControls(wheel, settings[wheel] ?: TourBoxHapticSetting(), ready) { onChanged(wheel, it) }
        }
    }
}

@Composable
internal fun TourBoxHapticsDialog(
    wheel: TourBoxWheel,
    setting: TourBoxHapticSetting,
    ready: Boolean,
    writeFailed: Boolean,
    onDismiss: () -> Unit,
    onChanged: (TourBoxHapticSetting) -> Unit,
) {
    KeyWeaveAlertDialog(
        onDismissRequest = onDismiss,
        title = "${wheel.label()} · 旋钮调参",
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SupportingText("设置震动强度与间距")
                if (writeFailed) SupportingText("震动设置将在重新连接后再次应用。")
                TourBoxHapticControls(wheel, setting, ready, onChanged)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

@Composable
private fun TourBoxHapticControls(
    wheel: TourBoxWheel,
    setting: TourBoxHapticSetting,
    ready: Boolean,
    onChanged: (TourBoxHapticSetting) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(wheel.label(), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        HapticOptionMenu(wheel, setting.strength.label(), ready, TourBoxHapticStrength.entries.map { it to it.label() }) {
            onChanged(setting.copy(strength = it))
        }
        HapticOptionMenu(wheel, setting.speed.label(), ready, TourBoxHapticSpeed.entries.map { it to it.label() }) {
            onChanged(setting.copy(speed = it))
        }
    }
}

@Composable
private fun <T> HapticOptionMenu(
    wheel: TourBoxWheel,
    label: String,
    enabled: Boolean,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
) {
    var expanded by rememberSaveable(wheel, label) { mutableStateOf(false) }
    Box {
        FilledTonalButton(onClick = { expanded = true }, enabled = enabled) {
            Text(label)
            Icon(Icons.Default.ExpandMore, null, Modifier.padding(start = 4.dp).size(16.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (option, optionLabel) ->
                DropdownMenuItem(text = { Text(optionLabel) }, onClick = {
                    expanded = false
                    onSelect(option)
                })
            }
        }
    }
}

private fun snapGestureValue(value: Float, minimum: Float, maximum: Float): Float =
    (minimum + ((value - minimum) / 50f).roundToInt() * 50f).coerceIn(minimum, maximum)

private fun TourBoxWheel.label(): String = when (this) {
    TourBoxWheel.SCROLL -> "Scroll"
    TourBoxWheel.KNOB -> "Knob"
    TourBoxWheel.DIAL -> "Dial"
}

private fun TourBoxHapticStrength.label(): String = when (this) {
    TourBoxHapticStrength.OFF -> "关闭"
    TourBoxHapticStrength.WEAK -> "弱"
    TourBoxHapticStrength.STRONG -> "强"
}

private fun TourBoxHapticSpeed.label(): String = when (this) {
    TourBoxHapticSpeed.FAST -> "紧密"
    TourBoxHapticSpeed.MEDIUM -> "适中"
    TourBoxHapticSpeed.SLOW -> "宽松"
}

@Composable
private fun AccessRow(title: String, subtitle: String, allowed: Boolean, ready: Boolean,
    action: String = "去授权", onGrant: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            if (!allowed) SupportingText(subtitle)
        }
        if (allowed) {
            Icon(Icons.Outlined.CheckCircle, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
            Text("可用", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
        } else FilledTonalButton(onClick = onGrant, enabled = ready) { Text(action) }
    }
}

@Composable
internal fun DiagnosticLine(title: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, Modifier.weight(.34f), style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(.66f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun StatusLabel(value: String) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(8.dp), color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
        Text(value, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun PageTitle(value: String) {
    Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
}

@Composable
internal fun SectionTitle(value: String) {
    Text(value, style = MaterialTheme.typography.titleMedium)
}
