package com.knj.keyweave.model

import com.knj.keyweave.runtime.gamepadScanCode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Input-only namespaces, disjoint from Android, TourBox and legacy unknown gamepad keys.
private const val SCAN_BASE = 0x3000
private const val SLOT_BASE = 0x4000
private const val MAX_SCAN = 0x2ff
private const val MAX_SLOT = 176

fun Int.hidScan(): Int? = (this - SCAN_BASE).takeIf { it in 1..MAX_SCAN }
fun Int.hidSlot(): Int? = (this - SLOT_BASE).takeIf { it in 1..MAX_SLOT }
internal fun isGyroButtonKeyCode(keyCode: Int): Boolean =
    keyCode == 0 || keyCode in 1..1024 || keyCode.hidScan() != null || keyCode.hidSlot()?.let { it <= 128 } == true ||
        gamepadScanCode(keyCode) != null
// Stable input IDs for Linux REL_HWHEEL, REL_DIAL and REL_WHEEL, two directions per axis.
private const val AXIS_BASE = 0x5000
internal fun Int.hidAxis(): Int? = if (this in AXIS_BASE..AXIS_BASE + 5) (this - AXIS_BASE) / 2 + 6 else null
internal fun axisKey(axis: Int, positive: Boolean): InputControl.Key {
    require(axis in 6..8)
    return InputControl.Key(AXIS_BASE + (axis - 6) * 2 + if (positive) 1 else 0)
}

internal val InputControl.isRotation: Boolean get() = when (this) {
    is InputControl.TourBox -> rotary
    is InputControl.Key -> keyCode.hidAxis() != null
}

private fun Int.axisLabel(): String? {
    val positive = this and 1 == 1
    return when (hidAxis()) {
        6 -> if (positive) "横向滚轮向右" else "横向滚轮向左"
        7 -> if (positive) "拨盘正转" else "拨盘反转"
        8 -> if (positive) "滚轮向上" else "滚轮向下"
        else -> null
    }
}

fun Int.hidLabel(): String? = axisLabel() ?: hidStickSlot()?.let(::stickLabel)
    ?: hidScan()?.let { "扫描码 $it" } ?: hidSlot()?.let(::slotLabel)

internal fun slotKey(slot: Int) = InputControl.Key(SLOT_BASE + slot)

private fun slotLabel(slot: Int): String {
    if (slot <= 128) return "K$slot"
    val offset = slot - 129
    val action = when (offset % 3) {
        0 -> "按压"
        1 -> "顺时针"
        else -> "逆时针"
    }
    return "R${offset / 3 + 1} $action"
}

@Serializable
enum class HidMode { AUTO, KEY_CODE, SCAN_CODE, USB_BUTTONS }

@Serializable
enum class JoyConRumbleIntensity { LIGHT, MEDIUM, STRONG }

@Serializable
enum class JoyConRumbleMode { CRISP, CUSTOM }

internal data class JoyConRumblePulse(
    val durationMs: Int,
    val systemAmplitude: Int,
    val lowAmplitudeCode: Int,
    val highAmplitudeCode: Int,
)

