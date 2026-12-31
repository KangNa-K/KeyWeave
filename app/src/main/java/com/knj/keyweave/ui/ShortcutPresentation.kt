@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.knj.keyweave.ui

import androidx.compose.runtime.compositionLocalOf
import com.knj.keyweave.model.ActionMenu

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Adjust
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.ShortcutSource
import com.knj.keyweave.model.TriggerGesture

internal val RuleRow.displayRule: Rule
    get() = if (rule.enabled) rule else fallback ?: rule

internal val RuleRow.displayAction: OutputAction get() = displayRule.action

internal fun Rule.outputLabel(menus: List<ActionMenu>): String = when (sendMode) {
    SendMode.STANDARD -> action.label(menus)
    SendMode.RELEASE -> "抬起发送 · ${action.label(menus)}"
    SendMode.AB -> "按下 A · ${action.label(menus)} → 松开 B · ${extraActions.single().label(menus)}"
    SendMode.ROTATION -> "轮换 · " + actions.joinToString(" → ") { it.label(menus) }
}

@Composable
internal fun RuleOutput(rule: Rule, compact: Boolean = false) {
    if (rule.sendMode == SendMode.STANDARD) ActionOutput(rule.action, compact)
    else Text(rule.outputLabel(LocalMenus.current), style = if (compact) MaterialTheme.typography.bodyMedium
        else MaterialTheme.typography.bodyLarge)
}

internal val RuleRow.bindingStatus: String?
    get() = when {
        inherited -> "继承全局"
        !rule.enabled && fallback != null -> "已停用覆盖 · 继承全局"
        !rule.enabled -> "已停用"
        else -> null
    }

internal val LocalMenus = compositionLocalOf<List<ActionMenu>> { emptyList() }

internal data class BindingPreview(val first: RuleRow, val additional: Int, val description: String)

internal fun List<RuleRow>.bindingPreview(menus: List<ActionMenu> = emptyList()): BindingPreview? {
    if (isEmpty()) return null
    val ordered = sortedBy { it.rule.trigger.gesture.ordinal }
    val description = ordered.joinToString(" · ") { row ->
        val gesture = row.rule.trigger.gesture
        val prefix = gesture.label().takeIf { gesture != TriggerGesture.PRESS || size > 1 }
        listOfNotNull(prefix, row.displayRule.outputLabel(menus), row.bindingStatus).joinToString(" ")
    }
    return BindingPreview(ordered.first(), size - 1, description)
}

private fun keycapLabel(code: Int) = if (code == KeyEvent.KEYCODE_SPACE) "Space" else keyLabel(code)

private val compactKeyMinWidth = 24.dp
private val compactKeyInset = 6.dp

@Composable
private fun compactKeyType() = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)

