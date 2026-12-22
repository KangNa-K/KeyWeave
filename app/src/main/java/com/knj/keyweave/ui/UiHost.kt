package com.knj.keyweave.ui

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.GestureSettings
import com.knj.keyweave.model.HidDiagram
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.isMicro
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.Q36MotionSettings
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchVariant
import com.knj.keyweave.model.UsageAggregate
import com.knj.keyweave.model.UsageFilter
import com.knj.keyweave.tourbox.TourBoxBleDiagnostics
import com.knj.keyweave.tourbox.TourBoxPress
import kotlinx.coroutines.flow.StateFlow

sealed class DeviceDiagram(val key: String, val title: String) {
    internal class TourBox(val model: TourBoxDiagramModel) : DeviceDiagram("tourbox:$model", model.title)
    sealed class Pad(key: String, title: String) : DeviceDiagram(key, title) {
        internal abstract val keys: List<PadKey>
    }
    data object Micro : Pad("micro", "8BitDo Micro") {
        override val keys get() = microKeys
    }
    data object Q36Pro : Pad("q36Pro", "ShanWan Q36 Pro") {
        override val keys get() = q36ProKeys
    }
    data object Q37Pro : Pad("q37Pro", "ShanWan Q37 Pro") {
        override val keys get() = q37ProKeys
    }
    class Custom(val template: CustomDeviceTemplate) : DeviceDiagram("custom:${template.id}", template.name)
}

private val q36ProName = Regex("""(?i)(?<![a-z0-9])q36[\s_-]*p(?:ro)?(?:xkv|xsp)?(?![a-z0-9])""")
private val q37ProName = Regex("""(?i)(?<![a-z0-9])q37[\s_-]*p(?:ro)?(?:xkv|xsp)?(?![a-z0-9])""")

internal val DeviceIdentity.padDiagram: DeviceDiagram.Pad?
    get() = when {
        isMicro -> DeviceDiagram.Micro
        transport == Transport.HID && q36ProName.containsMatchIn(name) -> DeviceDiagram.Q36Pro
        transport == Transport.HID && q37ProName.containsMatchIn(name) -> DeviceDiagram.Q37Pro
        else -> null
    }

internal fun MappingConfig.padDiagram(device: DeviceIdentity): DeviceDiagram.Pad? = when {
    device.transport != Transport.HID || customDevices.any { device.id in it.boundDeviceIds } -> null
    hidDiagrams[device.id] == HidDiagram.Q36_PRO -> DeviceDiagram.Q36Pro
    hidDiagrams[device.id] == HidDiagram.Q37_PRO -> DeviceDiagram.Q37Pro
    else -> device.padDiagram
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
    suspend fun learnSignal(deviceId: String): InputControl.Key
    fun reconnectUsb(deviceId: String)
    fun observeHid(device: DeviceIdentity, source: String, update: (String) -> Unit): java.io.Closeable
    suspend fun readQ36Motion(device: DeviceIdentity, progress: (String) -> Unit = {}): Q36MotionSettings =
        error("当前宿主不支持 Q36 厂商体感配置")
    suspend fun writeQ36Motion(
        device: DeviceIdentity,
        settings: Q36MotionSettings,
        progress: (String) -> Unit = {},
    ): Q36MotionSettings =
        error("当前宿主不支持 Q36 厂商体感配置")
    suspend fun probeInput(): UiLearnedInput
    suspend fun listApps(): List<UiApp>
    suspend fun deviceAction(action: UiDeviceAction, candidate: String? = null)
    suspend fun openAccess(kind: UiAccess)

    /** Launch recording in the target app and return its saved layout. Null means cancelled. */
    suspend fun recordTouch(packageName: String, layout: TouchLayout): TouchVariant?
    suspend fun testTouch(variant: TouchVariant)

    suspend fun pickImport(): UiImportPreview?
    suspend fun applyImport(preview: UiImportPreview, asGlobal: Boolean)
    suspend fun exportConfig()
    suspend fun clearUsageStats()
    suspend fun exportUsageStats()
    suspend fun queryUsageStats(filter: UsageFilter): List<UsageAggregate>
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
    val microStatus: Map<String, String> = emptyMap(),
    val gyroStatus: Map<String, String> = emptyMap(),
    val usbButtonStatus: Map<String, String> = emptyMap(),
    val hidSignal: UiHidSignal? = null,
    val recentHidPress: UiHidSignal? = null,
    val visibleDiagramKey: String? = null,
    val visibleDiagramDeviceId: String? = null,
    val devicesLoaded: Boolean = false,
) {
    val accessibilityReady get() = accessibility == AccessibilityStatus.CONNECTED
}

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
)

data class UiLearnedInput(val device: DeviceIdentity, val control: InputControl)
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

enum class UiDeviceAction { CONNECT_USB, CONNECT_BLE, CONFIRM_USB, CONFIRM_BLE, CANCEL_CONNECTION, DISCONNECT }
enum class UiAccess { ACCESSIBILITY, SHIZUKU, BATTERY }
