package com.knj.keyweave.ui

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.DeviceBattery
import com.knj.keyweave.model.JoyConBatterySample
import com.knj.keyweave.model.GestureSettings
import com.knj.keyweave.model.HidDiagram
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.isLeftJoyCon
import com.knj.keyweave.model.isMicro
import com.knj.keyweave.model.isRightJoyCon
import com.knj.keyweave.model.joyConLayout
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.Q36MotionSettings
import com.knj.keyweave.model.JoyConRumbleSettings
import com.knj.keyweave.model.MouseDragAnchor
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchVariant
import com.knj.keyweave.model.UsageAggregate
import com.knj.keyweave.model.UsageFilter
import com.knj.keyweave.model.InputUsageAggregate
import com.knj.keyweave.tourbox.TourBoxBleDiagnostics
import com.knj.keyweave.tourbox.TourBoxPress
import kotlinx.coroutines.flow.StateFlow

sealed class DeviceDiagram(val key: String, val title: String) {
    internal class TourBox(val model: TourBoxDiagramModel) : DeviceDiagram("tourbox:$model", model.title)
    sealed class Pad(key: String, title: String) : DeviceDiagram(key, title) {
        internal abstract val keys: List<PadKey>
        internal open val q37ProLayout: Q37ProLayout? get() = null
        // A single Joy-Con keeps its physical slot IDs when switching to the paired view.
        internal val keysBySlot by lazy { keys.associateBy { it.id } }
        internal open fun viewport(showShoulderLabels: Boolean = true) =
            if (showShoulderLabels) legendViewport else microViewport
    }
    data object Micro : Pad("micro", "8BitDo Micro") {
        override val keys get() = microKeys
    }
    data object Q36Pro : Pad("q36Pro", "ShanWan Q36 Pro") {
        override val keys get() = q36ProKeys
    }
    data object Q37Pro : Pad("q37Pro", "ShanWan Q37 Pro") {
        override val q37ProLayout get() = Q37ProLayout.STANDARD
        override val keys get() = q37ProKeysFor(q37ProLayout)
    }
    data object Q37ProStickTop : Pad("q37ProStickTop", "ShanWan Q37 Pro（左摇杆上置）") {
        override val q37ProLayout get() = Q37ProLayout.LEFT_STICK_TOP
        override val keys get() = q37ProKeysFor(q37ProLayout)
    }
    data object W911 : Pad("w911", "W911") {
        override val keys get() = w911Keys
        override fun viewport(showShoulderLabels: Boolean) = w911Viewport
    }
    internal class JoyCon private constructor(
        key: String, layout: HidDiagram, val secondGeneration: Boolean = false,
    ) : Pad(key, layout.label) {
        val hasLeft = !layout.isRightJoyCon
        val hasRight = !layout.isLeftJoyCon
        private val bounds = joyConViewport(hasLeft && hasRight, secondGeneration)
        override val keys by lazy { joyConKeys() }
        override fun viewport(showShoulderLabels: Boolean) = bounds

        companion object {
            val Left = JoyCon("joyConLeft", HidDiagram.JOY_CON_LEFT)
            val Right = JoyCon("joyConRight", HidDiagram.JOY_CON_RIGHT)
            val Pair = JoyCon("joyConPair", HidDiagram.JOY_CON_PAIR)
            val Left2 = JoyCon("joyConLeft2", HidDiagram.JOY_CON_2_LEFT, secondGeneration = true)
            val Right2 = JoyCon("joyConRight2", HidDiagram.JOY_CON_2_RIGHT, secondGeneration = true)
            val Pair2 = JoyCon("joyConPair2", HidDiagram.JOY_CON_2_PAIR, secondGeneration = true)
        }
    }
    class Custom(val template: CustomDeviceTemplate) : DeviceDiagram("custom:${template.id}", template.name)
}

private val q36ProName = Regex("""(?i)(?<![a-z0-9])q36[\s_-]*p(?:ro)?(?:xkv|xsp)?(?![a-z0-9])""")
private val q37ProName = Regex("""(?i)(?<![a-z0-9])q37[\s_-]*p(?:ro)?(?:xkv|xsp)?(?![a-z0-9])""")
private val w911Name = Regex("""(?i)(?<![a-z0-9])w[\s_-]*911(?![0-9])""")

