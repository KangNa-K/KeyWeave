package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.knj.keyweave.BuildConfig
import com.knj.keyweave.update.AppUpdateController
import com.knj.keyweave.update.AppUpdateState

@Composable
internal fun SettingsHeader() {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 700.dp && maxWidth.value / LocalDensity.current.fontScale >= 640f
        Row(
            Modifier.fillMaxWidth().padding(horizontal = if (wide) 24.dp else 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("设置与更新", Modifier.weight(1f),
                style = if (wide) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
            if (wide) SupportingText("KeyWeave ${BuildConfig.VERSION_NAME}")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UpdatePanel(controller: AppUpdateController) {
    val state by controller.state.collectAsState()
    val manifest = state.manifest
    SettingsPanel {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionTitle("软件更新")
                SupportingText("当前版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）")
            }
            FilledTonalButton(
                onClick = { controller.check() },
                enabled = !state.checking && !state.downloading && !state.preparing,
            ) { Text(if (state.checking) "检查中…" else "检查更新") }
        }
        if (manifest != null) {
            Text("新版本 ${manifest.versionName}（${manifest.versionCode}）",
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            SupportingText("更新来源：GitHub · KangNa-K/KeyWeave-updates")
            if (manifest.notes.isNotBlank()) SupportingText(manifest.notes)
        }
        if (state.downloading) {
            LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
            SupportingText("正在下载 ${state.progress}%")
        }
        state.message?.let { SupportingText(it) }
        if (manifest != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = { if (state.readyApk != null) controller.installReady() else controller.downloadAndInstall() },
                enabled = !state.checking && !state.downloading && !state.preparing,
            ) { Text(updateAction(state)) }
            if (state.downloading) TextButton(onClick = controller::cancelDownload) { Text("取消下载") }
        }
    }
}

@Composable
internal fun UpdateNotice(controller: AppUpdateController) {
    val state by controller.state.collectAsState()
    UpdateNotice(state, onLater = controller::later, onUpdate = {
        if (state.readyApk != null) controller.installReady() else controller.downloadAndInstall()
    })
}

@Composable
internal fun UpdateNotice(state: AppUpdateState, onLater: () -> Unit, onUpdate: () -> Unit) {
    val manifest = state.manifest ?: return
    if (!state.noticeVisible) return
    KeyWeaveAlertDialog(
        size = DialogSize.Details,
        onDismissRequest = onLater,
        title = "发现新版本",
        text = {
            BoxWithConstraints {
                val compact = maxHeight < 110.dp * LocalDensity.current.fontScale
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(
                        Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("KeyWeave ${manifest.versionName}（${manifest.versionCode}）", style = MaterialTheme.typography.titleMedium)
                        SupportingText("当前版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）")
                        if (manifest.notes.isNotBlank()) Text(manifest.notes)
                        SupportingText("更新来源：GitHub · KangNa-K/KeyWeave-updates")
                        if (compact) UpdateStatus(state)
                    }
                    if (!compact) UpdateStatus(state)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onUpdate,
                enabled = !state.checking && !state.downloading && !state.preparing,
            ) { Text(updateAction(state)) }
        },
        dismissButton = { TextButton(onClick = onLater) { Text("稍后提醒") } },
    )
}

@Composable
private fun UpdateStatus(state: AppUpdateState) {
    if (state.downloading) {
        LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
        Text("正在下载 ${state.progress}%")
    } else if (state.preparing) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("正在准备安装…")
    }
    state.message?.let { Text(it) }
}

private fun updateAction(state: AppUpdateState): String = when {
    state.preparing -> "正在准备安装…"
    state.downloading -> "正在下载…"
    state.readyApk != null -> "安装更新"
    else -> "下载并安装"
}