@Composable
internal fun Keycap(
    code: Int,
    compact: Boolean = false,
    selected: Boolean = false,
    accent: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    val fill = when {
        selected -> colors.primary
        accent -> colors.surfaceContainer
        else -> colors.surfaceContainerLow
    }
    val ink = when {
        selected -> colors.onPrimary
        accent -> colors.onPrimaryContainer
        else -> colors.onSurface
    }
    val edge = if (selected || accent) colors.primary.copy(alpha = .56f) else colors.outline.copy(alpha = .4f)
    Box(
        Modifier.background(edge, shape).padding(bottom = if (compact) 1.dp else 2.dp)
            .background(fill, shape).border(1.dp, edge, shape)
            .widthIn(min = if (compact) compactKeyMinWidth else 38.dp)
            .heightIn(min = if (compact) 22.dp else 36.dp)
            .padding(horizontal = if (compact) compactKeyInset else 11.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(keycapLabel(code), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = if (compact) compactKeyType() else MaterialTheme.typography.titleSmall)
    }
}

@Composable
internal fun ShortcutKeys(keys: List<Int>, compact: Boolean = false) {
    if (keys.isEmpty()) {
        SupportingText("未设置快捷键")
        return
    }
    FlowRow(
        Modifier.clearAndSetSemantics { contentDescription = keys.shortcutLabel() },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        keys.forEachIndexed { index, code ->
            if (index > 0) Text("+", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Keycap(code, compact)
        }
    }
}

@Composable
internal fun ShortcutName(source: ShortcutSource, compact: Boolean = false) {
    val app = LocalPresetApps.current.find { it.id == source.appId }
    Text(
        if (compact || app == null) source.name else "${app.name} · ${source.name}",
        style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall,
    )
}

@Composable
internal fun ActionOutput(action: OutputAction, compact: Boolean = false) {
    if (action is OutputAction.KeyStroke) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            action.source?.let { ShortcutName(it, compact) }
            ShortcutKeys(action.keys, compact)
            if (action.mode != KeyMode.TAP && action.mode != KeyMode.KEYBOARD) SupportingText(action.mode.label())
        }
    } else {
        Text(action.label(LocalMenus.current), style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun BindingRuleOutput(rule: Rule) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (rule.sendMode) {
            SendMode.STANDARD, SendMode.RELEASE -> BindingOutputRow(rule.action)
            SendMode.AB -> {
                BindingOutputRow(rule.action, "按下")
                rule.extraActions.firstOrNull()?.let { BindingOutputRow(it, "松开") }
            }
            SendMode.ROTATION -> rule.actions.forEachIndexed { index, action ->
                BindingOutputRow(action, "${index + 1}.")
            }
        }
    }
}

@Composable
private fun BindingOutputRow(action: OutputAction, step: String? = null) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (step != null) {
            Text(step, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        }
        BindingArrow()
        Box(Modifier.weight(1f, fill = false)) {
            if (action is OutputAction.KeyStroke) {
                ActionOutput(action)
            } else {
                val menu = (action as? OutputAction.OpenMenu)?.let { output ->
                    LocalMenus.current.firstOrNull { it.id == output.menuId }
                }
                val icon = when (action) {
                    is OutputAction.OpenMenu -> if (menu?.wheel == true) Icons.Outlined.Adjust else Icons.Outlined.Apps
                    is OutputAction.Macro -> Icons.Outlined.SmartToy
                    is OutputAction.System -> Icons.Outlined.Settings
                    is OutputAction.Touch, is OutputAction.PendingTouch -> Icons.Outlined.TouchApp
                    is OutputAction.Q36MotionDial, is OutputAction.GyroMouseDrag -> Icons.Outlined.Gesture
                    else -> Icons.AutoMirrored.Outlined.ArrowForward
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(icon, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                    Column {
                        Text(menu?.name ?: action.label(), style = MaterialTheme.typography.titleSmall)
                        if (menu != null) {
                            val type = if (menu.wheel) "环形工具轮" else "自定义菜单"
                            SupportingText(if (menu.enabled) type else "$type · 已停用")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CompactBinding(preview: BindingPreview, accent: Boolean, color: Color, direction: String? = null) {
    val row = preview.first
    val output = row.displayAction
    val gesture = row.rule.trigger.gesture.takeIf { it != TriggerGesture.PRESS }?.label()
    val type = MaterialTheme.typography.labelMedium
    val colors = MaterialTheme.colorScheme
    val inherited = row.inherited || (!row.rule.enabled && row.fallback != null)
    val disabled = !row.displayRule.enabled
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val prefix = listOfNotNull(direction, gesture).joinToString(" ")
        if (prefix.isNotEmpty()) Text(prefix, style = type, color = color, maxLines = 1)
        if (disabled || inherited) {
            Icon(if (disabled) Icons.Outlined.Block else Icons.Outlined.Public,
                row.bindingStatus, Modifier.size(14.dp), tint = color)
        }
        BoxWithConstraints(Modifier.weight(1f, fill = false)) {
            val keys = (output as? OutputAction.KeyStroke)?.keys
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val keyType = compactKeyType()
            val fits = row.displayRule.sendMode == SendMode.STANDARD && !keys.isNullOrEmpty() && output.source == null &&
                (output.mode == KeyMode.TAP || output.mode == KeyMode.KEYBOARD) && !disabled &&
                with(density) {
                    keys.sumOf { code ->
                        maxOf(compactKeyMinWidth.roundToPx(),
                            measurer.measure(keycapLabel(code), keyType).size.width + 2 * compactKeyInset.roundToPx())
                    } + (keys.size - 1) * (measurer.measure("+", type).size.width + 2 * 4.dp.roundToPx()) <= constraints.maxWidth
                }
            if (fits) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    keys.forEachIndexed { index, code ->
                        if (index > 0) Text("+", style = type, color = color)
                        Keycap(code, compact = true, accent = accent)
                    }
                }
            } else {
                val source = (output as? OutputAction.KeyStroke)?.source
                val summary = if (row.displayRule.sendMode != SendMode.STANDARD) {
                    row.displayRule.outputLabel(LocalMenus.current)
                } else if (source != null) {
                    val mode = output.mode.takeUnless { it == KeyMode.TAP || it == KeyMode.KEYBOARD }?.label()
                    listOfNotNull(source.name, mode).joinToString(" · ")
                } else output.label(LocalMenus.current)
                Text(summary, style = type, color = if (disabled) colors.onSurfaceVariant else color,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (preview.additional > 0) {
            val fill = if (accent) colors.surfaceContainer else colors.surfaceContainerHigh
            Text("+${preview.additional}", Modifier.background(fill, RoundedCornerShape(6.dp)).padding(horizontal = 4.dp),
                style = type, color = color, maxLines = 1)
        }
    }
}
