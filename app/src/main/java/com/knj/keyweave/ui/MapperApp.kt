package com.knj.keyweave.ui

import com.knj.keyweave.model.isRotation
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.padControls
import com.knj.keyweave.model.ConfigValidation
import com.knj.keyweave.model.resolveCustomSignal
import com.knj.keyweave.model.calibratePadControl

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.ui.platform.testTag
import com.knj.keyweave.model.UsageAggregate
import com.knj.keyweave.model.InputUsageAggregate
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.customDeviceIdentities
import com.knj.keyweave.model.saveCustomDevice
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MouseDragTarget
import com.knj.keyweave.model.TourBoxMouseDragBinding
import com.knj.keyweave.model.MouseDragAnchor
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.isGyroButtonKeyCode
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.allRules
import com.knj.keyweave.model.plansFor
import com.knj.keyweave.model.savePlan
import com.knj.keyweave.model.selectPlan
import com.knj.keyweave.model.withPlanIds
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxHapticSetting
import com.knj.keyweave.tourbox.TourBoxPress
import com.knj.keyweave.tourbox.TourBoxWheel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.knj.keyweave.presets.PresetRepository
import com.knj.keyweave.presets.PresetApp
import com.knj.keyweave.model.MappingConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val LocalPresetApps = androidx.compose.runtime.compositionLocalOf<List<PresetApp>> { emptyList() }
internal val LocalPresetConfig = androidx.compose.runtime.compositionLocalOf { MappingConfig() }

private const val TOURBOX_FILTER = "workbench/tourbox"
private const val RECENT_DEVICE = "recent_device"
private const val REMOVED_DEVICES = "removed_device_ids"
private data class Operation(
    val label: String,
    val listening: Boolean,
    val cancelable: Boolean,
    val learningDevice: DeviceIdentity?,
    val mappingCapture: Boolean,
)
private data class Confirmation(val title: String, val message: String, val button: String, val action: () -> Unit)
private data class PendingNavigation(
    val preserveStatisticsOrigin: Boolean,
    val action: () -> Unit,
)
private data class AppRequest(val onPicked: (UiApp) -> Unit)
private data class StatisticsOrigin(
    val page: Page,
    val deviceRecord: String?,
    val genericTourBox: Boolean,
    val appScope: String?,
    val overviewId: String?,
    val control: TourBoxControl?,
    val prefix: TourBoxControl?,
) : java.io.Serializable