@Serializable
data class JoyConRumbleSettings(
    val enabled: Boolean = true,
    val intensity: JoyConRumbleIntensity = JoyConRumbleIntensity.MEDIUM,
    val durationMs: Int = 30,
    val mode: JoyConRumbleMode = JoyConRumbleMode.CRISP,
) {
    fun validate() {
        require(durationMs in MIN_DURATION_MS..MAX_DURATION_MS) { "Joy-Con 震动时长必须在 $MIN_DURATION_MS–$MAX_DURATION_MS ms 之间" }
    }

    private fun durationForRepeat(intervalMs: Long): Int =
        minOf(durationMs.toLong(), (intervalMs - REPEAT_GAP_MS).coerceAtLeast(MIN_DURATION_MS.toLong())).toInt()

    internal fun pulse(first: Boolean, intervalMs: Long? = null): JoyConRumblePulse {
        if (mode == JoyConRumbleMode.CUSTOM) {
            val duration = intervalMs?.let(::durationForRepeat) ?: durationMs
            return when (intensity) {
                JoyConRumbleIntensity.LIGHT -> JoyConRumblePulse(duration, 70, 32, 32)
                JoyConRumbleIntensity.MEDIUM -> JoyConRumblePulse(duration, 150, 64, 64)
                JoyConRumbleIntensity.STRONG -> JoyConRumblePulse(duration, 255, 100, 100)
            }
        }
        // HID codes are the nearest entries in the Joy-Con amplitude table.
        // Both frequency bands step down to 70% of the first pulse before quantization.
        return when (intensity) {
            JoyConRumbleIntensity.LIGHT -> if (first) JoyConRumblePulse(16, 59, 32, 16)
                else JoyConRumblePulse(15, 41, 23, 13)
            JoyConRumbleIntensity.MEDIUM -> if (first) JoyConRumblePulse(18, 84, 49, 25)
                else JoyConRumblePulse(15, 59, 32, 16)
            JoyConRumbleIntensity.STRONG -> if (first) JoyConRumblePulse(20, 117, 64, 32)
                else JoyConRumblePulse(16, 82, 48, 23)
        }
    }

    companion object {
        const val MIN_DURATION_MS = 15
        const val MAX_DURATION_MS = 80
        internal const val MAX_AMPLITUDE_CODE = 100
        internal const val MIN_PULSE_GAP_MS = 8L
        internal const val MAX_PULSE_AGE_MS = 32L
        private const val REPEAT_GAP_MS = 20L
    }
}

@Serializable
data class PhysicalControl(val slot: Int, val signal: InputControl.Key) {
    fun label() = slotLabel(slot)
    fun key() = slotKey(slot)
}

@Serializable
data class JoyConSleepSettings(
    val enabled: Boolean = false,
    val idleMinutes: Int = 10,
) {
    internal fun validate() {
        require(idleMinutes in durations) { "无效的 Joy-Con 自动休眠时间" }
    }

    companion object {
        internal val durations = listOf(5, 10, 15, 30)
    }
}

@Serializable
data class HidSettings(
    val mode: HidMode = HidMode.AUTO,
    val bindings: List<PhysicalControl> = emptyList(),
    val gyro: GyroSettings = GyroSettings(),
    /** Configuration stored in the Q36 Pro firmware, independent of KeyWeave's runtime gyro mapping. */
    val q36Motion: Q36MotionSettings = Q36MotionSettings(),
    val q36InputEnabled: Boolean = true,
    val joyConRumble: JoyConRumbleSettings = JoyConRumbleSettings(),
    val joyConSleep: JoyConSleepSettings = JoyConSleepSettings(),
) {
    fun validate() {
        gyro.validate()
        joyConRumble.validate()
        joyConSleep.validate()
        q36Motion.validate()
        require(bindings.size <= MAX_SLOT && bindings.distinctBy { it.slot }.size == bindings.size) { "实体键位重复" }
        val scans = mutableSetOf<Int>()
        val codes = mutableSetOf<Int>()
        val withoutScan = mutableSetOf<Int>()
        for ((slot, signal) in bindings) {
            require(slot in 1..MAX_SLOT && signal.scanCode in 0..MAX_SCAN &&
                ((signal.keyCode.hidAxis() != null || signal.keyCode.hidStickSlot() != null) && signal.scanCode == 0 ||
                    signal.keyCode in 1..1024 || signal.keyCode == 0 && signal.scanCode > 0 ||
                    gamepadScanCode(signal.keyCode)?.let { it == signal.scanCode } == true)) { "无效的按键信号" }
            val unique = if (signal.scanCode == 0) {
                withoutScan.add(signal.keyCode) && signal.keyCode !in codes
            } else {
                scans.add(signal.scanCode) && signal.keyCode !in withoutScan
            }
            require(unique) { "${slotLabel(slot)} 的信号与其他键位重复，请调整板载输出后重试。" }
            codes.add(signal.keyCode)
        }
    }

    fun resolve(signal: InputControl.Key): InputControl.Key? {
        if (mode == HidMode.USB_BUTTONS) return null
        val scan = signal.scanCode.takeIf { it in 1..MAX_SCAN }
        if (mode == HidMode.AUTO) {
            val binding = bindings.firstOrNull {
                if (it.signal.scanCode > 0) it.signal.scanCode == scan else it.signal.keyCode == signal.keyCode
            }
            if (binding != null) return binding.key()
        }
        if (mode == HidMode.SCAN_CODE || mode == HidMode.AUTO && signal.keyCode == 0) {
            if (scan != null) return InputControl.Key(SCAN_BASE + scan, scan)
        }
        return signal.takeIf { it.keyCode != 0 }
    }
}

