package com.knj.keyweave.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.ConfigValidation
import com.knj.keyweave.model.CustomControlKind
import com.knj.keyweave.model.CustomDeviceBackupCodec
import com.knj.keyweave.model.CustomDeviceControl
import com.knj.keyweave.model.CustomDeviceMotion
import com.knj.keyweave.model.CustomDeviceMotionPreset
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.DevicePhotoLayout
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.importedCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal enum class CustomSignalSlot {
    PRESS, POSITIVE, NEGATIVE;

    fun title(kind: CustomControlKind): String = when (this) {
        PRESS -> "按压"
        POSITIVE -> if (kind == CustomControlKind.WHEEL) "向上" else "顺时针"
        NEGATIVE -> if (kind == CustomControlKind.WHEEL) "向下" else "逆时针"
    }
}

internal val CustomTemplateSaver = compressedDraftSaver(CustomDeviceTemplate.serializer())

@Composable
private fun editorChipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = MaterialTheme.colorScheme.primary,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun CustomDeviceEditor(
    template: CustomDeviceTemplate,
    globalMotion: CustomDeviceMotion,
    connectedDevices: List<UiDevice>,
    recentInput: UiHidSignal?,
    accessibilityReady: Boolean,
    ready: Boolean,
    modifier: Modifier = Modifier,
    initialControlId: String? = null,
    onChange: (CustomDeviceTemplate) -> Unit,
    onSave: (CustomDeviceTemplate) -> Unit,
    onCancel: () -> Unit,
    onCapture: (String, (InputControl.Key) -> Unit) -> Unit,
) {
    val latest by rememberUpdatedState(template)
    var selectedIds by rememberSaveable(template.id) {
        val initial = template.controls.find { it.id == initialControlId } ?: template.controls.firstOrNull()
        mutableStateOf(initial?.id?.let(::listOf).orEmpty())
    }
    var multiSelect by rememberSaveable(template.id) { mutableStateOf(false) }
    var proportional by rememberSaveable(template.id) { mutableStateOf(true) }
    var snapEnabled by rememberSaveable(template.id) { mutableStateOf(true) }
    var editingPhoto by rememberSaveable(template.id) { mutableStateOf(false) }
    val updatePhoto: (DevicePhotoLayout) -> Unit = { onChange(latest.copy(photoLayout = it)) }
    val selectedIdsSet = selectedIds.toSet()
    val selectedControls = template.controls.filter { it.id in selectedIdsSet }
    val selected = selectedControls.singleOrNull()
    val boundId = template.boundDeviceIds.singleOrNull()
    val boundDevice = connectedDevices.firstOrNull { it.identity.id == boundId }
    val canCapture = accessibilityReady && boundDevice?.isUsableHid() == true
    val signal = recentInput?.takeIf { it.deviceId == boundId }
    var message by remember(template.id) { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    var backupUri by rememberSaveable(template.id) { mutableStateOf<Uri?>(null) }
    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        backupUri = uri
    }
    backupUri?.let { uri ->
        ImportDeviceDialog(
            uri = uri,
            ready = ready,
            onDismiss = { backupUri = null },
            onImport = { draft ->
                backupUri = null
                onChange(draft)
            },
        )
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                // Re-linking an imported photo should restore the saved alignment.
                val layout = if (latest.backgroundAsset == null) latest.photoLayout else DevicePhotoLayout()
                onChange(latest.copy(backgroundAsset = uri.toString(), photoLayout = layout))
                editingPhoto = true
                message = null
            } catch (_: SecurityException) {
                message = "无法保留这张照片的读取权限，请从本机文件重新选择"
            }
        }
    }
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(JSON_TYPE)) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val bytes = CustomDeviceBackupCodec.encode(latest).encodeToByteArray()
            requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
            message = if (latest.backgroundAsset == null) "自定义设备备份已导出"
                else "备份已导出。照片仅保存本机引用，换设备后请重新选择照片。"
        } catch (failure: Exception) {
            message = "导出备份失败。" + failure.message.orEmpty()
        }
    }

    fun updateControl(control: CustomDeviceControl) {
        onChange(latest.copy(controls = latest.controls.map { if (it.id == control.id) control else it }))
    }

    fun addControl(next: CustomDeviceControl?) {
        if (next == null) {
            message = "平面图空间不足，请先缩小或移动控件"
            return
        }
        onChange(latest.copy(controls = latest.controls + next))
        selectedIds = listOf(next.id)
        message = null
    }

    val canvasTools: @Composable () -> Unit = {
        if (editingPhoto) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { editingPhoto = false }) { Text("完成调整") }
                OutlinedButton(onClick = { imagePicker.launch(arrayOf("image/*")) }, enabled = ready) { Text("换照片") }
                TextButton(onClick = {
                    editingPhoto = false
                    onChange(latest.copy(backgroundAsset = null, photoLayout = DevicePhotoLayout()))
                }, enabled = ready) { Text("移除底图") }
            }
        } else CanvasTools(
            template = template,
            ready = ready,
            onEditPhoto = { editingPhoto = true },
            onAdd = { addControl(newCustomControl(it, latest)) },
            onDuplicate = { selected?.let { addControl(it.duplicate(latest.controls, latest.aspectRatio)) } },
            onImport = { importBackup.launch(arrayOf(JSON_TYPE, "text/plain", "application/octet-stream")) },
            onExport = { exportBackup.launch(customDeviceBackupName(latest.name)) },
            multiSelect = multiSelect,
            onToggleMultiSelect = {
                multiSelect = !multiSelect
                if (!multiSelect) selectedIds = selectedIds.take(1)
            },
            snapEnabled = snapEnabled,
            onToggleSnap = { snapEnabled = !snapEnabled },
            onChoosePhoto = { imagePicker.launch(arrayOf("image/*")) },
        )
    }

    fun setSignal(id: String, slot: CustomSignalSlot, key: InputControl.Key?) {
        val control = latest.controls.firstOrNull { it.id == id } ?: return
        val updated = control.withSignal(slot, key)
        try {
            ConfigValidation.validateCustomSignals(latest.controls.map { if (it.id == id) updated else it })
            updateControl(updated)
            message = null
        } catch (error: IllegalArgumentException) {
            message = error.message
        }
    }

    fun LazyListScope.artwork(viewportHeight: Dp) {
        item("canvas") {
            Surface(
                modifier = Modifier.fillMaxWidth().height(viewportHeight).testTag("customDeviceDiagramFrame"),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                CustomDeviceDiagram(
                    template = template,
                    motion = template.effectiveMotion(globalMotion),
                    selectedControlId = selected.takeUnless { editingPhoto }?.id,
                    selectedControlIds = selectedIdsSet.takeUnless { editingPhoto }.orEmpty(),
                    pressedSignals = signal?.heldKeys.orEmpty(),
                    motionSignal = signal,
                    editable = ready && !editingPhoto,
                    snapEnabled = snapEnabled,
                    onTransformPhoto = updatePhoto.takeIf { editingPhoto && ready },
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                    onSelect = { control, _ ->
                        selectedIds = if (multiSelect) {
                            if (control.id in selectedIdsSet) selectedIds.filterNot { it == control.id }
                            else selectedIds + control.id
                        } else listOf(control.id)
                    },
                    onDragSelect = { selectedIds = listOf(it.id) },
                    onMove = { onChange(latest.copy(controls = it)) },
                )
            }
        }
        item("tools") { canvasTools() }
        if (!editingPhoto && template.controls.isNotEmpty()) item("controls") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(template.controls, key = { it.id }) { control ->
                    FilterChip(colors = editorChipColors(), selected = control.id in selectedIdsSet, onClick = {
                        selectedIds = if (multiSelect) {
                            if (control.id in selectedIdsSet) selectedIds.filterNot { it == control.id } else selectedIds + control.id
                        } else listOf(control.id)
                    },
                        label = { Text(control.label.ifBlank { control.kind.label() }) })
                }
            }
        }
    }
    val properties: LazyListScope.() -> Unit = properties@{
        if (editingPhoto) {
            item("photo") { PhotoSettings(template.photoLayout, ready, updatePhoto) }
            return@properties
        }
        item("ratio") { KeyboardAspectRatio(template, ready, onChange) }
        item("name") {
            OutlinedTextField(template.name, { onChange(template.copy(name = it)) },
                Modifier.fillMaxWidth(), singleLine = true, label = { Text("设备名称") })
        }
        item("binding") {
            DeviceBindingPicker(
                boundId = boundId,
                bound = boundDevice,
                available = connectedDevices.filter { it.isUsableHid() && it.identity.id != boundId },
                ready = ready,
                accessibilityReady = accessibilityReady,
            ) { id ->
                onChange(template.copy(boundDeviceIds = listOfNotNull(id)))
                message = null
            }
        }
        if (selectedControls.size > 1) {
            item("selected-multiple") {
                BatchControlEditor(
                    controls = selectedControls,
                    aspectRatio = template.aspectRatio,
                    proportional = proportional,
                    onToggleProportional = { proportional = !proportional },
                    onResize = { horizontal, value ->
                        val controls = latest.controls.resizeSelection(
                            selectedIdsSet, value, horizontal, proportional, latest.aspectRatio,
                        )
                        onChange(latest.copy(controls = controls))
                    },
                )
            }
        } else selected?.let { control ->
            item("selected") {
                ControlEditor(
                    control = control,
                    aspectRatio = template.aspectRatio,
                    proportional = proportional,
                    onToggleProportional = { proportional = !proportional },
                    canCapture = ready && canCapture,
                    onChange = ::updateControl,
                    onDelete = {
                        val remaining = template.controls.filterNot { it.id == control.id }
                        onChange(template.copy(controls = remaining))
                        selectedIds = remaining.firstOrNull()?.id?.let(::listOf).orEmpty()
                        message = null
                    },
                    onClear = { slot -> setSignal(control.id, slot, null) },
                    onRecord = { slot ->
                        if (boundId != null) onCapture(boundId) { key -> setSignal(control.id, slot, key) }
                    },
                )
            }
        }
        item("motion") {
            HorizontalDivider()
            SectionTitle("设备动效")
            if (!globalMotion.enabled) SupportingText("「设置与更新 → 操作与反馈」中的自定义设备动效已关闭")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CustomDeviceMotionPreset.entries.forEach { preset ->
                    val label = when (preset) {
                        CustomDeviceMotionPreset.RICH -> "丰富"
                        CustomDeviceMotionPreset.RESTRAINED -> "克制"
                        CustomDeviceMotionPreset.OFF -> "关闭"
                    }
                    FilterChip(colors = editorChipColors(), selected = (template.motion ?: globalMotion).preset == preset,
                        onClick = { onChange(template.copy(motion = CustomDeviceMotion(preset = preset))) },
                        label = { Text(label) })
                }
            }
        }
    }
    ManagementPanel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("设备平面图", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onCancel, enabled = ready) { Text("取消") }
            Button(
                onClick = { onSave(template.copy(name = template.name.trim())) },
                enabled = ready && template.name.isNotBlank() && template.controls.isNotEmpty() &&
                    template.controls.all { it.label.isNotBlank() },
            ) { Text("保存") }
        }
        message?.let { ErrorMessage(it) { message = null } }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val spacing = Arrangement.spacedBy(16.dp)
            if (maxWidth >= 840.dp && maxWidth.value / LocalDensity.current.fontScale >= 760f) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(
                        Modifier.weight(1.4f).fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Surface(
                            modifier = Modifier.weight(1f).fillMaxWidth().testTag("customDeviceDiagramFrame"),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
                                CustomDeviceDiagram(
                                    template = template,
                                    motion = template.effectiveMotion(globalMotion),
                                    selectedControlId = selected.takeUnless { editingPhoto }?.id,
                                    selectedControlIds = selectedIdsSet.takeUnless { editingPhoto }.orEmpty(),
                                    pressedSignals = signal?.heldKeys.orEmpty(),
                                    motionSignal = signal,
                                    editable = ready && !editingPhoto,
                                    snapEnabled = snapEnabled,
                                    onTransformPhoto = updatePhoto.takeIf { editingPhoto && ready },
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
                                    onSelect = { control, _ ->
                                        selectedIds = if (multiSelect) {
                                            if (control.id in selectedIdsSet) selectedIds.filterNot { it == control.id }
                                            else selectedIds + control.id
                                        } else listOf(control.id)
                                    },
                                    onDragSelect = { selectedIds = listOf(it.id) },
                                    onMove = { onChange(latest.copy(controls = it)) },
                                )
                            }
                        }
                        canvasTools()
                        if (!editingPhoto && template.controls.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(template.controls, key = { it.id }) { control ->
                                    FilterChip(colors = editorChipColors(), selected = control.id in selectedIdsSet, onClick = {
                                        selectedIds = if (multiSelect) {
                                            if (control.id in selectedIdsSet) selectedIds.filterNot { it == control.id } else selectedIds + control.id
                                        } else listOf(control.id)
                                    },
                                        label = { Text(control.label.ifBlank { control.kind.label() }) })
                                }
                            }
                        }
                    }
                    LazyColumn(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.SpaceBetween,
                        content = properties,
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = spacing) {
                    // Keep the slider still while the keyboard changes shape above it.
                    artwork(minOf(maxWidth * CustomDeviceTemplate.DEFAULT_HEIGHT, 400.dp))
                    properties()
                }
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
private fun KeyboardAspectRatio(
    template: CustomDeviceTemplate,
    ready: Boolean,
    onChange: (CustomDeviceTemplate) -> Unit,
) {
    val ratio = template.aspectRatio
    val display = if (ratio < 1f) "1 : %.2f".format(1f / ratio) else "%.2f : 1".format(ratio)
    fun setRatio(value: Float) {
        onChange(template.copy(width = minOf(1f, value), height = minOf(1f, 1f / value)))
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("键盘宽高比  $display", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(
                onClick = { onChange(template.copy(width = 1f, height = CustomDeviceTemplate.DEFAULT_HEIGHT)) },
                enabled = ready,
            ) { Text("恢复默认") }
        }
        Slider(
            value = ratio,
            onValueChange = { setRatio((it * 100).roundToInt() / 100f) },
            valueRange = CustomDeviceTemplate.aspectRatioRange,
            enabled = ready,
            modifier = Modifier.semantics {
                contentDescription = "键盘宽高比"
                stateDescription = display
            },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, value) in listOf("1:2" to .5f, "1:1" to 1f, "2:1" to 2f, "3:1" to 3f, "4:1" to 4f)) {
                FilterChip(colors = editorChipColors(), selected = ratio == value, onClick = { setRatio(value) },
                    enabled = ready, label = { Text(label) })
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
private fun CanvasTools(
    template: CustomDeviceTemplate,
    ready: Boolean,
    onEditPhoto: () -> Unit,
    onAdd: (CustomControlKind) -> Unit,
    onDuplicate: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    snapEnabled: Boolean,
    onToggleSnap: () -> Unit,
    onChoosePhoto: () -> Unit,
    multiSelect: Boolean,
    onToggleMultiSelect: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(
            Modifier.fillMaxWidth().testTag("customDeviceCanvasTools"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box {
                Button(onClick = { expanded = true }, enabled = ready) { Text("添加控件") }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    CustomControlKind.entries.forEach { kind ->
                        DropdownMenuItem(text = { Text(kind.label()) }, onClick = {
                            onAdd(kind)
                            expanded = false
                        })
                    }
                }
            }
            OutlinedButton(onClick = onDuplicate, enabled = ready && template.controls.isNotEmpty()) {
                Text("复制控件")
            }
            OutlinedButton(onClick = onImport, enabled = ready) { Text("导入备份") }
            OutlinedButton(onClick = onExport, enabled = ready) { Text("导出备份") }
            if (template.backgroundAsset == null) {
                OutlinedButton(onClick = onChoosePhoto, enabled = ready) { Text("照片底图") }
            } else {
                OutlinedButton(onClick = onEditPhoto, enabled = ready) { Text("编辑底图") }
            }
            FilterChip(colors = editorChipColors(), selected = snapEnabled, onClick = onToggleSnap, label = { Text("自动吸附") })
            FilterChip(colors = editorChipColors(), selected = multiSelect, onClick = onToggleMultiSelect, label = { Text("多选控件") })
        }
        if (template.controls.isEmpty()) SupportingText("添加控件后，可在上方平面图中拖动调整位置。")
    }
}

@Composable
private fun ImportDeviceDialog(
    uri: Uri,
    ready: Boolean,
    onDismiss: () -> Unit,
    onImport: (CustomDeviceTemplate) -> Unit,
) {
    val resolver = LocalContext.current.contentResolver
    var backup by remember(uri) { mutableStateOf<CustomDeviceTemplate?>(null) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    LaunchedEffect(uri) {
        try {
            backup = withContext(Dispatchers.IO) {
                val stream = requireNotNull(resolver.openInputStream(uri)) { "无法打开选择的文件" }
                stream.use(CustomDeviceBackupCodec::read)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IllegalArgumentException) {
            error = failure.message ?: "备份内容无效"
        } catch (_: Exception) {
            error = "无法读取备份，请检查文件和读取权限。"
        }
    }
    val source = backup
    val photo = rememberCustomDeviceImage(source?.backgroundAsset)
    val missingPhoto = source?.backgroundAsset != null && photo == null
    KeyWeaveAlertDialog(
        size = DialogSize.Details,
        onDismissRequest = onDismiss,
        title = if (error == null) "导入自定义设备" else "导入失败",
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (source == null) {
                    Text(error ?: "正在读取备份…")
                } else {
                    Text("${source.name} · ${source.controls.size} 个控件", maxLines = 2)
                    Text("将打开新的离线模板，保留已录入的信号。请按需重新绑定设备，点「保存」后添加到设备列表。")
                    if (photo != null) {
                        Image(photo, "本机照片底图", Modifier.fillMaxWidth().height(112.dp))
                        Text("已找到本机照片，将沿用这张底图。")
                    } else if (missingPhoto) {
                        Text("底图尚未加载或在本机不可用。可等待预览，或先导入再选择照片，原有调整参数会保留。")
                    }
                    Text("当前草稿中未保存的修改会丢失，已保存的模板会保留。")
                }
            }
        },
        confirmButton = {
            if (source != null) {
                TextButton(onClick = { onImport(source.importedCopy(photoAvailable = photo != null)) }, enabled = ready) {
                    Text(if (missingPhoto) "跳过照片并导入" else "导入为新模板")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (error == null) "取消" else "关闭") } },
    )
}

private fun customDeviceBackupName(name: String): String {
    val safeName = name.trim().ifBlank { "自定义设备" }
        .filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' || it == '.' }
        .take(60)
        .ifBlank { "自定义设备" }
    return "KeyWeave-$safeName.json"
}

@Composable
private fun PhotoSettings(photo: DevicePhotoLayout, ready: Boolean, onChange: (DevicePhotoLayout) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("照片底图", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { onChange(DevicePhotoLayout()) }, enabled = ready) { Text("恢复默认") }
        }
        SupportingText("单指拖动照片，双指缩放。调整期间控件位置锁定。")
        PhotoSlider("缩放", photo.scale, DevicePhotoLayout.scaleRange, ready) { onChange(photo.copy(scale = it)) }
        PhotoSlider("宽高比", photo.stretch, DevicePhotoLayout.stretchRange, ready) { onChange(photo.copy(stretch = it)) }
        PhotoSlider("不透明度", photo.opacity, 0f..1f, ready) { onChange(photo.copy(opacity = it)) }
        PhotoSlider("水平位置", photo.offsetX, DevicePhotoLayout.offsetRange, ready) { onChange(photo.copy(offsetX = it)) }
        PhotoSlider("垂直位置", photo.offsetY, DevicePhotoLayout.offsetRange, ready) { onChange(photo.copy(offsetY = it)) }
    }
}

