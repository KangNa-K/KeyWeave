package com.knj.keyweave.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import com.knj.keyweave.tourbox.TourBoxHapticSetting
import com.knj.keyweave.tourbox.TourBoxWheel
import com.knj.keyweave.runtime.isPhysicalKeyCode

@Serializable
data class MappingConfig(
    val version: Int = 5,
    val paused: Boolean = false,
    val activeProfileId: String = "default",
    val profiles: List<Profile> = listOf(Profile("default", "默认方案")),
    val gestureSettings: GestureSettings = GestureSettings(),
    val tourBoxHaptics: Map<TourBoxWheel, TourBoxHapticSetting> = TourBoxWheel.entries.associateWith { TourBoxHapticSetting() },
    val shortcutOverrides: Map<String, Map<String, List<Int>>> = emptyMap(),
    val showPresetSwitch: Boolean = false,
    val hidSettings: Map<String, HidSettings> = emptyMap(),
    val hidDiagrams: Map<String, HidDiagram> = emptyMap(),
    val customDevices: List<CustomDeviceTemplate> = emptyList(),
    val customDeviceMotion: CustomDeviceMotion = CustomDeviceMotion(),
    val pockRefLink: PockRefLinkSettings = PockRefLinkSettings(enabled = true),
    val feedbackSettings: ActionFeedbackSettings = ActionFeedbackSettings(),
    val appearance: AppearanceSettings = AppearanceSettings(),
) {
    val activeProfile: Profile get() = profiles.first { it.id == activeProfileId }

    fun withHidDiagram(device: DeviceIdentity, diagram: HidDiagram?): MappingConfig {
        require(device.transport == Transport.HID && device.id.isNotBlank()) { "设备图需要有效的 HID 设备" }
        return copy(hidDiagrams = if (diagram == null) hidDiagrams - device.id else hidDiagrams + (device.id to diagram))
    }
}

@Serializable
data class ActionFeedbackSettings(
    val enabled: Boolean = true,
    val showActionName: Boolean = true,
    val showShortcut: Boolean = true,
    val durationMs: Int = 1_200,
    val statisticsEnabled: Boolean = false,
)

@Serializable
enum class HidDiagram(val label: String) {
    Q36_PRO("Q36 Pro"),
    Q37_PRO("Q37 Pro"),
    Q37_PRO_STICK_TOP("Q37 Pro（左摇杆上置）"),
    JOY_CON_LEFT("左 Joy-Con"),
    JOY_CON_RIGHT("右 Joy-Con"),
    JOY_CON_PAIR("左右 Joy-Con"),
    JOY_CON_2_LEFT("左 Joy-Con 2"),
    JOY_CON_2_RIGHT("右 Joy-Con 2"),
    JOY_CON_2_PAIR("左右 Joy-Con 2"),
    W911("W911"),
}

@Serializable
enum class PockRefMode { HOVER, RECENT, MANUAL }

@Serializable
data class PockRefLinkSettings(
    val enabled: Boolean = false,
    val mode: PockRefMode = PockRefMode.HOVER,
    val highlight: Boolean = true,
    val enterMs: Int = 100,
    val exitMs: Int = 200,
    val takeover: Map<String, InputControl> = emptyMap(),
) {
    companion object {
        const val MAX_DELAY_MS = 2000
    }
}

@Serializable
data class Profile(
    val id: String,
    val name: String,
    val devices: List<DeviceIdentity> = emptyList(),
    val rules: List<Rule> = emptyList(),
    val pending: List<PendingRule> = emptyList(),
    val menus: List<ActionMenu> = emptyList(),
    val preferStylus: Boolean = true,
    val scopedPlans: List<ScopedPlans> = emptyList(),
    val planBars: List<PlanBarSettings> = emptyList(),
    val tourBoxMouseDrags: List<TourBoxMouseDragBinding> = emptyList(),
)

@Serializable
data class ActionMenu(
    val id: String,
    val name: String,
    val wheel: Boolean,
    val enabled: Boolean = true,
    val keepOpen: Boolean = false,
    val groups: List<String> = if (wheel) listOf("画笔", "橡皮", "涂抹") else emptyList(),
    val items: List<MenuEntry> = emptyList(),
    val joystickSelection: Boolean = true,
)

@Serializable
data class MenuEntry(
    val id: String,
    val name: String,
    val icon: String = "KEYBOARD_SHORTCUT",
    val action: OutputAction? = null,
    val enabled: Boolean = true,
    val slot: Int? = null,
)

@Serializable
data class DeviceIdentity(
    val id: String,
    val name: String,
    val transport: Transport,
    val vendorId: Int = 0,
    val productId: Int = 0,
)

@Serializable
enum class Transport { HID, TOURBOX_USB, TOURBOX_BLE }