internal val DeviceIdentity.padDiagram: DeviceDiagram.Pad?
    get() = when {
        isMicro -> DeviceDiagram.Micro
        transport == Transport.HID && q36ProName.containsMatchIn(name) -> DeviceDiagram.Q36Pro
        transport == Transport.HID && q37ProName.containsMatchIn(name) -> DeviceDiagram.Q37Pro
        transport == Transport.HID && w911Name.containsMatchIn(name) -> DeviceDiagram.W911
        else -> joyConLayout()?.asPadDiagram()
    }

internal fun MappingConfig.padDiagram(device: DeviceIdentity): DeviceDiagram.Pad? {
    if (device.transport != Transport.HID || customDevices.any { device.id in it.boundDeviceIds }) return null
    return hidDiagrams[device.id]?.asPadDiagram() ?: device.padDiagram
}

private fun HidDiagram.asPadDiagram(): DeviceDiagram.Pad = when (this) {
    HidDiagram.Q36_PRO -> DeviceDiagram.Q36Pro
    HidDiagram.Q37_PRO -> DeviceDiagram.Q37Pro
    HidDiagram.Q37_PRO_STICK_TOP -> DeviceDiagram.Q37ProStickTop
    HidDiagram.JOY_CON_LEFT -> DeviceDiagram.JoyCon.Left
    HidDiagram.JOY_CON_RIGHT -> DeviceDiagram.JoyCon.Right
    HidDiagram.JOY_CON_PAIR -> DeviceDiagram.JoyCon.Pair
    HidDiagram.JOY_CON_2_LEFT -> DeviceDiagram.JoyCon.Left2
    HidDiagram.JOY_CON_2_RIGHT -> DeviceDiagram.JoyCon.Right2
    HidDiagram.JOY_CON_2_PAIR -> DeviceDiagram.JoyCon.Pair2
    HidDiagram.W911 -> DeviceDiagram.W911
}

interface UiHost {
    val updates: com.knj.keyweave.update.AppUpdateController
    val state: StateFlow<UiState>

    /** Apply to the latest stored config, validate, persist, then publish atomically. */
    suspend fun updateConfig(transform: (MappingConfig) -> MappingConfig)
    fun toggleDeviceDiagram(diagram: DeviceDiagram)
    fun toggleDeviceDiagram(diagram: DeviceDiagram, device: DeviceIdentity?) = toggleDeviceDiagram(diagram)

    /** Return the next physical press or dial direction. Cancel listening if the caller cancels. */
    suspend fun learnInput(deviceId: String? = null): UiLearnedInput
    /** Wait for two overlapping key presses from one HID connection. */
    suspend fun learnHidChord(deviceId: String?, onPrefix: (UiLearnedInput?) -> Unit): UiLearnedInput
    suspend fun learnSignal(deviceId: String): InputControl.Key
    fun reconnectUsb(deviceId: String)
    fun observeHid(device: DeviceIdentity, source: String, update: (String) -> Unit): java.io.Closeable
    fun refreshDeviceBatteries() = Unit
    suspend fun readJoyConBatterySample(device: DeviceIdentity): JoyConBatterySample? = null
    suspend fun readQ36Motion(device: DeviceIdentity, progress: (String) -> Unit = {}): Q36MotionSettings =
        error("当前宿主不支持 Q36 厂商体感配置")
    suspend fun writeQ36Motion(
        device: DeviceIdentity,
        settings: Q36MotionSettings,
        progress: (String) -> Unit = {},
    ): Q36MotionSettings =
        error("当前宿主不支持 Q36 厂商体感配置")
    fun testJoyConRumble(device: DeviceIdentity, settings: JoyConRumbleSettings, repeat: Boolean) = Unit
    fun cancelJoyConRumbleTest(device: DeviceIdentity) = Unit
    suspend fun probeInput(): UiLearnedInput
    suspend fun listApps(): List<UiApp>
    suspend fun deviceAction(action: UiDeviceAction, candidate: String? = null)
    suspend fun openAccess(kind: UiAccess)

    /** Launch recording in the target app and return its saved layout. Null means cancelled. */
    suspend fun recordTouch(packageName: String, layout: TouchLayout): TouchVariant?
    suspend fun testTouch(variant: TouchVariant)
    suspend fun pickMouseDragAnchor(packageName: String, layout: TouchLayout): MouseDragAnchor?
    suspend fun pickImport(): UiImportPreview?
    suspend fun applyImport(preview: UiImportPreview, asGlobal: Boolean)
    suspend fun exportConfig()
    suspend fun clearUsageStats()
    suspend fun exportUsageStats()
    suspend fun queryUsageStats(filter: UsageFilter): List<UsageAggregate>
    suspend fun queryInputUsageStats(filter: UsageFilter): List<InputUsageAggregate>
}