@Composable
private fun PhotoSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    ready: Boolean,
    onChange: (Float) -> Unit,
) {
    Text("$label  ${(value * 100).roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
    Slider(value, { onChange((it * 100).roundToInt() / 100f) },
        Modifier.semantics { contentDescription = "照片$label" }, enabled = ready, valueRange = range)
}

@Composable
private fun DeviceBindingPicker(
    boundId: String?,
    bound: UiDevice?,
    available: List<UiDevice>,
    ready: Boolean,
    accessibilityReady: Boolean,
    onBind: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            SectionTitle(bound?.identity?.name ?: if (boundId == null) "离线模板" else "已绑定设备")
            SupportingText(when {
                boundId == null -> "绑定已连接的 HID 后可录入信号"
                bound?.isUsableHid() != true -> "设备未连接"
                !accessibilityReady -> "开启无障碍服务后可录入实体信号"
                else -> "已绑定 · 所有配置组共用"
            })
        }
        if (boundId != null) TextButton(onClick = { onBind(null) }, enabled = ready) { Text("解绑") }
        if (boundId == null || available.isNotEmpty()) Box {
            OutlinedButton(onClick = { expanded = true }, enabled = ready && available.isNotEmpty()) {
                Text(if (boundId == null) "绑定设备" else "更换")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                available.forEach { device ->
                    DropdownMenuItem(text = { Text(device.identity.name) }, onClick = {
                        onBind(device.identity.id)
                        expanded = false
                    })
                }
            }
        }
    }
}