/** Returns true only for the Q36 Pro keyboard/K mode exposed by Android. */
internal fun DeviceIdentity.isQ36ProKMode(): Boolean {
    if (transport != Transport.HID) return false
    val normalized = name.lowercase()
    if (!normalized.contains("q36")) return false
    if (normalized.contains("xbox") || normalized.contains("switch") || normalized.contains("joycon")) return false
    if (normalized.contains("mouse") || normalized.contains("touchpad") || normalized.contains("pointer")) {
        return false
    }
    // ShanWan is the vendor name, not a mode identifier. A plain
    // "ShanWan Q36 Pro" is also used by X/V input profiles, so treating it as
    // K mode silently routes those profiles to the keyboard/mouse fallback.
    return normalized.contains("keyboard") || normalized.contains("key mouse") || normalized.contains("km ")
}

/** Xbox-compatible IDs alone cannot identify a Q36 controller. */
internal fun DeviceIdentity.isQ36ProXMode(): Boolean {
    if (transport != Transport.HID) return false
    val normalized = name.lowercase()
    return normalized.contains("q36") &&
        (normalized.contains("xinput") || normalized.contains("xbox") || normalized.contains("controller"))
}

private val q37ProName = Regex("""(?i)(?<![a-z0-9])q37[\s_-]*p(?:ro)?(?:xkv|xsp)?(?![a-z0-9])""")

internal val DeviceIdentity.isQ37Pro: Boolean
    get() = transport == Transport.HID && q37ProName.containsMatchIn(name)

/**
 * The six byte motion configuration returned by the Q36 Pro K mode firmware.
 *
 * The first five bytes are used by the current Gamepad Space protocol. Any
 * remaining bytes are retained so a read/edit/write cycle does not discard
 * fields added by a newer firmware.
 */
@Serializable
data class Q36MotionSettings(
    val rawPayload: List<Int> = emptyList(),
    val manufacturerName: String = "",
    val firmwareRevision: String = "",
) {
    val configured: Boolean get() = rawPayload.size >= 5
    val deadZone: Int get() = byteAt(0)
    val flags: Int get() = byteAt(1)
    val mappingTarget: Int get() = byteAt(2)
    val sensitivity: Int get() = byteAt(3)
    val ratio: Int get() = byteAt(4)

    val leftJoystick: Boolean get() = flags and 0x01 != 0
    val rightJoystick: Boolean get() = flags and 0x02 != 0
    val gyroscopeMapping: Boolean get() = flags and 0x04 != 0
    val openWay: Int get() = if (flags and 0x08 != 0) 1 else 0
    val gyroDirection: Int get() = if (flags and 0x10 != 0) 1 else 0
    val sensorAxis: Int get() = if (flags and 0x20 != 0) 1 else 0
    val horizontalFlip: Boolean get() = flags and 0x40 != 0
    val verticalFlip: Boolean get() = flags and 0x80 != 0
    val mapsMotionToStick: Boolean get() = leftJoystick || rightJoystick

    fun validate() {
        require(rawPayload.all { it in 0..255 }) { "Q36 体感配置包含无效字节" }
        require(rawPayload.isEmpty() || rawPayload.size >= 5) { "Q36 体感配置长度不足" }
        require(manufacturerName.length <= 128 && firmwareRevision.length <= 128) { "Q36 设备信息长度超限" }
    }

    fun payload(): ByteArray {
        require(configured) { "尚未读取 Q36 体感配置" }
        return rawPayload.map(Int::toByte).toByteArray()
    }

    fun withDeadZone(value: Int) = withByte(0, value)
    fun withFlags(value: Int) = withByte(1, value)
    fun withSensitivity(value: Int) = withByte(3, value)
    fun withRatio(value: Int) = withByte(4, value)

    private fun byteAt(index: Int) = rawPayload.getOrNull(index) ?: 0

    private fun withByte(index: Int, value: Int): Q36MotionSettings {
        require(value in 0..255) { "Q36 体感配置值无效" }
        val values = (rawPayload + List((index + 1 - rawPayload.size).coerceAtLeast(0)) { 0 }).toMutableList()
        values[index] = value
        return copy(rawPayload = values)
    }

    companion object {
        fun fromPayload(payload: ByteArray): Q36MotionSettings = Q36MotionSettings(
            rawPayload = payload.map { it.toInt() and 0xff },
        ).also { it.validate() }
    }
}

