@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.knj.keyweave.ui

import com.knj.keyweave.model.allRules
import com.knj.keyweave.model.pendingTasks

import android.view.KeyEvent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.knj.keyweave.model.DeviceIdentity
import kotlinx.coroutines.CancellationException

private val packagePattern = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")

@Composable
internal fun HardwareCaptureButton(
    enabled: Boolean,
    capturing: Boolean,
    compact: Boolean = false,
    idleLabel: String = "录入按钮",
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val label = if (capturing) "等待按键…" else idleLabel
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled && !capturing,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = if (compact) 10.dp else 16.dp, vertical = 8.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = colors.primaryContainer,
            contentColor = colors.onPrimaryContainer,
            disabledContainerColor = if (capturing) colors.primary else colors.surfaceContainerHigh,
            disabledContentColor = if (capturing) colors.onPrimary else colors.onSurface.copy(alpha = 0.38f),
        ),
    ) {
        Icon(Icons.Default.Add, label.takeIf { compact }, Modifier.size(20.dp))
        if (!compact) Text(label, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
internal fun JoyConDialogInput() {
    val view = androidx.compose.ui.platform.LocalView.current
    val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
    val app = view.context.applicationContext as? com.knj.keyweave.MapperApplication
    androidx.compose.runtime.DisposableEffect(window, app) {
        val previous = window?.callback
        if (previous == null || app == null) return@DisposableEffect onDispose {}
        val callback = object : android.view.Window.Callback by previous {
            override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean =
                app.runtime.handleJoystick(event) || previous.dispatchGenericMotionEvent(event)
        }
        window.callback = callback
        onDispose { if (window.callback === callback) window.callback = previous }
    }
}

@Composable
internal fun InputRecordingDialog(prompt: String, device: DeviceIdentity?, progress: String? = null, onCancel: () -> Unit) {
    KeyWeaveAlertDialog(
        onDismissRequest = onCancel,
        title = "正在录入",
        text = {
            JoyConDialogInput()
            Row(Modifier.verticalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (device != null) SupportingText("${device.name} · ${device.transport.label()}")
                    Text(prompt)
                    if (progress != null) SupportingText(progress)
                }
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text("取消") } },
    )
}

@Composable
internal fun AppPicker(
    load: suspend () -> List<UiApp>,
    configured: List<String>,
    onDismiss: () -> Unit,
    onPick: (UiApp) -> Unit,
) {
    var loaded by remember { mutableStateOf<List<UiApp>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try {
            loaded = load()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "读取应用列表失败。"
            loaded = emptyList()
        }
    }
    val apps = remember(loaded, configured) {
        (loaded.orEmpty() + configured.map { UiApp(it, it) }).distinctBy { it.packageName }.sortedBy { it.label }
    }
    PickerDialog("选择应用", "应用名称或包名", onDismiss) { input ->
        val filtered = apps.filter { app ->
            app.label.contains(input, ignoreCase = true) || app.packageName.contains(input, ignoreCase = true)
        }
        val manual = input.takeIf { packagePattern.matches(it) }
        if (manual != null) item {
            Button(onClick = { onPick(apps.firstOrNull { it.packageName == manual } ?: UiApp(manual, manual)) }) {
                Text("使用此包名")
            }
        }
        error?.let { message -> item { ErrorMessage(message) } }
        if (loaded == null) {
            item { CircularProgressIndicator() }
        } else if (filtered.isEmpty() && manual == null) {
            item { SupportingText("未找到匹配的应用，也可输入完整包名。") }
        } else {
            items(filtered, key = { it.packageName }) { app ->
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = { onPick(app) }).padding(vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppIcon(app.packageName, app.label, Modifier.size(40.dp))
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = MaterialTheme.typography.titleSmall)
                        if (app.label != app.packageName) SupportingText(app.packageName)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

internal val shortcutKeyGroups = listOf(
    "修饰键" to listOf(
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_SHIFT_LEFT,
        KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_FUNCTION,
        KeyEvent.KEYCODE_CTRL_RIGHT, KeyEvent.KEYCODE_ALT_RIGHT, KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_META_RIGHT,
    ),
    "字母" to (KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z).toList(),
    "数字" to (KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9).toList(),
    "标点与符号" to listOf(
        KeyEvent.KEYCODE_GRAVE, KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_EQUALS,
        KeyEvent.KEYCODE_LEFT_BRACKET, KeyEvent.KEYCODE_RIGHT_BRACKET, KeyEvent.KEYCODE_BACKSLASH,
        KeyEvent.KEYCODE_SEMICOLON, KeyEvent.KEYCODE_APOSTROPHE,
        KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_PERIOD, KeyEvent.KEYCODE_SLASH,
        KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_AT, KeyEvent.KEYCODE_POUND, KeyEvent.KEYCODE_STAR,
    ),
    "功能键" to ((KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12) + (KeyEvent.KEYCODE_F13..KeyEvent.KEYCODE_F24)).toList(),
    "常用键" to listOf(
        KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DEL,
        KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.KEYCODE_SPACE,
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER,
    ),
    "编辑与导航" to listOf(
        KeyEvent.KEYCODE_INSERT, KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END,
        KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
    ),
    "锁定与系统" to listOf(
        KeyEvent.KEYCODE_CAPS_LOCK, KeyEvent.KEYCODE_NUM_LOCK, KeyEvent.KEYCODE_SCROLL_LOCK,
        KeyEvent.KEYCODE_PRINT, KeyEvent.KEYCODE_SYSRQ, KeyEvent.KEYCODE_BREAK,
        KeyEvent.KEYCODE_MENU,
    ),
    "数字小键盘" to listOf(
        KeyEvent.KEYCODE_NUMPAD_0, KeyEvent.KEYCODE_NUMPAD_1, KeyEvent.KEYCODE_NUMPAD_2,
        KeyEvent.KEYCODE_NUMPAD_3, KeyEvent.KEYCODE_NUMPAD_4, KeyEvent.KEYCODE_NUMPAD_5,
        KeyEvent.KEYCODE_NUMPAD_6, KeyEvent.KEYCODE_NUMPAD_7, KeyEvent.KEYCODE_NUMPAD_8,
        KeyEvent.KEYCODE_NUMPAD_9, KeyEvent.KEYCODE_NUMPAD_ADD, KeyEvent.KEYCODE_NUMPAD_SUBTRACT,
        KeyEvent.KEYCODE_NUMPAD_MULTIPLY, KeyEvent.KEYCODE_NUMPAD_DIVIDE, KeyEvent.KEYCODE_NUMPAD_DOT,
        KeyEvent.KEYCODE_NUMPAD_COMMA, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_NUMPAD_EQUALS,
        KeyEvent.KEYCODE_NUMPAD_LEFT_PAREN, KeyEvent.KEYCODE_NUMPAD_RIGHT_PAREN,
    ),
)

@Composable
internal fun KeyPicker(
    initial: List<Int>,
    onDismiss: () -> Unit,
    title: String = "设置快捷键",
    onApply: (List<Int>) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(ArrayList(initial)) }
    var query by rememberSaveable { mutableStateOf("") }
    val capture = remember { OutputShortcutKeyCapture() }
    val filter = query.trim()
    val matching = remember(filter) { matchingShortcutKeys(filter) }
    fun toggle(code: Int) {
        capture.cancel()
        if (code in selected) selected = ArrayList(selected - code)
        else if (selected.size < 8) selected = ArrayList(selected + code)
    }
    val dismiss = { capture.cancel(); onDismiss() }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focusManager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        OutputShortcutWindowKeyCapture(
            capturing = capture.isCapturing,
            onKeyEvent = { event ->
                val handled = capture.record(event)
                if (capture.capturedKeys.isNotEmpty()) selected = ArrayList(capture.capturedKeys)
                handled
            },
            onCaptureFocusLost = capture::stopForFocusLoss,
        )
        val shape = MaterialTheme.shapes.extraLarge
        val corners = rememberNestedCorners(shape)
        val applyButton = corners.child(MaterialTheme.shapes.small, centeredInTouchTarget = true)
        Surface(
            modifier = Modifier.dialogSize(DialogSize.Picker).then(corners.modifier),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = shape,
        ) {
            BoxWithConstraints {
                val inline = maxHeight < 180.dp && maxWidth >= 380.dp
                DialogBodyWithActions(
                    inlineActions = inline,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = if (inline) 4.dp else 16.dp),
                    actions = {
                        if (!inline) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Row(if (inline) Modifier else Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = dismiss) { Text("取消") }
                            Button(onClick = { capture.cancel(); onApply(selected.toList()) },
                                enabled = !capture.isCapturing && selected != initial,
                                modifier = applyButton.modifier,
                                shape = applyButton.shape,
                            ) {
                                Text("应用")
                            }
                        }
                    },
                ) {
                    if (!inline) Box(Modifier.padding(bottom = 8.dp)) { SectionTitle(title) }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item(key = "pending") {
                            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SupportingText("待应用")
                                    ShortcutKeys(selected)
                                    if (selected != initial) SupportingText("当前输出 · ${initial.shortcutLabel()}")
                                }
                            }
                        }
                        item(key = "capture") {
                            Column {
                                if (capture.isCapturing) SupportingText("按住组合键后全部松开完成录入。")
                                capture.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(onClick = {
                                        if (capture.isCapturing) capture.cancel() else {
                                            focusManager.clearFocus()
                                            keyboard?.hide()
                                            capture.begin()
                                        }
                                    }, shape = MaterialTheme.shapes.small) {
                                        Text(if (capture.isCapturing) "停止键盘录入" else "键盘录入")
                                    }
                                    TextButton(enabled = selected.isNotEmpty() || capture.isCapturing, onClick = {
                                        capture.cancel()
                                        selected = arrayListOf()
                                    }) { Text("清除快捷键") }
                                }
                            }
                        }
                        item(key = "search") {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it; capture.cancel() },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                                leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(20.dp)) },
                                label = { Text("搜索按键名称或键码") },
                            )
                        }
                        if (filter.isEmpty()) {
                            items(shortcutKeyGroups, key = { it.first }) { (title, codes) ->
                                Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                ShortcutKeyChoices(codes, selected, ::toggle)
                            }
                        } else if (matching.isEmpty()) {
                            item(key = "no-results") { SupportingText("没有匹配的按键") }
                        } else {
                            items(matching.chunked(20)) { codes -> ShortcutKeyChoices(codes, selected, ::toggle) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutKeyChoices(codes: List<Int>, selected: List<Int>, onToggle: (Int) -> Unit, enabled: Boolean = true) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        codes.forEach { code ->
            val checked = code in selected
            val available = enabled && (checked || selected.size < 8)
            Box(Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.small)
                .toggleable(checked, enabled = available, role = Role.Checkbox) { onToggle(code) }
                .semantics { contentDescription = keyLabel(code) }
                .alpha(if (available) 1f else .42f).padding(3.dp),
                contentAlignment = Alignment.Center) {
                Keycap(code, selected = checked)
            }
        }
    }
}

