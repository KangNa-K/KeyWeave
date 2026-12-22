package com.knj.keyweave.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.presets.SharedPreset
import com.knj.keyweave.presets.isSavedTemplate
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val JSON_TYPE = "application/json"

@Composable
internal fun SharedPresets(
    host: UiHost,
    state: UiState,
    apps: List<UiApp>,
    scope: String?,
    onApplied: (DeviceIdentity, String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val jobs = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var importUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var imported by remember(importUri) { mutableStateOf<SharedPreset?>(null) }
    var exportFile by rememberSaveable { mutableStateOf<String?>(null) }

    fun runOperation(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        message = null
        jobs.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "预设操作失败，请重试。"
            } finally {
                busy = false
            }
        }
    }

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importUri = uri
    }
    LaunchedEffect(importUri) {
        val uri = importUri ?: return@LaunchedEffect
        try {
            imported = withContext(Dispatchers.IO) {
                require(uri.scheme == "content") { "请选择本地预设文件。" }
                requireNotNull(context.contentResolver.openInputStream(uri)) { "无法读取预设文件。" }
                    .use { SharedPreset.read(it) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            importUri = null
            error = failure.message ?: "无法打开预设文件。"
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(JSON_TYPE)) { uri ->
        val file = exportFile?.let { File(context.cacheDir, it) }
        exportFile = null
        if (uri != null) runOperation {
            context.saveSharedFile(file, uri)
            message = "预设文件已保存。"
        }
    }

    val config = state.config
    val active = config.activeProfile
    val templates = config.profiles.filter { it.isSavedTemplate }
    var templateId by rememberSaveable { mutableStateOf<String?>(null) }
    val template = templates.firstOrNull { it.id == templateId }
    val source = template ?: active
    val packages = remember(source, templateId, scope) {
        val current = if (template == null) scope else null
        (listOfNotNull(current) + source.rules.mapNotNull { it.packageName }).distinct()
    }
    var selectedApp by rememberSaveable(source.id, templateId, scope) { mutableStateOf(packages.firstOrNull()) }
    val packageName = selectedApp
    val sources = remember(source, packageName) {
        val ids = source.rules.filter { packageName != null && it.packageName == packageName }.mapTo(hashSetOf()) { it.deviceId }
        source.devices.filter { it.id in ids }
    }
    var sourceId by rememberSaveable(source.id, packageName) { mutableStateOf(sources.firstOrNull()?.id) }
    val device = sources.firstOrNull { it.id == sourceId }
    val preset = if (importUri != null) imported else remember(source, packageName, device) {
        if (packageName != null && device != null) SharedPreset.from(source, packageName, device.id) else null
    }
    val catalog = LocalPresetApps.current
    fun appLabel(pkg: String) = apps.appLabel(pkg, catalog)

    val savingTemplate = template == null && importUri == null
    val targets = remember(state.devices, template, preset) {
        val saved = template?.devices.orEmpty().map { UiDevice(it, connected = false) }
        (state.devices + saved).distinctBy { it.identity.id }
            .filter { !it.needsConfirmation && preset?.accepts(it.identity) == true }
    }
    var targetId by rememberSaveable(source.id, device?.id, packageName, importUri) {
        mutableStateOf<String?>(null)
    }
    val target = if (savingTemplate) device else targets.firstOrNull { it.identity.id == targetId }?.identity
    var editedName by rememberSaveable(source.id, device?.id, packageName, importUri, savingTemplate) {
        mutableStateOf<String?>(null)
    }
    val name = editedName ?: when {
        preset == null -> ""
        savingTemplate -> "${appLabel(preset.packageName)} 模板"
        else -> preset.name
    }
    val ready = !busy && name.isNotBlank() && preset != null

    fun export(value: SharedPreset, share: Boolean) = runOperation {
        val named = value.copy(name = name.trim())
        val file = withContext(Dispatchers.IO) { context.cacheSharedFile(named.encode { it.label() }) }
        if (share) {
            context.shareFile(file, "分享软件预设")
        } else {
            exportFile = file.relativeTo(context.cacheDir).path
            save.launch("KeyWeave-${value.packageName}.json")
        }
    }

    KeyWeaveFormDialog(
        size = DialogSize.Details,
        onDismissRequest = { if (!busy) onClose() },
        title = "我的模板与分享",
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (importUri == null) {
                    val choices = listOf(WorkbenchChoice(null, "当前方案 · ${active.name}")) +
                        templates.map { WorkbenchChoice(it.id, "模板 · ${it.name}") }
                    WorkbenchPicker("来源", choices, template?.id, !busy, { templateId = it }, icon = null)
                    if (packages.isNotEmpty()) {
                        WorkbenchPicker("应用", packages.map { WorkbenchChoice(it, appLabel(it)) }, packageName,
                            !busy, { selectedApp = it })
                    }
                    if (sources.isNotEmpty()) {
                        WorkbenchPicker("来源设备", sources.map { WorkbenchChoice(it.id, it.displayLabel()) },
                            device?.id, !busy, { sourceId = it }, icon = null)
                    } else {
                        SupportingText("当前应用没有专属映射。可切换应用或从文件导入。")
                    }
                } else {
                    TextButton(enabled = !busy, onClick = { importUri = null }) { Text("返回本地模板") }
                    if (imported == null) SupportingText("正在读取预设…")
                }
                TextButton(enabled = !busy, onClick = {
                    runOperation { open.launch(arrayOf(JSON_TYPE, "text/plain", "application/octet-stream")) }
                }) { Text("从文件导入") }
                if (preset != null) {
                    SupportingText("${preset.packageName} · ${preset.rules.size} 条映射 · ${preset.menus.size} 个菜单")
                    if (!savingTemplate) {
                        val family = if (preset.hid) "HID" else "TourBox"
                        if (targets.isEmpty()) {
                            SupportingText("请连接并确认 $family 设备后再应用。")
                        } else {
                            SupportingText("绑定到本机设备")
                            WorkbenchPicker("选择 $family 设备", targets.map {
                                val status = if (it.connected) "已连接" else "离线"
                                WorkbenchChoice(it.identity.id, "${it.identity.displayLabel()} · $status")
                            }, target?.id, !busy, { targetId = it }, icon = null)
                        }
                    }
                    OutlinedTextField(name, { editedName = it }, Modifier.fillMaxWidth(), singleLine = true,
                        enabled = !busy, label = { Text(if (savingTemplate) "模板名称" else "新方案名称") })
                    if (config.profiles.any { it.name == name.trim() }) SupportingText("同名方案会自动添加序号。")
                    if (preset.reminders.isNotEmpty()) {
                        SupportingText("需重新录制 ${preset.reminders.size} 个触屏动作，应用后可在待处理中查看。")
                        preset.reminders.take(5).forEach { SupportingText(it) }
                    }
                    if (importUri == null) {
                        val touches = remember(preset) { preset.touchLabels { it.label() } }
                        if (touches.isNotEmpty()) SupportingText("文件会省略 ${touches.size} 个触屏录制，接收方需重新录制。")
                        Row {
                            TextButton(enabled = ready, onClick = { export(preset, false) }) { Text("导出文件") }
                            TextButton(enabled = ready, onClick = { export(preset, true) }) { Text("系统分享") }
                        }
                    }
                }
                message?.let { SupportingText(it) }
                (state.loadError ?: error)?.let { ErrorMessage(it) }
            }
        },
        confirmButton = {
            Button(enabled = ready && target != null && state.loadError == null, onClick = {
                if (preset != null && target != null) runOperation {
                    val value = preset.copy(name = name.trim())
                    val local = importUri == null
                    host.updateConfig { current ->
                        if (local) {
                            check(current.profiles.any { it == source } &&
                                (!savingTemplate || current.activeProfileId == source.id)) { "来源方案已更改，请重新选择。" }
                        }
                        value.appendTo(current, target, template = savingTemplate)
                    }
                    if (savingTemplate) {
                        message = "已另存为模板，可从来源列表中选择。"
                    } else {
                        onApplied(target, value.packageName)
                        onClose()
                    }
                }
            }) { Text(if (savingTemplate) "保存模板" else "新建并应用") }
        },
        dismissButton = { TextButton(onClick = onClose, enabled = !busy) { Text("关闭") } },
    )
}

private fun DeviceIdentity.displayLabel() = "$name · ${transport.label()}"

internal fun Context.shareFile(file: File, title: String) {
    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = JSON_TYPE
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(contentResolver, file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    startActivity(Intent.createChooser(intent, title))
}

internal suspend fun Context.saveSharedFile(file: File?, uri: Uri) = withContext(Dispatchers.IO) {
    check(file != null && file.isFile) { "缓存已过期，请重新导出。" }
    require(uri.scheme == "content") { "请选择有效的保存位置。" }
    file.inputStream().use { input ->
        requireNotNull(contentResolver.openOutputStream(uri, "wt")) { "无法写入文件。" }
            .use { input.copyTo(it) }
    }
}

internal fun Context.cacheSharedFile(bytes: ByteArray): File {
    val directory = cacheDir.resolve("shared_presets")
    directory.mkdirs()
    val yesterday = System.currentTimeMillis() - 86_400_000L
    directory.listFiles()?.filter { it.lastModified() < yesterday }?.forEach { it.delete() }
    return File.createTempFile("KeyWeave-", ".json", directory).apply { writeBytes(bytes) }
}
