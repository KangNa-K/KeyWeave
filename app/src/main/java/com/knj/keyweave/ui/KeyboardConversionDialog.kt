package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.OutputAction

@Composable
internal fun KeyboardConversionDialog(
    session: KeyboardConversionSession,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    val candidates = remember(session) {
        session.expectedProfile.keyboardConversionCandidates(session.device, session.scope)
    }
    var selected by remember(session) {
        mutableStateOf<Set<String>>(candidates.defaultKeyboardConversionSelection())
    }
    KeyWeaveFormDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = "批量转换为普通键盘",
        size = DialogSize.Details,
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    listOf(session.device.name, session.scopeName, session.planName).joinToString(" · "),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (candidates.isEmpty()) {
                    SupportingText("当前范围内没有可转换的按键映射。")
                    SupportingText("旋钮、滚轮方向、菜单、宏、AB 模式、抬起发送和多手势映射不会出现在这里。")
                } else {
                    val allSelected = candidates.all { it.rule.id in selected }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("conversionSelectAll")
                            .toggleable(allSelected, enabled = !busy, role = Role.Checkbox) { checked ->
                                selected = if (checked) candidates.mapTo(linkedSetOf()) { it.rule.id } else linkedSetOf()
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(allSelected, onCheckedChange = null, enabled = !busy)
                        Text("全选", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
                    }
                    candidates.forEach { candidate ->
                        val action = candidate.rule.action as OutputAction.KeyStroke
                        val checked = candidate.rule.id in selected
                        val trigger = candidate.rule.trigger
                        val control = listOfNotNull(trigger.prefixControl?.label(), trigger.control.label())
                            .joinToString(" → ")
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("conversionOption:${candidate.rule.id}")
                                .toggleable(checked, enabled = !busy, role = Role.Checkbox) { value ->
                                    selected = if (value) selected + candidate.rule.id else selected - candidate.rule.id
                                }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(checked, onCheckedChange = null, enabled = !busy)
                            Text(control, Modifier.weight(1.2f), style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(action.keys.shortcutLabel(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(action.mode.label(), Modifier.weight(.65f), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text("已选择 ${selected.size} 项", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary)
                    if (selected.isNotEmpty()) {
                        HorizontalDivider()
                        Text("转换预览", style = MaterialTheme.typography.titleSmall)
                        candidates.filter { it.rule.id in selected }.forEach { candidate ->
                            val action = candidate.rule.action as OutputAction.KeyStroke
                            val trigger = candidate.rule.trigger
                            val control = listOfNotNull(trigger.prefixControl?.label(), trigger.control.label())
                                .joinToString(" → ")
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("$control · ${action.keys.shortcutLabel()}", style = MaterialTheme.typography.bodyMedium)
                                SupportingText("${action.mode.label()} → 普通键盘")
                            }
                        }
                    }
                }
                error?.let { ErrorMessage(it) }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selected.toSet()) }, enabled = !busy && selected.isNotEmpty()) {
                Text(if (busy) "正在转换" else "确认转换")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}