@Composable
internal fun InlineShortcutKeyPicker(
    selected: List<Int>, enabled: Boolean, onChange: (List<Int>) -> Unit,
    actions: @Composable FlowRowScope.() -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filter = query.trim()
    val matching = remember(filter) { matchingShortcutKeys(filter) }
    val toggle: (Int) -> Unit = { code ->
        if (code in selected) onChange(selected - code)
        else if (selected.size < 8) onChange(selected + code)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.widthIn(min = 220.dp).weight(1f),
                singleLine = true,
                enabled = enabled,
                shape = MaterialTheme.shapes.small,
                leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(20.dp)) },
                label = { Text("搜索按键名称或键码") },
            )
            actions()
        }
        Column(Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (filter.isEmpty()) {
                shortcutKeyGroups.forEach { (title, codes) ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ShortcutKeyChoices(codes, selected, toggle, enabled)
                    }
                }
            } else if (matching.isEmpty()) {
                SupportingText("没有匹配的按键")
            } else ShortcutKeyChoices(matching, selected, toggle, enabled)
        }
    }
}

private fun matchingShortcutKeys(filter: String): List<Int> {
    if (filter.isEmpty()) return emptyList()
    val codes = (shortcutKeyGroups.flatMap { it.second } + (1..KeyEvent.getMaxKeyCode().coerceAtMost(1024))).distinct()
    val exact = filter.toIntOrNull()?.takeIf { it in 1..1024 }
    return listOfNotNull(exact) + codes.filter { code ->
        code != exact && (keyLabel(code).contains(filter, ignoreCase = true) ||
            KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").contains(filter, ignoreCase = true))
    }
}

internal fun List<Int>.shortcutLabel(): String = joinToString(" + ", transform = ::keyLabel).ifEmpty { "未设置快捷键" }

@Composable
internal fun NewProfileDialog(title: String, initial: String, names: List<String>, busy: Boolean, error: String?, onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(initial) }
    val name = value.trim()
    val duplicate = name.isNotEmpty() && name in names
    KeyWeaveFormDialog(
        onDismissRequest = { if (!busy) onDismiss() }, title = title,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = value, onValueChange = { value = it }, label = { Text(if (title == "新建配置组") "配置组名称" else "方案名称") },
                    modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true, isError = duplicate)
                if (duplicate) SupportingText("名称已存在。")
                error?.let { ErrorMessage(it) }
            }
        },
        confirmButton = { Button(onClick = { onCreate(name) }, enabled = !busy && name.isNotEmpty() && !duplicate) { Text(if (title == "重命名") "保存" else "创建") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}

@Composable
internal fun ImportDialog(
    preview: UiImportPreview,
    hasUnsavedMapping: Boolean,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onImport: (Boolean) -> Unit,
) {
    var asGlobal by rememberSaveable { mutableStateOf(false) }
    val config = if (asGlobal) preview.globalConfig ?: preview.config else preview.config
    val rules = config.profiles.sumOf { it.allRules.size }
    val pending = config.profiles.sumOf { it.pendingTasks.size }
    KeyWeaveAlertDialog(
        size = DialogSize.Details,
        onDismissRequest = { if (!busy) onDismiss() }, title = "导入预览",
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { SupportingText("${preview.source} · ${config.profiles.size} 个配置组 · $rules 条映射 · $pending 条待处理") }
                if (preview.restoreBackup) item {
                    SupportingText("恢复将覆盖当前配置，并启用备份中选定的配置组和暂停状态。")
                    if (hasUnsavedMapping) {
                        Text("恢复后将放弃当前按键的未保存修改。", color = MaterialTheme.colorScheme.error)
                    }
                }
                if (preview.globalConfig != null) item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = asGlobal, onCheckedChange = { asGlobal = it }, enabled = !busy)
                        Text("将可迁移的映射改为全局")
                    }
                }
                error?.let { message -> item { ErrorMessage(message) } }
                items(preview.notices) { SupportingText(it) }
                config.profiles.forEach { profile ->
                    item {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(profile.name, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold)
                        SupportingText(listOfNotNull(
                            "原活动配置组".takeIf { profile.id == config.activeProfileId },
                            "${profile.allRules.size} 条映射", "${profile.pendingTasks.size} 条待处理",
                        ).joinToString(" · "))
                    }
                    val devices = profile.devices.associateBy { it.id }
                    items(profile.menus) { menu ->
                        Text("${if (menu.wheel) "环形工具轮" else "列表菜单"} · ${menu.name} · ${menu.items.size} 项")
                    }
                    items(profile.allRules) { rule ->
                        Column {
                            Text("${rule.trigger.label()} · ${rule.outputLabel(profile.menus)}", style = MaterialTheme.typography.bodyMedium)
                            SupportingText(listOfNotNull(
                                devices[rule.deviceId]?.name,
                                rule.packageName ?: "全局",
                                "停用".takeUnless { rule.enabled },
                            ).joinToString(" · "))
                        }
                    }
                    items(profile.pendingTasks) { rule ->
                        Column {
                            Text("待处理 · ${rule.label}", style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface)
                            SupportingText(rule.reason)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onImport(asGlobal) }, enabled = !busy) {
                Text(when {
                    !preview.restoreBackup -> "确认导入"
                    hasUnsavedMapping -> "放弃修改并恢复"
                    else -> "恢复备份"
                })
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}
