package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.allRules
import com.knj.keyweave.runtime.RuleRouter

internal fun UiState.needsQuickStart(profile: Profile, deviceId: String?): Boolean {
    if (profile.rules.isNotEmpty() || profile.scopedPlans.isNotEmpty()) return false
    if (!devicesLoaded || accessibility.waiting) return false
    return !accessibilityReady || devices.none {
        it.connected && !it.needsConfirmation && (deviceId == null || it.identity.id == deviceId)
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
    val connected = state.devices.filter { it.connected }
    val matches = remember(profile, sample, scope) {
        if (sample == null) emptyList() else RuleRouter().apply { updateProfile(profile) }
            .preview(sample.device, sample.control, scope)
    }
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionTitle("快速开始 · ${profile.name}")
            if (connected.isNotEmpty()) {
                SupportingText(connected.joinToString("、", prefix = "已连接 · ") { it.identity.name })
            }
        }
        if (connected.isEmpty()) {
            SupportingText("键盘或手柄可通过 USB 或系统蓝牙连接。需要单独选择连接方式的设备，请在下方操作。")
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
        if (state.config.paused) {
            FilledTonalButton(onResume, enabled = ready) { Text("映射已暂停 · 恢复映射") }
        }
        HorizontalDivider()
        SupportingText("按键或转动旋钮，预览所选范围的绑定。试按时仅识别输入。")
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WorkbenchPicker("试按范围", scopes, scope, ready, onScope)
            FilledTonalButton(onProbe, enabled = ready && (state.accessibilityReady || state.tourBoxConnected)) {
                Text(if (sample == null) "开始试按" else "再次试按")
            }
        }
        if (sample != null) {
            Text("${sample.device.name} · ${sample.control.label()}")
            val device = connected.firstOrNull { it.identity.id == sample.device.id }
            when {
                device == null -> SupportingText("设备已断开，请重新连接后试按。")
                device.needsConfirmation -> SupportingText("检测到同型号设备，请在下方确认设备后重新试按。")
                else -> {
                    if (matches.isEmpty()) SupportingText("此范围没有生效的绑定，可检查规则和菜单开关或配置此键。")
                    matches.forEach { rule ->
                        val origin = if (rule.packageName == null) "全局" else "应用专属"
                        SupportingText("$origin · ${rule.trigger.label()} → ${rule.outputLabel(profile.menus)}")
                    }
                    TextButton({ onEdit(sample) }, enabled = ready) { Text("配置此键") }
                }
            }
        }
        val actions = if (sample == null) profile.rules.filter { it.enabled } else matches
        if (!state.keyboardReady && actions.any { rule ->
                rule.actions.any {
                    it is OutputAction.KeyStroke || it is OutputAction.Macro || it is OutputAction.Q36MotionDial
                }
            }) {
            SupportingText("发送快捷键需要 Shizuku。启动服务后，允许 KeyWeave 使用。")
            state.keyboardStatus?.let { SupportingText(it) }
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
