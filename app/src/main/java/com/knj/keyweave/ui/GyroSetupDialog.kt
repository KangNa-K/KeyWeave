package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport

@Composable
internal fun GyroSetupDialog(host: UiHost, state: UiState, menuId: String?, dismiss: () -> Unit) {
    val devices = state.devices.filter { it.connected && it.identity.transport == Transport.HID }
        .map { it.identity }.distinctBy { it.id }
    var selected by remember(menuId) { mutableStateOf<DeviceIdentity?>(devices.singleOrNull()) }

    LaunchedEffect(devices) {
        if (selected == null) selected = devices.singleOrNull()
    }

    val device = selected
    if (device != null) {
        key(device.id, menuId) {
            val rumbleStatus = state.joyConRumbleStatus[device.id]
            HidDialog(
                host = host,
                state = state,
                device = device,
                connected = devices.any { it.id == device.id },
                rumbleAvailable = rumbleStatus?.available == true,
                rumbleStatus = rumbleStatus?.message,
                onTestRumble = host::testJoyConRumble,
                dismiss = dismiss,
                initialGyroMenuId = menuId,
                initiallyShowGyro = true,
            )
        }
    } else {
        KeyWeaveAlertDialog(
            onDismissRequest = dismiss,
            title = "KeyWeave 体感控制设置",
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (devices.isEmpty()) {
                        Text("请先通过 USB 或蓝牙连接带陀螺仪的 HID 设备，连接后可在这里设置。")
                    } else {
                        Text("选择要设置的已连接 HID 设备")
                        devices.forEach { candidate ->
                            OutlinedButton(onClick = { selected = candidate }, modifier = Modifier.fillMaxWidth()) {
                                Text(candidate.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = dismiss) { Text("关闭") } },
        )
    }
}