@Serializable
sealed interface InputControl {
    @Serializable @SerialName("key")
    data class Key(val keyCode: Int, val scanCode: Int = 0) : InputControl

    @Serializable @SerialName("tourbox")
    data class TourBox(val code: Int, val rotary: Boolean = false) : InputControl
}

@Serializable
data class Trigger(
    val control: InputControl,
    val prefix: InputControl.Key? = null,
    // Keep the saved JSON shape for rules that have no TourBox prefix.
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val tourBoxPrefix: InputControl.TourBox? = null,
    val gesture: TriggerGesture = TriggerGesture.PRESS,
) {
    val prefixControl: InputControl? get() = prefix ?: tourBoxPrefix

    // A TourBox control is already canonical. Only HID carries a scan code.
    fun normalized(): Trigger = copy(control = control.normalized(), prefix = prefix?.copy(scanCode = 0))
    fun physical(): Trigger = copy(gesture = TriggerGesture.PRESS)
}

@Serializable
enum class TriggerGesture { PRESS, DOUBLE, LONG_PRESS }

@Serializable
data class GestureSettings(
    val doubleClickIntervalMs: Long = 250,
    val longPressThresholdMs: Long = 400,
)

fun InputControl.normalized(): InputControl = when (this) {
    is InputControl.Key -> copy(scanCode = 0)
    is InputControl.TourBox -> this
}

@Serializable
data class Rule(
    val id: String,
    val deviceId: String,
    val trigger: Trigger,
    val packageName: String? = null,
    val action: OutputAction,
    val enabled: Boolean = true,
    val preset: PresetOrigin? = null,
    val sendMode: SendMode = SendMode.STANDARD,
    val extraActions: List<OutputAction> = emptyList(),
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val feedbackLabel: String? = null,
) {
    val actions: List<OutputAction> get() = listOf(action) + extraActions

    fun mapActions(transform: (OutputAction) -> OutputAction): Rule =
        copy(action = transform(action), extraActions = extraActions.map(transform))
}

@Serializable
enum class SendMode(val label: String) {
    STANDARD("标准"),
    RELEASE("抬起发送"),
    AB("AB 模式"),
    ROTATION("轮换模式"),
}

@Serializable
enum class Q36MotionAxis(
    val selectorLabel: String,
    val negativeTiltLabel: String,
    val positiveTiltLabel: String,
) {
    HORIZONTAL("左右", "向左倾斜", "向右倾斜"),
    VERTICAL("上下", "向上倾斜", "向下倾斜"),
}

internal val DeviceIdentity.supportsMotionDial: Boolean
    // A motion dial is driven by the HID device's sensor stream. Device names
    // cannot reliably describe whether a custom controller exposes that stream,
    // so all external HID devices can configure the action and the runtime
    // reports a concrete sensor error when the device has no usable gyro.
    get() = transport == Transport.HID

internal fun DeviceIdentity.supportsQ36MotionDial(trigger: Trigger, sendMode: SendMode): Boolean {
    val key = trigger.control as? InputControl.Key ?: return false
    val prefix = trigger.prefix
    val validPrefix = trigger.tourBoxPrefix == null && (prefix == null ||
        (!prefix.isRotation && isPhysicalKeyCode(prefix.keyCode) && prefix.scanCode >= 0 &&
            prefix.keyCode != key.keyCode))
    return supportsMotionDial && isPhysicalKeyCode(key.keyCode) && key.scanCode >= 0 && !key.isRotation &&
        validPrefix && trigger.gesture == TriggerGesture.PRESS && sendMode == SendMode.STANDARD
}

internal fun DeviceIdentity.supportsGyroMouseDrag(trigger: Trigger, sendMode: SendMode): Boolean {
    val key = trigger.control as? InputControl.Key ?: return false
    val prefix = trigger.prefix
    val validPrefix = trigger.tourBoxPrefix == null && (prefix == null ||
        (!prefix.isRotation && isPhysicalKeyCode(prefix.keyCode) && prefix.scanCode >= 0 &&
            prefix.keyCode != key.keyCode))
    return supportsMotionDial && isPhysicalKeyCode(key.keyCode) && key.scanCode >= 0 && !key.isRotation &&
        validPrefix && trigger.gesture == TriggerGesture.PRESS && sendMode == SendMode.STANDARD
}

@Serializable
data class PresetOrigin(val appId: String, val layoutId: String, val label: String, val version: Int)

@Serializable
data class ShortcutSource(val appId: String, val actionId: String, val version: Int, val name: String)

@Serializable
data class PendingRule(
    val label: String,
    val reason: String,
    val rawJson: String,
    val reRecordScope: ReRecordScope? = null,
)

@Serializable
data class ReRecordScope(val packageName: String?, val deviceId: String, val planId: String? = null)

