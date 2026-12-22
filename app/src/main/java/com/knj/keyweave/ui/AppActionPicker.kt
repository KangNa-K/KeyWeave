package com.knj.keyweave.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.presets.AppShortcut
import com.knj.keyweave.presets.PresetApp
import com.knj.keyweave.presets.stroke

@Composable
internal fun AppActionPicker(app: PresetApp, onDismiss: () -> Unit, tapOnly: Boolean = false, onSelect: (AppShortcut) -> Unit) {
    key(app.id) {
        ActionList(app, tapOnly, onSwitch = null, onDismiss = onDismiss, onSelect = onSelect)
    }
}

@Composable
internal fun SoftwareActionButton(
    packageName: String?,
    enabled: Boolean,
    tapOnly: Boolean,
    label: String = "软件动作",
    onSelect: (OutputAction.KeyStroke) -> Unit,
) {
    PresetButton(label, packageName, enabled, LocalPresetApps.current) { app, switch, close ->
        val config = LocalPresetConfig.current
        ActionList(app, tapOnly, switch, close) { action ->
            onSelect(app.stroke(action, config))
            close()
        }
    }
}

@Composable
internal fun RotaryPairButton(draft: MappingDraft, enabled: Boolean, onChange: (MappingDraft) -> Unit) {
    val apps = LocalPresetApps.current
    val pairedApps = remember(apps) { apps.filter { it.pairs.isNotEmpty() } }
    PresetButton("双向动作", draft.packageName, enabled, pairedApps) { app, switch, close ->
        val config = LocalPresetConfig.current
        val actions = remember(app) { app.actions.associateBy { it.id } }
        val current = requireNotNull(draft.control).label()
        val other = requireNotNull(draft.oppositeTrigger).control.label()
        val negativeLabel = if (draft.positiveDirection) other else current
        val positiveLabel = if (draft.positiveDirection) current else other
        PickerDialog("${app.name} · 双向动作", "搜索双向动作", close, switch) { query ->
            val pairs = app.pairs.filter { pair ->
                val negative = actions[pair.negative]
                val positive = actions[pair.positive]
                negative != null && positive != null && (pair.name.contains(query, true) ||
                    negative.name.contains(query, true) || positive.name.contains(query, true))
            }
            if (pairs.isEmpty()) item { SupportingText("没有匹配的双向动作") }
            items(pairs) { pair ->
                val negative = app.stroke(actions.getValue(pair.negative), config)
                val positive = app.stroke(actions.getValue(pair.positive), config)
                PickerRow(pair.name, onClick = {
                    onChange(draft.withPair(pair.name, negative, positive, config))
                    close()
                }) {
                    SupportingText("$negativeLabel · ${negative.label()}")
                    SupportingText("$positiveLabel · ${positive.label()}")
                }
            }
        }
    }
}

@Composable
private fun PresetButton(
    label: String,
    packageName: String?,
    enabled: Boolean,
    apps: List<PresetApp>,
    picker: @Composable (PresetApp, () -> Unit, () -> Unit) -> Unit,
) {
    if (apps.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    var appId by rememberSaveable { mutableStateOf<String?>(null) }
    FilledTonalButton(
        onClick = {
            appId = apps.singleOrNull { packageName != null && packageName in it.packages }?.id
            open = true
        },
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
    ) { Text(label) }
    if (!open || !enabled) return
    val app = apps.find { it.id == appId }
    val close = { open = false }
    key(app?.id) {
        if (app == null) {
            PickerDialog("选择软件", "搜索软件、别名或包名", close) { query ->
                val matches = apps.filter { candidate ->
                    candidate.name.contains(query, true) || candidate.category.contains(query, true) ||
                        candidate.aliases.any { it.contains(query, true) } ||
                        candidate.packages.any { it.contains(query, true) }
                }
                if (matches.isEmpty()) item { SupportingText("没有匹配的软件") }
                items(matches, key = { it.id }) { candidate ->
                    PickerRow(candidate.name, onClick = { appId = candidate.id }) {
                        SupportingText("${candidate.category} · ${candidate.actions.size} 个动作")
                    }
                }
            }
        } else {
            picker(app, { appId = null }, close)
        }
    }
}

@Composable
private fun ActionList(
    app: PresetApp,
    tapOnly: Boolean,
    onSwitch: (() -> Unit)?,
    onDismiss: () -> Unit,
    onSelect: (AppShortcut) -> Unit,
) {
    val config = LocalPresetConfig.current
    val actions = remember(app, tapOnly) { app.actions.filter { !tapOnly || it.mode == KeyMode.TAP } }
    val categories = remember(actions) { actions.map { it.category }.distinct() }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    val strokes = remember(app, config.shortcutOverrides[app.id]) {
        app.actions.associate { it.id to app.stroke(it, config) }
    }
    PickerDialog(app.name, "搜索动作、分类或快捷键", onDismiss, onSwitch) { query ->
        if (categories.size > 1) item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(category == null, { category = null }, { Text("全部") }) }
                items(categories) { group ->
                    FilterChip(category == group, { category = group }, { Text(group) })
                }
            }
        }
        val shortcutQuery = query.replace(" ", "")
        val matches = actions.filter { action ->
            (category == null || category == action.category) &&
                (action.name.contains(query, true) || action.category.contains(query, true) ||
                    strokes.getValue(action.id).keys.shortcutLabel().replace(" ", "").contains(shortcutQuery, true))
        }
        if (matches.isEmpty()) item { SupportingText("没有匹配的动作") }
        items(matches, key = { it.id }) { action ->
            val stroke = strokes.getValue(action.id)
            PickerRow(action.name, onClick = { onSelect(action) }) {
                SupportingText("${action.category} · ${stroke.mode.label()}")
                ShortcutKeys(stroke.keys, compact = true)
            }
        }
    }
}

@Composable
internal fun PickerDialog(
    title: String,
    searchLabel: String,
    onDismiss: () -> Unit,
    onSwitch: (() -> Unit)? = null,
    content: LazyListScope.(String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.dialogSize(DialogSize.Picker),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            BoxWithConstraints {
                val short = maxHeight < 210.dp * LocalDensity.current.fontScale
                val sideBySide = short && maxWidth >= 440.dp
                val results: @Composable (Modifier) -> Unit = { modifier ->
                    key(query.trim()) {
                        LazyColumn(modifier) { content(query.trim()) }
                    }
                }
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = if (short) 4.dp else 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!short) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (onSwitch != null) TextButton(onClick = onSwitch) { Text("切换软件") }
                                TextButton(onClick = onDismiss) { Text("取消") }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true,
                                label = { Text(searchLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                shape = MaterialTheme.shapes.small)
                            if (short) TextButton(onClick = onDismiss) { Text("取消") }
                        }
                        if (!sideBySide) results(Modifier.weight(1f).fillMaxWidth())
                    }
                    if (sideBySide) results(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PickerRow(title: String, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        content()
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}
