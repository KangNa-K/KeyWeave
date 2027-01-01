package com.knj.keyweave.runtime

import com.knj.keyweave.bridge.InputProbe
import com.knj.keyweave.bridge.IKeyInjection.KEY_OUTPUT_FAILED
import com.knj.keyweave.bridge.IKeyInjection.KEY_OUTPUT_SENT
import com.knj.keyweave.bridge.IKeyInjection.KEY_OUTPUT_SHARED
import com.knj.keyweave.bridge.modifierMask
import com.knj.keyweave.model.isMicro
import com.knj.keyweave.model.isJoyCon2Ble
import com.knj.keyweave.model.JoyConDirections
import com.knj.keyweave.model.JoyConEdge
import com.knj.keyweave.model.isLeftJoyCon
import com.knj.keyweave.model.isRightJoyCon
import com.knj.keyweave.model.joyConLayout
import com.knj.keyweave.model.joyConControls
import com.knj.keyweave.model.supportsJoyConSleep
import com.knj.keyweave.model.isFirstGenerationJoyCon
import com.knj.keyweave.model.stickKey
import com.knj.keyweave.model.readMicroKeys
import com.knj.keyweave.model.microDefaultForScan
import com.knj.keyweave.model.resolveHidKey
import com.knj.keyweave.model.axisKey
import com.knj.keyweave.model.isRotation
import com.knj.keyweave.model.hidLabel
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.GyroGripCalibration
import com.knj.keyweave.model.withDeviceDefault
import com.knj.keyweave.model.HidMode
import com.knj.keyweave.model.isQ36ProKMode
import com.knj.keyweave.model.isQ36ProXMode
import com.knj.keyweave.model.isQ37Pro
import com.knj.keyweave.model.slotKey
import com.knj.keyweave.model.q36SignalForSlot
import com.knj.keyweave.protocol.probeUsb
import com.knj.keyweave.protocol.observeQ36Input
import com.knj.keyweave.protocol.Q36VendorInputCodec
import com.knj.keyweave.protocol.readQ36Battery
import com.knj.keyweave.runtime.joycon2.JoyCon2BleManager
import com.knj.keyweave.ui.UiHidSignal
import com.knj.keyweave.ui.PadRotation
import com.knj.keyweave.ui.padDiagram
import com.knj.keyweave.ui.padRotation
import com.knj.keyweave.ui.shortcutLabel
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import com.knj.keyweave.bridge.KeyboardBridge
import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.DeviceBattery
import com.knj.keyweave.model.JoyConBatterySample
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MacroStep
import com.knj.keyweave.model.MouseDragAnchor
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.MenuEntry
import com.knj.keyweave.model.UsageRecord
import com.knj.keyweave.model.InputUsageRecord
import com.knj.keyweave.model.InputUsageKind
import com.knj.keyweave.model.usageControlId
import com.knj.keyweave.ui.DeviceDiagram
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.PockRefLinkSettings
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchVariant
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.TourBoxMouseDragBinding
import com.knj.keyweave.model.PlanBarPosition
import com.knj.keyweave.model.PlanBarSettings
import com.knj.keyweave.model.plansFor
import com.knj.keyweave.model.planBarFor
import com.knj.keyweave.model.visiblePlanBarFor
import com.knj.keyweave.model.selectPlan
import com.knj.keyweave.overlay.MenuOverlay
import com.knj.keyweave.overlay.PlanBarOverlay
import com.knj.keyweave.overlay.DeviceDiagramOverlay
import com.knj.keyweave.overlay.ActionFeedbackOverlay
import com.knj.keyweave.overlay.StylusMonitor
import com.knj.keyweave.touch.TouchRecorder
import com.knj.keyweave.touch.TouchReplayer
import com.knj.keyweave.touch.MouseDragOriginPicker
import com.knj.keyweave.tourbox.TourBoxManager
import com.knj.keyweave.ui.UiDiagnostic
import com.knj.keyweave.ui.UiLearnedInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal class MapperRuntime(context: Context, private val store: ConfigStore, private val scope: CoroutineScope) {
    private val ownPackage = context.packageName
    private val batteryCache = context.getSharedPreferences("device_battery_cache", Context.MODE_PRIVATE)
    private val router = RuleRouter()
    private val pockRef = PockRefLink(context) {
        if (overlayMenu) closeMenu()
    }
    private var overlayMenu = false
    val visibleDiagramKey = MutableStateFlow<String?>(null)
    val visibleDiagramDeviceId = MutableStateFlow<String?>(null)
    private var deviceDiagram: DeviceDiagramOverlay? = null
    private var overlayDevices = emptySet<String>()
    private var snapshot: MappingConfig? = null
    private val mutableFocus = MutableStateFlow<WindowTarget?>(null)
    val focus = mutableFocus.asStateFlow()
    private val mutableAccessibility = MutableStateFlow(false)
    val accessibility = mutableAccessibility.asStateFlow()
    private val mutableDiagnostic = MutableStateFlow<UiDiagnostic?>(null)
    val diagnostic = mutableDiagnostic.asStateFlow()
    private val mutableActionEvents = MutableSharedFlow<ActionEvent>(extraBufferCapacity = 64)
    val actionEvents = mutableActionEvents.asSharedFlow()
    private val mutableInputUsageEvents = MutableSharedFlow<InputUsageRecord>(
        extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val inputUsageEvents = mutableInputUsageEvents.asSharedFlow()
    private var service: MapperAccessibilityService? = null
    val hidSignal = MutableStateFlow<UiHidSignal?>(null)
    val recentHidPress = MutableStateFlow<UiHidSignal?>(null)
    private var activityInspectingHid = false
    private var diagramInspectingHid = false
    var inspectingHid: Boolean
        get() = activityInspectingHid || diagramInspectingHid
        set(value) = setInspectionSources(activity = value)
    private data class HidPress(val connection: String, val scanOrKey: Int)
    val hidReaderStatus = MutableStateFlow<Map<String, String>>(emptyMap())
    private val microStreams = mutableSetOf<HidDevices.Entry>()
    private val microReaders = mutableSetOf<HidDevices.Entry>()
    private val microFilter = MicroKeyFilter(router)
    private val microHeld = mutableMapOf<HidPress, Pair<InputControl.Key, Boolean>>()
    private val wheelSessions = mutableMapOf<HidDevices.Entry, InputProbe>()
    private val joyConReaders = mutableSetOf<HidDevices.Entry>()
    val joyConSleepStatus = MutableStateFlow<Map<String, String>>(emptyMap())
    private val mutableDeviceBatteries = MutableStateFlow<Map<String, DeviceBattery?>>(emptyMap())
    val deviceBatteries = mutableDeviceBatteries.asStateFlow()
    private val hidBatteries = mutableMapOf<HidDevices.Entry, DeviceBattery>()
    private val hidBatteryReads = mutableMapOf<HidDevices.Entry, Job>()
    private var tourBoxBattery: Pair<String, DeviceBattery>? = null
    private val joyConGyroReaders = mutableMapOf<HidDevices.Entry, Int>()
    private val railPresses = mutableMapOf<HidDevices.Entry, MutableMap<Int, Long>>()
    private val foregroundSticks = mutableMapOf<HidDevices.Entry, JoyConDirections>()
    private data class JoyConTrigger(val probe: IBinder, val edge: JoyConEdge)
    private data class StickPress(val input: RuleRouter.Input, val stamp: Long, val trigger: JoyConTrigger?)
    private val stickPresses = mutableMapOf<HidDevices.Entry, MutableMap<Int, StickPress>>()
    private val heldHid = mutableMapOf<HidPress, InputControl.Key>()
    private class Q36Session(val entry: HidDevices.Entry) {
        val input = Q36ButtonInput()
        val held = mutableMapOf<Int, Pair<InputControl.Key, Long>>()
        @Volatile var ownsInput = false
        var motionSample: Pair<Float, Float>? = null
        var lastLoggedAxes: Pair<Pair<Float, Float>, Pair<Float, Float>>? = null
        var reader: java.io.Closeable? = null
        var retry: Job? = null
    }
    private class MotionDialHold(
        val control: RuleRouter.Input,
        val action: OutputAction.Q36MotionDial,
        val target: WindowTarget,
        val diagnosticId: Long?,
        val feedbackLabel: String?,
        val feedback: JoyConPulse?,
        val motion: Q36DialInput,
        val bridgeTap: Boolean,
        val trigger: JoyConTrigger?,
        var step: Job? = null,
    ) {
        @Volatile var active = true
        var reader: java.io.Closeable? = null
    }
    private val motionDials = mutableMapOf<HidDevices.Entry, MotionDialHold>()
    private val q36Sessions = mutableMapOf<HidDevices.Entry, Q36Session>()
    private class GyroHold(
        val deviceId: Int,
        val press: HidPress,
        val target: WindowTarget,
        val motion: GyroMotion,
        val selectionButtonCode: Int,
        val rule: Rule?,
        var wheelTarget: GyroWheelTarget? = null,
        var sensorFailed: Boolean = false,
        var motionDispatcher: LatestMotionFrameDispatcher? = null,
    )
    // A cancelled hold still owns repeats and the matching Android key-up.
    private val gyroPresses = mutableSetOf<HidPress>()
    private val gyroSelectionPresses = mutableSetOf<HidPress>()
    private var menuGyro: GyroHold? = null
    private val gyroHolds = mutableMapOf<Int, GyroHold>()
    private val gyroReaders = mutableMapOf<Int, java.io.Closeable>()
    private class GyroMouseHold(
        val input: RuleRouter.Input,
        val motion: GyroMotion,
        val target: WindowTarget,
    ) {
        var dispatcher: LatestMotionFrameDispatcher? = null
    }
    private val gyroMouseHolds = mutableMapOf<Int, GyroMouseHold>()
    private val gyroMouseReaders = mutableMapOf<Int, java.io.Closeable>()
    private class MenuJoystick(
        val entry: HidDevices.Entry,
        val target: WindowTarget,
        val openingControl: RuleRouter.Input,
        deadZone: Float,
        sensitivity: Float,
    ) {
        val motion = if (entry.identity.isQ36ProKMode()) {
            JoystickWheel(Q36MotionInput.activationThreshold(deadZone), deadZone)
        } else JoystickWheel()
        val gyroMotion = GyroMotion(deadZone, sensitivity)
        val directions = mutableMapOf<HidPress, JoystickWheelKey>()
        var reader: java.io.Closeable? = null
        var sensor: java.io.Closeable? = null
        var motionDispatcher: LatestMotionFrameDispatcher? = null
        var timeoutJob: Job? = null
        var retryJob: Job? = null
        var receivedMotion = false
        var motionSource: MotionInputSource? = null
        var keyJob: Job? = null
    }
    private data class JoystickPress(val session: MenuJoystick, val key: JoystickWheelKey, val downTime: Long?)
    private var menuJoystick: MenuJoystick? = null
    private val joystickPresses = mutableMapOf<HidPress, JoystickPress>()
    val gyroStatus = MutableStateFlow<Map<String, String>>(emptyMap())
    private val defaultHid = HidSettings()
    private var learnRequest: LearnRequest? = null
    private var diagnosticSequence = 0L
    private var hidSignalSequence = 0L
    private var sequence = 0L
    private val running = mutableMapOf<Long, Execution>()
    private val activeGestures = mutableMapOf<RuleRouter.Input, ActiveGesture>()
    private val pendingTaps = mutableMapOf<GestureKey, PendingTap>()
    private val gestureOutput = GestureOutput()
    private val rotaryQueue = RotaryQueue()
    private val serialActions = Mutex()
    private val keyboardWrites = Mutex()
    val usbButtonStatus = MutableStateFlow<Map<String, String>>(emptyMap())
    private val usbSessions = mutableMapOf<HidDevices.Entry, java.io.Closeable>()
    private val appContext = context.applicationContext
    private val usbContext = appContext
    private val protocolPresses = mutableMapOf<RuleRouter.Input, Long>()

    private val inspectedKeys = mutableMapOf<HidPress, Pair<String, InputControl.Key>>()

    private fun setInspectionSources(
        activity: Boolean = activityInspectingHid,
        diagram: Boolean = diagramInspectingHid,
    ) {
        val wasInspecting = inspectingHid
        val wasActivityInspecting = activityInspectingHid
        if (!activity) foregroundSticks.keys.toList().forEach(::cancelStick)
        activityInspectingHid = activity
        diagramInspectingHid = diagram
        if (wasInspecting == inspectingHid) {
            if (wasActivityInspecting != activity && activity) refreshWheels()
            return
        }
        refreshWheels()
        if (!inspectingHid) {
            inspectedKeys.clear()
            hidSignal.value = null
            recentHidPress.value = null
        }
    }

    private fun publishHidSignal(
        connection: String,
        deviceId: String,
        key: InputControl.Key,
        down: Boolean,
        repeat: Boolean = false,
        heldScans: Set<Int> = emptySet(),
        deriveHeldScans: Boolean = false,
        steps: Int = 0,
    ) {
        if (steps == 0) {
            val press = HidPress(connection, if (key.scanCode > 0) key.scanCode else -key.keyCode)
            if (down) inspectedKeys[press] = deviceId to key else inspectedKeys.remove(press)
        }
        val effectiveHeldScans = if (deriveHeldScans) {
            inspectedKeys.asSequence()
                .filter { (press, value) -> press.connection == connection && value.first == deviceId }
                .mapNotNull { it.value.second.scanCode.takeIf { scan -> scan > 0 } }
                .toSet()
        } else heldScans
        val signal = UiHidSignal(
            deviceId = deviceId,
            key = key,
            down = down,
            repeat = repeat,
            heldScans = effectiveHeldScans,
            sequence = ++hidSignalSequence,
            steps = steps,
            heldKeys = inspectedKeys.values.mapNotNull { (id, key) -> key.takeIf { id == deviceId } }.toSet(),
        )
        hidSignal.value = signal
        if (down && !repeat) {
            val heldOnConnection = inspectedKeys.asSequence()
                .filter { (press, value) -> press.connection == connection && value.first == deviceId }
                .map { it.value.second }
                .toSet()
            recentHidPress.value = signal.copy(heldKeys = heldOnConnection)
        }
    }

    val bridge = KeyboardBridge(context, scope)
    private val mouseDragPort: BridgeMouseDragPort = BridgeMouseDragPort(bridge) { token: Long, stage: MouseDragPortFailure ->
        mouseDrag.onPortFailure(token, stage)
    }
    private val mouseDrag: TourBoxMouseDragController = TourBoxMouseDragController(
        density = appContext.resources.displayMetrics.density,
        port = mouseDragPort,
        onNotice = ::showMouseDragNotice,
    )
    private val gyroMouseDragPort: BridgeMouseDragPort = BridgeMouseDragPort(bridge) { token: Long, stage: MouseDragPortFailure ->
        gyroMouseDrag.onPortFailure(token, stage)
    }
    private val gyroMouseDrag: GyroMouseDragController = GyroMouseDragController(
        density = appContext.resources.displayMetrics.density,
        port = gyroMouseDragPort,
        onNotice = ::showMouseDragNotice,
    )
    private val stylus = StylusMonitor(scope)
    private var menuWindow: MenuOverlay? = null
    private var menuRequest: Job? = null
    private var menuId: String? = null
    private var menuOpeningInput: RuleRouter.Input? = null
    private var menuOpeningReleased = false
    private var planBarWindow: PlanBarOverlay? = null
    private var feedbackWindow: ActionFeedbackOverlay? = null
    private var presetToast: android.widget.Toast? = null
    val hid: HidDevices = HidDevices(context) { connection ->
        hidBatteryReads.keys.filter { HidDevices.connection(it.runtimeId) == connection }
            .forEach { hidBatteryReads.remove(it)?.cancel() }
        hidBatteries.keys.removeAll { HidDevices.connection(it.runtimeId) == connection }
        publishDeviceBatteries()
        loseConnection(connection)
    }
    private val joyCon2 = JoyCon2BleManager(
        context = context,
        scope = scope,
        config = store.config,
        onDevicesChanged = { devices ->
            hid.setExternalDevices(devices)
        },
        onButton = { device, signal, down ->
            handleJoyCon2Input(device, signal, down)
        },
        onStatus = { id, message ->
            message?.let { joyConSleepStatus.value += id to it }
        },
        onBattery = { id, battery ->
            hid.entries.value.singleOrNull { it.identity.id == id && it.identity.isJoyCon2Ble }
                ?.let { updateHidBattery(it, battery) }
        },
    )
    val joyConFeedback = JoyConFeedback(context, scope, bridge, hid, store.config, joyCon2)
    val tourBox = TourBoxManager(context, ::handleTourBox, ::loseTourBox) {
        store.config.value.tourBoxHaptics
    }.also { manager ->
        manager.setBatteryListener { id, battery ->
            val status = manager.status.value
            if (status.connected && status.device?.id == id && battery != null) {
                tourBoxBattery = id to battery
                publishDeviceBatteries()
            }
        }
    }

    fun refreshDeviceBatteries() {
        hid.entries.value.filter(hid::permitted).forEach { entry ->
            if (entry.identity.isMicro) {
                hid.deviceBattery(entry)?.let { updateHidBattery(entry, it) } ?: restoreCachedMicroBattery(entry)
                return@forEach
            }
            val battery = hid.deviceBattery(entry)
            when {
                battery != null -> {
                    hidBatteryReads.remove(entry)?.cancel()
                    updateHidBattery(entry, battery)
                }
                entry.identity.isFirstGenerationJoyCon && bridge.state.value == KeyboardBridge.State.READY ->
                    launchHidBatteryRead(entry) { bridge.readJoyConBattery(entry.identity, entry.runtimeId) }
                entry.identity.isQ36ProKMode() ->
                    launchHidBatteryRead(entry) { readQ36Battery(appContext, entry.identity) }
            }
        }
        joyCon2.refreshBatteries()
        tourBox.refreshBattery()
    }

    suspend fun readJoyConBatterySample(device: DeviceIdentity): JoyConBatterySample? {
        if (!device.isFirstGenerationJoyCon) return null
        val entry = hid.entries.value.singleOrNull {
            it.identity == device && it.runtimeId >= 0 && hid.permitted(it)
        } ?: return null
        val sample = bridge.readJoyConBatterySample(entry.identity, entry.runtimeId) ?: return null
        if (entry !in hid.entries.value || !hid.permitted(entry)) return null
        Log.i(
            "KeyWeaveJoyConBattery",
            "device=${device.joyConLayout()} runtime=${entry.runtimeId} status=${sample.status} " +
                "level=${sample.level} charging=${sample.charging} voltageMv=${sample.voltageMillivolts}",
        )
        return sample
    }

    private fun launchHidBatteryRead(entry: HidDevices.Entry, read: suspend () -> DeviceBattery?) {
        if (entry in hidBatteryReads) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val battery = read()
                if (hidBatteryReads[entry] === coroutineContext[Job]) updateHidBattery(entry, battery)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("KeyWeaveBattery", "Unable to read HID battery", failure)
            } finally {
                if (hidBatteryReads[entry] === coroutineContext[Job]) hidBatteryReads.remove(entry)
            }
        }
        hidBatteryReads[entry] = job
        job.start()
    }

    private fun updateHidBattery(entry: HidDevices.Entry, battery: DeviceBattery?) {
        if (battery == null || entry !in hid.entries.value || !hid.permitted(entry)) return
        hidBatteries[entry] = battery
        if (entry.identity.isMicro) cacheMicroBattery(entry.identity.id, battery)
        publishDeviceBatteries()
    }

    private fun restoreCachedMicroBattery(entry: HidDevices.Entry) {
        if (entry in hidBatteries) return
        val timestamp = batteryCache.getLong("${entry.identity.id}:timestamp", 0L)
        if (timestamp == 0L || System.currentTimeMillis() - timestamp > MICRO_BATTERY_CACHE_MAX_AGE_MS) return
        val percent = batteryCache.getInt("${entry.identity.id}:percent", -1)
        if (percent !in 0..100) return
        val chargeState = batteryCache.getString("${entry.identity.id}:chargeState", null)
            ?.let { runCatching { DeviceBattery.ChargeState.valueOf(it) }.getOrNull() }
        hidBatteries[entry] = DeviceBattery(percent, chargeState, approximate = true)
        publishDeviceBatteries()
    }

    private fun cacheMicroBattery(id: String, battery: DeviceBattery) {
        val percent = battery.percent ?: return
        batteryCache.edit()
            .putInt("$id:percent", percent)
            .putString("$id:chargeState", battery.chargeState?.name)
            .putLong("$id:timestamp", System.currentTimeMillis())
            .apply()
    }

    private companion object {
        const val MICRO_BATTERY_CACHE_MAX_AGE_MS = 24 * 60 * 60 * 1_000L
    }

    private fun publishDeviceBatteries() {
        val status = tourBox.status.value
        mutableDeviceBatteries.value = buildMap {
            hidBatteries.forEach { (entry, battery) ->
                if (entry in hid.entries.value && hid.permitted(entry)) put(entry.identity.id, battery)
            }
            tourBoxBattery?.let { (id, battery) ->
                if (status.connected && status.device?.id == id) put(id, battery)
            }
        }
    }

    private data class LearnRequest(
        val filter: String?,
        val probe: Boolean = false,
        val raw: Boolean = false,
        val chord: HidChordCapture? = null,
        val result: CompletableDeferred<UiLearnedInput> = CompletableDeferred(),
    )
    private fun joyConPulse(input: RuleRouter.Input): JoyConPulse? =
        hid.entries.value.firstOrNull {
            HidDevices.connection(it.runtimeId) == input.connection && it.identity.joyConLayout() != null
        }?.let { entry ->
            JoyConPulse { first, intervalMs ->
                if (entry in hid.entries.value && hid.permitted(entry)) {
                    joyConFeedback.trigger(entry.identity.id, first, intervalMs)
                }
            }
        }

    private data class Execution(
        val id: Long,
        val control: RuleRouter.Input,
        val usesKeyboard: Boolean,
        val feedback: JoyConPulse?,
        val keys: List<Int> = emptyList(),
        val released: CompletableDeferred<Unit> = CompletableDeferred(),
        val finished: CompletableDeferred<Unit> = CompletableDeferred(),
        var job: Job? = null,
    )
    private data class GestureKey(val input: RuleRouter.Input, val prefix: RuleRouter.Input?)
    private data class ActiveGesture(
        val key: GestureKey,
        val stamp: Long,
        val rules: Map<TriggerGesture, Rule>,
        val target: WindowTarget,
        val device: DeviceIdentity,
        val diagnosticId: Long?,
        val doubleCandidate: Boolean,
        var longPressTriggered: Boolean = false,
        var singleStartedOnDown: Boolean = false,
        var doubleStartedOnDown: Boolean = false,
        var pressedFeedback: JoyConPulse? = null,
        var activeExecution: Execution? = null,
        var holdJob: Job? = null,
    )
    private data class PendingTap(
        val input: RuleRouter.Input,
        val single: Rule?,
        val singleAlreadyExecuted: Boolean,
        val double: Rule?,
        val target: WindowTarget,
        val device: DeviceIdentity,
        val diagnosticId: Long?,
        val expiresAt: Long,
        var job: Job? = null,
    )

    init {
        scope.launch { hid.entries.collect { entries ->
            if (entries.isNotEmpty() && service != null && bridge.state.value == KeyboardBridge.State.FAILED) {
                bridge.refresh()
            }
            refreshStylus()
            refreshUsbButtons()
        } }
        scope.launch { hid.entries.collect { refreshPlanBar() } }
        scope.launch { hid.batteryRefreshSignal.collect { refreshDeviceBatteries() } }
        scope.launch { hid.confirmedDevices.collect { refreshPlanBar() } }
        scope.launch { tourBox.status.collect { refreshStylus() } }
        scope.launch {
            tourBox.status.collect { status ->
                if (!status.connected && tourBoxBattery != null) {
                    tourBoxBattery = null
                    publishDeviceBatteries()
                }
                refreshPlanBar()
            }
        }
        scope.launch {
            store.config.collect {
                synchronizeConfig()
                tourBox.onHapticsChanged()
            }
        }
        scope.launch {
            bridge.state.collect { state ->
                refreshWheels()
                if (state != KeyboardBridge.State.READY) {
                    mouseDrag.cancelAll()
                    gyroMouseDrag.cancelAll()
                    stopGyroMouseDragHolds()
                    stopGyroHolds()
                    motionDials.keys.toList().forEach(::stopMotionDial)
                    closeMenu()
                    router.disarm()
                    running.values.toList().filter { it.usesKeyboard }.forEach { it.job?.cancel() }
                }
                refreshStylus()
            }
        }
        scope.launch {
            while (true) {
                delay(1_000)
                if (service != null && bridge.state.value in setOf(KeyboardBridge.State.READY, KeyboardBridge.State.CONNECTING)) {
                    bridge.refresh()
                }
            }
        }
    }

    fun attach(service: MapperAccessibilityService) {
        if (this.service !== service) this.service?.let(::detach)
        this.service = service
        joyCon2.start()
        closeDeviceDiagram()
        configureLink(store.config.value)
        mutableAccessibility.value = true
        refreshUsbButtons()
        bridge.refresh()
        onFocusEvent()
        refreshPlanBar()
    }

    fun detach(service: MapperAccessibilityService) {
        if (this.service !== service) return
        cancelLearn()
        service.recorder.cancel()
        service.originPicker.cancel()
        stopActions()
        presetToast?.cancel()
        presetToast = null
        planBarWindow?.remove()
        planBarWindow = null
        feedbackWindow?.remove()
        feedbackWindow = null
        closeDeviceDiagram()
        this.service = null
        joyCon2.stop()
        refreshUsbButtons()
        pockRef.configure(PockRefLinkSettings())
        mutableFocus.value = null
        mutableAccessibility.value = false
    }

    fun startJoyCon2() = joyCon2.start()

    fun stopJoyCon2() = joyCon2.stop()

    fun interrupt(service: MapperAccessibilityService) {
        if (this.service !== service) return
        stopActions()
        service.recorder.cancel()
        service.originPicker.cancel()
    }

    private fun closeDeviceDiagram() {
        deviceDiagram?.remove()
        deviceDiagram = null
        visibleDiagramKey.value = null
        visibleDiagramDeviceId.value = null
        setInspectionSources(diagram = false)
    }

    private fun publishActionEvent(telemetry: ActionTelemetry?, action: OutputAction, result: String) {
        if (telemetry == null || action == OutputAction.Passthrough || result == "已关闭菜单") return
        val config = store.config.value
        val profile = config.activeProfile
        val group = profile.plansFor(telemetry.device.id, telemetry.rule?.packageName)
        val planId = group.plans.firstOrNull { plan ->
            plan.rules.any { it.id == telemetry.rule?.id }
        }?.id ?: group.activeId
        val successful = result in setOf(
            "已提交键盘事件", "已提交键盘宏", "已执行系统动作", "已回放触屏动作", "PockRef 已执行",
        ) || result.startsWith("呼出")
        val actionName = telemetry.actionLabel?.takeIf { it.isNotBlank() } ?: when (action) {
            is OutputAction.KeyStroke -> action.source?.name ?: action.keys.joinToString(" + ") {
                KeyEvent.keyCodeToString(it).removePrefix("KEYCODE_")
            }
            is OutputAction.Macro -> "键盘宏"
            is OutputAction.Q36MotionDial -> "体感旋钮"
            is OutputAction.GyroMouseDrag -> "体感鼠标"
            is OutputAction.Touch -> "触屏动作"
            is OutputAction.System -> action.action.displayName
            is OutputAction.OpenMenu -> profile.menus.firstOrNull { it.id == action.menuId }?.name ?: "工具轮"
            is OutputAction.PendingTouch -> action.label.ifBlank { "触屏动作" }
            OutputAction.Passthrough -> return
        }
        val shortcut = when (action) {
            is OutputAction.KeyStroke -> action.keys.joinToString(" + ") {
                KeyEvent.keyCodeToString(it).removePrefix("KEYCODE_")
            }
            is OutputAction.Macro -> action.steps.filterIsInstance<MacroStep.Keys>()
                .joinToString(" · ") { step -> step.keys.joinToString(" + ") { KeyEvent.keyCodeToString(it).removePrefix("KEYCODE_") } }
            else -> null
        }
        val record = UsageRecord(
            day = java.time.LocalDate.now().toString(),
            deviceId = telemetry.device.id,
            deviceName = telemetry.device.name,
            controlId = usageControlId(telemetry.device.id, telemetry.control),
            control = controlLabel(telemetry.control),
            gesture = if (action is OutputAction.OpenMenu) "工具轮呼出" else telemetry.gesture,
            action = actionName,
            packageName = telemetry.rule?.packageName,
            profileId = profile.id,
            planId = planId,
            success = successful,
            ruleId = telemetry.rule?.id,
        )
        mutableActionEvents.tryEmit(ActionEvent(record, actionName, shortcut, result, telemetry.targetPackage))
        showActionFeedback(
            telemetry.targetPackage, actionName, telemetry.rule?.feedbackLabel, successful, result, shortcut,
        )
    }

    private fun showActionFeedback(
        targetPackage: String?, actionName: String, feedbackLabel: String?,
        successful: Boolean = true, result: String = actionName, shortcut: String? = null,
    ) {
        val settings = store.config.value.feedbackSettings
        val endpoint = service ?: return
        val target = focus.value?.takeIf { it.packageName == targetPackage && it.packageName != ownPackage }
        if (!settings.enabled || target == null || target.bounds.isEmpty) return
        val feedbackText = buildActionFeedbackText(
            settings = settings,
            successful = successful,
            result = result,
            actionName = actionName,
            shortcut = shortcut,
            feedbackLabel = feedbackLabel,
        )
        val overlay = feedbackWindow ?: ActionFeedbackOverlay(endpoint, scope, store.config).also { feedbackWindow = it }
        overlay.show(feedbackText, successful, target.bounds, settings.durationMs)
    }

    private fun mouseDragCapabilityReady(): Boolean = Build.VERSION.SDK_INT >= 34 &&
        service != null && bridge.state.value == KeyboardBridge.State.READY && bridge.lease() != null

    private fun showMouseDragNotice(notice: MouseDragNotice) {
        val message = when (notice) {
            MouseDragNotice.MISSING_ORIGIN -> "当前应用还没有鼠标模拟起点，请在映射编辑器中拾取"
            MouseDragNotice.ORIGIN_INVALID -> "拖拽起点不适用于当前窗口尺寸，请重新拾取起点"
            MouseDragNotice.UNSUPPORTED -> "模拟鼠标拖拽需要 Android 14 或更新版本、Shizuku 和无障碍服务"
            MouseDragNotice.TARGET_CHANGED -> "目标窗口已切换，鼠标拖拽已取消"
            MouseDragNotice.START_FAILED -> "无法开始鼠标拖拽，请确认 Shizuku 已连接且目标应用在前台"
            MouseDragNotice.MOVE_FAILED -> "鼠标拖拽已中断，请松开按键后重试"
            MouseDragNotice.END_FAILED -> "鼠标拖拽释放未确认，请留意目标应用是否仍按住鼠标键"
        }
        android.widget.Toast.makeText(appContext, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun WindowTarget.toMouseDragWindow() = MouseDragWindow(
        packageName, windowId, uid, layout,
        touchBounds.left, touchBounds.top, touchBounds.width(), touchBounds.height(),
    )

    fun toggleDeviceDiagram(diagram: DeviceDiagram, device: DeviceIdentity? = null) {
        val endpoint = service ?: return
        val sameDiagram = visibleDiagramKey.value == diagram.key
        val sameDevice = device == null || visibleDiagramDeviceId.value == device.id
        if (sameDiagram && sameDevice) return closeDeviceDiagram()
        val window = DeviceDiagramOverlay(
            endpoint, diagram, store.config, tourBox.pressedControls, hidSignal, device,
            ::closeDeviceDiagram,
        )
        try {
            window.show()
        } catch (failure: RuntimeException) {
            window.remove()
            android.util.Log.e("KeyWeave", "无法打开悬浮设备图", failure)
            android.widget.Toast.makeText(endpoint, "无法打开悬浮设备图，请检查无障碍服务", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        deviceDiagram?.remove()
        deviceDiagram = window
        visibleDiagramKey.value = diagram.key
        visibleDiagramDeviceId.value = device?.id
        setInspectionSources(diagram = true)
    }

    fun onFocusEvent() {
        val next = service?.resolveFocus()
        val old = focus.value
        if (old != next) {
            mouseDrag.onFocusChanged(next?.toMouseDragWindow())
            gyroMouseDrag.onFocusChanged(next?.toMouseDragWindow())
        }
        if (old != null && !old.sameWindow(next)) stopActions()
        mutableFocus.value = next
        if (old?.packageName != next?.packageName) {
            presetToast?.cancel()
            presetToast = null
            val config = store.config.value
            if (next != null && config.showPresetSwitch && !config.paused && next.packageName != ownPackage) {
                val label = config.activeProfile.rules.lastOrNull {
                    it.enabled && it.packageName == next.packageName && it.preset != null
                }?.preset?.label
                if (label != null) service?.let {
                    presetToast = android.widget.Toast.makeText(it, label, android.widget.Toast.LENGTH_SHORT)
                    presetToast?.show()
                }
            }
        }
        if (old != next) {
            stopGyroHolds()
            closeMenu()
            stylus.observe(null)
            service?.recorder?.onTargetChanged()
            service?.replayer?.onTargetChanged()
            service?.originPicker?.onTargetChanged()
            refreshStylus()
        }
        refreshPlanBar()
    }

    private fun refreshStylus() {
        val target = focus.value
        val config = store.config.value
        val profile = config.activeProfile
        val eligible = target != null && target.packageName != ownPackage && service?.recorder?.isActive == false &&
            !config.paused && profile.preferStylus && profile.menus.any { it.enabled }
        val remote = if (eligible) {
            val devices = hid.entries.value.filter(hid::permitted).map { it.identity } + listOfNotNull(tourBox.status.value.device)
            bridge.lease()?.takeIf { devices.any { router.hasMenu(it, target.packageName) } }
        } else null
        stylus.observe(remote)
    }

    private fun detachMenuGyro() {
        val hold = menuGyro ?: return
        menuGyro = null
        if (gyroHolds.remove(hold.deviceId, hold)) gyroReaders.remove(hold.deviceId)?.close()
        hold.motionDispatcher?.close()
    }

    private fun closeMenu() {
        detachMenuGyro()
        detachMenuJoystick()
        menuId = null
        menuOpeningInput = null
        menuOpeningReleased = false
        menuRequest?.cancel()
        menuRequest = null
        menuWindow?.remove()
        menuWindow = null
        refreshPlanBar()
    }

    private fun toggleMenu(
        id: String, target: WindowTarget, control: RuleRouter.Input, gyro: GyroHold? = null,
        feedback: JoyConPulse? = joyConPulse(control),
    ): String {
        if (id == menuId && gyro == null) {
            detachMenuGyro()
            detachMenuJoystick()
            menuId = null
            menuRequest?.cancel()
            menuRequest = null
            menuWindow?.dismiss()
            refreshPlanBar()
            return "已关闭菜单"
        }
        closeMenu()
        val endpoint = service ?: return "无障碍服务已断开"
        val profile = store.config.value.activeProfile
        val menu = profile.menus.firstOrNull { it.id == id && it.enabled } ?: return "菜单不可用"
        menuId = id
        menuGyro = gyro
        menuOpeningInput = control.normalized().takeIf { gyro == null && menu.wheel && menu.joystickSelection }
        menuOpeningReleased = menuOpeningInput?.let { opening ->
            deviceForInput(opening)?.isQ36ProKMode() == true && !router.isPressed(opening)
        } == true
        refreshPlanBar()
        overlayMenu = target.overlaySession != 0
        refreshStylus()
        menuRequest = scope.launch {
            val pen = stylus.positionAfterLift()
            if (endpoint.resolveFocus() != target.copy(overlaySession = 0) || !hasFocus(target) || target.menuBounds.isEmpty) {
                detachMenuGyro()
                menuId = null
                menuRequest = null
                refreshPlanBar()
                return@launch
            }
            val display = menu.copy(items = menu.items.map { entry ->
                val action = entry.action
                entry.copy(enabled = entry.enabled && action != null && action !is OutputAction.PendingTouch &&
                    unavailable(action, target) == null)
            })
            lateinit var window: MenuOverlay
            window = MenuOverlay(endpoint, store.config, profile.id, display, target, pen, onSelect = { entry, action ->
                if (hasFocus(target) && endpoint.resolveFocus() == target.copy(overlaySession = 0) && unavailable(action, target) == null) {
                    val device = deviceForInput(control)
                    device?.let {
                        recordInputUsage(
                            it,
                            control.control,
                            InputUsageKind.MENU_SELECTION,
                            target.packageName,
                            mapped = true,
                            controlLabelOverride = "${display.name} · ${entry.name}",
                        )
                    }
                    val telemetry = device?.let { ActionTelemetry(
                        it, control.control, "工具轮确认", null, target.packageName,
                        actionLabel = entry.name,
                    ) }
                    startAction(control, action, target, null, initiallyReleased = true, telemetry = telemetry)
                }
            }, onClosed = {
                if (menuWindow === window) {
                    detachMenuGyro()
                    detachMenuJoystick()
                    menuId = null
                    menuOpeningInput = null
                    menuOpeningReleased = false
                    menuWindow = null
                    menuRequest = null
                    refreshPlanBar()
                }
            })
            menuWindow = window
            gyro?.wheelTarget?.let { window.setWheelSelection(it.group, it.slot) }
            menuRequest = null
            try {
                window.show()
                feedback?.start()
                gyro?.rule?.let { showActionFeedback(target.packageName, menu.name, it.feedbackLabel) }
                if (menu.wheel && menu.joystickSelection) {
                    Log.i("KeyWeaveGyro", "wheel opened id=${menu.id} gyro=${gyro != null} joystickSelection=true")
                    startMenuJoystick(control, target, readAxes = gyro == null)
                } else {
                    Log.w("KeyWeaveGyro", "wheel opened id=${menu.id} wheel=${menu.wheel} joystickSelection=${menu.joystickSelection}")
                }
                refreshPlanBar()
            } catch (_: RuntimeException) {
                closeMenu()
                android.widget.Toast.makeText(endpoint, "无法在当前窗口显示菜单", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        return "呼出${menu.name}"
    }

    private fun detachMenuJoystick() {
        val session = menuJoystick ?: return
        menuJoystick = null
        session.keyJob?.cancel()
        stopMenuMotion(session)
    }

    private fun stopMenuMotion(session: MenuJoystick) {
        session.timeoutJob?.cancel()
        session.timeoutJob = null
        session.retryJob?.cancel()
        session.retryJob = null
        session.sensor?.close()
        session.sensor = null
        session.motionDispatcher?.close()
        session.motionDispatcher = null
        session.reader?.close()
        session.reader = null
    }

    private fun startMenuJoystick(
        control: RuleRouter.Input,
        target: WindowTarget,
        readAxes: Boolean = true,
    ) {
        val entry = hid.entries.value.singleOrNull {
            control.connection == HidDevices.connection(it.runtimeId) || control.connection == usbConnection(it) ||
                control.connection == "micro:${it.runtimeId}"
        } ?: run {
            Log.w("KeyWeaveGyro", "wheel joystick skipped: input entry not found connection=${control.connection}")
            return
        }
        if (!hid.permitted(entry)) {
            Log.w("KeyWeaveGyro", "wheel joystick skipped: HID permission unavailable device=${entry.identity.name}")
            return
        }
        val settings = store.config.value.hidSettings[entry.identity.id] ?: defaultHid
        Log.i("KeyWeaveGyro", "wheel joystick start device=${entry.identity.name} runtime=${entry.runtimeId} readAxes=$readAxes")
        val session = MenuJoystick(
            entry,
            target,
            control.normalized(),
            settings.gyro.deadZoneRadiansPerSecond,
            settings.gyro.sensitivity,
        )
        menuJoystick = session
        session.motionDispatcher = LatestMotionFrameDispatcher(scope) { frame ->
            if (menuJoystick !== session || session.directions.isNotEmpty()) return@LatestMotionFrameDispatcher
            if (session.motionSource == null) {
                session.motionSource = frame.source
                if (frame.source == MotionInputSource.SENSOR) {
                    session.reader?.close()
                    session.reader = null
                } else {
                    session.sensor?.close()
                    session.sensor = null
                }
            }
            if (session.motionSource != frame.source) return@LatestMotionFrameDispatcher
            session.receivedMotion = true
            session.timeoutJob?.cancel()
            val selection = if (frame.source == MotionInputSource.SENSOR) {
                session.gyroMotion.wheel(frame.x, frame.y, frame.z, frame.timestamp) { roll, pitch ->
                    rotateGyroPadVector(entry.identity, roll, pitch)
                }
            } else {
                val (rotatedX, rotatedY) = rotateMotionVector(entry.identity, frame.x, frame.y)
                val group = menuWindow?.wheelGroup ?: 0
                session.gyroMotion.wheelFromStick(rotatedX, rotatedY).copy(group = group)
            }
            menuWindow?.setWheelSelection(selection)
            Log.i("KeyWeaveGyro", "wheel motion source=${frame.source} x=${frame.x} y=${frame.y} z=${frame.z} " +
                "group=${selection.group} slot=${selection.slot}")
        }
        if (entry.identity.isQ36ProKMode() && menuOpeningReleased) return
        if (menuOpeningReleased && menuOpeningInput == session.openingControl) {
            scope.launch { confirmMenuJoystick(session) }
        }
        if (!readAxes) {
            // The probe can fail before the overlay has finished opening.
            if (menuGyro?.sensorFailed == true) startMenuStickReader(session)
            return
        }

        if (entry.identity.joyConLayout() != null) {
            session.sensor = readGyro(entry, update = {}, onSample = { x, y, z, time, clock ->
                val moving = maxOf(kotlin.math.abs(x), kotlin.math.abs(y), kotlin.math.abs(z)) >=
                    settings.gyro.deadZoneRadiansPerSecond
                if (session.motionSource == MotionInputSource.SENSOR || moving) {
                    session.motionDispatcher?.offer(MotionInputFrame(x, y, z, time, MotionInputSource.SENSOR, clock))
                }
            }, onAcceleration = session.gyroMotion::acceleration)
            startMenuStickReader(session)
            return
        }

        // DualSense and other Android gamepads can expose a real
        // controller-specific gyroscope. Use it while the wheel is open so a
        // separate "gyro hold" binding is not required for wheel selection.
        val sensor = GamepadGyroscope(
            onAcceleration = { _, x, y, z, timestamp ->
                session.gyroMotion.acceleration(x, y, z, timestamp)
            },
            onSample = { _, x, y, z, timestamp ->
                session.motionDispatcher?.offer(
                    MotionInputFrame(x, y, z, timestamp, MotionInputSource.SENSOR, MotionTimestampClock.ELAPSED_REALTIME),
                )
            },
        )
        if (sensor.start(entry.runtimeId)) {
            session.sensor = java.io.Closeable { sensor.stopAll() }
            Log.i("KeyWeaveGyro", "wheel gyro sensor ready device=${entry.identity.name}")
        } else {
            sensor.stopAll()
        }

        startMenuStickReader(session)
    }

    private fun startMenuStickReader(session: MenuJoystick) {
        if (menuJoystick !== session) return
        session.retryJob?.cancel()
        session.retryJob = null
        session.reader?.close()
        session.reader = null
        val entry = session.entry
        val target = session.target
        // Keep the HID stick reader as a fallback. Some Android builds report
        // a controller gyroscope as available but never deliver callbacks, and
        // Q36 X mode deliberately publishes体感 through ABS_X/ABS_Y.
        val reader = startStickReader(entry.identity) { message ->
            if (menuJoystick !== session) return@startStickReader
            when {
                message == "STICK_READY" -> {
                    Log.i("KeyWeaveGyro", "wheel joystick ready device=${entry.identity.name}")
                    if (entry.identity.joyConLayout() != null) {
                        session.timeoutJob?.cancel()
                        session.timeoutJob = null
                        session.receivedMotion = false
                        session.retryJob?.cancel()
                        session.retryJob = null
                        // A permitted raw Joy-Con path emits JOY:READY instead. The evdev
                        // driver has no IMU, so only wait for an actual stick movement here.
                    }
                }
                message.startsWith("STICK:") || message.startsWith("STICK_INITIAL:") -> {
                    val fields = message.substringAfter(':').split(':')
                    val x = fields.getOrNull(0)?.toFloatOrNull()
                    val y = fields.getOrNull(1)?.toFloatOrNull()
                    if (fields.size == 2 && x != null && y != null && session.directions.isEmpty()) {
                        val initial = message.startsWith("STICK_INITIAL:")
                        Log.d("KeyWeaveGyro", "wheel joystick sample initial=$initial x=$x y=$y")
                        val joyCon = entry.identity.joyConLayout() != null
                        // Ignore resting noise while the two Joy-Con input sources compete.
                        val accept = if (joyCon) {
                            session.motionSource == MotionInputSource.STICK || x * x + y * y >= .22f * .22f
                        } else !initial
                        if (accept) {
                            session.motionSource = MotionInputSource.STICK
                            session.motionDispatcher?.offer(
                                MotionInputFrame(x, y, 0f, System.nanoTime(), MotionInputSource.STICK),
                            )
                        }
                    }
                }
                else -> {
                    Log.w("KeyWeaveGyro", "wheel joystick failed message=$message")
                    session.motion.clearSelection()
                    menuWindow?.let { it.setWheelSelection(it.wheelGroup, -1) }
                    session.reader?.close()
                    session.reader = null
                    session.timeoutJob?.cancel()
                    mutableDiagnostic.value = UiDiagnostic(input = entry.identity.name, matchedRule = "摇杆选择",
                        result = message, targetPackage = target.packageName)
                    if (entry.identity.isQ36ProKMode()) {
                        session.receivedMotion = false
                        session.retryJob = scope.launch {
                            delay(2_000)
                            if (menuJoystick === session) {
                                session.retryJob = null
                                startMenuStickReader(session)
                            }
                        }
                    }
                }
            }
        }
        if (menuJoystick === session) {
            session.reader = reader
            session.timeoutJob = scope.launch {
                delay(7_000)
                if (menuJoystick === session && !session.receivedMotion) {
                    val message = if (entry.identity.isQ36ProKMode()) {
                        "Q36 K 档已连接，尚未收到体感位移。请在「设备与连接 → 诊断与校准」中检测体感输入"
                    } else {
                        "尚未收到摇杆或体感输入，请检查连接并重新检测输入"
                    }
                    mutableDiagnostic.value = UiDiagnostic(
                        input = entry.identity.name,
                        matchedRule = "摇杆选择",
                        result = message,
                        targetPackage = target.packageName,
                    )
                    gyroStatus.value += entry.identity.id to message
                    Log.w("KeyWeaveGyro", message)
                    service?.let {
                        android.widget.Toast.makeText(it, message, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        } else {
            reader?.close()
        }
    }

    private fun moveMenuJoystick(session: MenuJoystick, x: Float, y: Float, motionInput: Boolean = false) {
        if (menuJoystick !== session || !x.isFinite() || !y.isFinite()) return
        // Focus events close the wheel. Keep synchronous accessibility window
        // queries out of the high-frequency motion path, and recheck on confirm.
        if (!session.target.sameWindow(focus.value) || inputBlockReason(session.entry) != null) {
            closeMenu()
            return
        }
        val window = menuWindow?.takeIf { it.acceptsWheelInput } ?: return
        val (rotatedX, rotatedY) = if (motionInput) rotateMotionVector(session.entry.identity, x, y)
            else rotatePadVector(session.entry.identity, x, y)
        val selection = session.motion.move(rotatedX, rotatedY, window.wheelGroup)
        Log.i("KeyWeaveGyro", "wheel selection x=$rotatedX y=$rotatedY group=${selection.group} slot=${selection.slot}")
        window.setWheelSelection(selection)
    }

    private fun confirmMenuJoystick(session: MenuJoystick) {
        if (menuJoystick !== session || !hasFocus(session.target)) return
        val window = menuWindow ?: return
        if (window.confirmWheelSelection()) {
            if (menuJoystick === session) detachMenuJoystick()
        } else {
            session.motion.clearSelection()
            window.setWheelSelection(window.wheelGroup, -1)
        }
    }

    private fun menuJoystickKey(entry: HidDevices.Entry, signal: InputControl.Key): JoystickWheelKey? {
        val session = menuJoystick?.takeIf { it.entry == entry } ?: return null
        if (learnRequest != null || inputBlockReason(entry) != null || !hasFocus(session.target) ||
            menuWindow?.acceptsWheelInput != true) return null
        val settings = store.config.value.hidSettings[entry.identity.id] ?: defaultHid
        val device = InputDevice.getDevice(entry.runtimeId) ?: return null
        val standard = if (entry.identity.readMicroKeys(settings)) microDefaultForScan(signal.scanCode) ?: signal else signal
        return joystickWheelKey(standard, settings, isGamepadKeySource(device.sources) ||
            entry.identity.isQ36ProKMode() && settings.q36InputEnabled)
    }

    private fun padRotation(device: DeviceIdentity): PadRotation? =
        store.config.value.padDiagram(device)?.let(appContext::padRotation)

    private fun rotatePadVector(device: DeviceIdentity, x: Float, y: Float): Pair<Float, Float> =
        padRotation(device)?.rotateVector(x, y) ?: (x to y)

    private fun gyroGrip(device: DeviceIdentity): GyroGripCalibration =
        store.config.value.hidSettings[device.id]?.gyro?.gripCalibration ?: GyroGripCalibration()

    private fun rotateGyroPadVector(device: DeviceIdentity, x: Float, y: Float): Pair<Float, Float> =
        applyGripCalibration(rotatePadVector(device, x, y), gyroGrip(device).withDeviceDefault(device))

    private fun rotateMotionVector(device: DeviceIdentity, x: Float, y: Float): Pair<Float, Float> {
        val vector = if (device.isQ36ProKMode()) {
            Q36MotionInput.screenVector(padRotation(device) ?: PadRotation.Normal, x, y)
        } else rotatePadVector(device, x, y)
        return applyGripCalibration(vector, gyroGrip(device))
    }

    private fun applyGripCalibration(vector: Pair<Float, Float>, calibration: GyroGripCalibration): Pair<Float, Float> {
        if (!calibration.calibrated) return vector
        return GripVectorCalibration.apply(vector.first, vector.second, calibration)
    }

    private fun handleMenuJoystickInput(
        entry: HidDevices.Entry, connection: String, signal: InputControl.Key, down: Boolean,
        repeat: Boolean = false, cancelled: Boolean = false, downTime: Long? = null,
    ): Boolean {
        val press = HidPress(connection, if (signal.scanCode > 0) signal.scanCode else -signal.keyCode)
        val owned = joystickPresses[press]
        if (owned != null) {
            if (down && !repeat && downTime != null && owned.downTime != downTime) {
                // A release can be lost while accessibility is disconnected.
                joystickPresses.remove(press)
                owned.session.directions.remove(press)
                if (menuJoystick === owned.session) {
                    owned.session.keyJob?.cancel()
                    owned.session.motion.clearSelection()
                    menuWindow?.let { it.setWheelSelection(it.wheelGroup, -1) }
                }
            } else {
                if (!down && (downTime == null || owned.downTime == downTime)) {
                    joystickPresses.remove(press)
                    if (menuJoystick === owned.session) {
                        if (cancelled) closeMenu() else joystickDirection(owned.session, press, owned.key, false)
                    }
                }
                return true
            }
        }
        if (!down || repeat) return false
        val key = menuJoystickKey(entry, signal) ?: return false
        val session = menuJoystick ?: return false
        Log.i("KeyWeaveGyro", "wheel dpad key=${signal.keyCode} direction=$key down=$down")
        joystickPresses[press] = JoystickPress(session, key, downTime)
        when (key) {
            JoystickWheelKey.CANCEL -> closeMenu()
            JoystickWheelKey.CONFIRM -> confirmMenuJoystick(session)
            JoystickWheelKey.PREVIOUS_GROUP -> menuWindow?.cycleWheelGroup(-1)
            JoystickWheelKey.NEXT_GROUP -> menuWindow?.cycleWheelGroup(1)
            else -> joystickDirection(session, press, key, true)
        }
        return true
    }

    private fun joystickDirection(session: MenuJoystick, press: HidPress, key: JoystickWheelKey, down: Boolean) {
        if (!key.isDirection) return
        session.keyJob?.cancel()
        if (down) {
            session.receivedMotion = true
            session.timeoutJob?.cancel()
            if (session.directions.isEmpty()) session.motion.move(0f, 0f)
            session.directions[press] = key
        } else session.directions.remove(press)
        fun move() {
            val x = session.directions.values.sumOf { it.x.toDouble() }.toFloat().coerceIn(-1f, 1f)
            val y = session.directions.values.sumOf { it.y.toDouble() }.toFloat().coerceIn(-1f, 1f)
            moveMenuJoystick(session, x, y)
        }
        // A diagonal produces two key-ups. Preserve its sector while both keys settle.
        if (!down && session.directions.isNotEmpty()) {
            session.keyJob = scope.launch { delay(55); move() }
        } else move()
    }

    private fun refreshWheels() {
        val config = store.config.value
        val entries = hid.entries.value
        val active = service != null && !config.paused && bridge.state.value == KeyboardBridge.State.READY
        val desired = entries.filter { entry ->
            val id = entry.identity.id
            val settings = config.hidSettings[id] ?: defaultHid
            active && !entry.identity.isJoyCon2Ble && settings.mode != HidMode.USB_BUTTONS &&
                entries.count { it.identity.id == id } == 1 &&
                (entry.identity.joyConLayout() != null || entry.identity.isQ37Pro || entry.identity.readMicroKeys(settings) || inspectingHid || learnRequest != null || config.activeProfile.rules.any {
                    it.enabled && it.deviceId == id && it.trigger.control.isRotation
                } || settings.mode == HidMode.AUTO && settings.bindings.any { it.signal.isRotation })
        }
        for (entry in wheelSessions.keys.toList()) {
            val settings = config.hidSettings[entry.identity.id] ?: defaultHid
            if (entry !in desired || ((entry in microStreams) != entry.identity.readMicroKeys(settings))) {
                wheelSessions.remove(entry)?.close()
                stopJoyConReader(entry)
                stopMicro(entry)
                joyConSleepStatus.value -= entry.identity.id
            }
        }
        for (entry in desired) {
            if (wheelSessions[entry]?.closed == false) {
                refreshJoyConSleep(entry)
                continue
            }
            if (entry.identity.readMicroKeys(config.hidSettings[entry.identity.id] ?: defaultHid)) microStreams.add(entry)
            lateinit var session: InputProbe
            session = bridge.startWheels(entry.identity) { message ->
                if (wheelSessions[entry] !== session) return@startWheels
                val device = entry.identity
                val settings = store.config.value.hidSettings[device.id] ?: defaultHid
                when {
                    session.closed -> {
                        stopJoyConReader(entry)
                        stopMicro(entry)
                        if (device.supportsJoyConSleep && settings.joyConSleep.enabled) {
                            joyConSleepStatus.value += device.id to message
                        }
                        if (device.readMicroKeys(settings) || device.joyConLayout() != null || device.isQ37Pro) {
                            if (device.readMicroKeys(settings)) hidReaderStatus.value += device.id to message
                            scope.launch {
                                delay(5000)
                                if (wheelSessions[entry] === session) refreshWheels()
                            }
                        }
                    }
                    message == "JOY:READY" -> {
                        cancelStick(entry)
                        joyConReaders.add(entry)
                        refreshJoyConSleep(entry)
                    }
                    message.startsWith("JOY_SLEEP:") -> {
                        if (settings.joyConSleep.enabled) {
                            joyConSleepStatus.value += device.id to message.substringAfter(':')
                        }
                    }
                    entry in joyConReaders && message.startsWith("RAIL:") -> {
                        val buttons = message.substringAfterLast(':')
                        val status = message.substringAfter(':').substringBefore(':')
                        if (status != "READY") cancelRails(entry)
                        hidReaderStatus.value += device.id to when (status) {
                            "READY" -> "$buttons 已连接 · HID 直读"
                            "DENIED" -> "系统未上报 $buttons，且拒绝读取手柄原始数据。当前连接无法使用这些侧键。"
                            else -> "系统未上报 $buttons，也未收到可用的手柄原始数据。"
                        }
                    }
                    entry in joyConReaders && message.startsWith("JOY:") -> {
                        val edge = JoyConEdge.decode(message) ?: return@startWheels
                        if (!edge.shouldDispatch(System.nanoTime())) return@startWheels
                        when (edge.slot) {
                            in 17..24 -> stickEdge(entry, edge.slot, edge.down, JoyConTrigger(session.listenerToken, edge))
                            in 27..30 -> railEdge(entry, edge.slot, edge.down)
                        }
                    }
                    message.startsWith("REL:") -> handleWheel(entry, message)
                    !device.readMicroKeys(settings) -> Unit
                    message == "MICRO:READY" -> {
                        microReaders.add(entry)
                        hidReaderStatus.value += device.id to "内核直读 · evdev"
                    }
                    entry in microReaders && message.startsWith("MICRO:") -> handleMicro(entry, settings, message)
                }
            }
            wheelSessions[entry] = session
        }
    }

    fun reevaluateJoyConSleepOnWake() {
        joyConReaders.forEach { refreshJoyConSleep(it, onWake = true) }
        joyCon2.recheckIdleOnWake()
    }

    private fun refreshJoyConSleep(entry: HidDevices.Entry, onWake: Boolean = false) {
        if (!entry.identity.supportsJoyConSleep || entry !in joyConReaders) return
        val settings = store.config.value.hidSettings[entry.identity.id]?.joyConSleep
        val idleMinutes = if (settings?.enabled == true) settings.idleMinutes else 0
        if (idleMinutes == 0) joyConSleepStatus.value -= entry.identity.id
        wheelSessions[entry]?.configureJoyConSleep(idleMinutes, entry in joyConGyroReaders, onWake)
    }

    // Android delivers these events only to the focused window. The verified evdev
    // reader takes over when ready and continues to work in the drawing app.
    fun handleJoystick(event: MotionEvent): Boolean {
        if (!activityInspectingHid || !event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return false
        val device = event.device ?: return false
        val entry = hid.connectedFor(device) ?: return false
        val layout = entry.identity.joyConLayout()
        val q37 = entry.identity.isQ37Pro
        if (layout == null && !q37) return false
        if (!hid.permitted(entry) || store.config.value.paused ||
            store.config.value.hidSettings[entry.identity.id]?.mode == HidMode.USB_BUTTONS) return false
        if (entry in joyConReaders) return true
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            cancelStick(entry)
            return true
        }
        if (event.actionMasked != MotionEvent.ACTION_MOVE) return false
        val directions = foregroundSticks.getOrPut(entry) { JoyConDirections(singleDirection = q37) }
        fun has(axis: Int) = device.getMotionRange(axis, InputDevice.SOURCE_JOYSTICK) != null
        fun sample(right: Boolean, x: Int, y: Int) {
            directions.update(right, event.getAxisValue(x), event.getAxisValue(y)) { slot, down ->
                stickEdge(entry, slot, down)
            }
        }
        val hasLeft = has(MotionEvent.AXIS_X) && has(MotionEvent.AXIS_Y)
        if (hasLeft && (q37 || layout?.isRightJoyCon != true)) sample(false, MotionEvent.AXIS_X, MotionEvent.AXIS_Y)
        if (q37 || layout?.isLeftJoyCon != true) {
            when {
                has(MotionEvent.AXIS_Z) && has(MotionEvent.AXIS_RZ) ->
                    sample(true, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ)
                has(MotionEvent.AXIS_RX) && has(MotionEvent.AXIS_RY) ->
                    sample(true, MotionEvent.AXIS_RX, MotionEvent.AXIS_RY)
                layout?.isRightJoyCon == true && hasLeft -> sample(true, MotionEvent.AXIS_X, MotionEvent.AXIS_Y)
            }
        }
        return true
    }

    private fun stickEdge(entry: HidDevices.Entry, slot: Int, down: Boolean, trigger: JoyConTrigger? = null) {
        val device = entry.identity
        val connection = HidDevices.connection(entry.runtimeId)
        val signal = stickKey(slot)
        if (!down) {
            val press = stickPresses[entry]?.remove(slot) ?: return
            if (inspectingHid) publishHidSignal(connection, device.id, signal, false)
            releaseMenuOpeningKey(entry, press.input, cancelled = false)
            handleUp(press.input, press.stamp, cancelled = false)
            return
        }
        if (!hid.permitted(entry) || store.config.value.paused || menuJoystick?.entry == entry ||
            entry.runtimeId in gyroHolds) return
        val settings = store.config.value.hidSettings[device.id] ?: defaultHid
        val control = device.resolveHidKey(settings, signal) ?: return
        val held = stickPresses.getOrPut(entry) { mutableMapOf() }
        if (slot in held) return
        val input = RuleRouter.Input(connection, control)
        val stamp = ++sequence
        held[slot] = StickPress(input, stamp, trigger)
        if (inspectingHid) publishHidSignal(connection, device.id, signal, true)
        handleDown(input, stamp, false, device, entry, rawSignal = signal)
    }

    private fun cancelStick(entry: HidDevices.Entry) {
        foregroundSticks.remove(entry)
        stickPresses.remove(entry)?.forEach { (slot, press) ->
            if (inspectingHid) publishHidSignal(press.input.connection, entry.identity.id, stickKey(slot), false)
            releaseMenuOpeningKey(entry, press.input, cancelled = true)
            handleUp(press.input, press.stamp, cancelled = true)
        }
    }

    private fun stopJoyConReader(entry: HidDevices.Entry) {
        if (joyConReaders.remove(entry)) {
            cancelRails(entry)
            cancelStick(entry)
        }
    }

    private fun railEdge(entry: HidDevices.Entry, slot: Int, down: Boolean, cancelled: Boolean = false) {
        val signal = entry.identity.joyConLayout()?.joyConControls()?.get(slot) ?: return
        val now = SystemClock.uptimeMillis()
        val stamp = if (down) {
            if (!hid.permitted(entry) || store.config.value.paused) return
            val held = railPresses.getOrPut(entry) { mutableMapOf() }
            if (slot in held) return
            held[slot] = now
            now
        } else railPresses[entry]?.remove(slot) ?: return
        handleKey(KeyEvent(
            stamp, now, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
            signal.keyCode, 0, 0, entry.runtimeId, signal.scanCode,
            if (cancelled) KeyEvent.FLAG_CANCELED else 0, InputDevice.SOURCE_GAMEPAD,
        ))
    }

    private fun cancelRails(entry: HidDevices.Entry) {
        railPresses[entry]?.keys?.toList()?.forEach { railEdge(entry, it, down = false, cancelled = true) }
        railPresses.remove(entry)
    }

    private fun stopMicro(entry: HidDevices.Entry) {
        microStreams.remove(entry)
        hidReaderStatus.value -= entry.identity.id
        if (microReaders.remove(entry)) clearMicro(entry)
    }

    private fun clearMicro(entry: HidDevices.Entry) {
        val connection = "micro:${entry.runtimeId}"
        microHeld.keys.removeAll { it.connection == connection }
        if (hidSignal.value?.deviceId == entry.identity.id) hidSignal.value = null
        if (recentHidPress.value?.deviceId == entry.identity.id) recentHidPress.value = null
        loseConnection(connection)
    }

    private fun handleMicro(entry: HidDevices.Entry, settings: HidSettings, message: String) {
        if (message == "MICRO:RESET") return clearMicro(entry)
        if (!hid.permitted(entry)) return
        val scan = message.substringAfter(':').substringBefore(':').toIntOrNull() ?: return
        val down = message.endsWith(":1")
        val signal = InputControl.Key(0, scan)
        val device = entry.identity
        val connection = "micro:${entry.runtimeId}"
        val press = HidPress(connection, scan)
        if (inspectingHid) publishHidSignal(connection, device.id, signal, down, deriveHeldScans = true)
        if (handleMenuJoystickInput(entry, connection, signal, down)) {
            if (down) microHeld[press] = (settings.resolve(signal) ?: signal) to true else microHeld.remove(press)
            return
        }
        if (down) {
            if (press in microHeld) return
            val control = settings.resolve(signal) ?: return
            val input = RuleRouter.Input(connection, control)
            val stamp = ++sequence
            protocolPresses[input] = stamp
            val consumed = handleDown(input, stamp, false, device, entry, rawSignal = signal)
            microHeld[press] = control to consumed
        } else {
            val control = microHeld.remove(press)?.first ?: return
            val input = RuleRouter.Input(connection, control)
            protocolPresses.remove(input)?.let { handleUp(input, it, false) }
        }
    }

    // The framework can deliver the same press before or after the evdev reader.
    // Only the reader executes actions. The accessibility callback handles passthrough.
    private fun microConsumed(entry: HidDevices.Entry, event: KeyEvent, connection: String): Boolean? {
        val scan = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> 544
            KeyEvent.KEYCODE_DPAD_DOWN -> 545
            KeyEvent.KEYCODE_DPAD_LEFT -> 546
            KeyEvent.KEYCODE_DPAD_RIGHT -> 547
            else -> event.scanCode
        }
        if (event.action == KeyEvent.ACTION_UP || event.repeatCount > 0) {
            return microFilter.continuation(connection, scan, up = event.action == KeyEvent.ACTION_UP)
        }
        if (event.action != KeyEvent.ACTION_DOWN || entry !in microReaders) return null
        synchronizeConfig()
        val device = entry.identity
        val capture = learnRequest?.let { !it.result.isCompleted && (it.filter == null || it.filter == device.id) } == true
        val target = focus.value
        val settings = store.config.value.hidSettings[device.id] ?: defaultHid
        val control = settings.resolve(InputControl.Key(0, scan)) ?: return false
        val readerConsumed = microHeld[HidPress("micro:${entry.runtimeId}", scan)]?.second
            ?: if (menuJoystickKey(entry, InputControl.Key(0, scan)) != null) true else null
        return microFilter.down(connection, scan, control, event.downTime, device.id, target?.packageName,
            inputBlockReason(entry), capture, readerConsumed) { rule ->
            rule.actions.firstNotNullOfOrNull { unavailable(it, target) }
        }
    }

    private fun handleWheel(entry: HidDevices.Entry, message: String) {
        val parts = message.split(':')
        if (parts.size != 3 || !hid.permitted(entry)) return
        val axis = parts[1].toIntOrNull()?.takeIf { it in 6..8 } ?: return
        val steps = parts[2].toIntOrNull()?.coerceIn(-16, 16) ?: return
        if (steps == 0) return
        val device = entry.identity
        val signal = axisKey(axis, steps > 0)
        val settings = store.config.value.hidSettings[device.id] ?: defaultHid
        val control = settings.resolve(signal) ?: return
        if (inspectingHid) publishHidSignal(HidDevices.connection(entry.runtimeId), device.id, signal, down = false, steps = steps)
        val input = RuleRouter.Input(HidDevices.connection(entry.runtimeId), control)
        // One report must only fill one capture, even when the wheel moved several detents.
        repeat(if (learnRequest != null) 1 else kotlin.math.abs(steps)) {
            val stamp = ++sequence
            handleDown(input, stamp, false, device, entry, rawSignal = signal, usageKind = InputUsageKind.ROTARY_STEP)
            handleUp(input, stamp, false)
        }
    }

    fun reconnectUsb(deviceId: String) {
        val entry = hid.entries.value.singleOrNull { it.identity.id == deviceId } ?: return
        usbSessions.remove(entry)?.let {
            it.close()
            loseConnection(usbConnection(entry))
        }
        refreshUsbButtons(requestAccessFor = deviceId)
    }

    private fun refreshUsbButtons(requestAccessFor: String? = null) {
        refreshQ36Input()
        refreshWheels()
        val config = store.config.value
        val desired = hid.entries.value.filter { entry ->
            service != null && !entry.identity.isJoyCon2Ble && !config.paused &&
                config.hidSettings[entry.identity.id]?.mode == HidMode.USB_BUTTONS &&
                hid.entries.value.count { it.identity.id == entry.identity.id } == 1
        }
        usbButtonStatus.value = usbButtonStatus.value.filterKeys { id -> desired.any { it.identity.id == id } }
        for (entry in usbSessions.keys.toList() - desired.toSet()) {
            usbSessions.remove(entry)?.close()
            loseConnection(usbConnection(entry))
        }
        for (entry in desired) {
            if (entry in usbSessions) continue
            val id = entry.identity.id
            lateinit var session: java.io.Closeable
            session = probeUsb(usbContext, entry.identity, report = { message ->
                usbButtonStatus.value += id to message
            }, onButton = { slot, down ->
                if (usbSessions[entry] === session && store.config.value.hidSettings[id]?.mode == HidMode.USB_BUTTONS) {
                    val key = slotKey(slot)
                    if (inspectingHid) publishHidSignal(usbConnection(entry), id, key, down)
                    handleProtocolInput(
                        entry.identity,
                        RuleRouter.Input(usbConnection(entry), key),
                        down,
                        rotaryAt = null,
                        hidEntry = entry,
                        rawSignal = key,
                    )
                }
            }, onEnd = {
                if (usbSessions.remove(entry, session)) loseConnection(usbConnection(entry))
            }, requestAccess = id == requestAccessFor)
            usbSessions[entry] = session
        }
    }

    private fun usbConnection(entry: HidDevices.Entry) = "usb-buttons:${entry.runtimeId}"

    private fun refreshQ36Input() {
        val config = store.config.value
        val desired = hid.entries.value.filter { entry ->
            val settings = config.hidSettings[entry.identity.id] ?: defaultHid
            service != null && !config.paused && entry.identity.isQ36ProKMode() &&
                settings.q36InputEnabled && settings.mode != HidMode.USB_BUTTONS && hid.permitted(entry)
        }.toSet()
        for (entry in q36Sessions.keys.toList() - desired) {
            val session = q36Sessions.remove(entry) ?: continue
            session.retry?.cancel()
            session.ownsInput = false
            releaseQ36Keys(session)
            session.reader?.close()
            if (recentHidPress.value?.deviceId == entry.identity.id) recentHidPress.value = null
        }
        for (entry in desired) {
            if (entry in q36Sessions) continue
            val session = Q36Session(entry)
            q36Sessions[entry] = session
            openQ36Input(session)
        }
    }

    private fun openQ36Input(session: Q36Session) {
        val entry = session.entry
        val reader = observeQ36Input(appContext, entry.identity, onFrame = { frame ->
            if (q36Sessions[entry] !== session) return@observeQ36Input
            if (!session.ownsInput) {
                // End framework presses before vendor takeover swallows their release events.
                val connection = HidDevices.connection(entry.runtimeId)
                if (heldHid.keys.any { it.connection == connection }) loseConnection(connection)
                session.ownsInput = true
            }
            val motion = Q36VendorInputCodec.decodeStick(frame, rightStick = true)
            if (motion != null) {
                session.motionSample = motion
                if (Log.isLoggable("KeyWeaveQ36Axes", Log.DEBUG)) {
                    Q36VendorInputCodec.decodeStick(frame)?.let { stick ->
                        val axes = stick to motion
                        if (session.lastLoggedAxes != axes) {
                            session.lastLoggedAxes = axes
                            Log.d("KeyWeaveQ36Axes", "stick=$stick motion=$motion")
                        }
                    }
                }
            }
            val changes = session.input.sample(frame).orEmpty()
            val settings = store.config.value.hidSettings[entry.identity.id] ?: defaultHid
            for (change in changes) {
                if (q36Sessions[entry] !== session) break
                if (change.down) {
                    val signal = change.slot?.let(settings::q36SignalForSlot)
                        ?: InputControl.Key(0, change.rawKey)
                    val stamp = SystemClock.uptimeMillis()
                    session.held[change.rawKey] = signal to stamp
                    dispatchQ36Key(session, signal, stamp, down = true)
                } else {
                    val (signal, stamp) = session.held.remove(change.rawKey) ?: continue
                    dispatchQ36Key(session, signal, stamp, down = false)
                }
            }
            if (motion != null && q36Sessions[entry] === session) {
                motionDials[entry]?.let { hold ->
                    hold.motion.sample(motion.first, motion.second)
                    stepMotionDial(entry, hold)
                }
            }
        }, onFailure = { message ->
            if (q36Sessions[entry] === session) {
                session.ownsInput = false
                releaseQ36Keys(session)
                session.reader?.close()
                session.reader = null
                gyroStatus.value += entry.identity.id to message
                session.retry?.cancel()
                session.retry = scope.launch {
                    delay(3_000)
                    if (q36Sessions[entry] === session) openQ36Input(session)
                }
            }
        }, onSuspended = {
            if (q36Sessions[entry] === session) releaseQ36Keys(session)
        })
        if (q36Sessions[entry] === session) session.reader = reader else reader.close()
    }

    private fun dispatchQ36Key(
        session: Q36Session,
        signal: InputControl.Key,
        stamp: Long,
        down: Boolean,
        cancelled: Boolean = false,
    ) {
        Log.i("KeyWeaveQ36", "key slotSignal=${signal.keyCode}/${signal.scanCode} down=$down cancelled=$cancelled")
        handleKey(KeyEvent(
            stamp, SystemClock.uptimeMillis(), if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
            signal.keyCode, 0, 0, session.entry.runtimeId, signal.scanCode,
            if (cancelled) KeyEvent.FLAG_CANCELED else 0, InputDevice.SOURCE_GAMEPAD,
        ), q36Vendor = true)
    }

    private fun releaseQ36Keys(session: Q36Session) {
        session.ownsInput = false
        session.motionSample = null
        stopMotionDial(session.entry)
        val held = session.held.values.toList()
        session.held.clear()
        session.input.reset()
        for ((signal, stamp) in held) {
            dispatchQ36Key(session, signal, stamp, down = false, cancelled = true)
        }
    }

    private fun startMotionDial(
        entry: HidDevices.Entry, control: RuleRouter.Input, action: OutputAction.Q36MotionDial,
        target: WindowTarget, diagnosticId: Long?, feedback: JoyConPulse?, feedbackLabel: String?,
    ) {
        val q36 = q36Sessions[entry]?.takeIf { it.ownsInput }
        val device = entry.identity
        stopMotionDial(entry)
        if (q36 == null) endGyro(entry.runtimeId, confirmWheel = false)
        val gyro = (store.config.value.hidSettings[device.id] ?: defaultHid).gyro
        val input = Q36DialInput(gyro.deadZoneRadiansPerSecond, gyro.sensitivity,
            padRotation(device) ?: PadRotation.Normal, action.axis)
        val stamp = router.pressedStamp(control)
        val trigger = stickPresses[entry]?.values?.firstOrNull { it.stamp == stamp }?.trigger
        val hold = MotionDialHold(control, action, target, diagnosticId, feedbackLabel, feedback, input,
            bridgeTap = q36 == null && Build.VERSION.SDK_INT >= 34, trigger = trigger)
        motionDials[entry] = hold
        updateDiagnostic(diagnosticId, "沿${action.axis.selectorLabel}方向倾斜手柄")
        if (q36 != null) {
            q36.motionSample?.let { (x, y) -> input.sample(x, y) }
            if (hasFocus(target)) showMotionDialFeedback(hold)
            return
        }

        // Joy-Con delivers angular velocities. Integrate them relative to this press
        // before using the same direction and repeat logic as the Q36.
        val motion = GyroMotion(gyro.deadZoneRadiansPerSecond, gyro.sensitivity)
        var receivedSample = false
        val reader = readGyro(entry, { message -> gyroStatus.value += device.id to message },
            onAcceleration = { x, y, z, timestamp ->
                if (hold.active) motion.acceleration(x, y, z, timestamp)
            },
            onSample = { x, y, z, timestamp, clock ->
                val frame = MotionInputFrame(x, y, z, timestamp, MotionInputSource.SENSOR, clock)
                if (hold.active && frame.isFresh(System.nanoTime(), SystemClock.elapsedRealtimeNanos())) {
                    if (!receivedSample && hasFocus(target)) {
                        receivedSample = true
                        showMotionDialFeedback(hold)
                    }
                    motion.tilt(x, y, z, timestamp)?.let { (roll, pitch) ->
                        val (horizontal, vertical) = rotateGyroPadVector(device, roll, pitch)
                        input.sampleTilt(horizontal, vertical)
                        stepMotionDial(entry, hold)
                    }
                }
            },
            onFailure = { message ->
                if (hold.active) {
                    stopMotionDial(entry)
                    gyroFailure(device, message)
                }
            })
        if (hold.active) hold.reader = reader else reader.close()
    }

    private fun startGyroMouseDrag(
        entry: HidDevices.Entry,
        input: RuleRouter.Input,
        action: OutputAction.GyroMouseDrag,
        target: WindowTarget,
        diagnosticId: Long?,
        feedback: JoyConPulse?,
        feedbackLabel: String?,
    ) {
        stopGyroMouseDrag(entry.runtimeId)
        if (!gyroMouseDrag.start(input, action, target.toMouseDragWindow(), mouseDragCapabilityReady())) return
        val settings = (store.config.value.hidSettings[entry.identity.id] ?: defaultHid).gyro
        val motion = GyroMotion(settings.deadZoneRadiansPerSecond, settings.sensitivity)
        val hold = GyroMouseHold(input, motion, target)
        gyroMouseHolds[entry.runtimeId] = hold
        updateDiagnostic(diagnosticId, "倾斜手柄移动鼠标")
        showActionFeedback(target.packageName, "体感鼠标", feedbackLabel)
        feedback?.start()
        hold.dispatcher = LatestMotionFrameDispatcher(scope) { frame ->
            if (gyroMouseHolds[entry.runtimeId] !== hold) return@LatestMotionFrameDispatcher
            gyroMouseDrag.onFrame(
                input,
                motion,
                frame,
                focus.value?.toMouseDragWindow(),
            ) { x, y ->
                if (frame.source == MotionInputSource.SENSOR) rotateGyroPadVector(entry.identity, x, y)
                else rotateMotionVector(entry.identity, x, y)
            }
        }
        val reader = readGyro(
            entry,
            { message -> gyroStatus.value += entry.identity.id to message },
            onSample = { x, y, z, timestamp, timestampClock ->
                if (gyroMouseHolds[entry.runtimeId] !== hold) return@readGyro
                if (!hasFocus(target)) {
                    stopGyroMouseDrag(entry.runtimeId)
                    return@readGyro
                }
                hold.dispatcher?.offer(
                    MotionInputFrame(x, y, z, timestamp, MotionInputSource.SENSOR, timestampClock),
                )
            },
            onAcceleration = { x, y, z, timestamp ->
                if (gyroMouseHolds[entry.runtimeId] === hold) motion.acceleration(x, y, z, timestamp)
            },
            onFailure = { message ->
                if (gyroMouseHolds[entry.runtimeId] === hold) {
                    stopGyroMouseDrag(entry.runtimeId)
                    gyroFailure(entry.identity, message)
                }
            },
            stickFallback = entry.identity.isQ36ProKMode() || entry.identity.isQ36ProXMode(),
            onStickSample = { x, y, _ ->
                if (gyroMouseHolds[entry.runtimeId] !== hold) return@readGyro
                hold.dispatcher?.offer(
                    MotionInputFrame(x, y, 0f, System.nanoTime(), MotionInputSource.STICK),
                )
            },
        )
        if (gyroMouseHolds[entry.runtimeId] === hold) {
            gyroMouseReaders[entry.runtimeId] = reader
        } else {
            reader.close()
        }
    }

    private fun stopGyroMouseDrag(deviceId: Int, cancelled: Boolean = true) {
        val hold = gyroMouseHolds.remove(deviceId) ?: return
        hold.dispatcher?.close()
        hold.dispatcher = null
        gyroMouseReaders.remove(deviceId)?.close()
        gyroMouseDrag.onButtonUp(hold.input, cancelled)
    }

    private fun stopGyroMouseDragHolds() {
        gyroMouseHolds.keys.toList().forEach(::stopGyroMouseDrag)
    }

    private fun stepMotionDial(entry: HidDevices.Entry, hold: MotionDialHold) {
        if (learnRequest != null || !hold.target.sameWindow(focus.value) ||
            inputBlockReason(entry) != null || snapshot !== store.config.value
        ) {
            stopMotionDial(entry)
            return
        }
        // Motion samples keep arriving while a tap is in flight. Let the next
        // sample choose the next step once the keyboard is free.
        if (!hold.active || hold.step?.isCompleted == false) return
        val sampledAt = SystemClock.uptimeMillis()
        val direction = hold.motion.step(sampledAt) ?: return
        val keys = when (direction) {
            Q36DialInput.Direction.LEFT, Q36DialInput.Direction.UP -> hold.action.leftKeys
            Q36DialInput.Direction.RIGHT, Q36DialInput.Direction.DOWN -> hold.action.rightKeys
        }
        recordInputUsage(
            entry.identity,
            hold.control.control,
            InputUsageKind.DIRECTION_STEP,
            hold.target.packageName,
            mapped = true,
            controlLabelOverride = "${controlLabel(hold.control.control)} · ${direction.name}",
        )
        val owner = ++sequence
        hold.step = scope.launch {
            val sent = serialActions.withLock {
                keyTap(keys, hold.target, owner, bridgeTap = hold.bridgeTap, trigger = hold.trigger, onPressed = {
                    if (hold.active && hold.target.sameWindow(focus.value)) {
                        hold.feedback?.step(Q36DialInput.STEP_INTERVAL_MS)
                    }
                }) {
                    hold.active && hold.motion.canSend(direction, sampledAt, SystemClock.uptimeMillis())
                }
            }
            updateDiagnostic(hold.diagnosticId, sent.label())
            if (sent && hold.active && hold.target.sameWindow(focus.value)) {
                showMotionDialFeedback(hold, keys)
            }
            Log.d("KeyWeaveGyro", "motion dial direction=$direction sent=$sent")
        }
    }

    private fun showMotionDialFeedback(hold: MotionDialHold, keys: List<Int>? = null) {
        showActionFeedback(hold.target.packageName, "体感旋钮", hold.feedbackLabel, shortcut = keys?.shortcutLabel())
    }

    private fun stopMotionDial(entry: HidDevices.Entry) {
        val hold = motionDials.remove(entry) ?: return
        hold.active = false
        hold.step?.cancel()
        hold.reader?.close()
        Log.d("KeyWeaveGyro", "motion dial stopped runtime=${entry.runtimeId} trigger=${controlLabel(hold.control.control)}")
    }

    fun handleKey(event: KeyEvent): Boolean = handleKey(event, q36Vendor = false)

    private fun handleKey(event: KeyEvent, q36Vendor: Boolean): Boolean {
        if (event.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD || !isHardwareKeySource(event.source)) return false
        val device = InputDevice.getDevice(event.deviceId) ?: return false
        val entry = hid.connectedFor(device) ?: return false
        val connection = HidDevices.connection(entry.runtimeId)
        val settings = store.config.value.hidSettings[entry.identity.id] ?: defaultHid
        val keyCode = hardwareKeyCode(event.keyCode, event.scanCode, device.sources)
        val signal = InputControl.Key(keyCode, event.scanCode)
        val press = HidPress(connection, if (event.scanCode > 0) event.scanCode else -keyCode)
        if (inspectingHid && hid.permitted(entry) && !(entry.identity.isMicro && entry in microReaders) &&
            (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP)
        ) {
            publishHidSignal(connection, entry.identity.id, signal,
                event.action == KeyEvent.ACTION_DOWN, repeat = event.repeatCount > 0)
        }
        if (!q36Vendor && q36Sessions[entry]?.ownsInput == true) return true
        if (entry.identity.isQ36ProKMode() && event.repeatCount == 0) {
            Log.i("KeyWeaveGyro", "Q36 key code=$keyCode scan=${event.scanCode} action=${event.action} permitted=${hid.permitted(entry)} paused=${store.config.value.paused} focus=${focus.value?.packageName}")
        }
        val openingKey = (menuJoystick?.takeIf { it.entry == entry }?.openingControl?.control as? InputControl.Key)
        val openingSignal = openingKey?.let {
            InputControl.Key(hardwareKeyCode(it.keyCode, it.scanCode, device.sources), it.scanCode)
        }
        val isMenuOpeningKey = openingSignal != null &&
            (openingSignal.keyCode == signal.keyCode ||
                openingSignal.scanCode > 0 && openingSignal.scanCode == signal.scanCode ||
                settings.resolve(signal)?.keyCode == openingSignal.keyCode)
        if (!isMenuOpeningKey && (!entry.identity.readMicroKeys(settings) || entry !in microReaders) &&
            event.action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP) &&
            handleMenuJoystickInput(entry, connection, InputControl.Key(event.keyCode, event.scanCode),
                event.action == KeyEvent.ACTION_DOWN, event.repeatCount > 0, event.isCanceled, event.downTime)
        ) return true
        if (entry.identity.isMicro) microConsumed(entry, event, connection)?.let { return it }
        val gyroHold = gyroHolds[device.id]
        if (gyroHold != null && gyroHold.selectionButtonCode != 0 &&
            (entry.identity.resolveHidKey(settings, signal)?.keyCode ?: keyCode) == gyroHold.selectionButtonCode
        ) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0 && gyroSelectionPresses.add(press)) {
                    val selection = gyroHold.motion.selectNextGroup()
                    gyroHold.wheelTarget = selection
                    if (menuGyro === gyroHold) menuWindow?.setWheelSelection(selection)
                }
                return true
            }
            if (event.action == KeyEvent.ACTION_UP && gyroSelectionPresses.remove(press)) return true
        }
        val control = when {
            event.action == KeyEvent.ACTION_UP -> heldHid.remove(press)
            event.action != KeyEvent.ACTION_DOWN -> null
            event.repeatCount > 0 -> heldHid[press]
            else -> {
                val settings = store.config.value.hidSettings[entry.identity.id] ?: defaultHid
                val resolved = entry.identity.resolveHidKey(settings, signal)
                    ?: if (learnRequest?.raw == true) entry.identity.resolveHidKey(defaultHid, signal) else null
                resolved?.takeIf { isPhysicalKeyCode(it.keyCode) }?.also { heldHid[press] = it }
            }
        } ?: return false
        val input = RuleRouter.Input(connection, control)
        if (event.action == KeyEvent.ACTION_UP) releaseMenuOpeningKey(entry, input, event.isCanceled)
        if (gyroMouseHolds[entry.runtimeId]?.input == input) stopGyroMouseDrag(entry.runtimeId, event.isCanceled)
        if (press in gyroPresses) {
            if (event.action == KeyEvent.ACTION_UP) {
                gyroPresses.remove(press)
                if (gyroHolds[device.id]?.press == press) endGyro(device.id, confirmWheel = !event.isCanceled)
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
            startGyro(entry, signal, press, input, event.downTime)
        ) return true
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> handleDown(input, event.downTime, event.repeatCount > 0, entry.identity, entry, rawSignal = signal)
            KeyEvent.ACTION_UP -> handleUp(input, event.downTime, event.isCanceled)
            else -> false
        }
    }

    private fun releaseMenuOpeningKey(entry: HidDevices.Entry, input: RuleRouter.Input, cancelled: Boolean) {
        if (menuOpeningInput != input.normalized()) return
        if (cancelled) return closeMenu()
        menuOpeningReleased = true
        menuJoystick?.takeIf { it.entry == entry && it.openingControl == input.normalized() }
            ?.let { session ->
                confirmMenuJoystick(session)
                if (entry.identity.isQ36ProKMode() && menuJoystick === session) stopMenuMotion(session)
            }
    }

    private fun startGyro(
        entry: HidDevices.Entry, signal: InputControl.Key, press: HidPress, input: RuleRouter.Input, downTime: Long,
    ): Boolean {
        val keyCode = signal.keyCode
        val config = store.config.value
        // A Q36 K reconnect can receive a new Android descriptor while its
        // verified Q36 identity remains the same. Its wheel binding lives in
        // the active profile, so an absent per-descriptor settings record must
        // not suppress the motion path.
        val settings = config.hidSettings[entry.identity.id] ?: defaultHid
        // Q36 K and X modes can both expose the motion result as a stick channel.
        // The verified device identity is the runtime capability signal. Do not
        // gate input on a cached firmware payload, which can belong to an older
        // device identity.
        val q36StickMotion = entry.identity.isQ36ProKMode()
        val mappedStickMotion = q36StickMotion || entry.identity.isQ36ProXMode()
        if (keyCode == 0 || entry.runtimeId in gyroHolds || entry.runtimeId in gyroMouseHolds || learnRequest != null
        ) return false
        synchronizeConfig()
        onFocusEvent()
        val target = focus.value ?: return false
        if (inputBlockReason(entry) != null) return false
        val rules = router.preview(entry.identity, input.control, target.packageName, input.connection)
        // Let the mapped hold action own this press, even when the same key is
        // also configured as the device-wide gyro wheel button. Otherwise the
        // legacy gyro path consumes the press before handleDown can start the
        // mapped mouse drag.
        if (rules.any { it.action is OutputAction.GyroMouseDrag }) return false
        val boundGyro = rules.firstNotNullOfOrNull { rule ->
            rule.actions.filterIsInstance<OutputAction.OpenMenu>().firstOrNull { it.gyroWheel }
                ?.let { rule to it }
        }?.takeIf { (_, action) ->
            config.activeProfile.menus.any { it.id == action.menuId && it.enabled && it.wheel }
        }
        val boundGyroAction = boundGyro?.second
        if (!settings.gyro.enabled && !mappedStickMotion && boundGyroAction == null) return false
        val legacyGyroBinding = keyCode == settings.gyro.wheelButtonCode &&
            settings.gyro.hasEnabledWheelFor(keyCode, config.activeProfile.menus,
                enabledOverride = settings.gyro.enabled || mappedStickMotion)
        if (boundGyroAction == null && !legacyGyroBinding) return false
        // Q36 K mode should follow the wheel actually bound to this key. The
        // firmware motion mapping is independent from the optional generic gyro
        // settings, so an old or empty gyro wheelMenuId must not block it.
        val joyCon = entry.identity.joyConLayout() != null
        if (q36StickMotion || joyCon) {
            val actions = rules.asSequence().flatMap { it.actions.asSequence() }
            // A scoped dial takes precedence over an older device-wide wheel binding.
            if (actions.any { action ->
                    action is OutputAction.Q36MotionDial || action is OutputAction.GyroMouseDrag ||
                        q36StickMotion && action is OutputAction.OpenMenu &&
                        !action.gyroWheel &&
                        config.activeProfile.menus.any { it.id == action.menuId && it.enabled && it.wheel }
                }) return false
        }
        val wheelMenuId = boundGyroAction?.menuId ?: settings.gyro.wheelMenuId
        if (wheelMenuId.isBlank()) {
            gyroFailure(entry.identity, if (mappedStickMotion) "请在体感控制设置中选择当前方案已启用的工具轮"
                else "请在陀螺仪设置中选择当前方案已启用的工具轮")
            return false
        }
        val motion = GyroMotion(
            settings.gyro.deadZoneRadiansPerSecond,
            if (q36StickMotion) 1f else settings.gyro.sensitivity,
            stickActivationThreshold = if (entry.identity.isQ36ProKMode()) {
                Q36MotionInput.activationThreshold(settings.gyro.deadZoneRadiansPerSecond)
            } else .22f,
        )
        if (joyCon) stopMotionDial(entry)
        val hold = GyroHold(
            entry.runtimeId, press, target, motion,
            boundGyroAction?.wheelSelectionButtonCode?.takeIf { it != 0 }
                ?: settings.gyro.wheelSelectionButtonCode,
            rule = boundGyro?.first,
        )
        gyroHolds[entry.runtimeId] = hold
        gyroPresses.add(press)
        var starting = true
        var receivedSample = false
        toggleMenu(wheelMenuId, target, input, hold)
        hold.motionDispatcher = LatestMotionFrameDispatcher(scope) { frame ->
            if (gyroHolds[entry.runtimeId] !== hold) return@LatestMotionFrameDispatcher
            if (frame.source == MotionInputSource.SENSOR) {
                onGyroSample(entry, frame)
            } else {
                val (rotatedX, rotatedY) = rotateMotionVector(entry.identity, frame.x, frame.y)
                val group = menuWindow?.wheelGroup ?: hold.wheelTarget?.group ?: 0
                hold.motion.setGroup(group)
                val selection = hold.motion.wheelFromStick(rotatedX, rotatedY).copy(group = group)
                hold.wheelTarget = selection
                if (menuGyro === hold) menuWindow?.setWheelSelection(selection)
            }
        }
        // Keep the selected motion reader alive for the hold. Q36 K mode uses
        // vendor GATT notifications and X mode uses the HID stick channel.
        val reader = readGyro(entry, { message -> gyroStatus.value += entry.identity.id to message },
            onSample = { x, y, z, timestamp, timestampClock ->
                if (gyroHolds[entry.runtimeId] === hold) {
                    receivedSample = true
                    hold.motionDispatcher?.offer(
                        MotionInputFrame(x, y, z, timestamp, MotionInputSource.SENSOR, timestampClock),
                    )
                }
            }, onAcceleration = { x, y, z, timestamp ->
                if (gyroHolds[entry.runtimeId] === hold) {
                    hold.motion.acceleration(x, y, z, timestamp)
                }
            }, onFailure = { message ->
                if (gyroHolds[entry.runtimeId] === hold) {
                    if (joyCon && !receivedSample && menuGyro === hold) {
                        // Keep the original hold and its key-up. Never replay the key as a
                        // second menu action. Only use the stick if enabled for this wheel.
                        hold.sensorFailed = true
                        hold.motionDispatcher?.close()
                        hold.motionDispatcher = null
                        gyroReaders.remove(entry.runtimeId)?.close()
                        menuJoystick?.takeIf { it.entry == entry }?.let(::startMenuStickReader)
                        val stickEnabled = config.activeProfile.menus.any { it.id == wheelMenuId && it.joystickSelection }
                        gyroFailure(entry.identity, message, if (stickEnabled) "体感不可用，可用摇杆选择，松开确认" else message)
                        return@readGyro
                    }
                    val fallback = !joyCon && !receivedSample && gyroPresses.remove(press)
                    endGyro(
                        entry.runtimeId,
                        confirmWheel = false,
                        keepWheelOpen = !fallback && mappedStickMotion,
                    )
                    gyroFailure(entry.identity, message)
                    if (fallback && !starting && hasFocus(target) && inputBlockReason(entry) == null) {
                        handleDown(input, downTime, false, entry.identity, entry, rawSignal = signal)
                    }
                }
            }, stickFallback = mappedStickMotion,
            onStickSample = { x, y, _ ->
                if (gyroHolds[entry.runtimeId] !== hold) return@readGyro
                receivedSample = true
                hold.motionDispatcher?.offer(
                    MotionInputFrame(x, y, 0f, System.nanoTime(), MotionInputSource.STICK),
                )
            })
        starting = false
        if (gyroHolds[entry.runtimeId] !== hold) {
            reader.close()
            return press in gyroPresses
        }
        if (hold.sensorFailed) reader.close() else gyroReaders[entry.runtimeId] = reader
        return true
    }

    private fun gyroFailure(device: DeviceIdentity, message: String, hint: String = message) {
        Log.w("KeyWeaveGyro", "${device.name} · $message")
        gyroStatus.value += device.id to message
        mutableDiagnostic.value = UiDiagnostic(input = device.name, matchedRule = "陀螺仪控制", result = message,
            targetPackage = focus.value?.packageName)
        service?.let { android.widget.Toast.makeText(it, hint, android.widget.Toast.LENGTH_LONG).show() }
    }

    fun observeGyro(device: DeviceIdentity, update: (String) -> Unit, checkOnly: Boolean = false): java.io.Closeable {
        val entry = hid.entries.value.singleOrNull { it.identity == device }
            ?: error("外接设备未连接或标识不唯一")
        var reader: java.io.Closeable? = null
        reader = readGyro(entry, { message ->
            gyroStatus.value += device.id to message
            update(message)
        }, onSample = { _, _, _, _, _ ->
            if (checkOnly) reader?.close()
        }, stickFallback = device.isQ36ProKMode() || device.isQ36ProXMode())
        return reader
    }

    private fun startStickReader(
        device: DeviceIdentity,
        onMessage: (String) -> Unit,
    ): java.io.Closeable? {
        if (!device.isQ36ProKMode()) {
            return if (bridge.lease() != null) bridge.startStick(device, onMessage) else null
        }
        val settings = store.config.value.hidSettings[device.id] ?: defaultHid
        val motion = Q36MotionInput(settings.gyro.deadZoneRadiansPerSecond, settings.gyro.sensitivity)
        var initialized = false
        var closed = false
        val stream = observeQ36Input(appContext, device, onFrame = { frame ->
            if (!closed) {
                Q36VendorInputCodec.decodeStick(frame, rightStick = true)?.let { vector ->
                    val sample = motion.sample(vector.first, vector.second)
                    if (!initialized) {
                        initialized = true
                        onMessage("STICK_READY")
                        if (!closed) onMessage("STICK_INITIAL:0.0:0.0")
                    } else if (sample != null) {
                        onMessage("STICK:${sample.first}:${sample.second}")
                    }
                }
            }
        }, onFailure = { message ->
            if (!closed) onMessage(message)
        })
        return java.io.Closeable {
            closed = true
            stream.close()
        }
    }

    private fun readGyro(
        entry: HidDevices.Entry,
        update: (String) -> Unit,
        onSample: (Float, Float, Float, Long, MotionTimestampClock) -> Unit = { _, _, _, _, _ -> },
        onAcceleration: (Float, Float, Float, Long) -> Unit = { _, _, _, _ -> },
        onFailure: (String) -> Unit = {},
        stickFallback: Boolean = false,
        onStickSample: (Float, Float, Long) -> Unit = { _, _, _ -> },
    ): java.io.Closeable {
        var closed = false
        var received = false
        var lastReport = 0L
        var raw: java.io.Closeable? = null
        var timeout: Job? = null
        var sensor: GamepadGyroscope? = null
        var bridgeStarted = false
        val suspendsJoyConSleep = entry.identity.supportsJoyConSleep
        if (suspendsJoyConSleep) {
            joyConGyroReaders[entry] = (joyConGyroReaders[entry] ?: 0) + 1
            refreshJoyConSleep(entry)
        }
        val reader = java.io.Closeable {
            if (!closed) {
                closed = true
                timeout?.cancel()
                sensor?.stopAll()
                raw?.close()
                if (suspendsJoyConSleep) {
                    val remaining = joyConGyroReaders.getValue(entry) - 1
                    if (remaining == 0) joyConGyroReaders.remove(entry) else joyConGyroReaders[entry] = remaining
                    refreshJoyConSleep(entry)
                }
            }
        }
        fun fail(message: String) {
            if (closed) return
            reader.close()
            update(message)
            onFailure(message)
        }
        fun sample(
            x: Float,
            y: Float,
            z: Float,
            timestamp: Long,
            timestampClock: MotionTimestampClock = MotionTimestampClock.UPTIME,
            dispatch: Boolean = true,
        ) {
            if (closed || !x.isFinite() || !y.isFinite() || !z.isFinite() || timestamp <= 0L) return
            val first = !received
            if (first && entry.identity.joyConLayout() != null) {
                Log.i("KeyWeaveGyro", "Joy-Con first IMU sample runtime=${entry.runtimeId} bridge=$bridgeStarted")
            }
            received = true
            timeout?.cancel()
            if (first || timestamp - lastReport >= 200_000_000L) {
                val label = if (stickFallback) "已收到 Q36 体感摇杆" else "已收到手柄陀螺仪"
                update("$label · X %.2f · Y %.2f · Z %.2f".format(x, y, z))
                lastReport = timestamp
            }
            if (dispatch) onSample(x, y, z, timestamp, timestampClock)
        }
        update(if (stickFallback) "正在检测 Q36 体感摇杆，请倾斜手柄…" else "正在检测手柄陀螺仪，请转动手柄…")
        sensor = GamepadGyroscope(
            onAcceleration = { _, x, y, z, timestamp -> onAcceleration(x, y, z, timestamp) },
            onSample = { _, x, y, z, timestamp ->
                sample(x, y, z, timestamp, MotionTimestampClock.ELAPSED_REALTIME)
            },
        )
            .takeUnless { stickFallback }
        val onBridgeMessage: (String) -> Unit = { message ->
            if (!closed) {
                when {
                    message == "GYRO_READY" -> Unit // Only a valid sample establishes availability.
                    message.startsWith("GYRO:") || message.startsWith("ACCEL:") -> {
                        val fields = message.substringAfter(':').split(':')
                        if (fields.size == 4) {
                            val x = fields[0].toFloatOrNull()
                            val y = fields[1].toFloatOrNull()
                            val z = fields[2].toFloatOrNull()
                            val timestamp = fields[3].toLongOrNull()
                            if (x != null && y != null && z != null && timestamp != null) {
                                if (message.startsWith("ACCEL:")) onAcceleration(x, y, z, timestamp)
                                else sample(x, y, z, timestamp, MotionTimestampClock.UPTIME)
                            }
                        }
                    }
                    entry.identity.joyConLayout() != null -> fail(message)
                    else -> fail("$message。请检查手柄模式后重新检测")
                }
            }
        }
        fun startBridge() {
            if (closed || bridgeStarted) return
            bridgeStarted = true
            sensor?.stopAll()
            sensor = null
            if (bridge.lease() == null && !(stickFallback && entry.identity.isQ36ProKMode())) {
                fail(if (stickFallback) "Q36 体感摇杆需要 Shizuku 读取，请先连接 Shizuku 后重试"
                else "系统未提供手柄陀螺仪，请先连接 Shizuku 后重新检测")
                return
            }
            if (stickFallback) {
                raw = startStickReader(entry.identity) { message ->
                    if (closed) return@startStickReader
                    when {
                        message == "STICK_READY" -> update("已连接 Q36 体感摇杆通道，请转动手柄…")
                        message.startsWith("STICK:") || message.startsWith("STICK_INITIAL:") -> {
                            val fields = message.substringAfter(':').split(':')
                            val x = fields.getOrNull(0)?.toFloatOrNull()
                            val y = fields.getOrNull(1)?.toFloatOrNull()
                            if (fields.size == 2 && x != null && y != null) {
                                val timestamp = System.nanoTime()
                                // The initial ABS snapshot only arms the selector. It
                                // is not proof that the controller is producing motion.
                                // Counting it as a sample made a silent Q36 K channel
                                // look healthy forever and hid the actionable failure.
                                if (message.startsWith("STICK_INITIAL:")) {
                                    update("已连接 Q36 体感摇杆通道，等待体感事件…")
                                } else {
                                    sample(x, y, 0f, timestamp, dispatch = false)
                                    onStickSample(x, y, timestamp)
                                }
                            }
                        }
                        else -> fail("$message。请检查 Q36 K 档体感映射是否已开启")
                    }
                }
            } else {
                raw = bridge.startGyro(entry.identity, onBridgeMessage)
            }
            if (!received && !closed) timeout = scope.launch {
                delay(7_000)
                fail("未收到手柄陀螺仪数据，请转动手柄并检查连接模式后重新检测")
            }
        }
        if (sensor?.start(entry.runtimeId) == true) {
            // registerListener() returning true only means the listener was
            // accepted. Some controller drivers never deliver a sample, so
            // release the native listener and use the verified HID stream.
            timeout = scope.launch {
                delay(1_200)
                if (!closed && !received && !bridgeStarted) startBridge()
            }
        } else {
            startBridge()
        }
        return reader
    }

    private fun onGyroSample(entry: HidDevices.Entry, frame: MotionInputFrame) {
        val deviceId = entry.runtimeId
        val hold = gyroHolds[deviceId] ?: return
        if (!hasFocus(hold.target)) {
            endGyro(deviceId, confirmWheel = false)
            return
        }
        val target = hold.motion.wheel(frame.x, frame.y, frame.z, frame.timestamp) { roll, pitch ->
            rotateGyroPadVector(entry.identity, roll, pitch)
        }
        hold.wheelTarget = target
        if (menuGyro === hold) {
            menuWindow?.setWheelSelection(target)
        }
    }

    private fun endGyro(deviceId: Int, confirmWheel: Boolean, keepWheelOpen: Boolean = false) {
        val hold = gyroHolds.remove(deviceId) ?: return
        gyroSelectionPresses.removeAll { it.connection == hold.press.connection }
        gyroReaders.remove(deviceId)?.close()
        hold.motionDispatcher?.close()
        hold.motionDispatcher = null
        if (menuGyro !== hold) return
        menuGyro = null
        if (!keepWheelOpen && (!confirmWheel || menuWindow?.confirmWheelSelection() != true)) closeMenu()
    }

    private fun stopGyroHolds() {
        gyroHolds.keys.toList().forEach { endGyro(it, confirmWheel = false) }
        gyroSelectionPresses.clear()
    }

    private fun handleTourBox(
        device: DeviceIdentity, control: InputControl.TourBox, pressed: Boolean, receivedAt: Long,
    ) {
        handleProtocolInput(device, RuleRouter.Input(tourBoxConnection(device.id), control), pressed,
            receivedAt.takeIf { control.rotary })
    }

    private fun handleJoyCon2Input(device: DeviceIdentity, signal: InputControl.Key, down: Boolean) {
        val entry = hid.entries.value.singleOrNull { it.identity.id == device.id && it.identity.isJoyCon2Ble } ?: return
        if (!hid.permitted(entry) || store.config.value.paused) return
        val settings = store.config.value.hidSettings[device.id] ?: defaultHid
        val control: InputControl.Key = device.resolveHidKey(settings, signal)
            ?: device.resolveHidKey(defaultHid, signal).takeIf { learnRequest?.raw == true }
            ?: return
        val connection = HidDevices.connection(entry.runtimeId)
        if (inspectingHid) publishHidSignal(connection, device.id, signal, down)
        handleProtocolInput(
            device,
            RuleRouter.Input(connection, control),
            down,
            rotaryAt = null,
            hidEntry = entry,
            rawSignal = signal,
        )
    }

    private fun handleProtocolInput(
        device: DeviceIdentity,
        input: RuleRouter.Input,
        pressed: Boolean,
        rotaryAt: Long?,
        hidEntry: HidDevices.Entry? = null,
        rawSignal: InputControl.Key? = null,
    ) {
        if (hidEntry != null && rawSignal != null && input !in protocolPresses &&
            handleMenuJoystickInput(hidEntry, input.connection, rawSignal, pressed)) return
        if (pressed) {
            if (input in protocolPresses) {
                // A BLE reconnect or a lost release edge can leave this guard armed.
                // A recording request must still be able to capture the next physical press.
                val canRecapture = learnRequest?.let { request ->
                    request.chord == null && !request.result.isCompleted &&
                        (request.filter == null || request.filter == device.id || request.filter in device.ruleAliases())
                } == true
                if (!canRecapture) return
                protocolPresses.remove(input)
            }
            if (rotaryAt != null) {
                rotaryQueue.supersede(input.connection, (input.control as InputControl.TourBox).code)
            }
            val stamp = ++sequence
            protocolPresses[input] = stamp
            handleDown(input, stamp, false, device, hidEntry = hidEntry, rawSignal = rawSignal, rotaryAt = rotaryAt)
        } else {
            protocolPresses.remove(input)?.let { handleUp(input, it, false) }
        }
    }

    private fun inputBlockReason(entry: HidDevices.Entry?): String? = when {
        store.config.value.paused -> "映射已暂停"
        service == null -> "无障碍服务未连接"
        service?.recorder?.isActive == true -> "正在录制触屏"
        focus.value?.packageName == ownPackage -> "在 KeyWeave 界面保留原键"
        entry != null && !hid.permitted(entry) -> "同型号设备需要按键确认"
        else -> null
    }

    private fun handleDown(
        input: RuleRouter.Input,
        stamp: Long,
        repeat: Boolean,
        device: DeviceIdentity,
        hidEntry: HidDevices.Entry? = null,
        rawSignal: InputControl.Key? = null,
        rotaryAt: Long? = null,
        usageKind: InputUsageKind? = null,
    ): Boolean {
        synchronizeConfig()
        val aliases = device.ruleAliases()
        val profile = store.config.value.activeProfile
        val knownDevice = profile.devices.any { it.id == device.id || it.id in aliases }
        if (knownDevice && !repeat) onFocusEvent()
        val request = learnRequest?.takeIf {
            !it.result.isCompleted && (!it.raw || rawSignal != null) &&
                (it.filter == null || it.filter == device.id || it.filter in aliases) &&
                (it.chord?.accepts(device, input.control) != false)
        }
        val capture = request != null && !repeat
        // Learning records physical input even when it is too old to execute an action.
        if (!capture && rotaryAt != null && RotaryQueue.expired(rotaryAt, SystemClock.uptimeMillis())) return false
        val physical = focus.value
        val blocked = inputBlockReason(hidEntry)
        val key = input.normalized()
        if (!capture && !repeat && blocked == null && physical != null && physical.overlaySession == 0) {
            val control = input.control as? InputControl.TourBox
            if (control?.rotary == true) {
                val heldModifiers = protocolPresses.keys.asSequence()
                    .filter { it.connection == input.connection }
                    .mapNotNull { it.control as? InputControl.TourBox }
                    .filterNot { it.rotary }
                    .toSet()
                if (mouseDrag.handleWheelDetent(
                        input, control, physical.toMouseDragWindow(), profile.tourBoxMouseDrags,
                        heldModifiers, mouseDragCapabilityReady(),
                    )
                ) return true
            }
        }
        val routing = pockRef.routing
        if (repeat && routing.isTakeover(key)) return true
        val linked = routing.settings.enabled && !capture && blocked == null && physical != null &&
            (device.id in overlayDevices || aliases.any { it in overlayDevices })
        if (linked && !repeat && routing.takeover(key, stamp, device, aliases)) {
            recordInputUsage(device, input.control, usageKind ?: InputUsageKind.PRESS, physical.packageName, mapped = false)
            pockRef.updateHighlight()
            return true
        }
        val session = if (linked && !repeat) routing.down(key, SystemClock.uptimeMillis()) else 0
        if (linked) pockRef.updateHighlight()
        val target = if (session == 0) physical else physical?.copy(overlaySession = session)
        val scopePackage = if (session == 0) target?.packageName else POCKREF_PACKAGE
        val decision = router.down(
            key, stamp, repeat, device.id, scopePackage, blocked, capture, aliases,
            consumeUnavailable = session != 0,
        ) { rule -> unavailable(rule.action, target) ?: rule.extraActions.firstNotNullOfOrNull { unavailable(it, target) } }
        decision.replaced?.let {
            stopReleasedMotionDials(listOf(it))
            activeGestures.remove(it)?.holdJob?.cancel()
            releasePhysical(listOf(it), cancel = true)
        }
        if (!decision.fresh) return decision.match.consumed
        if (!capture && blocked == null && !repeat && !inspectingHid) {
            val kind = usageKind ?: (input.control as? InputControl.TourBox)
                ?.takeIf { it.rotary }
                ?.let { InputUsageKind.ROTARY_STEP }
                ?: InputUsageKind.PRESS
            recordInputUsage(device, input.control, kind, physical?.packageName, decision.match.rule != null)
        }
        if (request != null && capture) {
            val control = if (request.raw && rawSignal != null) rawSignal else input.control
            val learned = UiLearnedInput(device, control)
            val result = if (request.chord == null) learned else request.chord.down(input, stamp, learned)
            if (result != null) {
                if (!request.probe) hidEntry?.let(hid::confirm)
                request.result.complete(result)
            }
        }
        val match = decision.match
        if (match.prefix != null && match.consumed && match.rule != null) cancelPendingGesture(match.prefix)
        // Keep the last external result available while inspecting controls in the workbench.
        val show = !capture && target?.packageName != ownPackage &&
            (match.rule != null || input.control is InputControl.TourBox || knownDevice)
        val diagnosticId = if (show) {
            val id = ++diagnosticSequence
            mutableDiagnostic.value = UiDiagnostic(
                "${device.name} · ${controlLabel(input.control)}",
                match.rule?.let { it.packageName ?: "全局" }, match.reason, scopePackage,
                ruleId = match.rule?.id,
            )
            id
        } else null
        if (match.consumed && match.rule != null && target != null) {
            if (match.deferUntilUp || match.rule.action is OutputAction.Q36MotionDial || match.rule.action is OutputAction.GyroMouseDrag ||
                match.gestureRules.keys.any { it != TriggerGesture.PRESS } ||
                match.rule.sendMode == SendMode.RELEASE || match.rule.sendMode == SendMode.AB) {
                beginGesture(key, stamp, match, target, device, diagnosticId)
            } else {
                startGestureAction(key, match.rule, target, diagnosticId, rotaryAt = rotaryAt, device = device)
            }
        }
        return match.consumed
    }

    private fun recordInputUsage(
        device: DeviceIdentity,
        control: InputControl,
        kind: InputUsageKind,
        targetPackage: String?,
        mapped: Boolean,
        controlLabelOverride: String? = null,
        controlIdOverride: String? = null,
    ) {
        val config = store.config.value
        if (!config.feedbackSettings.statisticsEnabled || config.paused || service == null ||
            learnRequest != null || inspectingHid || targetPackage == ownPackage
        ) return
        val profile = config.activeProfile
        val group = profile.plansFor(device.id, targetPackage)
        val now = java.time.LocalDateTime.now()
        mutableInputUsageEvents.tryEmit(
            InputUsageRecord(
                day = now.toLocalDate().toString(),
                hour = now.hour,
                deviceId = device.id,
                deviceName = device.name,
                controlId = controlIdOverride ?: usageControlId(device.id, control),
                control = controlLabelOverride ?: controlLabel(control),
                kind = kind,
                packageName = targetPackage,
                profileId = profile.id,
                planId = group.activeId,
                mapped = mapped,
            ),
        )
    }

    private fun handleUp(input: RuleRouter.Input, stamp: Long, cancelled: Boolean): Boolean {
        learnRequest?.chord?.up(input, stamp)
        (input.control as? InputControl.TourBox)?.let { mouseDrag.onModifierUp(input, it, cancelled) }
        gyroMouseHolds.entries.firstOrNull { it.value.input == input }?.key?.let {
            stopGyroMouseDrag(it, cancelled)
        }
        val key = input.normalized()
        if (pockRef.routing.isTakeover(key)) {
            pockRef.routing.up(key, stamp)
            pockRef.updateHighlight()
            return true
        }
        val up = router.up(key, stamp)
        stopReleasedMotionDials(up.released)
        if (up.released.isNotEmpty() && pockRef.routing.settings.enabled) {
            pockRef.routing.up(key, stamp)
            pockRef.updateHighlight()
        }
        up.released.forEach { released ->
            val press = activeGestures[released] ?: return@forEach
            if (released == key && press.stamp != stamp) return@forEach
            activeGestures.remove(released)
            press.holdJob?.cancel()
            if (!cancelled) finishGesture(press)
        }
        releasePhysical(up.released, cancelled)
        return up.consumed
    }

    private fun beginGesture(
        input: RuleRouter.Input,
        stamp: Long,
        match: RuleRouter.Match,
        target: WindowTarget,
        device: DeviceIdentity,
        diagnosticId: Long?,
    ) {
        val key = GestureKey(input, match.prefix?.normalized())
        val now = SystemClock.uptimeMillis()
        val prior = pendingTaps[key]
        val double = match.gestureRules[TriggerGesture.DOUBLE]
        val doubleCandidate = prior != null && prior.expiresAt >= now && double != null &&
            prior.target.sameWindow(target) && prior.target.overlaySession == target.overlaySession
        if (prior != null) {
            prior.job?.cancel()
            pendingTaps.remove(key)
            if (!doubleCandidate) dispatchSingle(prior)
        }

        val press = ActiveGesture(
            key, stamp, match.gestureRules, target, device, diagnosticId, doubleCandidate = doubleCandidate,
        )
        val hasLongPress = TriggerGesture.LONG_PRESS in press.rules
        val decision = gesturePressDecision(
            press.rules[TriggerGesture.PRESS],
            double,
            hasLongPress,
            doubleCandidate,
        )
        if (doubleCandidate) {
            val doubleRule = checkNotNull(double)
            if (doubleRule.sendMode != SendMode.RELEASE) {
                if (decision.doubleStartedOnDown && !hasLongPress) {
                    startGestureAction(input, doubleRule, target, diagnosticId, device = device)
                    return
                }
                if (decision.doubleStartedOnDown) {
                    activeGestures[input] = press
                    press.doubleStartedOnDown = true
                    press.activeExecution = startGestureAction(
                        input, doubleRule, target, diagnosticId, device = device,
                    )
                }
            }
        }
        activeGestures[input] = press
        val single = press.rules[TriggerGesture.PRESS]
        if (decision.singleStartedOnDown) {
            val singleRule = checkNotNull(single)
            gestureOutput.onPress(input.connection, singleRule, false)?.let { action ->
                press.singleStartedOnDown = true
                press.pressedFeedback = joyConPulse(input)
                press.activeExecution = startAction(input, action, target, diagnosticId,
                    telemetry = ActionTelemetry(device, input.control, "单击", singleRule, target.packageName),
                    feedback = press.pressedFeedback)
            }
        }
        if (TriggerGesture.LONG_PRESS in press.rules) {
            val threshold = store.config.value.gestureSettings.longPressThresholdMs
            press.holdJob = scope.launch {
                delay(threshold)
                if (activeGestures[input] !== press || !hasFocus(target)) return@launch
                val longAction = press.rules[TriggerGesture.LONG_PRESS] ?: return@launch
                press.longPressTriggered = true
                press.holdJob = null
                press.activeExecution?.job?.let { it.cancelAndJoin() }
                press.activeExecution = null
                motionDials.filterValues { it.control == input }.keys.forEach(::stopMotionDial)
                press.activeExecution = startGestureAction(input, longAction, target, diagnosticId, device = device)
            }
        }
    }

    private fun finishGesture(press: ActiveGesture) {
        if (press.longPressTriggered) return
        if (press.doubleCandidate) {
            if (press.doubleStartedOnDown) return
            press.rules[TriggerGesture.DOUBLE]?.let {
                if (hasFocus(press.target)) startGestureAction(press.key.input, it, press.target, press.diagnosticId,
                    device = press.device)
            }
            return
        }
        val single = press.rules[TriggerGesture.PRESS]
        val double = press.rules[TriggerGesture.DOUBLE]
        if (double != null && press.singleStartedOnDown && single?.sendMode == SendMode.AB &&
            hasFocus(press.target)
        ) {
            startGestureAction(press.key.input, single, press.target, press.diagnosticId, device = press.device,
                feedback = press.pressedFeedback)
        }
        if (double == null) {
            if (press.singleStartedOnDown) {
                if (single?.sendMode == SendMode.AB && hasFocus(press.target)) {
                    startGestureAction(press.key.input, single, press.target, press.diagnosticId,
                        device = press.device, feedback = press.pressedFeedback)
                }
                return
            }
            if (single == null) updateDiagnostic(press.diagnosticId, "未达到长按时长")
            single?.let { if (hasFocus(press.target)) startGestureAction(press.key.input, it, press.target,
                press.diagnosticId, device = press.device) }
            return
        }

        val interval = store.config.value.gestureSettings.doubleClickIntervalMs
        val pending = PendingTap(
            input = press.key.input,
            single = single.takeUnless { press.singleStartedOnDown },
            singleAlreadyExecuted = press.singleStartedOnDown,
            double = double,
            target = press.target,
            device = press.device,
            diagnosticId = press.diagnosticId,
            expiresAt = SystemClock.uptimeMillis() + interval,
        )
        pendingTaps[press.key] = pending
        pending.job = scope.launch {
            delay(interval)
            if (pendingTaps[press.key] !== pending) return@launch
            pendingTaps.remove(press.key)
            dispatchSingle(pending)
        }
    }

    private fun dispatchSingle(pending: PendingTap) {
        if (pending.singleAlreadyExecuted) return
        val single = pending.single ?: return updateDiagnostic(pending.diagnosticId, "未触发双击")
        if (hasFocus(pending.target)) {
            val feedback = joyConPulse(pending.input)
            gestureOutput.onTap(pending.input.connection, single).forEach { action ->
                startAction(pending.input, action, pending.target, pending.diagnosticId,
                    initiallyReleased = true,
                    telemetry = ActionTelemetry(pending.device, pending.input.control, "单击", single,
                        pending.target.packageName),
                    feedback = feedback)
            }
        }
    }

    private fun stopReleasedMotionDials(inputs: List<RuleRouter.Input>) {
        if (inputs.isNotEmpty()) motionDials.filterValues { it.control in inputs }.keys.forEach(::stopMotionDial)
    }

    private fun cancelPendingGesture(input: RuleRouter.Input) {
        activeGestures.remove(input)?.holdJob?.cancel()
        pendingTaps.entries.removeAll { (key, pending) ->
            if (key.input != input) return@removeAll false
            pending.job?.cancel()
            true
        }
        motionDials.filterValues { it.control == input }.keys.toList().forEach(::stopMotionDial)
        gyroMouseHolds.filterValues { it.input == input }.keys.toList().forEach(::stopGyroMouseDrag)
        releasePhysical(listOf(input), cancel = true)
    }

    private fun releasePhysical(inputs: List<RuleRouter.Input>, cancel: Boolean) {
        if (inputs.isEmpty()) return
        running.values.toList().filter { it.control in inputs }.forEach {
            if (cancel) it.job?.cancel() else it.released.complete(Unit)
        }
    }

    private fun unavailable(action: OutputAction, target: WindowTarget?): String? {
        if (running.size >= 32) return "动作队列繁忙"
        if (target != null && target.overlaySession != 0 && action !is OutputAction.OpenMenu) {
            val source = (action as? OutputAction.KeyStroke)?.source
            if (source?.appId != "pockref") return "悬浮窗仅支持 PockRef 软件动作"
            return if (requiresPockRefMainWindow(source.actionId)) "请在 PockRef 主窗口执行此操作" else null
        }
        if (action.requiresPockRefOverlay()) return "请在 PockRef 悬浮窗执行此操作"
        return when (action) {
            is OutputAction.OpenMenu -> if (store.config.value.activeProfile.menus.none {
                it.id == action.menuId && it.enabled
            }) "菜单已停用或不存在" else null
            is OutputAction.KeyStroke, is OutputAction.Macro, is OutputAction.Q36MotionDial,
            is OutputAction.GyroMouseDrag -> when {
                bridge.lease() == null -> bridge.state.value.label
                Build.VERSION.SDK_INT >= 34 && target?.uid == null -> "无法确认目标应用身份"
                else -> null
            }
            is OutputAction.Touch -> {
                val variant = touchVariant(action, target)
                when {
                    variant == null -> "请为当前窗口布局录制"
                    service?.replayer?.canPlay(variant) != true -> "触屏回放忙碌或当前窗口尺寸已变化"
                    else -> null
                }
            }
            is OutputAction.PendingTouch -> "请重新录制触屏动作"
            else -> null
        }
    }

    private fun startGestureAction(
        input: RuleRouter.Input,
        rule: Rule,
        target: WindowTarget,
        diagnosticId: Long?,
        initiallyReleased: Boolean = false,
        rotaryAt: Long? = null,
        device: DeviceIdentity,
        feedback: JoyConPulse? = joyConPulse(input),
    ): Execution? {
        val action = gestureOutput.onGesture(input.connection, rule) ?: return null
        if (diagnosticId == diagnosticSequence) {
            mutableDiagnostic.value = mutableDiagnostic.value?.copy(
                matchedRule = rule.packageName ?: "全局", ruleId = rule.id, result = "执行中",
            )
        }
        // A single tap may intentionally wait for the double-tap window to close.
        val receivedAt = rotaryAt ?: SystemClock.uptimeMillis().takeIf {
            (input.control as? InputControl.TourBox)?.rotary == true
        }
        return startAction(input, action, target, diagnosticId, initiallyReleased, receivedAt,
            ActionTelemetry(device, input.control, rule.trigger.gesture.usageLabel(), rule, target.packageName),
            feedback)
    }

    private fun startAction(
        input: RuleRouter.Input,
        action: OutputAction,
        target: WindowTarget,
        diagnosticId: Long?,
        initiallyReleased: Boolean = false,
        rotaryAt: Long? = null,
        telemetry: ActionTelemetry? = null,
        feedback: JoyConPulse? = joyConPulse(input),
    ): Execution? {
        if (action is OutputAction.GyroMouseDrag) {
            if (initiallyReleased || !router.isPressed(input)) return null
            val entry = hid.entries.value.singleOrNull {
                HidDevices.connection(it.runtimeId) == input.connection
            } ?: return null
            startGyroMouseDrag(entry, input, action, target, diagnosticId, feedback, telemetry?.rule?.feedbackLabel)
            return null
        }
        if (action is OutputAction.Q36MotionDial) {
            if (initiallyReleased || !router.isPressed(input)) return null
            val entry = hid.entries.value.singleOrNull {
                HidDevices.connection(it.runtimeId) == input.connection
            } ?: return null
            startMotionDial(entry, input, action, target, diagnosticId, feedback, telemetry?.rule?.feedbackLabel)
            return null
        }
        val id = ++sequence
        val execution = Execution(
            id = id,
            control = input,
            usesKeyboard = action is OutputAction.KeyStroke || action is OutputAction.Macro,
            feedback = feedback,
            keys = (action as? OutputAction.KeyStroke)?.keys.orEmpty(),
        )
        if (initiallyReleased) execution.released.complete(Unit)
        running[id] = execution
        val dispatcher = if (rotaryAt == null) Dispatchers.Main else Dispatchers.Main.immediate
        val job = scope.launch(dispatcher, start = CoroutineStart.LAZY) {
            try {
                val result = if (action is OutputAction.KeyStroke && action.mode != KeyMode.TAP) {
                    execute(action, target, execution, id)
                } else serialActions.withLock {
                    if (rotaryAt == null) execute(action, target, execution, id)
                    else executeRotary(action, target, execution, id, rotaryAt)
                }
                publishActionEvent(telemetry, action, result)
                updateDiagnostic(diagnosticId, result)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                updateDiagnostic(diagnosticId, "动作已停止")
                throw cancelled
            } catch (error: Exception) {
                val result = error.message ?: "执行失败"
                publishActionEvent(telemetry, action, result)
                updateDiagnostic(diagnosticId, result)
            }
        }
        execution.job = job
        if (rotaryAt != null) rotaryQueue.enqueue(input.connection, (input.control as InputControl.TourBox).code, job)
        job.invokeOnCompletion {
            execution.finished.complete(Unit)
            scope.launch {
                if (rotaryAt != null) rotaryQueue.remove(job)
                running.remove(id)
            }
        }
        job.start()
        return execution
    }

    private suspend fun executeRotary(
        action: OutputAction, target: WindowTarget, execution: Execution, owner: Long, receivedAt: Long,
    ): String {
        val job = checkNotNull(execution.job)
        if (RotaryQueue.expired(receivedAt, SystemClock.uptimeMillis())) return "已跳过过期旋转输入"
        if (target.overlaySession == 0 && action is OutputAction.KeyStroke) {
            return keyboardWrites.withLock {
                rotaryQueue.remove(job)
                withKeys(action.keys, target, owner, receivedAt, onPressed = { execution.feedback?.start() }) {
                    delay(4)
                }.label()
            }
        }
        rotaryQueue.remove(job)
        return execute(action, target, execution, owner)
    }

    private suspend fun execute(action: OutputAction, target: WindowTarget, execution: Execution, owner: Long): String {
        val endpoint = service ?: return "无障碍服务已断开"
        if (!hasFocus(target)) return "目标应用焦点已改变"
        if (target.overlaySession != 0 && action !is OutputAction.OpenMenu) {
            val stroke = action as? OutputAction.KeyStroke ?: return "悬浮窗仅支持 PockRef 软件动作"
            val source = stroke.source?.takeIf { it.appId == "pockref" } ?: return "请选择 PockRef 软件动作"
            var result = pockRef.execute(target.overlaySession, source.actionId)
            if (result != PockRefLink.EXECUTED) return result
            execution.feedback?.start()
            if (stroke.mode != KeyMode.REPEAT || waitForRelease(execution, stroke.holdDelayMs)) return result
            while (hasFocus(target) && !execution.released.isCompleted) {
                result = pockRef.execute(target.overlaySession, source.actionId)
                if (result != PockRefLink.EXECUTED) break
                execution.feedback?.step(stroke.intervalMs)
                if (waitForRelease(execution, stroke.intervalMs)) break
            }
            return result
        }
        if (action is OutputAction.System || action is OutputAction.Touch || action is OutputAction.Macro) closeMenu()
        return when (action) {
            is OutputAction.OpenMenu -> toggleMenu(action.menuId, target, execution.control, feedback = execution.feedback)
            OutputAction.Passthrough -> "原键透传"
            is OutputAction.PendingTouch -> "请重新录制触屏动作"
            is OutputAction.Q36MotionDial -> "请按住已绑定的按钮或保持摇杆方向"
            is OutputAction.GyroMouseDrag -> "请按住已绑定的按钮并倾斜手柄"
            is OutputAction.System -> {
                val availableActions = endpoint.systemActions.mapTo(mutableSetOf()) { it.id }
                val result = executeSystemAction(action.action, Build.VERSION.SDK_INT, availableActions) { actionId ->
                    endpoint.performGlobalAction(actionId).also { if (it) execution.feedback?.start() }
                }
                when (result) {
                    SystemActionExecution.Executed -> "已执行系统动作"
                    SystemActionExecution.Failed -> "系统未能执行${action.action.displayName}"
                    SystemActionExecution.UnavailableOnDevice -> "当前系统不提供${action.action.displayName}"
                    is SystemActionExecution.RequiresAndroidApi ->
                        "${action.action.displayName}需要 ${action.action.minimumAndroidVersionLabel()}"
                }
            }
            is OutputAction.Touch -> {
                val variant = touchVariant(action, target) ?: return "未录制当前布局"
                playTouch(endpoint, variant, execution.feedback).label()
            }
            is OutputAction.KeyStroke -> {
                when (action.mode) {
                    KeyMode.TAP -> keyTap(action.keys, target, owner, onPressed = { execution.feedback?.start() }).label()
                    KeyMode.HOLD -> withKeys(action.keys, target, owner, onPressed = { execution.feedback?.start() }) {
                        execution.released.await()
                    }.label()
                    KeyMode.REPEAT -> repeatKeys(action, target, owner, execution).label()
                    KeyMode.KEYBOARD -> keyboardKeys(action.keys, target, owner, execution).label()
                }
            }
            is OutputAction.Macro -> {
                for (step in action.steps) {
                    if (!hasFocus(target)) return "目标应用焦点已改变"
                    when (step) {
                        is MacroStep.Keys -> {
                            val sent = keyTap(step.keys, target, owner, onPressed = { execution.feedback?.start() })
                            if (!sent) return "键盘宏输出失败"
                        }
                        is MacroStep.Wait -> delay(step.millis)
                    }
                }
                "已提交键盘宏"
            }
        }
    }

    private suspend fun repeatKeys(action: OutputAction.KeyStroke, target: WindowTarget, owner: Long, run: Execution): Boolean {
        if (!keyTap(action.keys, target, owner, onPressed = { run.feedback?.start() })) return false
        if (waitForRelease(run, action.holdDelayMs)) return true
        while (!run.released.isCompleted) {
            val sent = keyTap(action.keys, target, owner, onPressed = { run.feedback?.step(action.intervalMs) }) {
                !run.released.isCompleted
            }
            if (!sent) return run.released.isCompleted
            if (waitForRelease(run, action.intervalMs)) break
        }
        return true
    }

    private suspend fun keyboardKeys(
        keys: List<Int>, target: WindowTarget, owner: Long, run: Execution,
    ): Boolean {
        awaitKeyboardRelease(keys, run)
        var repeatSucceeded = true
        return withKeys(keys, target, owner, onPressed = { run.feedback?.start() }, held = {
            if (keys.all { modifierMask(it) != 0 }) {
                run.released.await()
                return@withKeys
            }
            var repeatCount = 0
            val intervalMs = ViewConfiguration.getKeyRepeatDelay().toLong()
            if (waitForRelease(run, ViewConfiguration.getKeyRepeatTimeout().toLong())) return@withKeys
            while (!run.released.isCompleted) {
                repeatCount += 1
                val repeatFlags = keyboardRepeatFlags(repeatCount)
                val remote = bridge.lease() ?: run {
                    repeatSucceeded = false
                    return@withKeys
                }
                val result = withContext(Dispatchers.IO) {
                    runCatching { remote.repeat(owner, repeatCount, repeatFlags) }.getOrDefault(KEY_OUTPUT_FAILED)
                }
                when (result) {
                    KEY_OUTPUT_SENT -> run.feedback?.step(intervalMs)
                    KEY_OUTPUT_SHARED -> Unit
                    else -> {
                        repeatSucceeded = false
                        return@withKeys
                    }
                }
                if (waitForRelease(run, intervalMs)) return@withKeys
            }
        }) && repeatSucceeded
    }

    /**
     * A released tap must finish its UP before a new press can share the same held key.
     * Active overlapping holds stay shared until every owner releases.
     */
    private suspend fun awaitKeyboardRelease(keys: List<Int>, current: Execution) {
        val pending = running.filter { (id, execution) ->
            id < current.id &&
            execution !== current && execution.keys.any { it in keys } &&
                (execution.released.isCompleted || execution.finished.isCompleted || execution.job?.isCancelled == true)
        }.values
        pending.forEach { it.finished.await() }
    }

    private suspend fun waitForRelease(run: Execution, millis: Long): Boolean =
        withTimeoutOrNull(millis) { run.released.await(); true } ?: false

    private suspend fun keyTap(
        keys: List<Int>,
        target: WindowTarget,
        owner: Long,
        bridgeTap: Boolean = false,
        trigger: JoyConTrigger? = null,
        onPressed: () -> Unit = {},
        valid: () -> Boolean = { true },
    ): Boolean = keyboardWrites.withLock {
        if (!valid()) return@withLock false
        if (!bridgeTap) return@withLock withKeys(keys, target, owner, valid = valid, onPressed = onPressed) {
            delay(18)
        }
        if (!hasFocus(target)) return@withLock false
        val remote = bridge.lease() ?: return@withLock false
        val result = withContext(Dispatchers.IO) {
            if (!valid()) return@withContext KEY_OUTPUT_FAILED
            runCatching {
                remote.tap(
                    owner, keys.toIntArray(), target.uid ?: -1,
                    trigger?.probe, trigger?.edge?.slot ?: 0, trigger?.edge?.timestampNanos ?: 0L,
                )
            }.getOrDefault(KEY_OUTPUT_FAILED)
        }
        if (result == KEY_OUTPUT_SENT) onPressed()
        result == KEY_OUTPUT_SENT || result == KEY_OUTPUT_SHARED
    }

    private suspend fun withKeys(
        keys: List<Int>,
        target: WindowTarget,
        owner: Long,
        rotaryAt: Long? = null,
        valid: () -> Boolean = { true },
        onPressed: () -> Unit = {},
        held: suspend () -> Unit,
    ): Boolean {
        if (!hasFocus(target)) return false
        val remote = bridge.lease() ?: return false
        val success: Boolean
        val released: Boolean
        try {
            val result = withContext(Dispatchers.IO) {
                if (rotaryAt != null && RotaryQueue.expired(rotaryAt, SystemClock.uptimeMillis()) || !valid()) {
                    return@withContext KEY_OUTPUT_FAILED
                }
                runCatching { remote.press(owner, keys.toIntArray(), target.uid ?: -1) }.getOrDefault(KEY_OUTPUT_FAILED)
            }
            success = result == KEY_OUTPUT_SENT || result == KEY_OUTPUT_SHARED
            if (result == KEY_OUTPUT_SENT) onPressed()
            if (success) held()
        } finally {
            released = withContext(NonCancellable) {
                // Older Android cancels the old window's key on focus loss. Injecting an
                // additional untargeted release after that would reach the new window.
                val sendKeyUps = Build.VERSION.SDK_INT >= 34 || target.sameWindow(service?.resolveFocus())
                withContext(Dispatchers.IO) {
                    runCatching { remote.release(owner, sendKeyUps) }.getOrDefault(false)
                }
            }
        }
        return success && released
    }

    private fun hasFocus(target: WindowTarget): Boolean = !store.config.value.paused &&
        target.sameWindow(service?.resolveFocus())

    private fun touchVariant(action: OutputAction.Touch, target: WindowTarget?): TouchVariant? =
        action.variants.firstOrNull { it.enabled && it.packageName == target?.packageName && it.layout == target.layout }

    private suspend fun playTouch(
        endpoint: MapperAccessibilityService, variant: TouchVariant, feedback: JoyConPulse? = null,
    ): TouchReplayer.Result =
        suspendCancellableCoroutine { continuation ->
            val dispatched = endpoint.replayer.play(variant) {
                refreshPlanBar()
                if (continuation.isActive) continuation.resume(it)
            }
            if (dispatched) feedback?.start()
            refreshPlanBar()
            continuation.invokeOnCancellation {
                scope.launch {
                    endpoint.replayer.cancel()
                    refreshPlanBar()
                }
            }
        }

    suspend fun recordTouch(packageName: String, layout: TouchLayout): TouchVariant? {
        val endpoint = requireTarget(packageName, layout)
        stopActions()
        val result = suspendCancellableCoroutine<TouchRecorder.Result> { continuation ->
            endpoint.recorder.start(packageName, layout) { if (continuation.isActive) continuation.resume(it) }
            refreshPlanBar()
            continuation.invokeOnCancellation { scope.launch { endpoint.recorder.cancel() } }
        }
        return when (result) {
            is TouchRecorder.Result.Saved -> result.variant
            TouchRecorder.Result.Cancelled -> null
            is TouchRecorder.Result.Failed -> error(when (result.reason) {
                TouchRecorder.Failure.BUSY -> "请等待当前手势结束"
                TouchRecorder.Failure.ACCESSIBILITY_UNAVAILABLE -> "无障碍服务不可用"
                TouchRecorder.Failure.WRONG_TARGET -> "请将目标应用切到前台"
                TouchRecorder.Failure.TARGET_CHANGED -> "窗口焦点或布局已变化，请重新录制"
                TouchRecorder.Failure.OVERLAY_UNAVAILABLE -> "无法在当前窗口显示录制层"
            })
        }.also { refreshPlanBar() }
    }

    suspend fun testTouch(variant: TouchVariant) {
        val endpoint = requireTarget(variant.packageName, variant.layout)
        stopActions()
        val result = playTouch(endpoint, variant)
        if (result != TouchReplayer.Result.Completed) error(result.label())
    }

    suspend fun pickMouseDragAnchor(packageName: String, layout: TouchLayout): MouseDragAnchor? {
        val endpoint = requireTarget(packageName, layout)
        stopActions()
        val result = suspendCancellableCoroutine<MouseDragOriginPicker.Result> { continuation ->
            endpoint.originPicker.start(packageName, layout) {
                if (continuation.isActive) continuation.resume(it)
            }
            refreshPlanBar()
            continuation.invokeOnCancellation { scope.launch { endpoint.originPicker.cancel() } }
        }
        return when (result) {
            is MouseDragOriginPicker.Result.Picked -> result.anchor
            MouseDragOriginPicker.Result.Cancelled -> null
            is MouseDragOriginPicker.Result.Failed -> error(when (result.reason) {
                MouseDragOriginPicker.Failure.BUSY -> "请等待当前手势结束"
                MouseDragOriginPicker.Failure.ACCESSIBILITY_UNAVAILABLE -> "无障碍服务不可用"
                MouseDragOriginPicker.Failure.WRONG_TARGET -> "请将目标应用切到前台"
                MouseDragOriginPicker.Failure.TARGET_CHANGED -> "窗口焦点或布局已变化，请重新拾取"
                MouseDragOriginPicker.Failure.OVERLAY_UNAVAILABLE -> "无法在当前窗口显示起点拾取层"
            })
        }.also { refreshPlanBar() }
    }

    private suspend fun requireTarget(packageName: String, layout: TouchLayout): MapperAccessibilityService {
        val endpoint = checkNotNull(service) { "无障碍服务未连接" }
        return withTimeoutOrNull(45_000) {
            var previous: WindowTarget? = null
            var stableSamples = 0
            while (service === endpoint) {
                val target = endpoint.resolveFocus()?.takeIf {
                    it.packageName == packageName && it.layout == layout && !it.touchBounds.isEmpty
                }
                stableSamples = if (target != null && previous == target) stableSamples + 1 else 0
                if (stableSamples >= 3) return@withTimeoutOrNull endpoint
                previous = target
                delay(150)
            }
            error("无障碍服务已断开")
        } ?: error("尚未检测到目标应用处于所选布局")
    }

    suspend fun learn(deviceId: String?, probe: Boolean = false, raw: Boolean = false): UiLearnedInput =
        awaitLearn(LearnRequest(deviceId, probe, raw))

    suspend fun learnHidChord(deviceId: String?, onPrefix: (UiLearnedInput?) -> Unit): UiLearnedInput =
        awaitLearn(LearnRequest(deviceId, chord = HidChordCapture(onPrefix)))

    private suspend fun awaitLearn(request: LearnRequest): UiLearnedInput {
        cancelLearn()
        val singleInput = request.chord == null
        if (singleInput) resetTourBoxInputStateForLearning(request.filter)
        learnRequest = request
        if (singleInput) tourBox.startLearning(request.filter)
        refreshWheels()
        return try {
            val learned = withTimeoutOrNull(20_000) { request.result.await() }
            if (learned == null) {
                if (!singleInput) error("20 秒内未录入组合键。请按住同一设备上的一个按键，再按第二个按键。")
                tourBox.finishLearning("等待 20 秒超时")
                error("20 秒内未收到实体输入。检查连接及无障碍授权后重试。")
            }
            if (singleInput) tourBox.finishLearning("已录入 ${controlLabel(learned.control)}")
            learned
        } finally {
            if (learnRequest === request) {
                if (singleInput) tourBox.finishLearning("录入已取消")
                learnRequest = null
                refreshWheels()
            }
        }
    }

    fun returnToEditor(intent: Intent) {
        service?.let { endpoint ->
            runCatching { endpoint.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    fun cancelLearn() {
        if (learnRequest?.let { it.chord == null } == true) tourBox.finishLearning("录入已取消")
        learnRequest?.result?.cancel()
        learnRequest = null
        refreshWheels()
    }

    private fun resetTourBoxInputStateForLearning(deviceId: String?) {
        val connections = buildSet {
            deviceId?.let { add(tourBoxConnection(it)) }
            store.config.value.activeProfile.devices
                .filter { it.transport == Transport.TOURBOX_USB || it.transport == Transport.TOURBOX_BLE }
                .forEach { add(tourBoxConnection(it.id)) }
            protocolPresses.keys.mapTo(this) { it.connection }
            activeGestures.keys.mapTo(this) { it.connection }
            pendingTaps.keys.mapTo(this) { it.input.connection }
            running.values.mapTo(this) { it.control.connection }
        }.filterTo(mutableSetOf()) { it.startsWith("tourbox:") }

        connections.forEach { connection ->
            protocolPresses.keys.removeAll { it.connection == connection }
            router.removeConnection(connection)
            activeGestures.entries.removeAll { (input, press) ->
                if (input.connection != connection) return@removeAll false
                press.holdJob?.cancel()
                true
            }
            pendingTaps.entries.removeAll { (key, pending) ->
                if (key.input.connection != connection) return@removeAll false
                pending.job?.cancel()
                true
            }
            running.values.toList().filter { it.control.connection == connection }
                .forEach { it.job?.cancel() }
        }
        tourBox.resetPressedControls()
    }

    private fun synchronizeConfig() {
        val updated = store.config.value
        if (snapshot === updated) return
        if (snapshot != null) stopActions()
        snapshot = updated
        router.updateProfile(updated.activeProfile)
        refreshUsbButtons()
        configureLink(updated)
        refreshStylus()
        refreshPlanBar()
    }

    private fun configureLink(config: MappingConfig) {
        overlayDevices = config.activeProfile.rules.filter { it.enabled && it.packageName == POCKREF_PACKAGE }
            .mapTo(mutableSetOf()) { it.deviceId }
        val enabled = service != null && !config.paused && overlayDevices.isNotEmpty()
        pockRef.configure(if (enabled) config.pockRefLink else PockRefLinkSettings())
    }

    private fun stopActions() {
        mouseDrag.cancelAll()
        gyroMouseDrag.cancelAll()
        stopGyroMouseDragHolds()
        stopGyroHolds()
        motionDials.keys.toList().forEach(::stopMotionDial)
        pockRef.routing.reset()
        pockRef.updateHighlight()
        closeMenu()
        stylus.observe(null)
        router.disarm()
        gestureOutput.clear()
        activeGestures.values.forEach { it.holdJob?.cancel() }
        activeGestures.clear()
        pendingTaps.values.forEach { it.job?.cancel() }
        pendingTaps.clear()
        running.values.toList().forEach { it.job?.cancel() }
        service?.replayer?.cancel()
        refreshPlanBar()
    }

    private fun loseTourBox(id: String) {
        if (tourBoxBattery?.first == id) {
            tourBoxBattery = null
            publishDeviceBatteries()
        }
        val connection = tourBoxConnection(id)
        loseConnection(connection)
    }

    private fun loseConnection(connection: String) {
        learnRequest?.chord?.disconnect(connection)
        mouseDrag.onConnectionLost(connection)
        gyroMouseDrag.onConnectionLost(connection)
        gyroMouseHolds.filterValues { it.input.connection == connection }.keys.toList()
            .forEach(::stopGyroMouseDrag)
        (stickPresses.keys + foregroundSticks.keys).filter { HidDevices.connection(it.runtimeId) == connection }
            .forEach(::cancelStick)
        motionDials.filterValues { it.control.connection == connection }.keys.forEach(::stopMotionDial)
        gyroHolds.filterValues { it.press.connection == connection }.keys.toList()
            .forEach { endGyro(it, confirmWheel = false) }
        protocolPresses.keys.removeAll { it.connection == connection }
        heldHid.keys.removeAll { it.connection == connection }
        gyroPresses.removeAll { it.connection == connection }
        gyroSelectionPresses.removeAll { it.connection == connection }
        joystickPresses.keys.removeAll { it.connection == connection }
        if (inspectedKeys.entries.removeAll { it.key.connection == connection && it.value.first == hidSignal.value?.deviceId }) {
            hidSignal.value = null
        }
        inspectedKeys.keys.removeAll { it.connection == connection }
        closeMenu()
        stylus.observe(null)
        microFilter.disconnect(connection)
        router.removeConnection(connection)
        pockRef.routing.disconnect(connection)
        pockRef.updateHighlight()
        gestureOutput.disconnect(connection)
        activeGestures.entries.removeAll { (input, press) ->
            if (input.connection != connection) return@removeAll false
            press.holdJob?.cancel()
            true
        }
        pendingTaps.entries.removeAll { (key, pending) ->
            if (key.input.connection != connection) return@removeAll false
            pending.job?.cancel()
            true
        }
        running.values.toList().filter { it.control.connection == connection }.forEach { it.job?.cancel() }
        refreshPlanBar()
    }

    private fun refreshPlanBar() {
        val endpoint = service
        val target = focus.value
        val config = store.config.value
        val profile = config.activeProfile
        val settings = target?.packageName
            ?.takeUnless { it == ownPackage }
            ?.let { packageName ->
                profile.visiblePlanBarFor(packageName) { connectedPlanBarDevice(it) != null }
            }
        val visible = endpoint != null && target != null && !target.touchBounds.isEmpty && settings != null &&
            !config.paused && menuId == null && menuRequest == null &&
            endpoint.recorder.isActive == false && endpoint.replayer.isBusy == false
        if (!visible) {
            planBarWindow?.remove()
            planBarWindow = null
            return
        }

        val group = profile.plansFor(settings.deviceId, settings.packageName)
        if (planBarWindow?.matches(settings, profile.id) == false) {
            planBarWindow?.remove()
            planBarWindow = null
        }
        val bar = planBarWindow ?: PlanBarOverlay(
            endpoint,
            store.config,
            profile.id,
            onSelect = { planId -> selectPlanFromBar(settings.deviceId, planId) },
            onPosition = { position -> updatePlanBarPosition(settings.deviceId, position) },
        ).also { planBarWindow = it }
        try {
            bar.render(target, settings, group)
        } catch (_: RuntimeException) {
            bar.remove()
            planBarWindow = null
        }
    }

    private fun connectedPlanBarDevice(settings: PlanBarSettings): DeviceIdentity? {
        hid.entries.value.firstOrNull {
            it.identity.id == settings.deviceId && hid.permitted(it)
        }?.let { return it.identity }
        return tourBox.status.value.device?.takeIf { device ->
            tourBox.status.value.connected && device.id == settings.deviceId
        }
    }

    private fun selectPlanFromBar(deviceId: String, planId: String) {
        val target = focus.value ?: return
        val config = store.config.value
        val profile = config.activeProfile
        val settings = profile.planBarFor(deviceId, target.packageName)?.takeIf { it.enabled } ?: return
        val device = connectedPlanBarDevice(settings) ?: return
        val group = profile.plansFor(device.id, target.packageName)
        if (group.plans.size < 2 || group.plans.none { it.id == planId } || group.activeId == planId) return

        stopActions()
        runCatching {
            store.update { current ->
                val currentProfile = current.activeProfile
                currentProfile.planBarFor(deviceId, target.packageName)
                    ?.takeIf { it.enabled && it.deviceId == device.id }
                    ?: return@update current
                val currentGroup = currentProfile.plansFor(device.id, target.packageName)
                if (currentGroup.plans.none { it.id == planId }) return@update current
                val updatedProfile = currentProfile.selectPlan(currentGroup, planId)
                current.copy(
                    profiles = current.profiles.map { candidate ->
                        if (candidate.id == currentProfile.id) updatedProfile else candidate
                    },
                )
            }
        }.onSuccess {
            planBarWindow?.feedback()
        }.onFailure {
            synchronizeConfig()
        }
        synchronizeConfig()
        refreshPlanBar()
    }

    private fun updatePlanBarPosition(deviceId: String, position: PlanBarPosition) {
        updatePlanBarSettings(deviceId) { settings ->
            val target = focus.value ?: return@updatePlanBarSettings settings
            if (target.layout == TouchLayout.PORTRAIT || target.layout == TouchLayout.SPLIT_PORTRAIT) {
                settings.copy(portrait = position)
            } else {
                settings.copy(landscape = position)
            }
        }
    }

    private fun updatePlanBarSettings(deviceId: String, transform: (PlanBarSettings) -> PlanBarSettings) {
        val target = focus.value ?: return
        val current = store.config.value.activeProfile.planBarFor(deviceId, target.packageName) ?: return
        val updated = transform(current)
        if (updated == current) return
        runCatching {
            store.update { config ->
                val profile = config.activeProfile
                val existing = profile.planBars.firstOrNull {
                    it.packageName == target.packageName && it.deviceId == current.deviceId
                } ?: return@update config
                val nextProfile = profile.copy(
                    planBars = profile.planBars.map {
                        if (it === existing) updated else it
                    },
                )
                config.copy(
                    profiles = config.profiles.map {
                        if (it.id == profile.id) nextProfile else it
                    },
                )
            }
        }.onFailure { synchronizeConfig() }
        synchronizeConfig()
        refreshPlanBar()
    }

    private fun updateDiagnostic(id: Long?, result: String) {
        if (id != null && diagnosticSequence == id) mutableDiagnostic.value = mutableDiagnostic.value?.copy(result = result)
    }

    private fun controlLabel(control: InputControl): String = when (control) {
        is InputControl.Key -> control.keyCode.hidLabel() ?: gamepadScanCode(control.keyCode)?.let { "手柄扫描码 $it" }
            ?: KeyEvent.keyCodeToString(control.keyCode).removePrefix("KEYCODE_")
        is InputControl.TourBox -> "${if (control.rotary) "旋钮" else "按钮"} ${control.code}"
    }

    private fun deviceForInput(input: RuleRouter.Input): DeviceIdentity? {
        if (input.connection.startsWith("tourbox:")) {
            val id = input.connection.removePrefix("tourbox:")
            return tourBox.status.value.device?.takeIf { it.id == id }
                ?: store.config.value.activeProfile.devices.firstOrNull { it.id == id }
        }
        val entry = hid.entries.value.firstOrNull {
            input.connection == HidDevices.connection(it.runtimeId) ||
                input.connection == usbConnection(it) || input.connection == "micro:${it.runtimeId}"
        }
        if (entry != null) return entry.identity
        val ids = input.connection.substringAfter(':', "")
        return store.config.value.activeProfile.devices.firstOrNull { it.id == ids }
    }

    private fun TriggerGesture.usageLabel() = when (this) {
        TriggerGesture.PRESS -> "单击"
        TriggerGesture.DOUBLE -> "双击"
        TriggerGesture.LONG_PRESS -> "长按"
    }

    private fun Boolean.label() = if (this) "已提交键盘事件" else "键盘输出失败或目标焦点改变"
    private fun TouchReplayer.Result.label(): String = when (this) {
        TouchReplayer.Result.Completed -> "已回放触屏动作"
        TouchReplayer.Result.Cancelled -> "触屏动作已停止"
        is TouchReplayer.Result.Failed -> when (reason) {
            TouchReplayer.Failure.BUSY -> "触屏动作正在执行"
            TouchReplayer.Failure.WRONG_LAYOUT, TouchReplayer.Failure.GEOMETRY_MISMATCH -> "请为当前窗口布局重录"
            TouchReplayer.Failure.WRONG_TARGET, TouchReplayer.Failure.TARGET_CHANGED -> "目标窗口已变化"
            TouchReplayer.Failure.ACCESSIBILITY_UNAVAILABLE -> "无障碍服务不可用"
            TouchReplayer.Failure.DISABLED -> "触屏录制已停用"
            TouchReplayer.Failure.INVALID_STEPS -> "触屏录制包含无效步骤"
            TouchReplayer.Failure.DISPATCH_REJECTED, TouchReplayer.Failure.SYSTEM_CANCELLED,
            TouchReplayer.Failure.CALLBACK_TIMEOUT -> "Android 未能完成触屏动作"
        }
    }

    private fun tourBoxConnection(id: String) = "tourbox:$id"
}

internal fun keyboardRepeatFlags(repeatCount: Int): Int =
    if (repeatCount == 1) KeyEvent.FLAG_LONG_PRESS else 0
