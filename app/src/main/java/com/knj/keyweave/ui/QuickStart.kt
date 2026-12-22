package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.allRules
import com.knj.keyweave.runtime.RuleRouter
import com.knj.keyweave.tourbox.TourBoxControl

internal fun UiState.needsQuickStart(profile: Profile, deviceId: String?): Boolean {
    if (profile.rules.isNotEmpty() || profile.scopedPlans.isNotEmpty()) return false
    if (!devicesLoaded || accessibility.waiting) return false
    return !accessibilityReady || devices.none {
        it.connected && !it.needsConfirmation && (deviceId == null || it.identity.id == deviceId)
    }
}

@Composable
internal fun FirstDeviceSetup(
    model: TourBoxDiagramModel,
    ready: Boolean,
    onConnect: () -> Unit,
    onPreview: (TourBoxControl) -> Unit,
) {
    ManagementPanel(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        ) {
            Text("连接第一台设备", style = MaterialTheme.typography.headlineSmall)
            SupportingText("连接手柄、键盘或 TourBox，试按后即可配置动作。")
            Button(onClick = onConnect, enabled = ready) { Text("连接设备并试按") }
            TourBoxDeviceImage(
                model, selectedControl = null, enabled = ready,
                modifier = Modifier.padding(top = 12.dp).widthIn(max = 300.dp),
                onChooseControl = onPreview,
            )
            SupportingText("${model.title} · 点按图中按键预览")
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun QuickStart(
    state: UiState,
    profile: Profile,
    scopes: List<WorkbenchChoice>,
    scope: String?,
    sample: UiLearnedInput?,
    ready: Boolean,
    onScope: (String?) -> Unit,
    onProbe: () -> Unit,
    onEdit: (UiLearnedInput) -> Unit,
    onAccess: (UiAccess) -> Unit,
    onResume: () -> Unit,
) {
    val matches = remember(profile, sample, scope) {
        if (sample == null) emptyList() else RuleRouter().apply { updateProfile(profile) }
            .preview(sample.device, sample.control, scope)
    }
    Panel {
        SectionTitle("试按预览 · ${profile.name}")
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WorkbenchPicker("试按范围", scopes, scope, ready, onScope)
            FilledTonalButton(onProbe, enabled = ready && (state.accessibilityReady || state.tourBoxConnected)) {
                Text(if (sample == null) "开始试按" else "再次试按")
            }
        }
        SupportingText("按下任一设备的按键或转动旋钮，仅预览所选范围的预计动作，试按不会执行映射。")
        if (sample != null) {
            DiagnosticLine("试按输入", "${sample.device.name} · ${sample.control.label()}")
            val device = state.devices.firstOrNull { it.identity.id == sample.device.id }
            when {
                device?.needsConfirmation == true -> SupportingText("请先在待确认列表中选择并确认这台设备，再重新试按。")
                device?.connected != true -> SupportingText("设备已断开，请重新连接后试按。")
                else -> {
                    if (matches.isEmpty()) DiagnosticLine("预计动作", "此范围没有生效的绑定")
                    matches.forEach { rule ->
                        val origin = if (rule.packageName == null) "全局" else "应用专属"
                        DiagnosticLine("预计动作", "${rule.outputLabel(profile.menus)} · $origin · ${rule.trigger.label()}")
                    }
                    TextButton({ onEdit(sample) }, enabled = ready) { Text("配置此键") }
                }
            }
        }
        HorizontalDivider()
        DiagnosticLine("映射服务", if (state.config.paused) "已暂停" else state.accessibility.label)
        if (state.config.paused) {
            FilledTonalButton(onResume, enabled = ready) { Text("恢复映射") }
        }
        if (!state.accessibilityReady) {
            SupportingText(when (state.accessibility) {
                AccessibilityStatus.DISCONNECTED -> "无障碍已开启，服务连接中断。检查后台限制后，重新开关 KeyWeave 服务。"
                AccessibilityStatus.CONNECTING -> "已开启无障碍，正在等待系统连接。"
                AccessibilityStatus.CHECKING -> "正在检查无障碍服务。"
                else -> "在无障碍设置的已安装应用中开启 KeyWeave，用于接收外接键盘输入和识别前台应用。"
            })
            FilledTonalButton({ onAccess(UiAccess.ACCESSIBILITY) }, enabled = ready && !state.accessibility.waiting) {
                Text(state.accessibility.action)
            }
        }
        if (state.backgroundRestricted) {
            TextButton({ onAccess(UiAccess.BATTERY) }, enabled = ready) { Text("后台受限 · 检查电池设置") }
        }
        DiagnosticLine("键盘输出", when {
            state.keyboardReady -> "Shizuku 已就绪"
            else -> state.keyboardStatus ?: "发送快捷键和键盘宏需要 Shizuku"
        })
        if (!state.keyboardReady) {
            TextButton({ onAccess(UiAccess.SHIZUKU) }, enabled = ready) { Text("连接 Shizuku") }
        }
        state.coexistenceWarning?.let { ErrorMessage(it) }
    }
}

@Composable
internal fun DiagnosticDetails(diagnostic: UiDiagnostic, profile: Profile?) {
    DiagnosticLine("实体输入", diagnostic.input ?: "未收到")
    DiagnosticLine("目标应用", diagnostic.targetPackage ?: "未识别")
    DiagnosticLine("命中映射", diagnostic.matchedRule ?: "未命中")
    profile?.allRules?.firstOrNull { it.id == diagnostic.ruleId }?.let { rule ->
        DiagnosticLine("当前绑定", "${rule.trigger.label()} → ${rule.outputLabel(profile.menus)}")
    }
    DiagnosticLine("执行结果", diagnostic.result ?: "待执行")
}
