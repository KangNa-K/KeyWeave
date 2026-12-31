package com.knj.keyweave

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.protocol.probeUsb
import com.knj.keyweave.protocol.probeBle
import android.Manifest
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.knj.keyweave.bridge.KeyboardBridge
import com.knj.keyweave.migration.LegacyMigration
import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.CustomDeviceBackup
import com.knj.keyweave.model.JoyConRumbleSettings
import com.knj.keyweave.model.MouseDragAnchor
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchVariant
import com.knj.keyweave.model.Q36MotionSettings
import com.knj.keyweave.model.UsageAggregate
import com.knj.keyweave.model.UsageFilter
import com.knj.keyweave.presets.PresetRepository
import com.knj.keyweave.protocol.readQ36Motion
import com.knj.keyweave.protocol.writeQ36Motion
import com.knj.keyweave.runtime.MapperAccessibilityService
import com.knj.keyweave.ui.AccessibilityStatus
import com.knj.keyweave.ui.MapperApp
import com.knj.keyweave.ui.UiAccess
import com.knj.keyweave.ui.UiApp
import com.knj.keyweave.ui.UiDevice
import com.knj.keyweave.ui.UiDeviceAction
import com.knj.keyweave.ui.UiHost
import com.knj.keyweave.ui.UiImportPreview
import com.knj.keyweave.ui.UiLearnedInput
import com.knj.keyweave.ui.UiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.UUID

private fun String.toReadableApplicationName(): String =
    split('.')
        .dropWhile { it in setOf("com", "org", "net", "cn", "jp", "co") }
        .joinToString(" ")
        .split('-', '_', ' ')
        .filter { it.isNotBlank() }
        .joinToString(" ") { part -> part.replaceFirstChar { character -> character.uppercaseChar() } }
        .ifBlank { this }