data class UiHidSignal(
    val deviceId: String,
    val key: InputControl.Key,
    val down: Boolean,
    val repeat: Boolean,
    val heldScans: Set<Int> = emptySet(),
    val sequence: Long = 0L,
    val steps: Int = 0,
    val heldKeys: Set<InputControl.Key> = if (down) setOf(key) else emptySet(),
)

data class UiState(
    val config: MappingConfig,
    val devices: List<UiDevice> = emptyList(),
    val accessibility: AccessibilityStatus = AccessibilityStatus.CHECKING,
    val backgroundRestricted: Boolean = false,
    val keyboardReady: Boolean = false,
    val tourBoxStatus: String = "未连接",
    val tourBoxConnected: Boolean = false,
    val tourBoxConnecting: Boolean = false,
    val bleDiagnostics: TourBoxBleDiagnostics? = null,
    val pressedTourBoxControls: Set<InputControl.TourBox> = emptySet(),
    val latestTourBoxPress: TourBoxPress? = null,
    val hapticWriteFailed: Boolean = false,
    val usbCandidates: List<String> = emptyList(),
    val foregroundPackage: String? = null,
    val diagnostic: UiDiagnostic? = null,
    val coexistenceWarning: String? = null,
    val bleCandidates: List<String> = emptyList(),
    val keyboardStatus: String? = null,
    val loadError: String? = null,
    val hidReaderStatus: Map<String, String> = emptyMap(),
    val gyroStatus: Map<String, String> = emptyMap(),
    val usbButtonStatus: Map<String, String> = emptyMap(),
    val hidSignal: UiHidSignal? = null,
    val recentHidPress: UiHidSignal? = null,
    val visibleDiagramKey: String? = null,
    val visibleDiagramDeviceId: String? = null,
    val devicesLoaded: Boolean = false,
    val joyConRumbleStatus: Map<String, UiJoyConRumbleStatus> = emptyMap(),
    val joyConSleepStatus: Map<String, String> = emptyMap(),
    val deviceBatteries: Map<String, DeviceBattery?> = emptyMap(),
) {
    val accessibilityReady get() = accessibility == AccessibilityStatus.CONNECTED
}

data class UiJoyConRumbleStatus(
    val available: Boolean = false,
    val message: String? = null,
)

enum class AccessibilityStatus(val label: String, val action: String, val waiting: Boolean = false) {
    CHECKING("正在检查", "检查中", true),
    OFF("待授权", "开启无障碍"),
    CONNECTING("等待系统连接", "连接中", true),
    DISCONNECTED("已开启，未连接", "检查无障碍"),
    UNKNOWN("无法确认开关状态", "检查无障碍"),
    CONNECTED("已连接", "可用");

    companion object {
        fun resolve(connected: Boolean, enabled: Boolean?, timedOut: Boolean = false): AccessibilityStatus = when {
            connected -> CONNECTED
            enabled == null -> UNKNOWN
            !enabled -> OFF
            timedOut -> DISCONNECTED
            else -> CONNECTING
        }
    }
}

data class UiDevice(
    val identity: DeviceIdentity,
    val connected: Boolean = true,
    val needsConfirmation: Boolean = false,
    val runtimeId: Int? = null,
)

data class UiLearnedInput(
    val device: DeviceIdentity,
    val control: InputControl,
    val prefix: InputControl.Key? = null,
)
data class UiApp(val packageName: String, val label: String)

data class UiDiagnostic(
    val input: String? = null,
    val matchedRule: String? = null,
    val result: String? = null,
    val targetPackage: String? = null,
    val ruleId: String? = null,
)

data class UiImportPreview(
    val config: MappingConfig,
    val globalConfig: MappingConfig? = null,
    val source: String = "配置文件",
    val restoreBackup: Boolean = false,
    val gestureSettings: GestureSettings? = null,
    val notices: List<String> = emptyList(),
)

enum class UiDeviceAction {
    CONNECT_USB, CONNECT_BLE, CONNECT_JOYCON2, CONFIRM_USB, CONFIRM_BLE, CANCEL_CONNECTION, DISCONNECT,
}
enum class UiAccess { ACCESSIBILITY, SHIZUKU, BATTERY }