@Composable
private fun ControlSizeSliders(
    control: CustomDeviceControl,
    aspectRatio: Float,
    proportional: Boolean,
    description: String,
    onResize: (horizontal: Boolean, value: Float) -> Unit,
) {
    val geometry = ControlGeometry(control, aspectRatio)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        for (horizontal in listOf(true, false)) {
            val label = if (horizontal) "宽度" else "高度"
            val value = geometry.side(horizontal)
            val range = geometry.dimension(horizontal, proportional).range
            val span = range.endInclusive - range.start
            val percent = "${(value * 100).roundToInt()}%"
            // A quadratic scale gives 4–10% a quarter of the track for a square control.
            val fraction = if (span > 0f) ((value - range.start) / span).coerceIn(0f, 1f) else 0f
            Column(Modifier.weight(1f)) {
                SupportingText("$label $percent")
                Slider(
                    value = sqrt(fraction),
                    onValueChange = { position -> onResize(horizontal, range.start + span * position * position) },
                    enabled = span > 0f,
                    modifier = Modifier.semantics {
                        contentDescription = description + label
                        stateDescription = percent
                        progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(range), range)
                        setProgress { target ->
                            val size = target.coerceIn(range)
                            if (size == value || span <= 0f) return@setProgress false
                            onResize(horizontal, size)
                            true
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ControlEditor(
    control: CustomDeviceControl,
    aspectRatio: Float,
    proportional: Boolean,
    onToggleProportional: () -> Unit,
    canCapture: Boolean,
    onChange: (CustomDeviceControl) -> Unit,
    onDelete: () -> Unit,
    onClear: (CustomSignalSlot) -> Unit,
    onRecord: (CustomSignalSlot) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(control.kind.label(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            FilterChip(colors = editorChipColors(), selected = proportional, onClick = onToggleProportional, label = { Text("等比缩放") })
            TextButton(onClick = onDelete) { Text("删除控件") }
        }
        OutlinedTextField(control.label, { onChange(control.copy(label = it)) }, Modifier.fillMaxWidth(),
            singleLine = true, label = { Text("显示名称") }, isError = control.label.isBlank())
        ControlSizeSliders(control, aspectRatio, proportional, "控件") { horizontal, value ->
            onChange(control.resized(value, horizontal, proportional, aspectRatio = aspectRatio))
        }
        SupportingText("旋转 ${control.rotation.roundToInt()}°")
        Slider(
            value = control.rotation,
            onValueChange = { angle ->
                val degrees = angle.roundToInt()
                val rotated = control.copy(rotation = if (degrees % 90 == 0) degrees.toFloat() else angle)
                onChange(ControlGeometry(rotated, aspectRatio).positioned(control.x, control.y))
            },
            valueRange = -180f..180f,
            modifier = Modifier.semantics { contentDescription = "控件旋转" },
        )
        CustomSignalSlot.entries.filter { control.supports(it) }.forEach { slot ->
            val signal = control.signal(slot)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(slot.title(control.kind))
                    SupportingText(signal?.label() ?: "未录入")
                }
                if (signal != null) TextButton(onClick = { onClear(slot) }) { Text("清除") }
                OutlinedButton(onClick = { onRecord(slot) }, enabled = canCapture) { Text("录入") }
            }
        }
    }
}

@Composable
private fun BatchControlEditor(
    controls: List<CustomDeviceControl>,
    aspectRatio: Float,
    proportional: Boolean,
    onToggleProportional: () -> Unit,
    onResize: (horizontal: Boolean, value: Float) -> Unit,
) {
    val first = controls.first()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("已选 ${controls.size} 个控件", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            FilterChip(colors = editorChipColors(), selected = proportional, onClick = onToggleProportional, label = { Text("等比缩放") })
        }
        SupportingText("以首个控件的尺寸为准，其他选中控件按相同比例调整")
        ControlSizeSliders(first, aspectRatio, proportional, "多选控件", onResize)
    }
}

private fun CustomControlKind.label(): String = when (this) {
    CustomControlKind.BUTTON -> "按钮"
    CustomControlKind.KEY -> "按键"
    CustomControlKind.WHEEL -> "滚轮"
    CustomControlKind.KNOB -> "旋钮"
    CustomControlKind.DIAL -> "转盘"
}

private fun newCustomControl(kind: CustomControlKind, template: CustomDeviceTemplate): CustomDeviceControl? {
    val controls = template.controls
    // Size new controls relative to the shorter edge so their shape is independent of the keyboard.
    val (baseWidth, baseHeight) = when (kind) {
        CustomControlKind.KEY -> .242f to .19f
        CustomControlKind.BUTTON -> .226f to .16f
        CustomControlKind.KNOB -> .258f to .258f
        CustomControlKind.DIAL -> .371f to .371f
        CustomControlKind.WHEEL -> .185f to .28f
    }
    val width = baseWidth / maxOf(1f, template.aspectRatio)
    val height = baseHeight * minOf(1f, template.aspectRatio)
    val label = nextControlLabel(kind.label(), controls)
    val control = CustomDeviceControl(newId(), kind, label, (1f - width) / 2, (1f - height) / 2, width, height)
    return control.placedIn(controls, template.aspectRatio)
}

private fun CustomDeviceControl.supports(slot: CustomSignalSlot): Boolean = when (kind) {
    CustomControlKind.BUTTON, CustomControlKind.KEY -> slot == CustomSignalSlot.PRESS
    CustomControlKind.WHEEL, CustomControlKind.KNOB, CustomControlKind.DIAL -> true
}

internal fun CustomDeviceControl.signal(slot: CustomSignalSlot): InputControl.Key? = when (slot) {
    CustomSignalSlot.PRESS -> press
    CustomSignalSlot.POSITIVE -> positive
    CustomSignalSlot.NEGATIVE -> negative
}

private fun CustomDeviceControl.withSignal(slot: CustomSignalSlot, signal: InputControl.Key?): CustomDeviceControl = when (slot) {
    CustomSignalSlot.PRESS -> copy(press = signal)
    CustomSignalSlot.POSITIVE -> copy(positive = signal)
    CustomSignalSlot.NEGATIVE -> copy(negative = signal)
}

private fun UiDevice.isUsableHid(): Boolean =
    identity.transport == Transport.HID && (connected || needsConfirmation)