@Composable
fun MapperApp(
    host: UiHost,
    tourBoxLaunchRequest: Int = 1,
) {
    val state by host.state.collectAsState()
    KeyWeaveManagementTheme(state.config.appearance) {
        val profile = state.config.profiles.firstOrNull { it.id == state.config.activeProfileId }
        val context = LocalContext.current.applicationContext
        var catalog by remember { mutableStateOf<List<PresetApp>>(emptyList()) }
        var catalogError by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(context) {
            try {
                catalog = withContext(Dispatchers.IO) { PresetRepository.load(context) }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                catalogError = "无法加载内置预设。${failure.message.orEmpty()}"
            }
        }
        androidx.compose.runtime.CompositionLocalProvider(
            LocalMenus provides profile?.menus.orEmpty(),
            LocalPresetApps provides catalog,
            LocalPresetConfig provides state.config,
        ) {
            MapperWorkspace(host, remember { tourBoxLaunchRequest }, state, profile, catalogError)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MapperWorkspace(host: UiHost, tourBoxLaunchRequest: Int, state: UiState, profile: Profile?, catalogError: String?) {
    var page by rememberSaveable { mutableStateOf(Page.MAPPINGS) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val pageState = rememberSaveableStateHolder()
    // Keep the current editor's origin until finishEditor restores the previous statistics view.
    val (statisticsOrigin, setStatisticsOrigin) = rememberSaveable { mutableStateOf<StatisticsOrigin?>(null) }
    var initialCustomControl by rememberSaveable { mutableStateOf<String?>(null) }
    var usageHeatOpen by rememberSaveable(profile?.id) { mutableStateOf(false) }
    var planManagerOpen by rememberSaveable { mutableStateOf(false) }
    var gyroSetupOpen by rememberSaveable(profile?.id) { mutableStateOf(false) }
    var gyroMenuId by rememberSaveable(profile?.id) { mutableStateOf<String?>(null) }
    var selectedDeviceRecord by rememberSaveable { mutableStateOf<String?>(null) }
    var genericTourBox by rememberSaveable { mutableStateOf(false) }
    var startupResolved by rememberSaveable { mutableStateOf(false) }
    var appScope by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedRule by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedOverviewId by rememberSaveable { mutableStateOf<String?>(null) }
    var tourBoxControl by rememberSaveable { mutableStateOf<TourBoxControl?>(null) }
    var tourBoxPrefix by rememberSaveable { mutableStateOf<TourBoxControl?>(null) }
    var draft by rememberSaveable(stateSaver = MappingDraftSaver) { mutableStateOf<MappingDraft?>(null) }
    var edited by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var dismissedLoadError by rememberSaveable { mutableStateOf<String?>(null) }
    var probe by remember(profile?.id, page) { mutableStateOf<UiLearnedInput?>(null) }
    var operation by remember { mutableStateOf<Operation?>(null) }
    var recordedPrefix by remember { mutableStateOf<UiLearnedInput?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var apps by remember { mutableStateOf<List<UiApp>>(emptyList()) }
    var appListLoadFailed by remember { mutableStateOf(false) }
    var appRequest by remember { mutableStateOf<AppRequest?>(null) }
    var confirmation by remember { mutableStateOf<Confirmation?>(null) }
    var continueAfterEditing by remember { mutableStateOf<PendingNavigation?>(null) }
    var tuningWheel by rememberSaveable { mutableStateOf<TourBoxWheel?>(null) }
    var mouseDragManagerOpen by rememberSaveable(profile?.id) { mutableStateOf(false) }
    var mouseDragDraft by remember(profile?.id) { mutableStateOf<TourBoxMouseDragBinding?>(null) }
    var preview by remember { mutableStateOf<UiImportPreview?>(null) }
    var profileDialog by rememberSaveable { mutableStateOf(false) }
    var customEditorTemplate by rememberSaveable(stateSaver = CustomTemplateSaver) {
        mutableStateOf<CustomDeviceTemplate?>(null)
    }
    var customEditorOrigin by rememberSaveable { mutableStateOf(Page.DEVICES) }
    var tourBoxConnectionOpen by rememberSaveable { mutableStateOf(false) }
    var connectingFromWorkbench by rememberSaveable { mutableStateOf(false) }
    val coroutine = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val browserState = rememberSaveableStateHolder()
    val allMappingsKey = "allMappings/${profile?.id}"
    val context = LocalContext.current.applicationContext
    val startupPreferences = remember(context) {
        context.getSharedPreferences("mapper_workspace", android.content.Context.MODE_PRIVATE)
    }
    var recentDeviceRecord by remember(startupPreferences) {
        mutableStateOf(startupPreferences.getString(RECENT_DEVICE, null))
    }
    var removedDevices by remember(startupPreferences) {
        mutableStateOf(startupPreferences.getStringSet(REMOVED_DEVICES, null).orEmpty())
    }
    val connectedIds = state.devices.filter { it.connected }.map { it.identity.id }.toSet()
    val batteryPage = page.takeIf { it == Page.MAPPINGS || it == Page.DEVICES }
    val batteryConnections = state.devices.filter { it.connected && !it.needsConfirmation }
        .associate { it.identity.id to it.runtimeId }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(host, lifecycle, batteryPage, batteryConnections, state.keyboardReady) {
        if (batteryPage == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                host.refreshDeviceBatteries()
                delay(5 * 60_000L)
            }
        }
    }
    LaunchedEffect(host) {
        try {
            apps = host.listApps()
            appListLoadFailed = false
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            appListLoadFailed = true
        }
    }
    LaunchedEffect(connectedIds, removedDevices) {
        if (connectedIds.any { it in removedDevices }) {
            removedDevices = removedDevices - connectedIds
            startupPreferences.edit().putStringSet(REMOVED_DEVICES, removedDevices).apply()
        }
    }
    val recentDevice = remember(recentDeviceRecord) { recentDeviceRecord?.let(::decodeRecentDevice) }
    val selectedDevice = remember(selectedDeviceRecord) { selectedDeviceRecord?.let(::decodeRecentDevice) }
    val customTemplatesByDevice = remember(state.config.customDevices) {
        buildMap {
            state.config.customDevices.forEach { template ->
                template.boundDeviceIds.forEach { put(it, template) }
            }
        }
    }
    fun DeviceIdentity.usesBuiltInPad() = state.config.padDiagram(this) != null && id !in customTemplatesByDevice
    val availableDevices = (state.devices.map { it.identity } + listOfNotNull(selectedDevice, recentDevice) +
        state.config.profiles.flatMap { profileDevices ->
            profileDevices.devices.filter { device -> device.transport != Transport.HID || device.id in customTemplatesByDevice }
        }).distinctBy { it.id }
    val plans = selectedDevice?.let { profile?.plansFor(it.id, appScope) }
    var planDialog by remember(profile?.id, selectedDevice?.id, appScope) { mutableStateOf<PlanAction?>(null) }
    var keyboardConversion by remember(profile?.id, selectedDevice?.id, appScope) {
        mutableStateOf<KeyboardConversionSession?>(null)
    }
    val connectedTourBox = state.connectedTourBox
    val activeFilter = when {
        genericTourBox || (selectedDevice != null && selectedDevice.transport != Transport.HID) -> TOURBOX_FILTER
        else -> selectedDevice?.id
    }
    val customTemplate = customTemplatesByDevice[activeFilter]
    val pad = availableDevices.firstOrNull { it.id == activeFilter && it.usesBuiltInPad() }
    var physicalOverviewEntry by remember(profile?.id, activeFilter) {
        mutableStateOf<MappingOverviewEntry?>(null)
    }
    val tourBox = selectedDevice?.takeIf { it.transport != Transport.HID }
        ?.let { selected -> availableDevices.first { it.id == selected.id } }
    val viewingConnectedTourBox = connectedTourBox != null && connectedTourBox.id == tourBox?.id
    val captureReady = if (activeFilter == null) state.accessibilityReady || connectedTourBox != null
        else state.accessibilityReady && state.devices.any {
            it.identity.id == activeFilter && (it.connected || it.needsConfirmation)
        }
    val chordCaptureReady = state.accessibilityReady && state.devices.any {
        it.identity.transport == Transport.HID && (activeFilter == null || it.identity.id == activeFilter) &&
            (it.connected || it.needsConfirmation)
    }
    val catalog = LocalPresetApps.current
    val scopeChoices = remember(profile, appScope, apps, catalog) {
        listOf(WorkbenchChoice(null, "全局")) +
            (profile?.rules.orEmpty().mapNotNull { it.packageName } +
                profile?.scopedPlans.orEmpty().mapNotNull { it.packageName } + listOfNotNull(appScope))
                .distinct().map { target -> WorkbenchChoice(target, apps.appLabel(target, catalog), ChoiceRemoval.APP) }
    }
    val modelPreferences = remember(context) {
        context.getSharedPreferences("tourbox_diagram_models", android.content.Context.MODE_PRIVATE)
    }
    fun savedTourBoxModel(deviceId: String): TourBoxDiagramModel? {
        val saved = modelPreferences.getString(deviceId, null)
        return TourBoxDiagramModel.entries.find { it.name == saved }
    }
    val modelDevice = if (page == Page.DEVICES) connectedTourBox ?: tourBox else tourBox
    val modelPreferenceKey = modelDevice?.id ?: "offline"
    var manualModel by remember(modelPreferenceKey) {
        mutableStateOf(savedTourBoxModel(modelPreferenceKey))
    }
    val detectedModel = TourBoxDiagramModel.detectedFromName(modelDevice?.name)
    val tourBoxModel = manualModel ?: detectedModel ?: TourBoxDiagramModel.ELITE
    var modelPicker by rememberSaveable(modelPreferenceKey) { mutableStateOf(false) }
    fun setTourBoxModel(model: TourBoxDiagramModel?) {
        manualModel = model
        modelPreferences.edit().putString(modelPreferenceKey, model?.name).apply()
        modelPicker = false
    }
    val pressedTourBox = if (viewingConnectedTourBox) {
        state.pressedTourBoxControls.mapNotNull(InputControl.TourBox::knownControl).toSet()
    } else emptySet()
    var liveTourBoxPress by remember { mutableStateOf<TourBoxPress?>(null) }
    val drawerVisible = drawer.isShowing
    val launcherBlockedByInteraction = draft != null || selectedRule != null || operation != null || confirmation != null ||
        appRequest != null || tuningWheel != null || mouseDragManagerOpen || mouseDragDraft != null ||
        modelPicker || tourBoxConnectionOpen ||
        continueAfterEditing != null || preview != null || profileDialog || planDialog != null ||
        keyboardConversion != null || planManagerOpen || drawerVisible
    val awaitingStartup = !startupResolved && !launcherBlockedByInteraction
    val idleMappings = !awaitingStartup && page == Page.MAPPINGS && !launcherBlockedByInteraction
    val visibleTourBoxWorkbench = idleMappings && activeFilter == TOURBOX_FILTER
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val observeTourBox = !usageHeatOpen && visibleTourBoxWorkbench && viewingConnectedTourBox &&
        windowFocused
    // Animate the mounted diagram with its existing responsive size and rotation.
    val intro = if (startupResolved && state.devicesLoaded && tourBoxLaunchRequest != 0) {
        remember(tourBoxLaunchRequest) {
            if (customTemplate != null || !ValueAnimator.areAnimatorsEnabled() ||
                !idleMappings || profile == null || usageHeatOpen) null
            else if (pad != null) {
                PadLaunchIntro(
                    requireNotNull(state.config.padDiagram(pad)), pad.id, state.hidSignal,
                    connected = state.devices.any { it.identity.id == pad.id && it.connected },
                )
            } else if (visibleTourBoxWorkbench) {
                TourBoxLaunchIntro(state.tourBoxLaunchTarget(::savedTourBoxModel))
            } else null
        }?.takeIf { it.available && customTemplate == null }
    } else null
    val activeIntro = intro
    val showInlineIntro = activeIntro != null

    fun showDevice(device: DeviceIdentity?, showTourBox: Boolean = false) {
        // Leaving the all-device search ends that search, but visiting another page preserves it.
        if (activeFilter == null && (device != null || showTourBox)) browserState.removeState(allMappingsKey)
        selectedOverviewId = null
        selectedDeviceRecord = device?.let(::encodeRecentDevice)
        genericTourBox = showTourBox && device == null
    }

    LaunchedEffect(state.devices, state.config.hidDiagrams, selectedDevice?.id, idleMappings, startupResolved) {
        if (startupResolved && idleMappings) {
            state.q36ModeReplacement(selectedDevice, removedDevices)?.let { showDevice(it) }
        }
    }

    LaunchedEffect(startupResolved, state.devicesLoaded, launcherBlockedByInteraction) {
        if (startupResolved) return@LaunchedEffect
        if (!launcherBlockedByInteraction) {
            if (!state.devicesLoaded) return@LaunchedEffect
            // A connection already in progress gets a short chance to settle before choosing the landing device.
            val first = host.state.value
            val snapshot = if (first.tourBoxConnecting && first.connectedTourBox == null) {
                withTimeoutOrNull(650) {
                    host.state.first { !it.tourBoxConnecting || it.connectedTourBox != null }
                }
            } else first
            showDevice((snapshot ?: host.state.value).startupDevice(recentDevice, removedDevices))
        }
        startupResolved = true
    }
    LaunchedEffect(selectedDeviceRecord, page, startupResolved, statisticsOrigin) {
        if (statisticsOrigin != null) return@LaunchedEffect
        val current = selectedDeviceRecord
        if (startupResolved && page == Page.MAPPINGS && current != null && current != recentDeviceRecord) {
            startupPreferences.edit().putString(RECENT_DEVICE, current).apply()
            recentDeviceRecord = current
        }
    }
    LaunchedEffect(connectedTourBox?.id, connectingFromWorkbench) {
        if (connectingFromWorkbench && connectedTourBox != null) {
            if (draft == null && selectedRule == null) showDevice(connectedTourBox)
            connectingFromWorkbench = false
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        intro?.finish()
    }

    LaunchedEffect(observeTourBox, connectedTourBox?.id) {
        liveTourBoxPress = null
        if (!observeTourBox) return@LaunchedEffect
        var lastSequence = host.state.value.latestTourBoxPress?.sequence
        host.state.collect { current ->
            val press = current.latestTourBoxPress ?: return@collect
            if (press.deviceId == connectedTourBox.id && press.sequence != lastSequence) {
                lastSequence = press.sequence
                liveTourBoxPress = press
            }
        }
    }

    fun selectTourBox(control: TourBoxControl?, prefix: TourBoxControl? = null) {
        tourBoxControl = control
        tourBoxPrefix = prefix
    }

    fun run(
        label: String,
        listening: Boolean = false,
        cancelable: Boolean = false,
        learningDevice: DeviceIdentity? = null,
        mappingCapture: Boolean = false,
        onSuccess: () -> Unit = {},
        action: suspend () -> Unit,
    ) {
        if (operation != null) return
        error = null
        operation = Operation(label, listening, cancelable, learningDevice, mappingCapture)
        job = coroutine.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message?.takeIf { it.isNotBlank() } ?: "操作未完成，请重试。"
                return@launch
            } finally {
                operation = null
            }
            onSuccess()
        }
    }

    fun notify(message: String) { coroutine.launch { snackbar.showSnackbar(message) } }

    fun discard(preserveStatisticsOrigin: Boolean = false) {
        draft = null
        if (!preserveStatisticsOrigin) setStatisticsOrigin(null)
        edited = false
        error = null
    }

    fun saveDraft(
        editing: MappingDraft,
        onSaved: () -> Unit = {},
        preserveStatisticsOrigin: Boolean = statisticsOrigin != null,
    ) {
        run("正在保存映射", onSuccess = onSaved) {
            host.updateConfig { editing.saveTo(it) }
            appScope = editing.packageName
            discard(preserveStatisticsOrigin)
            selectedRule = null
            notify("映射已保存")
        }
    }

    fun navigate(preserveStatisticsOrigin: Boolean = false, action: () -> Unit) {
        if (operation != null) return
        if (edited) {
            continueAfterEditing = PendingNavigation(preserveStatisticsOrigin, action)
        } else {
            discard(preserveStatisticsOrigin)
            action()
        }
    }

    fun removeHistoryDevice(id: String) {
        if (host.state.value.devices.any { it.identity.id == id && it.connected }) return
        if (selectedDevice?.id == id) {
            selectedRule = null
            selectTourBox(null)
            showDevice(null)
        }
        removedDevices = removedDevices + id
        val editor = startupPreferences.edit().putStringSet(REMOVED_DEVICES, removedDevices)
        if (recentDevice?.id == id) {
            recentDeviceRecord = null
            editor.remove(RECENT_DEVICE)
        }
        editor.apply()
        notify("已从历史设备中移除")
    }

    fun edit(value: MappingDraft, origin: StatisticsOrigin? = statisticsOrigin) {
        setStatisticsOrigin(origin)
        selectedRule = null
        draft = value
        edited = false
        error = null
    }

    fun revise(value: MappingDraft) {
        if (draft != value) edited = true
        draft = value
    }

    fun pickApp(onPicked: (UiApp) -> Unit) { appRequest = AppRequest(onPicked) }

    fun removeScope(target: String) {
        val current = host.state.value.config.activeProfile
        val rules = current.allRules.filter { it.packageName == target }
        val groups = current.scopedPlans.filter { it.packageName == target }
        fun closeScope() {
            if (appScope == target) {
                appScope = null
                selectedRule = null
                selectedOverviewId = null
                selectTourBox(null)
            }
        }
        if (rules.isEmpty() && groups.isEmpty()) {
            closeScope()
            return
        }
        val deviceCount = (rules.map { it.deviceId } + groups.map { it.deviceId }).distinct().size
        confirmation = Confirmation(
            "删除应用映射？",
            "将从「${current.name}」中删除「${apps.appLabel(target, catalog)}」在 $deviceCount 台设备上的全部方案及 ${rules.size} 条专属映射。删除后，该应用将使用全局映射。",
            "删除应用及方案",
        ) {
            run("正在删除应用映射") {
                host.updateConfig { config ->
                    config.changeProfile(current.id) { latest ->
                        check(config.activeProfileId == current.id && latest == current) {
                            "方案或应用映射已变化，请重新打开后再试。"
                        }
                        latest.copy(rules = latest.rules.filterNot { it.packageName == target },
                            pending = latest.pending.filterNot { it.reRecordScope?.packageName == target },
                            scopedPlans = latest.scopedPlans.filterNot { it.packageName == target })
                    }
                }
                closeScope()
                notify("已删除 ${rules.size} 条应用映射")
            }
        }
    }

    fun updatePlan(change: (Profile) -> Profile) {
        val expected = profile ?: return
        run("正在更新方案") {
            host.updateConfig { config ->
                check(config.activeProfileId == expected.id && config.activeProfile.scopedPlans == expected.scopedPlans) { "映射已变化，请重新操作。" }
                config.changeProfile(expected.id, change)
            }
            planDialog = null
            selectedRule = null
            selectedOverviewId = null
            selectTourBox(null)
        }
    }

    fun switchProfile(id: String) {
        if (id == profile?.id) return
        navigate {
            run("正在切换配置组") {
                host.updateConfig { current ->
                    check(current.profiles.any { it.id == id }) { "此配置组已不存在。" }
                    current.copy(activeProfileId = id)
                }
                selectedRule = null
                selectedOverviewId = null
                selectTourBox(null)
                notify("已切换配置组")
            }
        }
    }

    fun manageDevice(action: UiDeviceAction, candidate: String?) {
        run("正在处理设备连接") { host.deviceAction(action, candidate) }
    }

    fun openAccess(access: UiAccess) {
        run("正在打开设置") { host.openAccess(access) }
    }

    fun togglePause() {
        val pause = !state.config.paused
        run(if (pause) "正在暂停映射" else "正在恢复映射") { host.updateConfig { it.copy(paused = pause) } }
    }

    fun updateHaptics(wheel: TourBoxWheel, setting: TourBoxHapticSetting) {
        run("正在保存震动设置") {
            host.updateConfig { config ->
                config.copy(tourBoxHaptics = config.tourBoxHaptics + (wheel to setting))
            }
        }
    }

    fun openMouseDragSettings() {
        navigate {
            selectedRule = null
            mouseDragManagerOpen = true
            error = null
        }
    }

    fun editMouseDrag(binding: TourBoxMouseDragBinding) {
        error = null
        mouseDragDraft = binding
        mouseDragManagerOpen = false
    }

    fun createMouseDrag() {
        editMouseDrag(
            TourBoxMouseDragBinding(
                id = newId(),
                modifier = InputControl.TourBox(TourBoxControl.TOP.code),
                wheel = TourBoxWheel.KNOB,
                target = MouseDragTarget.SLIDER_HORIZONTAL,
            ),
        )
    }

    fun saveMouseDrag() {
        val value = mouseDragDraft ?: return
        val profileId = profile?.id ?: return
        run("正在保存鼠标拖拽") {
            host.updateConfig { config ->
                check(config.profiles.any { it.id == profileId }) { "当前配置组已不存在。" }
                config.changeProfile(profileId) { latest ->
                    val current = latest.tourBoxMouseDrags
                    val next = if (current.any { it.id == value.id }) {
                        current.map { if (it.id == value.id) value else it }
                    } else current + value
                    latest.copy(tourBoxMouseDrags = next)
                }
            }
            mouseDragDraft = null
            mouseDragManagerOpen = true
            error = null
        }
    }

    fun deleteMouseDrag() {
        val value = mouseDragDraft ?: return
        val profileId = profile?.id ?: return
        run("正在删除鼠标拖拽") {
            host.updateConfig { config ->
                check(config.profiles.any { it.id == profileId }) { "当前配置组已不存在。" }
                config.changeProfile(profileId) { latest ->
                    latest.copy(tourBoxMouseDrags = latest.tourBoxMouseDrags.filterNot { it.id == value.id })
                }
            }
            mouseDragDraft = null
            mouseDragManagerOpen = true
            error = null
        }
    }

    fun pickMouseDragOrigin(packageName: String, layout: TouchLayout) {
        if (operation != null) return
        error = null
        run("正在拾取拖拽起点", cancelable = true) {
            val anchor = host.pickMouseDragAnchor(packageName, layout) ?: return@run
            val current = mouseDragDraft ?: return@run
            val anchors = current.anchors.filterNot { it.packageName == packageName && it.layout == layout } + anchor
            mouseDragDraft = current.copy(anchors = anchors)
        }
    }

    fun openTourBoxDetail(control: TourBoxControl, device: DeviceIdentity? = connectedTourBox ?: tourBox) {
        showDevice(device, showTourBox = true)
        page = Page.MAPPINGS
        selectedRule = null
        selectTourBox(control)
    }

    fun openLearned(
        current: Profile,
        learned: UiLearnedInput,
        prefix: TourBoxControl? = null,
        gesture: TriggerGesture = TriggerGesture.PRESS,
    ) {
        val combination = prefix?.let { InputControl.TourBox(it.code, it.rotary) }
        val trigger = Trigger(learned.control, tourBoxPrefix = combination, gesture = gesture).normalized()
        val row = current.mappingRows(appScope, learned.device).firstOrNull { it.rule.trigger.normalized() == trigger }
        if (activeFilter != null || learned.device.transport != Transport.HID) showDevice(learned.device)
        if (learned.device.transport == Transport.HID) selectedOverviewId = learned.device.padEntry(trigger).id
        page = Page.MAPPINGS
        when {
            row?.inherited == true -> {
                discard()
                selectedRule = row.rule.id
            }
            row != null -> edit(MappingDraft.from(
                current.id, row.rule, menus = current.menus,
                hidSettings = state.config.hidSettings[row.rule.deviceId],
            ))
            else -> edit(MappingDraft(current.id, appScope, deviceId = learned.device.id,
                learnedDevice = learned.device, control = learned.control, tourBoxPrefix = combination, gesture = gesture))
        }
    }

    fun openCaptured(current: Profile, learned: UiLearnedInput) {
        val device = learned.device
        val key = learned.control
        if (device.usesBuiltInPad() && key is InputControl.Key) {
            showDevice(device)
            page = Page.MAPPINGS
            selectedRule = null
            val controls = device.padControls(state.config.hidSettings[device.id] ?: HidSettings())
            if (controls.values.any { it.keyCode == key.keyCode }) {
                selectedOverviewId = device.padEntry(key).id
                return
            }
        }
        selectedOverviewId = null
        val control = (key as? InputControl.TourBox)?.knownControl()
        if (control != null) openTourBoxDetail(control, device) else openLearned(current, learned)
    }

    fun startCapture() {
        val current = profile ?: return
        val selectedDevice = state.devices.firstOrNull { device ->
            (device.connected || device.needsConfirmation) && device.identity.id == activeFilter
        }
        val target = selectedDevice?.identity ?: connectedTourBox.takeIf { viewingConnectedTourBox }
        navigate {
            run("按一下按钮或转动旋钮", listening = true, learningDevice = target, mappingCapture = true) {
                openCaptured(current, host.learnInput(target?.id))
            }
        }
    }

    fun showPhysicalEntry(entry: MappingOverviewEntry) {
        selectedRule = null
        physicalOverviewEntry = entry
        selectedOverviewId = entry.id
    }

    val startChordCapture: () -> Unit = {
        val target = availableDevices.firstOrNull { it.id == activeFilter && it.transport == Transport.HID }
        navigate {
            run("请按住第一个按键，再按下第二个按键。", listening = true, learningDevice = target) {
                try {
                    val learned = host.learnHidChord(target?.id) { recordedPrefix = it }
                    val trigger = Trigger(learned.control, prefix = requireNotNull(learned.prefix))
                    showPhysicalEntry(learned.device.padEntry(trigger))
                } finally {
                    recordedPrefix = null
                }
            }
        }
    }

    fun calibratePad(slot: Int, label: String) {
        val device = pad ?: return
        if (!captureReady) {
            error = "请连接设备并开启无障碍后再校准。"
            return
        }
        run("请按一下设备上的 $label", listening = true, cancelable = true, learningDevice = device) {
            val signal = host.learnSignal(device.id)
            host.updateConfig { config -> config.calibratePadControl(device, slot, signal) }
            notify("已校准 $label，原有映射已保留")
        }
    }

    fun startFromDevice(device: DeviceIdentity, confirm: Boolean) {
        val current = profile ?: return
        run(
            if (confirm) "按一下此设备上的按钮以确认" else "按一下按钮或转动旋钮",
            listening = true,
            learningDevice = device,
            mappingCapture = !confirm,
        ) {
            val learned = host.learnInput(device.id)
            if (confirm) {
                host.updateConfig { config ->
                    config.changeProfile(current.id) { latest ->
                        latest.copy(devices = latest.devices.filterNot { it.id == learned.device.id } + learned.device)
                    }
                }
                notify("已确认 ${learned.device.name}")
            } else {
                showDevice(learned.device)
                openCaptured(current, learned)
            }
        }
    }

    fun openCustomEditor(template: CustomDeviceTemplate, controlId: String? = null) {
        initialCustomControl = controlId
        customEditorOrigin = page
        customEditorTemplate = template
        page = Page.CUSTOM_DEVICE
    }

    fun closeCustomEditor() {
        customEditorTemplate = null
        error = null
        page = customEditorOrigin
    }

    fun cancelCustomEditor() {
        val current = customEditorTemplate ?: return closeCustomEditor()
        val original = state.config.customDevices.firstOrNull { it.id == current.id }
            ?: CustomDeviceTemplate(current.id, "我的自定义设备")
        if (current == original) closeCustomEditor() else {
            confirmation = Confirmation("放弃修改？", "这次对设备模板的修改尚未保存。", "放弃", ::closeCustomEditor)
        }
    }

    fun navigateTo(target: Page) {
        navigate {
            error = null
            selectedRule = null
            usageHeatOpen = false
            page = target
        }
    }

    val statisticsDevices = (availableDevices + profile?.devices.orEmpty()).distinctBy { it.id }
    fun editStatistic(record: UsageAggregate) {
        val device = statisticsDevices.firstOrNull { it.id == record.deviceId }
        val rule = profile?.rules?.find { it.id == record.ruleId && it.deviceId == record.deviceId }
        if (profile == null || profile.id != record.profileId || device == null || rule == null) {
            error = "这条记录对应的设备或映射已不在当前配置中。"
            return
        }
        navigate {
            val origin = StatisticsOrigin(
                page, selectedDeviceRecord, genericTourBox, appScope, selectedOverviewId, tourBoxControl, tourBoxPrefix,
            )
            usageHeatOpen = false
            // A temporary editor must keep the all-device search and the heat page's original cache key.
            selectedDeviceRecord = encodeRecentDevice(device)
            genericTourBox = false
            appScope = rule.packageName
            selectTourBox((rule.trigger.control as? InputControl.TourBox)?.knownControl(),
                rule.trigger.tourBoxPrefix?.knownControl())
            selectedOverviewId = if (device.transport == Transport.HID) device.padEntry(rule.trigger).id else null
            page = Page.MAPPINGS
            edit(MappingDraft.from(
                profile.id, rule, menus = profile.menus,
                hidSettings = state.config.hidSettings[rule.deviceId],
            ), origin)
        }
    }

    fun createStatisticMapping(record: InputUsageAggregate) {
        val current = profile
        val device = statisticsDevices.firstOrNull { it.id == record.deviceId }
        if (current == null || current.id != record.profileId || device == null) {
            error = "这条输入记录对应的设备或配置组已不在当前配置中。"
            return
        }
        val planGroup = current.plansFor(device.id, record.packageName)
        val sourcePlanIsActive = record.planId == planGroup.activeId ||
            record.planId == null && planGroup.plans.size == 1
        if (!sourcePlanIsActive) {
            error = "这条输入记录来自其他方案，请切换到对应方案后再创建映射。"
            return
        }
        navigate {
            val origin = StatisticsOrigin(
                page, selectedDeviceRecord, genericTourBox, appScope, selectedOverviewId, tourBoxControl, tourBoxPrefix,
            )
            usageHeatOpen = false
            selectedDeviceRecord = encodeRecentDevice(device)
            genericTourBox = false
            appScope = record.packageName
            selectTourBox(null)
            selectedOverviewId = null
            page = Page.MAPPINGS
            edit(MappingDraft.forUnmappedInput(record), origin)
        }
    }

    fun finishEditor() {
        selectedRule = null
        statisticsOrigin?.let { origin ->
            selectedDeviceRecord = origin.deviceRecord
            genericTourBox = origin.genericTourBox
            appScope = origin.appScope
            selectedOverviewId = origin.overviewId
            selectTourBox(origin.control, origin.prefix)
            page = origin.page
            usageHeatOpen = origin.page == Page.MAPPINGS
            setStatisticsOrigin(null)
        }
    }

    BackHandler(enabled = !drawerVisible && operation == null &&
        (draft != null || selectedRule != null || selectedOverviewId != null || usageHeatOpen || page != Page.MAPPINGS)) {
        if (page == Page.CUSTOM_DEVICE) return@BackHandler cancelCustomEditor()
        val inEditor = draft != null || selectedRule != null
        navigate(preserveStatisticsOrigin = inEditor && statisticsOrigin != null) {
            when {
                inEditor -> finishEditor()
                page != Page.MAPPINGS -> page = Page.MAPPINGS
                usageHeatOpen -> usageHeatOpen = false
                else -> selectedOverviewId = null
            }
        }
    }

    fun closePlanManager() {
        if (operation != null) return
        error = null
        planManagerOpen = false
    }

    val operationStatus: @Composable () -> Unit = {
        operation?.takeUnless { it.listening || tourBoxConnectionOpen }?.let { current ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Box(Modifier.weight(1f)) { SupportingText(current.label) }
                if (current.cancelable) TextButton(onClick = { job?.cancel() }) { Text("取消") }
            }
        }
    }

    val pageStatus: @Composable () -> Unit = {
        if (!planManagerOpen) operationStatus()
        state.loadError?.takeUnless { it == dismissedLoadError }?.let { message ->
            ErrorMessage(message) { dismissedLoadError = message }
        }
        if (page == Page.PRESETS && appListLoadFailed) {
            ErrorMessage("无法读取已安装应用，可继续预览。")
        }
        if (!planManagerOpen && !tourBoxConnectionOpen) {
            error?.let { ErrorMessage(it) { error = null } }
        }
    }

    WorkspaceNavigation(drawer, page, state.config, operation == null,
        onProfile = ::switchProfile, onCreateProfile = { profileDialog = true }, onPage = ::navigateTo,
    ) {
        Scaffold(
            snackbarHost = { if (!planManagerOpen) SnackbarHost(snackbar) },
            containerColor = MaterialTheme.colorScheme.background,
        ) { insets ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
                if (awaitingStartup) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center).size(24.dp), strokeWidth = 2.dp)
                    return@BoxWithConstraints
                }
                val fontScale = LocalDensity.current.fontScale
                val margin = workspaceHorizontalMargin(LocalWorkspaceWidth.current ?: maxWidth)
                val workspaceWidth = maxWidth.coerceAtMost(WorkspaceMaxWidth) - margin * 2
                val wide = (LocalWorkspaceWidth.current ?: maxWidth).value / fontScale.coerceAtLeast(1f) >= 840f
                val hasEditor = draft != null || selectedRule != null
                val firstDeviceSetup = activeFilter == null && availableDevices.isEmpty() && !hasEditor &&
                    state.devicesLoaded && state.config.customDevices.isEmpty() && profile?.rules?.isEmpty() == true
                // Keep the editor presentation stable while the IME opens. Including the IME
                // inset in this decision moves a wide-screen editor between the split and
                // single-panel branches, which disposes its text field and drops focus.
                val prioritizeEditor = remember(hasEditor, wide, fontScale) {
                    hasEditor && (!wide || maxHeight.value / fontScale < 420f)
                }
                val workspaceIntro = if (showInlineIntro) {
                    Modifier.clearAndSetSemantics { hideFromAccessibility() }
                        .focusProperties { onEnter = { cancelFocusChange() } }
                        .focusGroup()
                } else Modifier
                val workspaceImePadding = if (hasEditor) Modifier else Modifier.imePadding()
                Column(Modifier.widthIn(max = WorkspaceMaxWidth).fillMaxSize().then(workspaceIntro)
                    .then(workspaceImePadding)
                    .padding(horizontal = margin, vertical = WorkspaceVerticalMargin),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (page) {
                        Page.MAPPINGS -> if (!prioritizeEditor) {
                            val offlineTemplates = state.config.customDevices.filter { it.boundDeviceIds.isEmpty() }
                                .associateBy { "workbench/template/${it.id}" }
                            val visibleDevices = availableDevices.filter { device ->
                                device.id !in removedDevices || device.id in connectedIds || device.id == selectedDevice?.id
                            }
                            val deviceChoices = listOf(WorkbenchChoice(null, "所有设备")) + visibleDevices.map { device ->
                                WorkbenchChoice(
                                    device.id,
                                    if (device.id == tourBox?.id) tourBoxModel.title
                                    else customTemplatesByDevice[device.id]?.name ?: device.name,
                                    removal = ChoiceRemoval.DEVICE.takeIf { state.devicesLoaded && device.id !in connectedIds },
                                    battery = state.deviceBatteries[device.id].takeIf { device.id in batteryConnections },
                                )
                            } + offlineTemplates.map { (id, template) ->
                                WorkbenchChoice(id, "${template.name} · 离线模板")
                            } + listOfNotNull(WorkbenchChoice(TOURBOX_FILTER, "TourBox").takeIf {
                                genericTourBox || visibleDevices.none { it.transport != Transport.HID }
                            })
                            val selectedDeviceChoice = if (genericTourBox) TOURBOX_FILTER else selectedDevice?.id
                            MappingWorkbenchToolbar(
                                modifier = Modifier.revealWorkspace(activeIntro),
                                state = state, devices = deviceChoices, selectedDevice = selectedDeviceChoice,
                                scopes = scopeChoices, selectedScope = appScope,
                                ready = operation == null, width = workspaceWidth.value,
                                tourBox = activeFilter == TOURBOX_FILTER,
                                deviceConnected = if (activeFilter == TOURBOX_FILTER) viewingConnectedTourBox
                                    else selectedDevice?.let { selected ->
                                        state.devices.any { it.identity.id == selected.id && it.connected && !it.needsConfirmation }
                                    },
                                onModelPicker = { modelPicker = true },
                                onRemoveDevice = { id ->
                                    if (id == selectedDeviceChoice) navigate { removeHistoryDevice(id) }
                                    else removeHistoryDevice(id)
                                },
                                onDevice = { id -> if (id != selectedDeviceChoice) navigate {
                                    selectedRule = null
                                    selectTourBox(null)
                                    val offline = offlineTemplates[id]
                                    if (offline != null) {
                                        selectedOverviewId = null
                                        openCustomEditor(offline)
                                    } else {
                                        showDevice(availableDevices.firstOrNull { it.id == id }, showTourBox = id == TOURBOX_FILTER)
                                    }
                                } },
                                plans = plans,
                                onPlan = { id ->
                                    if (plans != null && plans.activeId != id) navigate {
                                        updatePlan { it.selectPlan(plans, id) }
                                    }
                                },
                                onPlanAction = { action -> navigate {
                                    if (action == PlanAction.SHARE) {
                                        planManagerOpen = true
                                    } else if (action == PlanAction.DELETE && plans != null) {
                                        val fallback = plans.plans.first { it.id != plans.activeId }
                                        confirmation = Confirmation("删除方案？",
                                            "将删除「${plans.active.name}」及其专属映射，并启用「${fallback.name}」。",
                                            "删除方案") {
                                            updatePlan { it.selectPlan(plans, fallback.id, deleteCurrent = true) }
                                        }
                                    } else if (action == PlanAction.CONVERT_TO_KEYBOARD && plans != null) {
                                        val target = requireNotNull(selectedDevice)
                                        error = null
                                        keyboardConversion = KeyboardConversionSession(
                                            expectedProfile = requireNotNull(profile),
                                            device = target,
                                            scope = appScope,
                                            planName = plans.active.name,
                                            scopeName = appScope?.let { apps.appLabel(it, catalog) } ?: "全局",
                                        )
                                    } else planDialog = action
                                } },
                                onScope = { scope -> if (scope != appScope) navigate { appScope = scope; selectedRule = null } },
                                onRemoveScope = { target ->
                                    if (target == appScope) navigate { removeScope(target) }
                                    else removeScope(target)
                                },
                                onChooseApp = { pickApp { app -> navigate { appScope = app.packageName; selectedRule = null } } },
                                onPause = ::togglePause,
                                onAccess = { openAccess(UiAccess.ACCESSIBILITY) },
                            )
                        }
                        Page.DEVICES, Page.USAGE -> WorkspacePageHeader(page)
                        Page.MENUS -> if (profile == null) WorkspacePageHeader(page)
                        Page.SETTINGS, Page.PRESETS -> Unit
                        Page.CUSTOM_DEVICE -> WorkbenchBackBar("自定义设备", operation == null, ::cancelCustomEditor)
                    }
                    if (page == Page.MAPPINGS && !prioritizeEditor && !firstDeviceSetup &&
                        profile != null && state.needsQuickStart(profile, selectedDevice?.id)
                    ) {
                        TextButton(onClick = { navigateTo(Page.DEVICES) }, enabled = operation == null,
                            modifier = Modifier.revealWorkspace(activeIntro)) {
                            Text("快速开始 · 连接设备、检查授权并试按")
                        }
                    }
                    // Pages that own their header place transient messages below it.
                    when (page) {
                        Page.PRESETS, Page.SETTINGS -> Unit
                        Page.MENUS -> if (profile == null) pageStatus()
                        else -> pageStatus()
                    }
                    if (state.backgroundRestricted && page == Page.MAPPINGS && !prioritizeEditor) {
                        Row(Modifier.fillMaxWidth().revealWorkspace(activeIntro), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("后台运行受限，系统可能停止映射。建议将电池用量设为「不受限制」。",
                                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { openAccess(UiAccess.BATTERY) }, enabled = operation == null) {
                                Text("电池设置")
                            }
                        }
                    }
                    val pageKey = if (page == Page.CUSTOM_DEVICE) {
                        "custom/${customEditorTemplate?.id}/$initialCustomControl"
                    } else "${profile?.id}/${page.name}"
                    pageState.SaveableStateProvider(pageKey) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            if (page == Page.MAPPINGS && usageHeatOpen && profile != null && !prioritizeEditor) {
                                val heatDeviceId = when {
                                    activeFilter == TOURBOX_FILTER -> tourBox?.id
                                    activeFilter?.startsWith("workbench/template/") == true -> null
                                    else -> activeFilter
                                }
                                browserState.SaveableStateProvider("heat/${profile.id}/$heatDeviceId/$appScope") {
                                    UsageHeatWorkbench(
                                        host = host,
                                        state = state,
                                        profile = profile,
                                        devices = statisticsDevices,
                                        apps = apps,
                                        onEditMapping = ::editStatistic,
                                        onCreateMapping = ::createStatisticMapping,
                                        deviceId = heatDeviceId,
                                        packageName = appScope,
                                        tourBoxModel = tourBoxModel.takeIf {
                                            activeFilter == TOURBOX_FILTER || (tourBox != null && tourBox.id == heatDeviceId)
                                        },
                                        onUsageHeat = { usageHeatOpen = false },
                                    )
                                }
                            } else when (page) {
                                Page.PRESETS -> {
                                    PresetLibrary(host, state, apps, appScope, selectedDevice, tourBoxModel,
                                        pageStatus = pageStatus,
                                        catalogError = catalogError,
                                        ready = operation == null && state.loadError == null,
                                        onApplied = { device, target ->
                                            showDevice(device)
                                            appScope = target
                                            selectedRule = null
                                            selectTourBox(null)
                                            page = Page.MAPPINGS
                                            notify("预设已应用")
                                        },
                                        onLearn = { device, accept ->
                                            run("请按下要绑定的实体键", listening = true, learningDevice = device) {
                                                val input = host.learnInput(device?.id)
                                                check(input.device.transport == Transport.HID) { "请使用普通键盘或快捷键盘。" }
                                                accept(input)
                                            }
                                        },
                                        onSave = { transform, done ->
                                            run("正在保存预设", onSuccess = done) { host.updateConfig(transform) }
                                        },
                                    )
                                }
                                Page.MENUS -> {
                                    if (profile != null) {
                                        MenuManager(
                                            profile, apps, operation == null, state.accessibilityReady,
                                            pageStatus = pageStatus,
                                            onBack = { page = Page.MAPPINGS },
                                            dismissRequested = false,
                                            onDismissHandled = {},
                                            onSelectApp = ::pickApp,
                                            onRecord = { target, layout, accept ->
                                                run("正在目标应用中录制", cancelable = true) {
                                                    host.recordTouch(target, layout)?.let { variant ->
                                                        check(variant.packageName == target && variant.layout == layout) {
                                                            "录制返回的目标应用或布局不匹配。"
                                                        }
                                                        accept(variant)
                                                    }
                                                }
                                            },
                                            onTestTouch = { variant ->
                                                run("正在目标应用中试运行", cancelable = true) {
                                                    host.testTouch(variant)
                                                    notify("触屏试运行已完成")
                                                }
                                            },
                                            onUpdate = { transform, done ->
                                                run("正在保存菜单", onSuccess = done) {
                                                    host.updateConfig { it.changeProfile(profile.id, transform) }
                                                }
                                            },
                                            onConfigureGyro = { menu ->
                                                gyroMenuId = menu?.id
                                                gyroSetupOpen = true
                                            },
                                        )
                                    } else EmptyPanel("没有可用配置组", "请从左上角导航创建或选择配置组。")
                                }
                                Page.SETTINGS -> Surface(Modifier.fillMaxSize().testTag("workspaceSettings"),
                                    shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                                    SettingsPage(
                                        host = host,
                                        pageStatus = pageStatus,
                                        state = state, active = profile, ready = operation == null,
                                        planBarDevice = selectedDevice, planBarPackage = appScope,
                                        planBarPlans = plans?.plans.orEmpty(),
                                        onResolveReminder = { reminder ->
                                            updatePlan { it.copy(pending = it.pending - reminder) }
                                        },
                                        onPause = ::togglePause,
                                        onCustomMotionEnabled = { enabled ->
                                            run("正在保存动效设置") {
                                                host.updateConfig { config ->
                                                    config.copy(customDeviceMotion = config.customDeviceMotion.copy(enabled = enabled))
                                                }
                                            }
                                        },
                                        onAccess = ::openAccess,
                                        onImport = { run("正在读取配置") { preview = host.pickImport() } },
                                        onExport = { run("正在导出配置") { host.exportConfig() } },
                                        onGestureSettings = { settings ->
                                            run("正在保存按压设置") { host.updateConfig { it.copy(gestureSettings = settings) } }
                                        },
                                        onFeedbackSettings = { settings ->
                                            run("正在保存操作提示设置") {
                                                host.updateConfig { it.copy(feedbackSettings = settings) }
                                            }
                                        },
                                        onClearUsage = {
                                            run("正在清空使用统计") { host.clearUsageStats() }
                                        },
                                        onExportUsage = {
                                            run("正在导出使用统计") { host.exportUsageStats() }
                                        },
                                        onHaptics = ::updateHaptics,
                                        onPlanBarSettings = { settings ->
                                            run("正在保存方案栏设置") {
                                                host.updateConfig { latest ->
                                                    latest.changeProfile(profile?.id ?: return@updateConfig latest) { current ->
                                                        val group = current.plansFor(settings.deviceId, settings.packageName)
                                                        val normalized = settings.withPlanIds(group.plans.map { it.id })
                                                        val existing = current.planBars.filterNot {
                                                            it.deviceId == normalized.deviceId && it.packageName == normalized.packageName
                                                        }
                                                        current.copy(planBars = existing + normalized)
                                                    }
                                                }
                                            }
                                        },
                                        updates = host.updates,
                                    )
                                }
                                Page.DEVICES -> DevicesPage(
                                    host = host,
                                    capturing = operation?.mappingCapture == true,
                                    captureDeviceId = operation?.learningDevice?.id,
                                    state = state,
                                    profile = profile,
                                    tourBoxModel = tourBoxModel,
                                    onTourBoxModelPicker = { modelPicker = true },
                                    ready = operation == null,
                                    onAccess = ::openAccess,
                                    onDeviceAction = ::manageDevice,
                                    onLearn = ::startFromDevice,
                                    customDevices = state.config.customDevices,
                                    onHidDiagram = { device, diagram ->
                                        run("正在保存设备图") {
                                            host.updateConfig { it.withHidDiagram(device, diagram) }
                                            showDevice(device)
                                            page = Page.MAPPINGS
                                        }
                                    },
                                    onToggleDeviceDiagram = host::toggleDeviceDiagram,
                                    quickStart = {
                                        if (profile != null) QuickStart(
                                            state, profile, scopeChoices, appScope, probe, operation == null,
                                            onScope = { appScope = it },
                                            onProbe = {
                                                run("试按一次按钮或转动旋钮", listening = true) {
                                                    probe = null
                                                    probe = host.probeInput()
                                                }
                                            },
                                            onEdit = { input ->
                                                showDevice(input.device)
                                                openCaptured(profile, input)
                                            },
                                            onAccess = ::openAccess,
                                            onResume = ::togglePause,
                                        )
                                    },
                                    onCreateCustomDevice = {
                                        openCustomEditor(CustomDeviceTemplate(id = newId(), name = "我的自定义设备"))
                                    },
                                    onEditCustomDevice = { openCustomEditor(it) },
                                    onConfigureTourBox = { control -> if (profile != null) navigate { openTourBoxDetail(control) } },
                                )
                                Page.USAGE -> if (profile != null) UsageHeatPage(
                                    host = host,
                                    state = state,
                                    profile = profile,
                                    apps = apps,
                                    devices = statisticsDevices,
                                    onEditMapping = ::editStatistic,
                                    onCreateMapping = ::createStatisticMapping,
                                ) else EmptyPanel("没有可用配置组", "请从左上角导航创建或选择配置组。")
                                Page.CUSTOM_DEVICE -> {
                                    val editingTemplate = customEditorTemplate
                                    if (editingTemplate == null) {
                                        EmptyPanel("没有选择设备模板", "请返回「设备与连接」重新打开。")
                                    } else {
                                        val bindableDevices = (state.devices + state.config.profiles.flatMap { profile ->
                                            profile.devices.map { device -> UiDevice(device, connected = false) }
                                        }).distinctBy { it.identity.id }
                                        CustomDeviceEditor(
                                            template = editingTemplate,
                                            initialControlId = initialCustomControl,
                                            globalMotion = state.config.customDeviceMotion,
                                            connectedDevices = bindableDevices.filter { device ->
                                                val owner = customTemplatesByDevice[device.identity.id]
                                                owner == null || owner.id == editingTemplate.id
                                            },
                                            recentInput = state.hidSignal,
                                            accessibilityReady = state.accessibilityReady,
                                            ready = operation == null && state.loadError == null,
                                            modifier = Modifier.fillMaxSize(),
                                            onChange = { customEditorTemplate = it },
                                            onCancel = ::cancelCustomEditor,
                                            onSave = { template ->
                                                run("正在保存自定义设备") {
                                                    host.updateConfig { config ->
                                                        config.saveCustomDevice(template, state.devices.map { it.identity })
                                                    }
                                                    if (customEditorOrigin == Page.MAPPINGS) {
                                                        bindableDevices.firstOrNull { it.identity.id in template.boundDeviceIds }
                                                            ?.let { showDevice(it.identity) }
                                                    }
                                                    closeCustomEditor()
                                                    notify("自定义设备已保存")
                                                }
                                            },
                                            onCapture = { deviceId, complete ->
                                                val device = bindableDevices.firstOrNull { it.identity.id == deviceId }
                                                run("请按下按键或转动控件", listening = true, learningDevice = device?.identity) {
                                                    complete(host.learnSignal(deviceId))
                                                }
                                            },
                                        )
                                    }
                                }
                                Page.MAPPINGS -> if (profile != null) {
                                    val rows = remember(profile, appScope, activeFilter) {
                                        if (activeFilter == TOURBOX_FILTER) emptyList()
                                        else profile.rows(appScope).filter { activeFilter == null || it.rule.deviceId == activeFilter }
                                    }
                                    val editing = draft?.takeIf { it.profileId == profile.id }
                                    val tourBoxRows = tourBox?.let { profile.mappingRows(appScope, it) }.orEmpty()
                                    val row = (if (activeFilter == TOURBOX_FILTER) tourBoxRows else rows).firstOrNull { it.rule.id == selectedRule }
                                    val settings = state.config.hidSettings[activeFilter] ?: HidSettings()
                                    val showEditor = editing != null || row != null
                                    val fixedTourBoxBinding = activeFilter == TOURBOX_FILTER && tourBoxControl != null &&
                                        editing?.control is InputControl.TourBox
                                    val scopeName = appScope?.let { apps.appLabel(it, catalog) } ?: "全局"
                                    val selectRule: (RuleRow) -> Unit = { picked ->
                                        navigate(preserveStatisticsOrigin = statisticsOrigin != null) {
                                            if (picked.inherited) selectedRule = picked.rule.id else edit(MappingDraft.from(
                                                profile.id, picked.rule, menus = profile.menus,
                                                hidSettings = state.config.hidSettings[picked.rule.deviceId],
                                            ))
                                        }
                                    }
                                    val editorHeroKey = editing?.let { draft ->
                                        val control = (draft.control as? InputControl.TourBox)?.knownControl()
                                        control?.let {
                                            tourBoxActionHeroKey(
                                                control = it,
                                                prefix = draft.tourBoxPrefix?.knownControl(),
                                                gesture = draft.gesture,
                                                ruleId = draft.original?.id,
                                            )
                                        }
                                    }
                                    val editor: @Composable (Modifier) -> Unit = { modifier ->
                                        if (editing != null) {
                                            val device = editing.learnedDevice ?: profile.devices.find { it.id == editing.deviceId }
                                            val fallback = editing.original?.let { rule ->
                                                val source = if (device?.transport != Transport.HID) tourBox ?: device else device
                                                source?.let { profile.mappingRows(rule.packageName, it).find { it.rule.id == rule.id }?.fallback }
                                            }
                                            val padKey = (editing.control as? InputControl.Key)?.takeIf { pad != null }
                                            val padLabel = if (pad != null && padKey != null) {
                                                val slot = pad.padControls(settings).entries.firstOrNull { it.value.keyCode == padKey.keyCode }?.key
                                                state.config.padDiagram(pad)?.let { diagram ->
                                                    slot?.takeIf { it in diagram.keysBySlot }?.let { diagram.displayKey(it, diagram.rotation()).title }
                                                } ?: padKey.label()
                                            } else null
                                            val bindingEditor = fixedTourBoxBinding || padLabel != null
                                            val editorRows = if (fixedTourBoxBinding) tourBoxRows else rows
                                            val physicalTrigger = editing.trigger?.physical()?.normalized()
                                            val deviceRows = editorRows.filter { fixedTourBoxBinding || it.rule.deviceId == editing.deviceId }
                                            val occupiedGestures = if (physicalTrigger == null) emptySet() else deviceRows.filter {
                                                it.rule.id != editing.id && it.rule.trigger.physical().normalized() == physicalTrigger
                                            }.map { it.rule.trigger.gesture }.toSet()
                                            val availableGestures = if (bindingEditor) {
                                                TriggerGesture.entries.filter {
                                                    it == editing.gesture || it !in occupiedGestures &&
                                                        editing.supportsGesture(it)
                                                }.toSet()
                                            } else emptySet()
                                            val addGesture: ((TriggerGesture) -> Unit)? = if (physicalTrigger == null) null else ({ gesture ->
                                                val siblingExists = deviceRows.any {
                                                    it.rule.id != editing.id &&
                                                        it.rule.trigger.physical().normalized() == physicalTrigger &&
                                                        it.rule.trigger.gesture == gesture
                                                }
                                                if (!siblingExists) navigate(preserveStatisticsOrigin = statisticsOrigin != null) {
                                                    edit(MappingDraft(
                                                        profileId = editing.profileId,
                                                        packageName = editing.packageName,
                                                        deviceId = editing.deviceId,
                                                        learnedDevice = editing.learnedDevice,
                                                        control = editing.control,
                                                        gesture = gesture,
                                                        prefix = editing.prefix,
                                                        tourBoxPrefix = editing.tourBoxPrefix,
                                                    ))
                                                }
                                            })
                                            BindingHeroAnchorIf(
                                                key = editorHeroKey,
                                                endpoint = BindingHeroEndpoint.TARGET,
                                                modifier = modifier,
                                            ) {
                                            EditorPanel(
                                                modifier = Modifier.fillMaxSize(),
                                                draft = editing,
                                                motionCheck = {
                                                    val connected = state.devices.singleOrNull {
                                                        it.connected && it.identity.id == editing.deviceId
                                                    }
                                                    JoyConMotionCheck(host, connected?.identity, state.keyboardReady)
                                                },
                                                scopeName = listOfNotNull(
                                                    editing.packageName?.let { apps.appLabel(it, catalog) } ?: "全局",
                                                    plans?.active?.name,
                                                ).joinToString(" · "),
                                                device = device,
                                                fallback = fallback.takeIf { !bindingEditor || editing.gesture == editing.original?.trigger?.gesture },
                                                ready = operation == null,
                                                accessibility = state.accessibility,
                                                keyboardReady = state.keyboardReady,
                                                fixedTourBoxModel = tourBoxModel.takeIf { fixedTourBoxBinding },
                                                padLabel = padLabel,
                                                availableGestures = availableGestures,
                                                apps = apps,
                                                onChange = ::revise,
                                                onCaptureWheelSelection = {
                                                    val targetDeviceId = editing.deviceId
                                                    run("录入内圈切换键", listening = true, learningDevice = device) {
                                                        val learned = host.learnInput(targetDeviceId)
                                                        check(learned.device.id == targetDeviceId) { "请在当前绑定所属的设备上录入切换键。" }
                                                        val key = learned.control as? InputControl.Key
                                                            ?: error("内圈切换键必须是实体按键。")
                                                        check(key.keyCode != 0 && isGyroButtonKeyCode(key.keyCode)) { "无法识别该实体按键，请重试。" }
                                                        check(key.keyCode != (editing.control as? InputControl.Key)?.keyCode) {
                                                            "内圈切换键不能与当前触发键相同。"
                                                        }
                                                        revise(editing.copy(wheelSelectionButtonCode = key.keyCode))
                                                    }
                                                },
                                                onPickMouseDragOrigin = { packageName, layout ->
                                                    run("正在拾取体感鼠标起点", cancelable = true) {
                                                        val anchor = host.pickMouseDragAnchor(packageName, layout)
                                                            ?: return@run
                                                        revise(editing.copy(
                                                            anchors = editing.anchors.filterNot {
                                                                it.packageName == packageName && it.layout == layout
                                                            } + anchor,
                                                        ))
                                                    }
                                                },
                                                onBack = { navigate(preserveStatisticsOrigin = true, action = ::finishEditor) },
                                                onAccess = ::openAccess,
                                                onLearn = { prefix ->
                                                    val label = if (prefix) {
                                                        "在同一设备上按下前缀键。此映射生效时，前缀键会被占用。"
                                                    } else "按一下按钮或转动旋钮"
                                                    val bindCaptureToDevice = prefix ||
                                                        statisticsOrigin != null && editing.original == null && editing.control == null
                                                    val targetDeviceId = editing.deviceId.takeIf { bindCaptureToDevice }
                                                    run(label, listening = true, learningDevice = device.takeIf { bindCaptureToDevice }) {
                                                        val learned = host.learnInput(targetDeviceId)
                                                        if (prefix) {
                                                            check(learned.device.id == editing.deviceId) { "请在触发键所属的设备上录入前缀。" }
                                                            when (val key = learned.control) {
                                                                is InputControl.Key -> {
                                                                    check(!key.isRotation) { "旋转方向不能作为组合前缀。" }
                                                                    check(editing.control is InputControl.Key) { "前缀必须是同一设备的实体键。" }
                                                                    revise(editing.copy(prefix = key, tourBoxPrefix = null))
                                                                }
                                                                is InputControl.TourBox -> {
                                                                    check(editing.control is InputControl.TourBox && !key.rotary && key != editing.control) {
                                                                        "请按下另一个 TourBox 实体按钮作为前缀。"
                                                                    }
                                                                    revise(editing.copy(prefix = null, tourBoxPrefix = key))
                                                                }
                                                            }
                                                        } else {
                                                            val rotary = learned.control.isRotation
                                                            if (activeFilter != null) showDevice(learned.device)
                                                            selectedOverviewId = if (learned.control is InputControl.Key) {
                                                                learned.device.padEntry(learned.control).id
                                                            } else null
                                                            val learnedDraft = editing.copy(
                                                                deviceId = learned.device.id, learnedDevice = learned.device, control = learned.control,
                                                                prefix = editing.prefix.takeIf { learned.device.id == editing.deviceId && learned.control is InputControl.Key },
                                                                tourBoxPrefix = editing.tourBoxPrefix.takeIf {
                                                                    learned.device.id == editing.deviceId && learned.control is InputControl.TourBox && it != learned.control
                                                                },
                                                                paired = null,
                                                            )
                                                            revise(if (rotary) learnedDraft.withMode(editing.sendMode) else learnedDraft)
                                                        }
                                                    }
                                                },
                                                occupiedGestures = occupiedGestures,
                                                onAddGesture = addGesture,
                                                onSelectApp = ::pickApp,
                                                onRecord = { target, layout ->
                                                    run("正在目标应用中录制", cancelable = true) {
                                                        val variant = host.recordTouch(target, layout)
                                                        if (variant != null) {
                                                            check(variant.packageName == target) { "录制返回的目标应用不匹配。" }
                                                            revise(editing.copy(variants = editing.variants.filterNot {
                                                                it.packageName == variant.packageName && it.layout == variant.layout
                                                            } + variant))
                                                        }
                                                    }
                                                },
                                                onTestTouch = { variant ->
                                                    run("正在目标应用中试运行", cancelable = true) {
                                                        host.testTouch(variant)
                                                        notify("触屏试运行已完成")
                                                    }
                                                },
                                                onSave = { saveDraft(editing, ::finishEditor) },
                                                onDelete = editing.original?.let { original ->
                                                    {
                                                        val restore = fallback != null
                                                        confirmation = Confirmation(
                                                            if (restore) "恢复全局映射？" else "删除映射？",
                                                            if (fallback != null) "将移除此应用的覆盖，恢复为「${fallback.outputLabel(profile.menus)}」。" else "此映射将从当前方案移除。",
                                                            if (restore) "恢复全局" else "删除映射",
                                                        ) {
                                                            run("正在移除映射") {
                                                                host.updateConfig { config -> config.changeProfile(editing.profileId) { latest ->
                                                                    check(latest.rules.any { it == original }) { "映射已变化，请重新打开后再试。" }
                                                                    latest.copy(rules = latest.rules.filterNot { it.id == original.id })
                                                                } }
                                                                discard(preserveStatisticsOrigin = statisticsOrigin != null)
                                                                finishEditor()
                                                                notify(if (restore) "已恢复全局" else "映射已删除")
                                                            }
                                                        }
                                                    }
                                                },
                                            )
                                            }
                                        } else if (row?.inherited == true) {
                                            InheritedEditor(modifier, row.rule, scopeName, operation == null,
                                                onBack = { selectedRule = null },
                                                onOverride = { passthrough ->
                                                    val override = MappingDraft.from(
                                                        profile.id, row.rule, appScope, profile.menus,
                                                        state.config.hidSettings[row.rule.deviceId],
                                                    )
                                                    edit(override)
                                                    if (passthrough) revise(override.withMode(SendMode.STANDARD).copy(kind = ActionKind.PASS))
                                                },
                                            )
                                        }
                                    }
                                    if (prioritizeEditor && showEditor) {
                                        editor(Modifier.fillMaxSize())
                                    } else if (firstDeviceSetup) {
                                        FirstDeviceSetup(
                                            model = tourBoxModel,
                                            ready = operation == null,
                                            onConnect = { navigateTo(Page.DEVICES) },
                                            onPreview = { control ->
                                                showDevice(null, showTourBox = true)
                                                selectTourBox(control)
                                            },
                                        )
                                    } else if (activeFilter == TOURBOX_FILTER) {
                                        browserState.SaveableStateProvider("tourbox/${profile.id}/${tourBox?.id}") {
                                            fun choose(control: TourBoxControl, prefix: TourBoxControl?, gesture: TriggerGesture) {
                                                val device = tourBox ?: return
                                                navigate(preserveStatisticsOrigin = statisticsOrigin != null) {
                                                    val learned = UiLearnedInput(device, InputControl.TourBox(control.code, control.rotary))
                                                    openLearned(profile, learned, prefix, gesture)
                                                }
                                            }
                                            key(tourBox?.id, profile.id) {
                                                TourBoxWorkbench(
                                                    model = tourBoxModel, rows = tourBoxRows, selected = tourBoxControl,
                                                    selectedPrefix = tourBoxPrefix,
                                                    onSelection = { control, prefix ->
                                                        navigate(preserveStatisticsOrigin = statisticsOrigin != null) {
                                                            selectedRule = null
                                                            selectTourBox(control, prefix)
                                                        }
                                                    },
                                                    editorContent = if (showEditor) editor else null,
                                                    editorHeroKey = editorHeroKey,
                                                    onEditorBack = { navigate(preserveStatisticsOrigin = true, action = ::finishEditor) },
                                                    ready = operation == null, canConfigure = tourBox != null,
                                                    connected = viewingConnectedTourBox, pressedControls = pressedTourBox,
                                                    physicalSelection = liveTourBoxPress.takeIf { observeTourBox },
                                                    editing = showEditor,
                                                    onConnectDevice = { navigate { tourBoxConnectionOpen = true } },
                                                    onTuneWheel = if (tourBoxModel.supportsHapticAdjustment) ({ tuningWheel = it }) else null,
                                                    onEditControl = ::choose,
                                                    onRule = selectRule,
                                                    intro = activeIntro as? TourBoxLaunchIntro,
                                                    usageHeatActive = usageHeatOpen,
                                                    onUsageHeat = { navigate { selectedRule = null; usageHeatOpen = true } },
                                                    onMouseDrags = ::openMouseDragSettings,
                                                    mouseDragCount = profile.tourBoxMouseDrags.size,
                                                )
                                            }
                                        }
                                    } else {
                                        val entries = remember(rows) { rows.mappingOverviewEntries() }
                                        val devices = remember(profile.devices, availableDevices) {
                                            (profile.devices + availableDevices).associateBy { it.id }
                                        }
                                        val mappingsKey = if (activeFilter == null) allMappingsKey else "mappings/${profile.id}/$activeFilter"
                                        browserState.SaveableStateProvider(mappingsKey) {
                                            MappingOverview(
                                                entries = entries, devices = devices, selectedId = selectedOverviewId,
                                                searchEnabled = activeFilter == null,
                                                pad = pad,
                                                diagram = pad?.let(state.config::padDiagram),
                                                editorContent = if (showEditor) editor else null,
                                                intro = activeIntro as? PadLaunchIntro,
                                                settings = settings,
                                                customTemplate = customTemplate,
                                                hidDevice = devices[activeFilter],
                                                editingKey = editing?.control as? InputControl.Key,
                                                physicalSelectionEnabled = !launcherBlockedByInteraction && windowFocused && !gyroSetupOpen,
                                                customMotion = customTemplate?.effectiveMotion(state.config.customDeviceMotion) ?: state.config.customDeviceMotion,
                                                usageHeatActive = usageHeatOpen,
                                                onUsageHeat = { navigate { selectedRule = null; usageHeatOpen = true } },
                                                readerStatus = state.hidReaderStatus[activeFilter] ?: when {
                                                    !captureReady -> "请连接设备并开启无障碍"
                                                    state.config.paused -> "映射已暂停"
                                                    !state.keyboardReady -> "请连接 Shizuku"
                                                    else -> "等待内核连接"
                                                },
                                                ready = operation == null, captureReady = captureReady,
                                                capturing = operation?.mappingCapture == true,
                                                recentInput = state.hidSignal?.takeIf { signal ->
                                                    (activeFilter == null || signal.deviceId == activeFilter) && signal.deviceId in devices
                                                },
                                                recentPress = state.recentHidPress?.takeIf { signal ->
                                                    state.accessibilityReady &&
                                                        (activeFilter == null || signal.deviceId == activeFilter) &&
                                                        signal.deviceId in connectedIds
                                                },
                                                deviceSettings = state.config.hidSettings,
                                                physicalEntry = physicalOverviewEntry,
                                                onPhysicalEntry = { entry ->
                                                    navigate(preserveStatisticsOrigin = statisticsOrigin != null) {
                                                        showPhysicalEntry(entry)
                                                    }
                                                },
                                                chordCaptureReady = chordCaptureReady,
                                                onCaptureChord = startChordCapture.takeIf { pad == null && customTemplate == null },
                                                onSelect = { id ->
                                                    if (id == null && showEditor) {
                                                        navigate(preserveStatisticsOrigin = true, action = ::finishEditor)
                                                    }
                                                    else if (id != selectedOverviewId) navigate(
                                                        preserveStatisticsOrigin = statisticsOrigin != null,
                                                    ) {
                                                        selectedRule = null
                                                        selectedOverviewId = id
                                                    }
                                                },
                                                onCapture = ::startCapture,
                                                onCalibratePad = ::calibratePad,
                                                onBinding = { deviceId, trigger, binding ->
                                                    if (binding != null) selectRule(binding) else navigate(
                                                        preserveStatisticsOrigin = statisticsOrigin != null,
                                                    ) {
                                                        edit(MappingDraft(
                                                            profileId = profile.id, packageName = appScope, deviceId = deviceId,
                                                            learnedDevice = devices[deviceId],
                                                            control = trigger.control, gesture = trigger.gesture,
                                                            prefix = trigger.prefix, tourBoxPrefix = trigger.tourBoxPrefix,
                                                        ))
                                                    }
                                                },
                                                onCustomControl = selectControl@{ control, slot ->
                                                    val device = devices[activeFilter] ?: return@selectControl
                                                    val deviceId = device.id
                                                    val rawSignal = control.signal(slot)
                                                    val signal = rawSignal?.let { device.resolveCustomSignal(settings, it) }
                                                    if (signal == null && customTemplate != null) {
                                                        navigate(preserveStatisticsOrigin = statisticsOrigin != null) {
                                                            selectedRule = null
                                                            openCustomEditor(customTemplate, control.id)
                                                        }
                                                    } else if (signal != null) {
                                                        try {
                                                            customTemplate?.let { ConfigValidation.validateCustomMapping(it, device, settings) }
                                                        } catch (failure: IllegalArgumentException) {
                                                            notify(failure.message.orEmpty())
                                                            return@selectControl
                                                        }
                                                        val trigger = Trigger(signal)
                                                        val binding = rows.firstOrNull {
                                                            it.rule.trigger.normalized() == trigger.normalized()
                                                        }
                                                        navigate(preserveStatisticsOrigin = statisticsOrigin != null) {
                                                            selectedOverviewId = device.padEntry(trigger).id
                                                            if (binding != null) selectRule(binding) else edit(MappingDraft(
                                                                profileId = profile.id,
                                                                packageName = appScope,
                                                                deviceId = deviceId,
                                                                learnedDevice = devices[deviceId],
                                                                control = signal,
                                                            ))
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                    }
                                } else {
                                    EmptyPanel("没有可用配置组", "请从左上角导航创建或选择配置组。")
                                }
                            }
                        }
                    }
                }
                if (activeIntro != null) {
                    DeviceIntroSkipTarget(activeIntro, Modifier.matchParentSize())
                }
            }
        }
    }

    if (planManagerOpen) {
        WorkbenchDialog(
            onClose = ::closePlanManager,
            snackbar = snackbar,
        ) {
            operationStatus()
            error?.let { ErrorMessage(it) { error = null } }
            PlanManager(
                state, apps, selectedDevice, appScope,
                busy = operation != null, onBack = ::closePlanManager,
                onApply = { expected, result, device, scope ->
                    run("正在保存方案", onSuccess = {
                        showDevice(device)
                        appScope = scope
                        selectedRule = null
                        selectTourBox(null)
                        closePlanManager()
                        page = Page.MAPPINGS
                        notify("已另存并启用")
                    }) {
                        host.updateConfig { latest ->
                            check(latest == expected && host.state.value.loadError == null) {
                                "配置已变化，请重新确认预览。"
                            }
                            result
                        }
                    }
                },
            )
        }
    }

    UpdateNotice(host.updates)

    if (gyroSetupOpen) {
        GyroSetupDialog(host, state, gyroMenuId) { gyroSetupOpen = false }
    }

    if (tourBoxConnectionOpen) {
        TourBoxConnectionDialog(
            state = state,
            device = connectedTourBox,
            busy = operation != null,
            error = error,
            onDismiss = {
                tourBoxConnectionOpen = false
                connectingFromWorkbench = false
                error = null
            },
            onDeviceAction = { action, candidate ->
                connectingFromWorkbench = action != UiDeviceAction.DISCONNECT && action != UiDeviceAction.CANCEL_CONNECTION
                manageDevice(action, candidate)
            },
        )
    }
    if (modelPicker) {
        TourBoxModelDialog(detectedModel, manualModel, onDismiss = { modelPicker = false }, onChoose = ::setTourBoxModel)
    }
    tuningWheel?.let { wheel ->
        TourBoxHapticsDialog(
            wheel, state.config.tourBoxHaptics[wheel] ?: TourBoxHapticSetting(), operation == null,
            state.hapticWriteFailed, { tuningWheel = null }, { updateHaptics(wheel, it) },
        )
    }
    if (mouseDragManagerOpen && profile != null) {
        TourBoxMouseDragManagerDialog(
            bindings = profile.tourBoxMouseDrags,
            appName = { packageName -> apps.appLabel(packageName, catalog) },
            enabled = operation == null,
            onAdd = ::createMouseDrag,
            onEdit = ::editMouseDrag,
            onClose = { mouseDragManagerOpen = false },
        )
    }
    mouseDragDraft?.let { editingMouseDrag ->
        TourBoxMouseDragDialog(
            draft = editingMouseDrag,
            existing = profile?.tourBoxMouseDrags.orEmpty(),
            initialPackage = appScope,
            appName = { packageName -> apps.appLabel(packageName, catalog) },
            accessibilityReady = state.accessibilityReady,
            keyboardReady = state.keyboardReady,
            busy = operation?.label == "正在拾取拖拽起点",
            error = error,
            onDraftChange = { mouseDragDraft = it; error = null },
            onSelectApp = ::pickApp,
            onPickOrigin = ::pickMouseDragOrigin,
            onSave = ::saveMouseDrag,
            onDelete = ::deleteMouseDrag,
            onCancel = {
                if (operation?.label == "正在拾取拖拽起点") job?.cancel()
                mouseDragDraft = null
                error = null
            },
        )
    }
    operation?.takeIf { it.listening }?.let { listening ->
        val prefix = recordedPrefix
        InputRecordingDialog(
            prompt = listening.label,
            device = prefix?.device ?: listening.learningDevice,
            progress = prefix?.let { "已按住 ${it.control.label()}" },
        ) { job?.cancel() }
    }
    confirmation?.let { request ->
        KeyWeaveAlertDialog(
            onDismissRequest = { confirmation = null }, title = request.title,
            text = { Text(request.message, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { confirmation = null; request.action() }) { Text(request.button) } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("取消") } },
        )
    }
    continueAfterEditing?.let { continuation ->
        val editing = draft
        val issue = editing?.issue(state.config)
        KeyWeaveAlertDialog(
            onDismissRequest = { continueAfterEditing = null },
            title = "保存按键修改？",
            text = {
                Text(listOfNotNull("当前按键有未保存的修改。", issue).joinToString("\n"),
                    Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                TextButton(enabled = operation == null && editing != null && issue == null, onClick = {
                    continueAfterEditing = null
                    editing?.let {
                        saveDraft(it, continuation.action, continuation.preserveStatisticsOrigin)
                    }
                }) { Text("保存并继续") }
            },
            dismissButton = {
                Column {
                    TextButton(onClick = {
                        continueAfterEditing = null
                        discard(continuation.preserveStatisticsOrigin)
                        continuation.action()
                    }) { Text("放弃更改") }
                    TextButton(onClick = { continueAfterEditing = null }) { Text("留在此处") }
                }
            },
        )
    }
    appRequest?.let { request ->
        val configured = profile?.rules.orEmpty().mapNotNull { it.packageName }.distinct()
        AppPicker(
            load = {
                (host.listApps() + apps).distinctBy { it.packageName }.also {
                    apps = it
                    appListLoadFailed = false
                }
            },
            configured = configured,
            onDismiss = { appRequest = null },
            onPick = { app ->
                apps = (apps + app).filterNot { it.packageName == app.packageName } + app
                appRequest = null
                request.onPicked(app)
            },
        )
    }
    preview?.let { pending ->
        ImportDialog(pending, hasUnsavedMapping = edited, busy = operation != null, error = error,
            onDismiss = { preview = null; error = null }) { asGlobal ->
            run("正在导入配置") {
                host.applyImport(pending, asGlobal)
                if (pending.restoreBackup) {
                    discard()
                    selectedRule = null
                    selectedOverviewId = null
                    selectTourBox(null)
                }
                preview = null
                notify(if (pending.restoreBackup) "已恢复备份" else "配置已导入")
            }
        }
    }
    val action = planDialog
    if (action != null && plans != null) {
        val names = plans.plans.map { it.name }
        val initial = when (action) {
            PlanAction.RENAME -> plans.active.name
            PlanAction.COPY -> generateSequence(1) { it + 1 }.map {
                plans.active.name + if (it == 1) " 副本" else " 副本 $it"
            }.first { it !in names }
            else -> ""
        }
        NewProfileDialog(action.label, initial, names, operation != null, error,
            onDismiss = { planDialog = null; error = null },
            onCreate = { name -> updatePlan {
                it.savePlan(selectedDevice, plans.packageName, name,
                    duplicate = action == PlanAction.COPY, rename = action == PlanAction.RENAME)
            } },
        )
    }
    keyboardConversion?.let { session ->
        KeyboardConversionDialog(
            session = session,
            busy = operation != null,
            error = error,
            onDismiss = {
                if (operation == null) {
                    keyboardConversion = null
                    error = null
                }
            },
            onConfirm = { selectedIds ->
                run("正在批量转换映射") {
                    host.updateConfig { config ->
                        config.convertKeyboardMappings(session.expectedProfile, session.device, session.scope, selectedIds)
                    }
                    keyboardConversion = null
                    error = null
                    notify("已将 ${selectedIds.size} 条映射转换为普通键盘")
                }
            },
        )
    }
    if (profileDialog) {
        NewProfileDialog(
            title = "新建配置组", initial = "", names = state.config.profiles.map { it.name }, busy = operation != null, error = error,
            onDismiss = { profileDialog = false; error = null },
            onCreate = { name ->
                run("正在创建配置组") {
                    host.updateConfig { config ->
                        check(config.profiles.none { it.name == name }) { "已有同名配置组。" }
                        config.copy(profiles = config.profiles + Profile(newId(), name, devices = config.customDeviceIdentities()))
                    }
                    profileDialog = false
                    notify("已创建配置组，可从导航栏切换")
                }
            },
        )
    }
    if (intro != null) {
        DeviceIntroPlayback(intro, host)
    }
}

@Composable
private fun WorkbenchDialog(
    onClose: () -> Unit,
    snackbar: SnackbarHostState,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = true,
        ),
    ) {
        Surface(
            Modifier.dialogSize(DialogSize.Workbench),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.background,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbar) },
            ) { insets ->
                Column(
                    Modifier.fillMaxSize().padding(insets).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) { content() }
            }
        }
    }
}