@Serializable
sealed interface OutputAction {
    @Serializable @SerialName("openMenu")
    data class OpenMenu(
        val menuId: String,
        val gyroWheel: Boolean = false,
        val wheelSelectionButtonCode: Int = 0,
    ) : OutputAction

    @Serializable @SerialName("passthrough")
    data object Passthrough : OutputAction

    @Serializable @SerialName("keys")
    data class KeyStroke(
        val keys: List<Int>,
        val mode: KeyMode = KeyMode.TAP,
        val holdDelayMs: Long = 400,
        val intervalMs: Long = 100,
        val source: ShortcutSource? = null,
    ) : OutputAction

    @Serializable @SerialName("q36MotionDial")
    data class Q36MotionDial(
        val leftKeys: List<Int>,
        val rightKeys: List<Int>,
        val axis: Q36MotionAxis = Q36MotionAxis.HORIZONTAL,
    ) : OutputAction

    @Serializable @SerialName("gyroMouseDrag")
    data class GyroMouseDrag(
        val target: MouseDragTarget = MouseDragTarget.SLIDER_HORIZONTAL,
        val reverseDirection: Boolean = false,
        val speed: Int = 260,
        val anchors: List<MouseDragAnchor> = emptyList(),
    ) : OutputAction

    @Serializable @SerialName("macro")
    data class Macro(val steps: List<MacroStep>) : OutputAction

    @Serializable @SerialName("system")
    data class System(val action: SystemAction) : OutputAction

    @Serializable @SerialName("touch")
    data class Touch(val variants: List<TouchVariant>) : OutputAction

    // Reserve the original gesture while its device-specific recording is missing.
    @Serializable @SerialName("pendingTouch")
    data class PendingTouch(val label: String = "") : OutputAction
}

@Serializable
enum class KeyMode { TAP, HOLD, REPEAT, KEYBOARD }
@Serializable
enum class SystemAction(
    val minimumApi: Int,
    val group: SystemActionGroup,
    val displayName: String,
) {
    BACK(16, SystemActionGroup.NAVIGATION, "返回"),
    HOME(16, SystemActionGroup.NAVIGATION, "主页"),
    RECENTS(16, SystemActionGroup.NAVIGATION, "最近任务"),
    NOTIFICATIONS(16, SystemActionGroup.PANELS, "通知栏"),
    DISMISS_NOTIFICATION_SHADE(31, SystemActionGroup.PANELS, "收起通知栏"),
    QUICK_SETTINGS(17, SystemActionGroup.PANELS, "快捷设置"),
    POWER_DIALOG(21, SystemActionGroup.PANELS, "电源菜单"),
    TOGGLE_SPLIT_SCREEN(24, SystemActionGroup.WINDOWS, "切换分屏"),
    LOCK_SCREEN(28, SystemActionGroup.WINDOWS, "锁屏"),
    TAKE_SCREENSHOT(28, SystemActionGroup.WINDOWS, "截图"),
    ALL_APPS(31, SystemActionGroup.NAVIGATION, "全部应用"),
    HEADSETHOOK(31, SystemActionGroup.MEDIA, "耳机键"),
    DPAD_UP(33, SystemActionGroup.NAVIGATION, "方向键上"),
    DPAD_DOWN(33, SystemActionGroup.NAVIGATION, "方向键下"),
    DPAD_LEFT(33, SystemActionGroup.NAVIGATION, "方向键左"),
    DPAD_RIGHT(33, SystemActionGroup.NAVIGATION, "方向键右"),
    DPAD_CENTER(33, SystemActionGroup.NAVIGATION, "方向键确认"),
    MENU(36, SystemActionGroup.WINDOWS, "菜单"),
    MEDIA_PLAY_PAUSE(36, SystemActionGroup.MEDIA, "播放／暂停");

    fun isAvailableOn(apiLevel: Int): Boolean = apiLevel >= minimumApi

    fun minimumAndroidVersionLabel(): String = when (minimumApi) {
        16 -> "Android 4.1+"
        17 -> "Android 4.2+"
        21 -> "Android 5.0+"
        24 -> "Android 7.0+"
        28 -> "Android 9+"
        31 -> "Android 12+"
        33 -> "Android 13+"
        36 -> "Android 16+"
        else -> "Android API $minimumApi+"
    }
}

enum class SystemActionGroup(val displayName: String) {
    NAVIGATION("导航"),
    PANELS("系统面板"),
    WINDOWS("窗口与设备"),
    MEDIA("媒体"),
}
@Serializable
sealed interface MacroStep {
    @Serializable @SerialName("keys")
    data class Keys(val keys: List<Int>, val source: ShortcutSource? = null) : MacroStep

    @Serializable @SerialName("wait")
    data class Wait(val millis: Long) : MacroStep
}