@Serializable
data class GyroSettings(
    val enabled: Boolean = false,
    val wheelButtonCode: Int = 0,
    val wheelSelectionButtonCode: Int = 0,
    // Retained under the old JSON name so backups made by earlier versions still load.
    // Canvas motion is no longer exposed or dispatched by KeyWeave.
    @SerialName("canvasButtonCode") val legacyCanvasButtonCode: Int = 0,
    val wheelMenuId: String = "",
    val deadZoneRadiansPerSecond: Float = .12f,
    val sensitivity: Float = 1f,
    /** Screen-relative grip calibration. Each quarter turn is clockwise. */
    val gripCalibration: GyroGripCalibration = GyroGripCalibration(),
    @SerialName("shortcutsByPackage")
    val legacyCanvasShortcutsByPackage: Map<String, GyroCanvasShortcuts> = emptyMap(),
) {
    fun validate() {
        require(isGyroButtonKeyCode(wheelButtonCode)) { "陀螺仪模式按键无效" }
        require(isGyroButtonKeyCode(wheelSelectionButtonCode)) { "工具轮选择按键无效" }
        require(wheelSelectionButtonCode == 0 || wheelSelectionButtonCode != wheelButtonCode) { "工具轮选择键不能与按住键相同" }
        require(deadZoneRadiansPerSecond in .02f..1f && sensitivity in .25f..3f) { "陀螺仪灵敏度设置无效" }
        gripCalibration.validate()
    }
}

@Serializable
data class GyroGripCalibration(
    val calibrated: Boolean = false,
    val rotationQuarterTurns: Int = 0,
    val horizontalFlip: Boolean = false,
    val verticalFlip: Boolean = false,
) {
    fun validate() {
        require(rotationQuarterTurns in 0..3) { "体感握持方向无效" }
    }

    val label: String
        get() = if (!calibrated) "沿用设备图" else when (rotationQuarterTurns) {
            1 -> "顺时针竖直"
            2 -> "倒置"
            3 -> "逆时针竖直"
            else -> "横向"
        }
}

internal fun GyroGripCalibration.withDeviceDefault(device: DeviceIdentity): GyroGripCalibration =
    if (calibrated || device.joyConLayout() == null) this
    // Upright Joy-Con tilt maps (roll, pitch) to (pitch, -roll) in screen coordinates.
    else copy(calibrated = true, rotationQuarterTurns = 3)

@Serializable
data class GyroCanvasShortcuts(
    val rotateClockwiseKeyCode: Int = 0,
    val rotateCounterClockwiseKeyCode: Int = 0,
    val zoomInKeyCode: Int = 0,
    val zoomOutKeyCode: Int = 0,
)

internal fun DeviceIdentity.resolveCustomSignal(settings: HidSettings, signal: InputControl.Key): InputControl.Key? {
    if (settings.mode == HidMode.USB_BUTTONS) {
        return signal.takeIf { (it.keyCode.hidSlot() ?: 0) in 1..128 }
    }
    return resolveHidKey(settings, signal)
}

