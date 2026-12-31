@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.knj.keyweave.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AdsClick
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.TriggerGesture

@Composable
internal fun BindingDetailHeader(
    control: String,
    backEnabled: Boolean,
    backLabel: String,
    onBack: () -> Unit,
    prefix: String? = null,
    signal: String? = null,
    controlHeroKey: String? = null,
    prefixHeroKey: String? = null,
) {
    val title = listOfNotNull(prefix, control).joinToString(" → ")
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = onBack, enabled = backEnabled) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = backLabel)
        }
        FlowRow(
            Modifier.weight(1f).clearAndSetSemantics {
                heading()
                contentDescription = listOfNotNull(title, signal).joinToString(" · ")
            },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (prefix != null) {
                BindingIdentityKey(prefix, prefixHeroKey)
                BindingArrow()
            }
            BindingIdentityKey(control, controlHeroKey)
            if (signal != null) SupportingText(signal)
        }
    }
}

@Composable
private fun BindingIdentityKey(label: String, heroKey: String?) {
    val colors = MaterialTheme.colorScheme
    BindingHeroAnchorIf(heroKey, BindingHeroEndpoint.TARGET) {
        Box(
            Modifier.widthIn(min = 40.dp).heightIn(min = 40.dp)
                .background(colors.primaryContainer, MaterialTheme.shapes.small)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = colors.onPrimaryContainer, style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun BindingGestureSlots(
    rows: List<RuleRow>,
    rotary: Boolean,
    ready: Boolean,
    group: String?,
    cornerParent: NestedCorners,
    heroKey: ((TriggerGesture, RuleRow?) -> String)? = null,
    onEdit: (TriggerGesture, RuleRow?) -> Unit,
) {
    val available = TriggerGesture.entries.filterNot { rotary && it == TriggerGesture.LONG_PRESS }
    val byGesture = rows.associateBy { it.rule.trigger.gesture }
    val present = available.filter { it in byGesture }
    val missing = available.filterNot { it in byGesture }
    val colors = MaterialTheme.colorScheme
    val addList = cornerParent.child(MaterialTheme.shapes.medium)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        present.forEach { gesture ->
            val row = byGesture.getValue(gesture)
            BoundActionCard(gesture, row, ready, group, cornerParent, heroKey?.invoke(gesture, row)) {
                onEdit(gesture, row)
            }
        }
        if (missing.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth().then(addList.modifier),
                shape = addList.shape,
                color = colors.surfaceContainerLow,
                border = BorderStroke(1.dp, colors.outlineVariant),
            ) {
                Column {
                    missing.forEachIndexed { index, gesture ->
                        if (index > 0) HorizontalDivider()
                        val highlight = present.isEmpty() && gesture == TriggerGesture.PRESS
                        BindingHeroAnchorIf(heroKey?.invoke(gesture, null), BindingHeroEndpoint.SOURCE) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                    .background(if (highlight && ready) colors.primaryContainer else colors.surfaceContainerLow)
                                    .clickable(enabled = ready, role = Role.Button, onClick = { onEdit(gesture, null) })
                                    .semantics {
                                        contentDescription = bindingOperation(group, gesture, "添加绑定")
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val tone = if (highlight && ready) colors.onPrimaryContainer else colors.onSurfaceVariant
                                GestureIcon(gesture, tone)
                                Text(gesture.label(), Modifier.weight(1f), color = tone,
                                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                if (ready) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        val accent = if (highlight) colors.onPrimaryContainer else colors.primary
                                        Icon(Icons.Outlined.Add, null, Modifier.size(16.dp), tint = accent)
                                        Text("添加", color = accent, style = MaterialTheme.typography.labelLarge)
                                    }
                                } else Text("未绑定", color = tone, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
        if (present.any { it != TriggerGesture.PRESS }) {
            SupportingText("已启用多手势识别，普通动作需要等待手势判定。")
        }
    }
}

@Composable
private fun BoundActionCard(
    gesture: TriggerGesture,
    row: RuleRow,
    ready: Boolean,
    group: String?,
    cornerParent: NestedCorners,
    heroKey: String?,
    onEdit: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val rule = row.displayRule
    val card = cornerParent.child(MaterialTheme.shapes.medium)
    val operation = if (row.inherited) "查看继承" else "编辑绑定"
    val gestureLabel = if (gesture == TriggerGesture.PRESS && rule.sendMode == SendMode.RELEASE) {
        "单击"
    } else gesture.label()
    BindingHeroAnchorIf(heroKey, BindingHeroEndpoint.SOURCE, Modifier.fillMaxWidth().then(card.modifier)) {
        Surface(
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = listOfNotNull(group, gestureLabel, operation).joinToString(" · ")
                onClick(label = operation, action = null)
            },
            onClick = onEdit,
            enabled = ready,
            shape = card.shape,
            color = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, colors.outlineVariant),
        ) {
            Column(
                Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GestureIcon(gesture, colors.onSurfaceVariant)
                        Text(gestureLabel, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    if (rule.sendMode != SendMode.STANDARD) {
                        Text(rule.sendMode.label,
                            Modifier.background(colors.primaryContainer, MaterialTheme.shapes.small)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            color = colors.onPrimaryContainer, style = MaterialTheme.typography.labelMedium)
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        rule.feedbackLabel?.takeIf { it.isNotBlank() }?.let { label ->
                            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                                color = colors.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        BindingRuleOutput(rule)
                    }
                    if (ready) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                if (row.inherited) Icons.AutoMirrored.Outlined.KeyboardArrowRight else Icons.Outlined.Edit,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = colors.onSurfaceVariant,
                            )
                            Text(
                                if (row.inherited) "查看" else "编辑",
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
                row.overviewStatus?.let { status ->
                    Text(status,
                        Modifier.background(colors.secondaryContainer, MaterialTheme.shapes.small)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        color = if (row.rule.enabled) colors.onSecondaryContainer else colors.error,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

private fun bindingOperation(group: String?, gesture: TriggerGesture, operation: String) =
    listOfNotNull(group, gesture.label(), operation).joinToString(" · ")

@Composable
private fun GestureIcon(gesture: TriggerGesture, tint: Color) {
    val icon = when (gesture) {
        TriggerGesture.PRESS -> Icons.Outlined.TouchApp
        TriggerGesture.DOUBLE -> Icons.Outlined.AdsClick
        TriggerGesture.LONG_PRESS -> Icons.Outlined.Timer
    }
    Icon(icon, null, Modifier.size(18.dp), tint = tint)
}

@Composable
internal fun BindingArrow() {
    Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(16.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant)
}