class MainActivity : ComponentActivity(), UiHost {
    override val updates by lazy { com.knj.keyweave.update.AppUpdateController(this, lifecycleScope) }
    private val mapper get() = application as MapperApplication
    private val runtime get() = mapper.runtime
    private val store get() = mapper.configStore
    private val mutableState by lazy { MutableStateFlow(UiState(store.config.value)) }
    override val state: StateFlow<UiState> get() = mutableState
    private val coexistence = MutableStateFlow<String?>(null)
    private val backgroundRestricted = MutableStateFlow(false)
    private val accessibilityEnabled = MutableStateFlow<Boolean?>(null)
    private val accessibilityStatus = MutableStateFlow(AccessibilityStatus.CHECKING)
    private val accessibilityObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = readAccessibilitySetting()
    }
    private var importResult: CompletableDeferred<Uri?>? = null
    private var exportResult: CompletableDeferred<Uri?>? = null
    private var usageExportResult: CompletableDeferred<Uri?>? = null
    private var bluetoothResult: CompletableDeferred<Boolean>? = null

    private val importPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { importResult?.complete(it) }
    private val exportPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { exportResult?.complete(it) }
    private val usageExportPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        usageExportResult?.complete(it)
    }
    private val bluetoothPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        bluetoothResult?.complete(requiredBluetoothPermissions().all(::granted))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        observeRuntime()
        val coldStart = !hasCreatedMainActivity && savedInstanceState == null
        hasCreatedMainActivity = true
        val tourBoxLaunchRequest = if (coldStart && ValueAnimator.areAnimatorsEnabled()) 1 else 0
        setContent { MapperApp(this, tourBoxLaunchRequest = tourBoxLaunchRequest) }
    }

    override fun onStart() {
        super.onStart()
        try {
            contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, accessibilityObserver,
            )
        } catch (_: SecurityException) {
            readAccessibilitySetting()
        }
    }

    override fun onStop() {
        contentResolver.unregisterContentObserver(accessibilityObserver)
        super.onStop()
    }

    private fun readAccessibilitySetting() {
        val component = ComponentName(this, MapperAccessibilityService::class.java)
        accessibilityEnabled.value = try {
            Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component }
        } catch (_: SecurityException) {
            null
        }
    }

    override fun onResume() {
        super.onResume()
        runtime.inspectingHid = true
        updates.onForeground()
        readAccessibilitySetting()
        backgroundRestricted.value = getSystemService(ActivityManager::class.java).isBackgroundRestricted
        detectCoexistence()
        runtime.bridge.refresh()
        mapper.ensureTourBoxForeground()
    }

    override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean =
        runtime.handleJoystick(event) || super.dispatchGenericMotionEvent(event)

    override fun onPause() {
        updates.onBackground()
        runtime.inspectingHid = false
        runtime.cancelLearn()
        super.onPause()
    }

    private fun observeRuntime() {
        lifecycleScope.launch {
            combine(runtime.accessibility, accessibilityEnabled) { connected, enabled ->
                AccessibilityStatus.resolve(connected, enabled)
            }.collectLatest { status ->
                accessibilityStatus.value = status
                if (status == AccessibilityStatus.CONNECTING) {
                    delay(4_000)
                    accessibilityStatus.value = AccessibilityStatus.resolve(
                        runtime.accessibility.value, accessibilityEnabled.value, timedOut = true,
                    )
                }
            }
        }
        val hidDevices = combine(runtime.hid.entries, runtime.hid.confirmedDevices) { hid, _ ->
            hid.map { entry ->
                val needsConfirmation = runtime.hid.needsConfirmation(entry.identity.id)
                val confirmed = runtime.hid.confirmedDevices.value[entry.identity.id]
                UiDevice(entry.identity, needsConfirmation = needsConfirmation,
                    runtimeId = (confirmed ?: entry.runtimeId).takeUnless { needsConfirmation })
            }
                .distinctBy { it.identity.id }
        }
        val status = combine(store.config, runtime.focus, accessibilityStatus, runtime.bridge.state, runtime.tourBox.status) {
            config, focus, accessibility, keyboard, tourBox ->
            UiState(
                config = config,
                accessibility = accessibility,
                keyboardReady = keyboard == KeyboardBridge.State.READY,
                keyboardStatus = keyboard.label,
                tourBoxStatus = tourBox.text,
                tourBoxConnected = tourBox.connected,
                tourBoxConnecting = tourBox.connecting,
                bleDiagnostics = tourBox.bleDiagnostics,
                hapticWriteFailed = tourBox.hapticWriteFailed,
                usbCandidates = tourBox.usbCandidates,
                bleCandidates = tourBox.bleCandidates,
                foregroundPackage = focus?.packageName?.takeUnless { it == packageName },
                devices = listOfNotNull(tourBox.device?.let { UiDevice(it, connected = tourBox.connected) }),
            )
        }
        val statusWithPressedKeys = combine(status, runtime.tourBox.pressedControls, runtime.tourBox.latestPress, backgroundRestricted) {
            current, pressed, latest, restricted ->
            current.copy(pressedTourBoxControls = pressed, latestTourBoxPress = latest, backgroundRestricted = restricted)
        }
        lifecycleScope.launch {
            combine(statusWithPressedKeys, hidDevices, runtime.diagnostic, coexistence, store.loadError) { current, hid, diagnostic, warning, loadError ->
                val detected = hid + current.devices
                val known = current.config.activeProfile.devices.filter { device -> detected.none { it.identity.id == device.id } }
                current.copy(
                    devices = detected + known.map { UiDevice(it, connected = false) },
                    devicesLoaded = true,
                    diagnostic = diagnostic,
                    coexistenceWarning = warning.takeIf { current.accessibilityReady },
                    loadError = loadError,
                )
            }.combine(runtime.usbButtonStatus) { state, status -> state.copy(usbButtonStatus = status) }
                .combine(runtime.visibleDiagramKey) { state, key -> state.copy(visibleDiagramKey = key) }
                .combine(runtime.visibleDiagramDeviceId) { state, deviceId -> state.copy(visibleDiagramDeviceId = deviceId) }
                .combine(runtime.hidReaderStatus) { state, status -> state.copy(hidReaderStatus = status) }
                .combine(runtime.gyroStatus) { state, status -> state.copy(gyroStatus = status) }
                .combine(runtime.hidSignal) { state, signal -> state.copy(hidSignal = signal) }
                .combine(runtime.recentHidPress) { state, signal -> state.copy(recentHidPress = signal) }
                .combine(runtime.joyConFeedback.status) { state, status -> state.copy(joyConRumbleStatus = status) }
                .combine(runtime.joyConSleepStatus) { state, status -> state.copy(joyConSleepStatus = status) }
                .combine(runtime.deviceBatteries) { state, batteries -> state.copy(deviceBatteries = batteries) }
                .collect { mutableState.value = it }
        }
    }

    override suspend fun updateConfig(transform: (MappingConfig) -> MappingConfig) {
        withContext(Dispatchers.IO) { store.update(transform) }
    }

    override fun toggleDeviceDiagram(diagram: com.knj.keyweave.ui.DeviceDiagram) =
        runtime.toggleDeviceDiagram(diagram)

    override fun toggleDeviceDiagram(diagram: com.knj.keyweave.ui.DeviceDiagram, device: DeviceIdentity?) =
        runtime.toggleDeviceDiagram(diagram, device)

    override suspend fun learnSignal(deviceId: String) = runtime.learn(deviceId, raw = true).control as InputControl.Key

    override fun reconnectUsb(deviceId: String) = runtime.reconnectUsb(deviceId)

    override fun testJoyConRumble(device: DeviceIdentity, settings: JoyConRumbleSettings, repeat: Boolean) =
        runtime.joyConFeedback.test(device, settings, repeat)

    override fun cancelJoyConRumbleTest(device: DeviceIdentity) = runtime.joyConFeedback.cancelTest(device)

    override fun refreshDeviceBatteries() = runtime.refreshDeviceBatteries()

    override suspend fun readJoyConBatterySample(device: DeviceIdentity) = runtime.readJoyConBatterySample(device)

    override fun observeHid(device: DeviceIdentity, source: String, update: (String) -> Unit): java.io.Closeable {
        check(runtime.hid.entries.value.singleOrNull { it.identity == device } != null) { "请仅连接一台相同标识的设备" }
        return when (source) {
            "gyro" -> runtime.observeGyro(device, update)
            "gyroCheck" -> runtime.observeGyro(device, update, checkOnly = true)
            "kernel" -> runtime.bridge.startInputProbe(device, update)
            "buttons" -> probeUsb(this, device, update, onButton = { slot, down ->
                update("K$slot · ${if (down) "按下" else "松开"}")
            })
            "ble" -> {
                var probe: java.io.Closeable? = null
                val job = lifecycleScope.launch {
                    try {
                        ensureBluetoothPermissions()
                        probe = probeBle(this@MainActivity, device, update)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        update(error.message ?: "蓝牙检测失败")
                    }
                }
                java.io.Closeable {
                    job.cancel()
                    probe?.close()
                }
            }
            else -> error("未知输入来源")
        }
    }

    override suspend fun readQ36Motion(device: DeviceIdentity, progress: (String) -> Unit): Q36MotionSettings {
        ensureBluetoothPermissions()
        return readQ36Motion(this, device, progress)
    }

    override suspend fun writeQ36Motion(
        device: DeviceIdentity,
        settings: Q36MotionSettings,
        progress: (String) -> Unit,
    ): Q36MotionSettings {
        ensureBluetoothPermissions()
        return writeQ36Motion(this, device, settings, progress)
    }

    override suspend fun probeInput() = runtime.learn(null, probe = true)
    override suspend fun learnInput(deviceId: String?) = runtime.learn(deviceId)

    override suspend fun learnHidChord(deviceId: String?, onPrefix: (UiLearnedInput?) -> Unit) =
        runtime.learnHidChord(deviceId, onPrefix)

    override suspend fun listApps(): List<UiApp> = withContext(Dispatchers.IO) {
        val presetLabels = runCatching {
            PresetRepository.load(this@MainActivity)
                .flatMap { app -> app.packages.map { packageName -> packageName to app.name } }
                .toMap()
        }.getOrDefault(emptyMap())
        @Suppress("DEPRECATION")
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { resolveUiApp(it, presetLabels) }
            .filterNot { it.packageName == packageName }
            .distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
    }

    private fun resolveUiApp(
        info: android.content.pm.ResolveInfo,
        presetLabels: Map<String, String>,
    ): UiApp {
        val packageName = info.activityInfo.packageName
        val systemLabel = info.loadLabel(packageManager).toString().trim()
        val label = systemLabel.takeUnless { it.isBlank() || it == packageName }
            ?: presetLabels[packageName]
            ?: packageName.toReadableApplicationName()
        return UiApp(packageName, label)
    }

    override suspend fun deviceAction(action: UiDeviceAction, candidate: String?) {
        when (action) {
            UiDeviceAction.CONNECT_USB -> runtime.tourBox.connectUsb()
            UiDeviceAction.CONNECT_BLE -> {
                ensureBluetoothPermissions()
                runtime.tourBox.connectBle()
            }
            UiDeviceAction.CONNECT_JOYCON2 -> {
                ensureBluetoothPermissions()
                runtime.startJoyCon2()
            }
            UiDeviceAction.CONFIRM_USB -> runtime.tourBox.confirmUsb(requireNotNull(candidate))
            UiDeviceAction.CONFIRM_BLE -> runtime.tourBox.confirmBle(requireNotNull(candidate))
            UiDeviceAction.CANCEL_CONNECTION -> runtime.tourBox.cancelConnection()
            UiDeviceAction.DISCONNECT -> runtime.tourBox.disconnect()
        }
    }

    override suspend fun openAccess(kind: UiAccess) {
        when (kind) {
            UiAccess.ACCESSIBILITY -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            UiAccess.BATTERY -> {
                val appUri = Uri.fromParts("package", packageName, null)
                val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri)
                try {
                    startActivity(Intent("android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL", appUri).setPackage("com.android.settings"))
                } catch (_: ActivityNotFoundException) {
                    startActivity(details)
                } catch (_: SecurityException) {
                    startActivity(details)
                }
            }
            UiAccess.SHIZUKU -> if (!runtime.bridge.requestPermission()) {
                val app = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
                startActivity(app ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
            }
        }
    }

    override suspend fun recordTouch(packageName: String, layout: TouchLayout): TouchVariant? {
        openTouchTarget(packageName, layout)
        return try {
            runtime.recordTouch(packageName, layout)
        } finally {
            returnFromTouch()
        }
    }

    override suspend fun testTouch(variant: TouchVariant) {
        openTouchTarget(variant.packageName, variant.layout)
        try {
            runtime.testTouch(variant)
        } finally {
            returnFromTouch()
        }
    }

    override suspend fun pickMouseDragAnchor(packageName: String, layout: TouchLayout): MouseDragAnchor? {
        openTouchTarget(packageName, layout, "起点拾取层")
        return try {
            runtime.pickMouseDragAnchor(packageName, layout)
        } finally {
            returnFromTouch()
        }
    }

    private fun openTouchTarget(target: String, layout: TouchLayout, layerLabel: String = "录制层") {
        check(runtime.accessibility.value) { "请等待无障碍服务连接后重试" }
        require(target != packageName) { "请选择另一个应用作为触屏目标" }
        val split = layout == TouchLayout.SPLIT_PORTRAIT || layout == TouchLayout.SPLIT_LANDSCAPE
        val intent = if (split) null else packageManager.getLaunchIntentForPackage(target)
        val instruction = when (layout) {
            TouchLayout.PORTRAIT -> "将目标应用切到竖屏，等待$layerLabel"
            TouchLayout.LANDSCAPE -> "将目标应用切到横屏，等待$layerLabel"
            TouchLayout.SPLIT_PORTRAIT -> "在 45 秒内将目标应用置于竖屏分屏，再点一下它的窗口，等待$layerLabel"
            TouchLayout.SPLIT_LANDSCAPE -> "在 45 秒内将目标应用置于横屏分屏，再点一下它的窗口，等待$layerLabel"
        }
        Toast.makeText(this, instruction, Toast.LENGTH_LONG).show()
        if (intent != null) startActivity(intent)
    }

    private fun returnFromTouch() {
        if (hasWindowFocus() || isFinishing || isDestroyed) return
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        runtime.returnToEditor(intent)
    }

    override suspend fun pickImport(): UiImportPreview? {
        check(importResult == null) { "文件选择器已打开" }
        val result = CompletableDeferred<Uri?>()
        importResult = result
        val uri = try {
            importPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            result.await()
        } finally {
            importResult = null
        } ?: return null
        return withContext(Dispatchers.IO) {
            val contents = readConfig(uri)
            val root = Json.parseToJsonElement(contents).jsonObject
            require(root["format"] != JsonPrimitive(CustomDeviceBackup.FORMAT)) {
                "请在「设备与连接」→「创建自定义设备」→「导入备份」中恢复自定义设备。"
            }
            require("format" !in root) { "请从「方案管理与分享」导入方案或软件预设。" }
            if ("schemaVersion" in root || "hardwareKeyboard" in root || "hardwareKeyboardProfiles" in root || "customMenus" in root) {
                val preview = LegacyMigration.preview(contents)
                UiImportPreview(
                    preview.config,
                    preview.asGlobal(),
                    "CSPDeck",
                    gestureSettings = preview.config.gestureSettings,
                    notices = preview.notices,
                )
            } else {
                UiImportPreview(ConfigStore.decodeBackup(contents), source = "KeyWeave 备份", restoreBackup = true)
            }
        }
    }

    override suspend fun applyImport(preview: UiImportPreview, asGlobal: Boolean) {
        val incoming = if (asGlobal) requireNotNull(preview.globalConfig) else preview.config
        if (preview.restoreBackup) {
            updateConfig { incoming }
            return
        }
        updateConfig { existing ->
            val profiles = existing.profiles.toMutableList()
            for (profile in incoming.profiles) {
                if (profile in profiles) continue
                val newProfile = if (profiles.any { it.id == profile.id }) profile.copy(id = UUID.randomUUID().toString()) else profile
                profiles.add(newProfile)
            }
            existing.copy(
                profiles = profiles,
                gestureSettings = preview.gestureSettings ?: existing.gestureSettings,
            )
        }
    }

    override suspend fun exportConfig() {
        check(exportResult == null) { "文件选择器已打开" }
        val result = CompletableDeferred<Uri?>()
        exportResult = result
        val uri = try {
            exportPicker.launch("keyweave-config.json")
            result.await()
        } finally {
            exportResult = null
        } ?: return
        withContext(Dispatchers.IO) {
            val stream = requireNotNull(contentResolver.openOutputStream(uri, "wt")) { "无法写入选择的文件" }
            stream.use { it.write(ConfigStore.encode(store.config.value).encodeToByteArray()) }
        }
    }

    override suspend fun clearUsageStats() {
        mapper.usageStatsStore.clear()
        mapper.inputUsageStatsStore.clear()
    }

    override suspend fun queryUsageStats(filter: UsageFilter): List<UsageAggregate> =
        mapper.usageStatsStore.query(filter)

    override suspend fun queryInputUsageStats(filter: UsageFilter): List<com.knj.keyweave.model.InputUsageAggregate> =
        mapper.inputUsageStatsStore.query(filter)

    override suspend fun exportUsageStats() {
        check(usageExportResult == null) { "文件选择器已打开" }
        val result = CompletableDeferred<Uri?>()
        usageExportResult = result
        val uri = try {
            usageExportPicker.launch("keyweave-usage-statistics.json")
            result.await()
        } finally {
            usageExportResult = null
        } ?: return
        val mapped = Json.parseToJsonElement(mapper.usageStatsStore.export()).jsonObject
        val inputs = Json.parseToJsonElement(mapper.inputUsageStatsStore.export()).jsonObject
        val contents = buildJsonObject {
            put("format", JsonPrimitive("KEYWEAVE_USAGE"))
            put("version", JsonPrimitive(2))
            put("aggregates", mapped.getValue("aggregates"))
            put("inputAggregates", inputs.getValue("inputAggregates"))
        }.toString()
        withContext(Dispatchers.IO) {
            val stream = requireNotNull(contentResolver.openOutputStream(uri, "wt")) { "无法写入选择的文件" }
            stream.use { it.write(contents.encodeToByteArray()) }
        }
    }

    private fun readConfig(uri: Uri): String {
        val stream = requireNotNull(contentResolver.openInputStream(uri)) { "无法打开选择的文件" }
        return stream.use(ConfigStore::readText)
    }

    private suspend fun ensureBluetoothPermissions() {
        val missing = requiredBluetoothPermissions().filterNot(::granted)
        if (missing.isEmpty()) return
        check(bluetoothResult == null) { "正在等待蓝牙权限确认" }
        val result = CompletableDeferred<Boolean>()
        bluetoothResult = result
        try {
            bluetoothPermissions.launch(missing.toTypedArray())
            check(result.await()) { "未获得设备检测所需的蓝牙权限" }
        } finally {
            bluetoothResult = null
        }
    }

    private fun requiredBluetoothPermissions(): List<String> = if (Build.VERSION.SDK_INT >= 31) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun detectCoexistence() {
        val manager = getSystemService(AccessibilityManager::class.java)
        val cspDeck = manager.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { ComponentName.unflattenFromString(it.id)?.packageName == "com.knj.cspdeck" }
        coexistence.value = if (cspDeck) "CSPDeck 无障碍服务已启用。请在 CSPDeck 停用同一设备的映射并断开 TourBox，再在这里接管。" else null
    }

    private companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        // Accessed only from onCreate on the main thread, including restores after process death.
        var hasCreatedMainActivity = false
    }
}