fun MappingConfig.withHidSettings(device: DeviceIdentity, settings: HidSettings, migrate: Boolean): MappingConfig {
    require(device.transport == Transport.HID)
    settings.validate()
    customDevices.firstOrNull { device.id in it.boundDeviceIds }?.let {
        ConfigValidation.validateCustomMapping(it, device, settings)
    }
    val updated = copy(hidSettings = hidSettings + (device.id to settings))
    if (!migrate || settings.mode == HidMode.USB_BUTTONS) return updated
    val previous = hidSettings[device.id]?.bindings.orEmpty()
    val micro = device.isMicro && !device.microKeyboard
    fun convert(key: InputControl.Key): InputControl.Key {
        val slot = key.keyCode.hidSlot()
        if (slot != null) {
            if (settings.mode == HidMode.AUTO) return key
            val source = previous.singleOrNull { it.slot == slot }?.signal
                ?: settings.bindings.singleOrNull { it.slot == slot }?.signal
            requireNotNull(source) { "${slotLabel(slot)} 缺少校准信号，请重新录入后再迁移。" }
            if (micro && settings.mode == HidMode.KEY_CODE && source.keyCode == 0) {
                return requireNotNull(microDefaultForScan(source.scanCode)) {
                    "${slotLabel(slot)} 无法转换为目标模式，请重新录入。"
                }
            }
            return requireNotNull(settings.resolve(source)) {
                "${slotLabel(slot)} 无法转换为目标模式，请重新录入。"
            }
        }
        if (micro && device.readMicroKeys(settings) && key.keyCode.hidScan() == null && !key.isRotation) {
            return requireNotNull(settings.migrateMicroKey(key)) { "旧规则的键码对应多个实体键，请单独重新录入。" }
        }
        val scan = key.keyCode.hidScan() ?: key.scanCode
        val signal = if (scan > 0) {
            val calibrated = settings.bindings.singleOrNull { it.signal.scanCode == scan }?.signal
                ?: previous.singleOrNull { it.signal.scanCode == scan }?.signal
            if (key.keyCode.hidScan() != null && settings.mode == HidMode.KEY_CODE) {
                if (micro && (calibrated == null || calibrated.keyCode == 0)) {
                    microDefaultForScan(scan)?.let { return it }
                }
                require(calibrated != null && calibrated.keyCode != 0) {
                    "扫描码 $scan 缺少对应键码，请重新录入后再迁移。"
                }
            }
            calibrated ?: key
        } else {
            val matches = settings.bindings.filter { it.signal.keyCode == key.keyCode }
            require(matches.size <= 1) { "旧规则的键码对应多个实体键，请单独重新录入。" }
            matches.singleOrNull()?.signal ?: key
        }
        return settings.resolve(signal) ?: key
    }
    fun convertRules(rules: List<Rule>) = rules.map { rule ->
        val trigger = rule.trigger
        val key = trigger.control as? InputControl.Key
        if (rule.deviceId != device.id || key == null) rule else rule.copy(
            trigger = trigger.copy(control = convert(key), prefix = trigger.prefix?.let(::convert)),
        )
    }
    val takeover = pockRefLink.takeover.mapValues { (id, control) ->
        if (id == device.id && control is InputControl.Key) convert(control) else control
    }
    return updated.copy(
        pockRefLink = pockRefLink.copy(takeover = takeover),
        profiles = profiles.map { profile ->
            profile.copy(rules = convertRules(profile.rules), scopedPlans = profile.scopedPlans.map { group ->
                group.copy(plans = group.plans.map { it.copy(rules = convertRules(it.rules)) })
            })
        },
    ).also(ConfigValidation::validate)
}

internal fun MappingConfig.calibratePadControl(
    device: DeviceIdentity,
    slot: Int,
    signal: InputControl.Key,
): MappingConfig {
    require(slot in 1..30) { "内置手柄按键位置无效" }
    val current = hidSettings[device.id] ?: HidSettings()
    val otherBindings = current.bindings.filterNot { it.slot == slot }
    val duplicate = otherBindings.firstOrNull { binding ->
        if (binding.signal.scanCode > 0 && signal.scanCode > 0) {
            binding.signal.scanCode == signal.scanCode
        } else {
            binding.signal.keyCode == signal.keyCode
        }
    }
    require(duplicate == null) { "该输入信号已绑定到${duplicate?.label()}，请确认设备按键后重试。" }

    val calibrated = current.copy(
        bindings = (otherBindings + PhysicalControl(slot, signal)).sortedBy { it.slot },
    )
    return withHidSettings(device, calibrated, migrate = true)
}
