@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.knj.keyweave.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.Transport
import com.knj.keyweave.tourbox.TourBoxBleDiagnostics
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxDeviceIdentity

@Composable
internal fun TourBoxDiagramPanel(
    device: DeviceIdentity?,
    model: TourBoxDiagramModel,
    onModelPicker: () -> Unit,
    pressed: Set<InputControl.TourBox>,
    ready: Boolean,
    hasProfile: Boolean,
    onConfigure: (TourBoxControl) -> Unit,
    floatingDiagramButton: @Composable () -> Unit = {},
) {
    var selected by rememberSaveable(device?.id, model) { mutableStateOf<TourBoxControl?>(null) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val bounded = constraints.hasBoundedHeight
        val panel = if (bounded) {
            Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight.coerceAtLeast(420.dp))
        } else Modifier
        ManagementPanel(panel) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("按键图", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                FilledTonalButton(onClick = onModelPicker, enabled = ready) { Text(model.title) }
            }
            val imageArea = if (bounded) Modifier.weight(1f) else Modifier
            BoxWithConstraints(imageArea.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val width = if (bounded) maxHeight * (tourBoxViewportWidth / tourBoxViewportHeight) else 420.dp
                TourBoxDeviceImage(
                    model, selected, ready, Modifier.widthIn(max = width),
                    pressed.mapNotNull(InputControl.TourBox::knownControl).toSet(),
                    onChooseControl = { selected = it },
                )
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val control = selected
                if (control == null) {
                    Box(Modifier.weight(1f)) {
                        SupportingText("点选查看键名")
                    }
                } else {
                    Text(control.label(), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    if (hasProfile) {
                        FilledTonalButton(onClick = { onConfigure(control) }, enabled = ready) { Text("配置按键") }
                    }
                }
                floatingDiagramButton()
            }
        }
    }
}

@Composable
internal fun TourBoxConnectionDialog(
    state: UiState,
    device: DeviceIdentity?,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onDeviceAction: (UiDeviceAction, String?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val shape = MaterialTheme.shapes.extraLarge
        val corners = rememberNestedCorners(shape)
        Surface(
            modifier = Modifier.dialogSize(DialogSize.Prompt).then(corners.modifier),
            color = colors.surfaceContainer,
            shape = shape,
            border = BorderStroke(1.dp, colors.outlineVariant),
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, top = 8.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "连接 TourBox",
                        Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    IconButton(onClick = onDismiss, enabled = !busy) {
                        Icon(Icons.Default.Close, contentDescription = "关闭", tint = colors.onSurfaceVariant)
                    }
                }
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TourBoxConnectionControls(
                        state, device, !busy, onDeviceAction,
                        showProgress = busy || state.tourBoxConnecting,
                        connectionOptions = {
                            TourBoxConnectionOption(Icons.Default.Usb, "连接 USB", "插入 USB 数据线后连接", !busy, corners) {
                                onDeviceAction(UiDeviceAction.CONNECT_USB, null)
                            }
                            TourBoxConnectionOption(Icons.Default.Bluetooth, "连接蓝牙", "搜索附近的 TourBox", !busy, corners) {
                                onDeviceAction(UiDeviceAction.CONNECT_BLE, null)
                            }
                        },
                    )
                    error?.let { ErrorMessage(it, cornerParent = corners) }
                }
            }
        }
    }
}