@Composable
private fun InheritedEditor(
    modifier: Modifier,
    rule: Rule,
    scope: String,
    ready: Boolean,
    onBack: () -> Unit,
    onOverride: (Boolean) -> Unit,
) {
    ManagementPanel(modifier) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("继承全局映射", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            SupportingText(scope)
            Text(rule.trigger.label(), style = MaterialTheme.typography.titleLarge)
            SectionTitle("当前动作")
            if (rule.sendMode != SendMode.STANDARD) SupportingText(rule.sendMode.label)
            rule.actions.forEachIndexed { index, action ->
                when (rule.sendMode) {
                    SendMode.AB -> SupportingText(if (index == 0) "按下 A" else "松开 B")
                    SendMode.ROTATION -> SupportingText("第 ${index + 1} 项")
                    else -> Unit
                }
                ActionOutput(action)
            }
            Button(onClick = { onOverride(false) }, enabled = ready) { Text("为此应用自定义") }
            if (rule.trigger.gesture == TriggerGesture.PRESS) {
                FilledTonalButton(onClick = { onOverride(true) }, enabled = ready) { Text("改为原键透传") }
            }
            TextButton(onClick = onBack, enabled = ready) { Text("关闭") }
        }
    }
}

@Composable
internal fun Panel(content: @Composable () -> Unit) {
    ManagementPanel { content() }
}

@Composable
internal fun SupportingText(text: String, maxLines: Int = Int.MAX_VALUE) {
    Text(text, maxLines = maxLines, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ErrorMessage(message: String, cornerParent: NestedCorners? = null, onDismiss: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val banner = cornerParent?.child(shape)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).then(banner?.modifier ?: Modifier),
        color = colors.errorContainer,
        shape = banner?.shape ?: shape,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(message, Modifier.weight(1f).padding(vertical = 8.dp), color = colors.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium)
            if (onDismiss != null) TextButton(onClick = onDismiss) { Text("关闭") }
        }
    }
}

@Composable
internal fun EmptyPanel(title: String, message: String) {
    Panel {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        SupportingText(message)
    }
}