@Composable
private fun TourBoxConnectionOption(
    icon: ImageVector,
    title: String,
    description: String,
    enabled: Boolean,
    cornerParent: NestedCorners,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val card = cornerParent.child(MaterialTheme.shapes.medium)
    val cardCorners = rememberNestedCorners(card.shape)
    val iconBackground = cardCorners.child(MaterialTheme.shapes.small)
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().then(card.modifier).then(cardCorners.modifier).semantics { role = Role.Button },
        shape = card.shape,
        color = colors.surfaceContainerHigh,
    ) {
        Row(
            Modifier.alpha(if (enabled) 1f else 0.45f).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = iconBackground.modifier,
                shape = iconBackground.shape,
                color = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(description, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

internal val UiState.hasTourBoxKeyboard: Boolean
    get() = devices.any {
        it.connected && it.identity.transport == Transport.HID && TourBoxDeviceIdentity.isTourBox(it.identity.name)
    }

@Composable
private fun TourBoxBluetoothDiagnostics(state: UiState) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val keyboard = state.hasTourBoxKeyboard
    if (keyboard && !state.tourBoxConnected) {
        SupportingText("已识别 TourBox 键盘，专用通道未连接。连接后即可使用 TourBox 按键和旋钮绑定。")
    }
    val context = LocalContext.current
    val diagnostics = state.bleDiagnostics ?: TourBoxBleDiagnostics()
    val connected = state.tourBoxConnected && state.bleDiagnostics != null
    val report = diagnostics.summary(keyboard, connected, if (connected) "已启用" else "未安排")
    FlowRow {
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "收起蓝牙诊断" else "蓝牙诊断")
        }
        if (!expanded) return@FlowRow
        TextButton(onClick = {
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("TourBox 蓝牙诊断", report))
                Toast.makeText(context, "诊断信息已复制", Toast.LENGTH_SHORT).show()
            }
        }) { Text("复制诊断与输入记录") }
        TextButton(onClick = {
            try {
                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            } catch (_: android.content.ActivityNotFoundException) {
                context.startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }) { Text("打开蓝牙设置") }
    }
    if (expanded) {
        SupportingText("先按一次实体按键，再复制诊断信息发送。")
        SupportingText(report)
    }
}

@Composable
internal fun TourBoxConnectionControls(
    state: UiState,
    device: DeviceIdentity?,
    ready: Boolean,
    onDeviceAction: (UiDeviceAction, String?) -> Unit,
    modifier: Modifier = Modifier,
    showProgress: Boolean = false,
    connectionOptions: @Composable () -> Unit = {
        FilledTonalButton(onClick = { onDeviceAction(UiDeviceAction.CONNECT_USB, null) }, enabled = ready) {
            Text("连接 USB")
        }
        FilledTonalButton(onClick = { onDeviceAction(UiDeviceAction.CONNECT_BLE, null) }, enabled = ready) {
            Text("连接蓝牙")
        }
    },
    extraAction: @Composable () -> Unit = {},
) {
    val choosingDevice = state.usbCandidates.isNotEmpty() || state.bleCandidates.isNotEmpty()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SupportingText(listOfNotNull(device?.transport?.label(), state.tourBoxStatus).joinToString(" · "))
        if (showProgress) LinearProgressIndicator(Modifier.fillMaxWidth())
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            extraAction()
            if (state.tourBoxConnected) {
                FilledTonalButton(onClick = { onDeviceAction(UiDeviceAction.DISCONNECT, null) }, enabled = ready) {
                    Text("断开连接")
                }
            } else if (!state.tourBoxConnecting && !choosingDevice) {
                connectionOptions()
            }
        }
        if (state.usbCandidates.isNotEmpty()) {
            Text("确认 USB 设备", style = MaterialTheme.typography.titleSmall)
            SupportingText("请确认实际插入的 TourBox 后选择。")
            state.usbCandidates.forEach { name ->
                FilledTonalButton(onClick = { onDeviceAction(UiDeviceAction.CONFIRM_USB, name) }, enabled = ready) {
                    Text(name)
                }
            }
        }
        if (state.bleCandidates.isNotEmpty()) {
            Text("选择蓝牙设备", style = MaterialTheme.typography.titleSmall)
            state.bleCandidates.forEach { name ->
                FilledTonalButton(onClick = { onDeviceAction(UiDeviceAction.CONFIRM_BLE, name) }, enabled = ready) {
                    Text(name)
                }
            }
        }
        if (state.tourBoxConnecting || choosingDevice || state.bleDiagnostics?.retrySeconds != null) {
            TextButton(onClick = { onDeviceAction(UiDeviceAction.CANCEL_CONNECTION, null) }, enabled = ready) {
                Text(if (state.bleDiagnostics?.retrySeconds != null) "停止重连" else "取消连接")
            }
        }
        TourBoxBluetoothDiagnostics(state)
    }
}

@Composable
internal fun TourBoxModelDialog(
    detected: TourBoxDiagramModel?,
    selected: TourBoxDiagramModel?,
    onDismiss: () -> Unit,
    onChoose: (TourBoxDiagramModel?) -> Unit,
) {
    KeyWeaveAlertDialog(
        onDismissRequest = onDismiss,
        title = "选择按键图型号",
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                for (model in listOf(null) + TourBoxDiagramModel.entries) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                            selected = model == selected, role = Role.RadioButton, onClick = { onChoose(model) },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = model == selected, onClick = null)
                        Text(model?.title ?: "自动识别 · ${detected?.title ?: "型号未知"}", Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
