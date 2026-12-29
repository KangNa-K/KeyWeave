package com.knj.keyweave.ui

import com.knj.keyweave.model.isRotation

import com.knj.keyweave.model.hidLabel
import android.view.KeyEvent
import androidx.compose.runtime.saveable.Saver
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.ConfigValidation
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.InputUsageAggregate
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MacroStep
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.MouseDragAnchor
import com.knj.keyweave.model.MouseDragTarget
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Q36MotionAxis
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.ShortcutSource
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchVariant
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.model.hidSlot
import com.knj.keyweave.model.isGyroButtonKeyCode
import com.knj.keyweave.model.supportsQ36MotionDial
import com.knj.keyweave.model.supportsGyroMouseDrag
import com.knj.keyweave.runtime.gamepadScanCode
import com.knj.keyweave.runtime.ruleAliases
import com.knj.keyweave.tourbox.TourBoxControl
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val MAX_MACRO_STEPS = 50
internal const val MAX_MACRO_WAIT = 60_000L
internal const val MAX_STEP_WAIT = 5_000L

@Serializable
internal enum class ActionKind(val label: String) {
    KEYS("按键"), MACRO("键盘宏"), SYSTEM("系统动作"), TOUCH("触屏录制"),
    Q36_MOTION_DIAL("体感旋钮"), GYRO_MOUSE_DRAG("体感鼠标"), WHEEL("环形工具轮"), GYRO_WHEEL("体感工具轮"),
    MENU("自定义菜单"), PASS("原键透传")
}

@Serializable
internal sealed interface DraftStep {
    val id: String

    @Serializable
    data class Keys(
        val keys: List<Int>,
        override val id: String = newId(),
        val source: ShortcutSource? = null,
    ) : DraftStep {
        fun editKeys(value: List<Int>) = if (keys == value) this else copy(keys = value, source = null)
    }
    @Serializable
    data class Wait(val millis: String, override val id: String = newId()) : DraftStep
}

/** Snapshot the other direction at selection time, including the absence of a rule. */
@Serializable
internal data class PairedDirection(
    val name: String,
    val deviceId: String,
    val packageName: String?,
    val trigger: Trigger,
    val original: Rule?,
    val stroke: OutputAction.KeyStroke,
)

@Serializable
internal data class DraftOutput(
    val kind: ActionKind = ActionKind.KEYS,
    val keys: List<Int> = emptyList(),
    val keyMode: KeyMode = KeyMode.KEYBOARD,
    val holdDelay: String = "400",
    val repeatInterval: String = "100",
    val macro: List<DraftStep> = emptyList(),
    val system: SystemAction = SystemAction.BACK,
    val variants: List<TouchVariant> = emptyList(),
    val menuId: String? = null,
    val wheelSelectionButtonCode: Int = 0,
    val source: ShortcutSource? = null,
    val leftKeys: List<Int> = emptyList(),
    val rightKeys: List<Int> = emptyList(),
    val axis: Q36MotionAxis = Q36MotionAxis.HORIZONTAL,
    val target: MouseDragTarget = MouseDragTarget.SLIDER_HORIZONTAL,
    val mouseDragReverse: Boolean = false,
    val mouseDragSpeed: Int = 260,
    val anchors: List<MouseDragAnchor> = emptyList(),
    val anchorPackage: String? = null,
)

@Serializable
internal data class MappingDraft(
    val profileId: String,
    val packageName: String?,
    val id: String = newId(),
    val original: Rule? = null,
    val deviceId: String? = null,
    val learnedDevice: DeviceIdentity? = null,
    val control: InputControl? = null,
    val gesture: TriggerGesture = TriggerGesture.PRESS,
    val prefix: InputControl.Key? = null,
    val tourBoxPrefix: InputControl.TourBox? = null,
    val enabled: Boolean = true,
    val feedbackLabel: String = "",
    val kind: ActionKind = ActionKind.KEYS,
    val keys: List<Int> = emptyList(),
    val keyMode: KeyMode = if (control?.isRotation == true) KeyMode.TAP else KeyMode.KEYBOARD,
    val holdDelay: String = "400",
    val repeatInterval: String = "100",
    val macro: List<DraftStep> = emptyList(),
    val system: SystemAction = SystemAction.BACK,
    val variants: List<TouchVariant> = emptyList(),
    val menuId: String? = null,
    val wheelSelectionButtonCode: Int = 0,
    val source: ShortcutSource? = null,
    val paired: PairedDirection? = null,
    val sendMode: SendMode = SendMode.STANDARD,
    val outputIndex: Int = 0,
    // The selected output lives in the editor fields above, including incomplete edits.
    val otherOutputs: List<DraftOutput> = emptyList(),
    val leftKeys: List<Int> = emptyList(),
    val rightKeys: List<Int> = emptyList(),
    val axis: Q36MotionAxis = Q36MotionAxis.HORIZONTAL,
    val target: MouseDragTarget = MouseDragTarget.SLIDER_HORIZONTAL,
    val mouseDragReverse: Boolean = false,
    val mouseDragSpeed: Int = 260,
    val anchors: List<MouseDragAnchor> = emptyList(),
    val anchorPackage: String? = null,
) {
    val tapOnly get() = rotary || sendMode == SendMode.AB || sendMode == SendMode.RELEASE
    val canPass get() = sendMode == SendMode.STANDARD && gesture == TriggerGesture.PRESS
    val outputs: List<DraftOutput> get() = otherOutputs.toMutableList().apply { add(outputIndex, snapshot()) }
    val activeOutputs: List<DraftOutput> get() = when (sendMode) {
        SendMode.STANDARD, SendMode.RELEASE -> outputs.take(1)
        SendMode.AB -> outputs.take(2)
        SendMode.ROTATION -> outputs
    }

    private fun snapshot() = DraftOutput(
        kind = kind, keys = keys, keyMode = keyMode, holdDelay = holdDelay, repeatInterval = repeatInterval,
        macro = macro, system = system, variants = variants, menuId = menuId, source = source,
        leftKeys = leftKeys, rightKeys = rightKeys, axis = axis,
        wheelSelectionButtonCode = wheelSelectionButtonCode,
        target = target, mouseDragReverse = mouseDragReverse, mouseDragSpeed = mouseDragSpeed,
        anchors = anchors, anchorPackage = anchorPackage,
    )

    private fun load(output: DraftOutput) = copy(
        kind = output.kind, keys = output.keys, keyMode = output.keyMode, holdDelay = output.holdDelay,
        repeatInterval = output.repeatInterval, macro = output.macro, system = output.system,
        variants = output.variants, menuId = output.menuId, source = output.source,
        wheelSelectionButtonCode = output.wheelSelectionButtonCode,
        leftKeys = output.leftKeys, rightKeys = output.rightKeys, axis = output.axis,
        target = output.target, mouseDragReverse = output.mouseDragReverse, mouseDragSpeed = output.mouseDragSpeed,
        anchors = output.anchors, anchorPackage = output.anchorPackage,
    )

    fun selectOutput(index: Int, items: List<DraftOutput> = outputs): MappingDraft {
        val remaining = items.toMutableList()
        val selected = remaining.removeAt(index)
        return load(selected).copy(outputIndex = index, otherOutputs = remaining)
    }

    fun withMode(mode: SendMode): MappingDraft {
        val items = outputs.toMutableList()
        if (mode == SendMode.AB || mode == SendMode.ROTATION) {
            if (items.size < 2) items.add(DraftOutput())
        }
        val next = copy(sendMode = mode, paired = paired.takeIf { mode == SendMode.STANDARD })
        if (mode != SendMode.STANDARD && items.first().kind == ActionKind.PASS) {
            items[0] = items.first().copy(kind = ActionKind.KEYS)
        }
        if (next.tapOnly) {
            val count = if (next.rotary) items.size else if (mode == SendMode.AB) 2 else 1
            repeat(count) { items[it] = items[it].copy(keyMode = KeyMode.TAP) }
        }
        if (mode == SendMode.ROTATION) {
            items.replaceAll { if (it.keyMode == KeyMode.KEYBOARD) it.copy(keyMode = KeyMode.TAP) else it }
        }
        return next.selectOutput(0, items)
    }

    fun supportsKeyMode(mode: KeyMode): Boolean = when (mode) {
        KeyMode.KEYBOARD -> kind == ActionKind.KEYS && sendMode == SendMode.STANDARD && !rotary
        else -> !tapOnly || mode == KeyMode.TAP
    }

    fun supportsGesture(value: TriggerGesture): Boolean = when {
        sendMode == SendMode.AB || kind == ActionKind.PASS || kind == ActionKind.Q36_MOTION_DIAL ||
            kind == ActionKind.GYRO_MOUSE_DRAG || kind == ActionKind.GYRO_WHEEL ->
            value == TriggerGesture.PRESS
        rotary || sendMode == SendMode.RELEASE -> value != TriggerGesture.LONG_PRESS
        else -> true
    }

    fun supportsMode(mode: SendMode): Boolean = when {
        kind == ActionKind.Q36_MOTION_DIAL || kind == ActionKind.GYRO_MOUSE_DRAG ||
            kind == ActionKind.GYRO_WHEEL -> mode == SendMode.STANDARD
        mode == SendMode.AB -> !rotary && gesture == TriggerGesture.PRESS && prefix == null && tourBoxPrefix == null
        mode == SendMode.RELEASE -> gesture != TriggerGesture.LONG_PRESS
        else -> true
    }

    fun canUseQ36MotionDial(device: DeviceIdentity?): Boolean =
        device != null && device.id == deviceId && trigger?.let { device.supportsQ36MotionDial(it, sendMode) } == true

    val rotary: Boolean get() = control?.isRotation == true
    val trigger: Trigger? get() = control?.let { Trigger(it, prefix, tourBoxPrefix, gesture) }
    val oppositeTrigger: Trigger? get() {
        val direction = (control as? InputControl.TourBox)?.knownControl() ?: return null
        val directions = wheelControls.values.firstOrNull { direction in it } ?: return null
        val opposite = directions.single { it != direction }
        return trigger?.copy(control = InputControl.TourBox(opposite.code, rotary = true))
    }

    private fun gyroButtonCode(settings: HidSettings?): Int? {
        val key = control as? InputControl.Key ?: return null
        val slot = key.keyCode.hidSlot()
        val code = if (slot == null) {
            key.keyCode
        } else {
            settings?.bindings?.singleOrNull { it.slot == slot }?.signal?.keyCode ?: return null
        }
        return code.takeIf { it != 0 && isGyroButtonKeyCode(it) }
    }
    val positiveDirection: Boolean get() = when ((control as? InputControl.TourBox)?.knownControl()) {
        TourBoxControl.SCROLL_UP, TourBoxControl.KNOB_CW, TourBoxControl.DIAL_CW -> true
        else -> false
    }

    fun editKeys(value: List<Int>) = if (keys == value) this else copy(keys = value, source = null, paired = null)

    fun oppositeRule(config: MappingConfig): Rule? {
        val other = oppositeTrigger ?: return null
        return config.profiles.find { it.id == profileId }?.rules?.find {
            it.deviceId == deviceId && it.packageName == packageName && sameTrigger(it.trigger, other)
        }
    }

    fun withPair(
        name: String,
        negative: OutputAction.KeyStroke,
        positive: OutputAction.KeyStroke,
        config: MappingConfig,
    ): MappingDraft {
        val current = if (positiveDirection) positive else negative
        val opposite = if (positiveDirection) negative else positive
        val other = PairedDirection(
            name, requireNotNull(deviceId), packageName, requireNotNull(oppositeTrigger),
            oppositeRule(config), opposite.copy(mode = KeyMode.TAP),
        )
        return withAction(this, current.copy(mode = KeyMode.TAP)).copy(paired = other)
    }

    fun reversePair(other: PairedDirection = requireNotNull(paired)): MappingDraft {
        return withAction(this, other.stroke).copy(paired = other.copy(stroke = keyStroke()))
    }

    private fun abConflict(config: MappingConfig): Boolean {
        val profile = config.profiles.find { it.id == profileId } ?: return false
        val current = trigger?.normalized() ?: return false
        val device = learnedDevice ?: profile.devices.find { it.id == deviceId }
        val ids = device?.ruleAliases().orEmpty() + requireNotNull(deviceId)
        val others = profile.rules.filter { it.enabled && it.id != id && it.deviceId in ids }
        if (sendMode != SendMode.AB && others.none { it.sendMode == SendMode.AB }) return false
        val global = others.filter { it.packageName == null }.associateBy { it.trigger.normalized() }
        val local = others.filter { it.packageName != null }.groupBy { it.packageName }
        val scopes = if (packageName == null) local.keys + setOf(null) else setOf(packageName)
        return scopes.any { scope ->
            val overrides = local[scope].orEmpty().associateBy { it.trigger.normalized() }
            if (packageName == null && current in overrides) return@any false
            (global + overrides).any { (input, other) ->
                input != current && (
                    sendMode == SendMode.AB && (current.control == input.control || current.control == input.prefixControl) ||
                    other.sendMode == SendMode.AB && (input.control == current.control || input.control == current.prefixControl)
                )
            }
        }
    }

    fun issue(config: MappingConfig? = null): String? {
        if (deviceId == null || control == null) return "请先录入触发键。"
        if (prefix?.keyCode == (control as? InputControl.Key)?.keyCode && prefix != null) return "前缀键和触发键必须不同。"
        if (rotary && gesture == TriggerGesture.LONG_PRESS) {
            return "旋钮方向没有持续按住状态，不能设置长按触发。"
        }
        if (kind == ActionKind.PASS && gesture != TriggerGesture.PRESS) return "原键透传只支持按下触发。"
        val items = activeOutputs
        if (items.any { it.kind == ActionKind.Q36_MOTION_DIAL }) {
            val device = learnedDevice ?: config?.profiles?.find { it.id == profileId }?.devices?.find { it.id == deviceId }
            if (!canUseQ36MotionDial(device)) return "体感旋钮需要外接 HID 设备，并使用实体按键、按下触发和标准发送。"
        }
        if (items.any { it.kind == ActionKind.GYRO_WHEEL }) {
            if (items.count { it.kind == ActionKind.GYRO_WHEEL } != 1) {
                return "每个映射只能绑定一个体感工具轮。"
            }
            val hidSettings = config?.hidSettings?.get(deviceId)
            if (gyroButtonCode(hidSettings) == null ||
                items.single { it.kind == ActionKind.GYRO_WHEEL }.wheelSelectionButtonCode != 0 &&
                    items.single { it.kind == ActionKind.GYRO_WHEEL }.wheelSelectionButtonCode == gyroButtonCode(hidSettings) ||
                prefix != null || tourBoxPrefix != null || gesture != TriggerGesture.PRESS ||
                sendMode != SendMode.STANDARD
            ) return "体感工具轮需要已校准的单个实体按键，并使用标准按下触发。"
        }
        if (items.any { it.kind == ActionKind.GYRO_MOUSE_DRAG }) {
            if (items.count { it.kind == ActionKind.GYRO_MOUSE_DRAG } != 1) {
                return "每个映射只能绑定一个体感鼠标动作。"
            }
            val device = learnedDevice?.takeIf { it.id == deviceId } ?:
                config?.profiles?.find { it.id == profileId }?.devices?.find { it.id == deviceId }
            val trigger = trigger
            if (device == null || trigger == null || !device.supportsGyroMouseDrag(trigger, sendMode)) {
                return "体感鼠标需要外接 HID 设备，并使用实体按键、按下触发和标准发送。"
            }
        }
        if (!supportsMode(sendMode)) return if (sendMode == SendMode.AB) "AB 模式仅支持单个非旋转实体键按下。" else "抬起发送不支持长按。"
        if (sendMode != SendMode.STANDARD && paired != null) return "双向动作仅支持标准模式。"
        if (enabled && config != null && abConflict(config)) return "AB 模式独占该键，请先移除冲突的手势或组合。"
        if (sendMode == SendMode.AB && items.size != 2) return "请设置按下和松开两个动作。"
        if (sendMode == SendMode.ROTATION && items.size < 2) return "轮换模式至少需要两个动作。"
        items.forEachIndexed { index, item ->
            val error = load(item).actionIssue() ?: return@forEachIndexed
            return when (sendMode) {
                SendMode.AB -> (if (index == 0) "按下 A" else "松开 B") + " · $error"
                SendMode.ROTATION -> "第 ${index + 1} 项 · $error"
                else -> error
            }
        }
        return null
    }

    fun actionIssue(): String? {
        if (kind == ActionKind.PASS && !canPass) return "原键透传仅支持标准模式按下触发。"
        return when (kind) {
            ActionKind.MENU, ActionKind.WHEEL, ActionKind.GYRO_WHEEL ->
                when {
                    menuId == null -> "请选择${kind.label}。"
                    kind == ActionKind.GYRO_WHEEL && wheelSelectionButtonCode != 0 &&
                        wheelSelectionButtonCode == gyroButtonCode(null) -> "内圈切换键不能与触发键相同。"
                    else -> null
                }
            ActionKind.KEYS -> when {
                keys.isEmpty() -> "请添加要发送的按键。"
                paired != null && (paired.deviceId != deviceId || paired.packageName != packageName ||
                    paired.trigger != oppositeTrigger || paired.original?.id == id) ->
                    "触发键已变化，请重新选择双向动作或只保存当前方向。"
                !supportsKeyMode(keyMode) -> if (keyMode == KeyMode.KEYBOARD) {
                    "普通键盘输出仅支持标准触发方式。"
                } else "当前模式或旋钮仅支持点按输出。"
                keyMode == KeyMode.REPEAT && holdDelay.toLongOrNull() !in 100L..2_000L ->
                    "连发起始延迟须在 100–2000 毫秒之间。"
                keyMode == KeyMode.REPEAT && repeatInterval.toLongOrNull() !in 50L..1_000L ->
                    "连发间隔须在 50–1000 毫秒之间。"
                else -> null
            }
            ActionKind.Q36_MOTION_DIAL -> when {
                leftKeys.isEmpty() -> "请设置${axis.negativeTiltLabel}的快捷键。"
                rightKeys.isEmpty() -> "请设置${axis.positiveTiltLabel}的快捷键。"
                !ConfigValidation.validKeyboardKeys(leftKeys) -> "${axis.negativeTiltLabel}的快捷键包含无效或重复键码。"
                !ConfigValidation.validKeyboardKeys(rightKeys) -> "${axis.positiveTiltLabel}的快捷键包含无效或重复键码。"
                else -> null
            }
            ActionKind.GYRO_MOUSE_DRAG -> when {
                mouseDragSpeed !in 80..600 -> "体感鼠标速度须在 80–600 px/弧度之间。"
                else -> null
            }
            ActionKind.MACRO -> when {
                macro.size !in 1..MAX_MACRO_STEPS -> "键盘宏须包含 1–50 步。"
                macro.none { it is DraftStep.Keys } -> "键盘宏至少需要一个按键步骤。"
                macro.any { it is DraftStep.Keys && it.keys.isEmpty() } -> "请为每个按键步骤添加按键。"
                macro.any { it is DraftStep.Wait && it.millis.toLongOrNull() !in 0L..MAX_STEP_WAIT } ->
                    "每步等待须在 0–5000 毫秒之间。"
                macroWait() > MAX_MACRO_WAIT -> "总等待时间最多 60 秒。"
                else -> null
            }
            ActionKind.TOUCH -> when {
                packageName == null -> "触屏动作需要选择目标应用。"
                variants.isEmpty() -> "请至少录制一种布局。"
                else -> null
            }
            ActionKind.SYSTEM, ActionKind.PASS -> null
        }
    }

    fun macroWait(): Long = macro.filterIsInstance<DraftStep.Wait>()
        .sumOf { it.millis.toLongOrNull()?.coerceIn(0, MAX_STEP_WAIT) ?: 0L }

    fun saveTo(config: MappingConfig): MappingConfig {
        issue(config)?.let { error(it) }
        val selectedDeviceId = requireNotNull(deviceId)
        val drafts = activeOutputs.map { load(it) }
        val rule = Rule(id, selectedDeviceId, requireNotNull(trigger), packageName, drafts.first().action(), enabled,
            preset = original?.preset, sendMode = sendMode, extraActions = drafts.drop(1).map { it.action() },
            feedbackLabel = feedbackLabel.trim().takeIf { it.isNotEmpty() })
        val updated = config.changeProfile(profileId) { profile ->
            for (item in drafts) {
                if (item.kind != ActionKind.MENU && item.kind != ActionKind.WHEEL &&
                    item.kind != ActionKind.GYRO_WHEEL
                ) continue
                check(profile.menus.any { it.id == item.menuId && it.wheel == (item.kind != ActionKind.MENU) }) {
                    "菜单已变化，请重新选择。"
                }
            }
            check(original == null || profile.rules.any { it == original }) { "映射已变化，请重新打开后编辑。" }
            check(profile.rules.none {
                it.id != id && it.deviceId == selectedDeviceId && it.packageName == packageName &&
                    sameTrigger(it.trigger, rule.trigger)
            }) { "此范围已存在相同触发键的映射。" }
            val devices = learnedDevice?.let { learned ->
                profile.devices.filterNot { it.id == learned.id } + learned
            } ?: profile.devices
            var rules = profile.rules.upsert(rule)
            if (kind == ActionKind.KEYS && paired != null) {
                check(oppositeRule(config) == paired.original) { "另一方向的映射已变化，请重新选择双向动作。" }
                val other = paired.original?.copy(action = paired.stroke, enabled = enabled,
                    sendMode = SendMode.STANDARD, extraActions = emptyList())
                    ?: Rule(newId(), selectedDeviceId, paired.trigger, packageName, paired.stroke, enabled)
                rules = rules.upsert(other)
            }
            profile.copy(devices = devices, rules = rules)
        }
        return updated
    }

    private fun keyStroke() = OutputAction.KeyStroke(
        keys, keyMode, holdDelay.toLongOrNull()?.takeIf { it in 100L..2_000L } ?: 400L,
        repeatInterval.toLongOrNull()?.takeIf { it in 50L..1_000L } ?: 100L,
        source = source,
    )

    fun action(): OutputAction = when (kind) {
        ActionKind.MENU, ActionKind.WHEEL -> OutputAction.OpenMenu(requireNotNull(menuId))
        ActionKind.GYRO_WHEEL -> OutputAction.OpenMenu(
            requireNotNull(menuId), gyroWheel = true, wheelSelectionButtonCode = wheelSelectionButtonCode,
        )
        ActionKind.KEYS -> keyStroke()
        ActionKind.Q36_MOTION_DIAL -> OutputAction.Q36MotionDial(leftKeys, rightKeys, axis)
        ActionKind.GYRO_MOUSE_DRAG -> OutputAction.GyroMouseDrag(
            target = target,
            reverseDirection = mouseDragReverse,
            speed = mouseDragSpeed,
            anchors = anchors,
        )
        ActionKind.MACRO -> OutputAction.Macro(macro.map { step ->
            when (step) {
                is DraftStep.Keys -> MacroStep.Keys(step.keys, source = step.source)
                is DraftStep.Wait -> MacroStep.Wait(step.millis.toLong())
            }
        })
        ActionKind.SYSTEM -> OutputAction.System(system)
        ActionKind.TOUCH -> OutputAction.Touch(variants)
        ActionKind.PASS -> OutputAction.Passthrough
    }

    companion object {
        fun forUnmappedInput(record: InputUsageAggregate): MappingDraft = MappingDraft(
            profileId = record.profileId,
            packageName = record.packageName,
            deviceId = record.deviceId,
        )

        fun from(profileId: String, rule: Rule, scope: String? = rule.packageName,
                 menus: List<ActionMenu> = emptyList(), hidSettings: HidSettings? = null): MappingDraft {
            val override = scope != rule.packageName
            val draft = MappingDraft(
                profileId = profileId,
                packageName = scope,
                id = if (override) newId() else rule.id,
                original = rule.takeUnless { override },
                deviceId = rule.deviceId,
                control = rule.trigger.control,
                gesture = rule.trigger.gesture,
                prefix = rule.trigger.prefix,
                tourBoxPrefix = rule.trigger.tourBoxPrefix,
                enabled = rule.enabled,
                feedbackLabel = rule.feedbackLabel.orEmpty(),
                sendMode = rule.sendMode,
            )
            return withAction(draft, rule.action, menus, hidSettings).copy(
                otherOutputs = rule.extraActions.map { withAction(draft, it, menus, hidSettings).snapshot() },
            )
        }

        fun withAction(
            draft: MappingDraft,
            action: OutputAction,
            menus: List<ActionMenu> = emptyList(),
            hidSettings: HidSettings? = null,
        ): MappingDraft {
            val scope = draft.packageName
            return when (action) {
                is OutputAction.OpenMenu -> {
                    val wheel = menus.any { it.id == action.menuId && it.wheel }
                    val configuredForGyro = wheel && (action.gyroWheel || hidSettings?.gyro?.let { gyro ->
                        gyro.wheelMenuId == action.menuId &&
                            gyro.wheelButtonCode == draft.gyroButtonCode(hidSettings)
                    } == true)
                    draft.copy(
                        kind = when {
                            configuredForGyro -> ActionKind.GYRO_WHEEL
                            wheel -> ActionKind.WHEEL
                            else -> ActionKind.MENU
                        },
                        menuId = action.menuId,
                        wheelSelectionButtonCode = action.wheelSelectionButtonCode,
                    )
                }
                is OutputAction.KeyStroke -> draft.copy(
                    kind = ActionKind.KEYS, keys = action.keys, keyMode = action.mode,
                    source = action.source, paired = null,
                    holdDelay = action.holdDelayMs.toString(), repeatInterval = action.intervalMs.toString(),
                )
                is OutputAction.Q36MotionDial -> draft.copy(
                    kind = ActionKind.Q36_MOTION_DIAL, leftKeys = action.leftKeys, rightKeys = action.rightKeys,
                    axis = action.axis, paired = null,
                )
                is OutputAction.GyroMouseDrag -> draft.copy(
                    kind = ActionKind.GYRO_MOUSE_DRAG,
                    target = action.target,
                    mouseDragReverse = action.reverseDirection,
                    mouseDragSpeed = action.speed,
                    anchors = action.anchors,
                    anchorPackage = action.anchors.firstOrNull()?.packageName,
                    paired = null,
                )
                is OutputAction.Macro -> draft.copy(kind = ActionKind.MACRO, macro = action.steps.map { step ->
                    when (step) {
                        is MacroStep.Keys -> DraftStep.Keys(step.keys, source = step.source)
                        is MacroStep.Wait -> DraftStep.Wait(step.millis.toString())
                    }
                })
                is OutputAction.System -> draft.copy(kind = ActionKind.SYSTEM, system = action.action)
                is OutputAction.PendingTouch -> draft.copy(kind = ActionKind.TOUCH, variants = emptyList())
                is OutputAction.Touch -> draft.copy(
                    kind = ActionKind.TOUCH,
                    variants = action.variants.filter { scope == null || it.packageName == scope },
                )
                OutputAction.Passthrough -> draft.copy(kind = ActionKind.PASS)
            }
        }
    }
}

internal data class RuleRow(val rule: Rule, val inherited: Boolean = false, val fallback: Rule? = null)

internal fun Profile.rows(scope: String?): List<RuleRow> {
    val global = rules.filter { it.packageName == null }
    if (scope == null) return global.map { RuleRow(it) }
    val local = rules.filter { it.packageName == scope }
    return local.map { rule -> RuleRow(rule, fallback = global.firstOrNull { it.enabled && it.matches(rule) }) } +
        global.filter { rule -> rule.enabled && local.none { it.matches(rule) } }.map { RuleRow(it, inherited = true) }
}

/** Match the router's alias precedence while retaining the original rule for editing. */
internal fun Profile.mappingRows(scope: String?, device: DeviceIdentity): List<RuleRow> {
    val ids = device.ruleAliases() + device.id
    fun scoped(target: String?): Map<Trigger, Rule> = ids.flatMap { id ->
        rules.filter { it.deviceId == id && it.packageName == target }
    }.groupBy { it.trigger.normalized() }.mapValues { (_, candidates) ->
        candidates.lastOrNull { it.enabled } ?: candidates.last()
    }
    val global = scoped(null)
    if (scope == null) return global.values.map { RuleRow(it) }
    val local = scoped(scope)
    return local.map { (trigger, rule) -> RuleRow(rule, fallback = global[trigger]?.takeIf { it.enabled }) } +
        global.filter { (trigger, rule) -> rule.enabled && trigger !in local }
            .values.map { RuleRow(it, inherited = true) }
}

internal fun MappingConfig.changeProfile(id: String, update: (Profile) -> Profile): MappingConfig {
    check(profiles.any { it.id == id }) { "此方案已不存在。" }
    return copy(profiles = profiles.map { if (it.id == id) update(it) else it })
}

internal fun Rule.matches(other: Rule): Boolean = deviceId == other.deviceId && sameTrigger(trigger, other.trigger)

private fun sameTrigger(first: Trigger, second: Trigger): Boolean = first.normalized() == second.normalized()

internal val MappingDraftSaver = compressedDraftSaver(MappingDraft.serializer())

internal fun <T : Any> compressedDraftSaver(serializer: KSerializer<T>) = Saver<T?, ByteArray>(
    save = { draft ->
        draft?.let {
            val output = ByteArrayOutputStream()
            GZIPOutputStream(output).bufferedWriter().use { writer ->
                writer.write(Json.encodeToString(serializer, it))
            }
            output.toByteArray()
        }
    },
    restore = { saved ->
        runCatching {
            GZIPInputStream(saved.inputStream()).bufferedReader().use { reader ->
                Json.decodeFromString(serializer, reader.readText())
            }
        }.getOrNull()
    },
)

private fun List<Rule>.upsert(rule: Rule): List<Rule> =
    if (any { it.id == rule.id }) map { if (it.id == rule.id) rule else it } else this + rule

private operator fun LongRange.contains(value: Long?): Boolean = value != null && contains(value)

internal fun newId(): String = UUID.randomUUID().toString()

internal fun keyLabel(code: Int): String = when (code) {
    KeyEvent.KEYCODE_CTRL_LEFT -> "Ctrl"
    KeyEvent.KEYCODE_CTRL_RIGHT -> "右 Ctrl"
    KeyEvent.KEYCODE_SHIFT_LEFT -> "Shift"
    KeyEvent.KEYCODE_SHIFT_RIGHT -> "右 Shift"
    KeyEvent.KEYCODE_ALT_LEFT -> "Alt"
    KeyEvent.KEYCODE_ALT_RIGHT -> "右 Alt"
    KeyEvent.KEYCODE_META_LEFT -> "Meta"
    KeyEvent.KEYCODE_META_RIGHT -> "右 Meta"
    KeyEvent.KEYCODE_GRAVE -> "`"
    KeyEvent.KEYCODE_LEFT_BRACKET -> "["
    KeyEvent.KEYCODE_RIGHT_BRACKET -> "]"
    KeyEvent.KEYCODE_BACKSLASH -> "\\"
    KeyEvent.KEYCODE_MINUS -> "-"
    KeyEvent.KEYCODE_EQUALS -> "="
    KeyEvent.KEYCODE_SEMICOLON -> ";"
    KeyEvent.KEYCODE_APOSTROPHE -> "'"
    KeyEvent.KEYCODE_PLUS -> "+"
    KeyEvent.KEYCODE_AT -> "@"
    KeyEvent.KEYCODE_POUND -> "#"
    KeyEvent.KEYCODE_STAR -> "*"
    KeyEvent.KEYCODE_COMMA -> ","
    KeyEvent.KEYCODE_PERIOD -> "."
    KeyEvent.KEYCODE_SLASH -> "/"
    KeyEvent.KEYCODE_CAPS_LOCK -> "Caps Lock"
    KeyEvent.KEYCODE_NUM_LOCK -> "Num Lock"
    KeyEvent.KEYCODE_SCROLL_LOCK -> "Scroll Lock"
    KeyEvent.KEYCODE_PRINT -> "Print Screen"
    KeyEvent.KEYCODE_SYSRQ -> "SysRq"
    KeyEvent.KEYCODE_BREAK -> "Break"
    KeyEvent.KEYCODE_MENU -> "Menu"
    KeyEvent.KEYCODE_NUMPAD_0 -> "小键盘 0"
    KeyEvent.KEYCODE_NUMPAD_1 -> "小键盘 1"
    KeyEvent.KEYCODE_NUMPAD_2 -> "小键盘 2"
    KeyEvent.KEYCODE_NUMPAD_3 -> "小键盘 3"
    KeyEvent.KEYCODE_NUMPAD_4 -> "小键盘 4"
    KeyEvent.KEYCODE_NUMPAD_5 -> "小键盘 5"
    KeyEvent.KEYCODE_NUMPAD_6 -> "小键盘 6"
    KeyEvent.KEYCODE_NUMPAD_7 -> "小键盘 7"
    KeyEvent.KEYCODE_NUMPAD_8 -> "小键盘 8"
    KeyEvent.KEYCODE_NUMPAD_9 -> "小键盘 9"
    KeyEvent.KEYCODE_NUMPAD_ADD -> "小键盘 +"
    KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> "小键盘 -"
    KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> "小键盘 *"
    KeyEvent.KEYCODE_NUMPAD_DIVIDE -> "小键盘 /"
    KeyEvent.KEYCODE_NUMPAD_DOT -> "小键盘 ."
    KeyEvent.KEYCODE_NUMPAD_COMMA -> "小键盘 ,"
    KeyEvent.KEYCODE_NUMPAD_ENTER -> "小键盘 Enter"
    KeyEvent.KEYCODE_NUMPAD_EQUALS -> "小键盘 ="
    KeyEvent.KEYCODE_NUMPAD_LEFT_PAREN -> "小键盘 ("
    KeyEvent.KEYCODE_NUMPAD_RIGHT_PAREN -> "小键盘 )"
    KeyEvent.KEYCODE_INSERT -> "Insert"
    KeyEvent.KEYCODE_TAB -> "Tab"
    KeyEvent.KEYCODE_FUNCTION -> "Fn"
    KeyEvent.KEYCODE_DPAD_UP -> "↑"
    KeyEvent.KEYCODE_DPAD_DOWN -> "↓"
    KeyEvent.KEYCODE_DPAD_LEFT -> "←"
    KeyEvent.KEYCODE_DPAD_RIGHT -> "→"
    KeyEvent.KEYCODE_DPAD_CENTER -> "方向键中央"
    KeyEvent.KEYCODE_SPACE -> "空格"
    KeyEvent.KEYCODE_ENTER -> "Enter"
    KeyEvent.KEYCODE_DEL -> "退格"
    KeyEvent.KEYCODE_FORWARD_DEL -> "Delete"
    KeyEvent.KEYCODE_ESCAPE -> "Esc"
    KeyEvent.KEYCODE_MOVE_HOME -> "Home"
    KeyEvent.KEYCODE_MOVE_END -> "End"
    KeyEvent.KEYCODE_PAGE_UP -> "Page Up"
    KeyEvent.KEYCODE_PAGE_DOWN -> "Page Down"
    else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").replace('_', ' ')
}

internal fun InputControl.label(): String = when (this) {
    is InputControl.Key -> keyCode.hidLabel() ?: gamepadScanCode(keyCode)?.let { "手柄扫描码 $it" }
        ?: if (keyCode == KeyEvent.KEYCODE_UNKNOWN) "扫描码 $scanCode" else keyLabel(keyCode)
    is InputControl.TourBox -> {
        val kind = if (rotary) "旋钮方向" else "按钮"
        knownControl()?.label()
            ?: "$kind ${code.toString(16).uppercase().padStart(2, '0')}"
    }
}

internal fun InputControl.TourBox.knownControl(): TourBoxControl? =
    TourBoxControl.entries.firstOrNull { it.code == code && it.rotary == rotary }

internal fun TriggerGesture.label(): String = when (this) {
    TriggerGesture.PRESS -> "按下"
    TriggerGesture.DOUBLE -> "双击"
    TriggerGesture.LONG_PRESS -> "长按"
}

internal fun TourBoxControl.label(): String = when (this) {
    TourBoxControl.SIDE -> "Side 侧键"
    TourBoxControl.TOP -> "Top 顶键"
    TourBoxControl.SHORT -> "Short 短键"
    TourBoxControl.TALL -> "Tall 长键"
    TourBoxControl.C1 -> "C1"
    TourBoxControl.C2 -> "C2"
    TourBoxControl.DPAD_UP -> "方向键 ↑"
    TourBoxControl.DPAD_DOWN -> "方向键 ↓"
    TourBoxControl.DPAD_LEFT -> "方向键 ←"
    TourBoxControl.DPAD_RIGHT -> "方向键 →"
    TourBoxControl.SCROLL_CLICK -> "滚轮按下"
    TourBoxControl.KNOB_CLICK -> "旋钮按下"
    TourBoxControl.DIAL_CLICK -> "转盘按下"
    TourBoxControl.TOUR -> "Tour"
    TourBoxControl.SCROLL_UP -> "滚轮向上"
    TourBoxControl.SCROLL_DOWN -> "滚轮向下"
    TourBoxControl.KNOB_CW -> "旋钮顺时针"
    TourBoxControl.KNOB_CCW -> "旋钮逆时针"
    TourBoxControl.DIAL_CW -> "转盘顺时针"
    TourBoxControl.DIAL_CCW -> "转盘逆时针"
}

internal fun Trigger.label(): String = buildString {
    append(listOfNotNull(prefixControl?.label(), control.label()).joinToString(" → "))
    when (gesture) {
        TriggerGesture.PRESS -> Unit
        TriggerGesture.DOUBLE -> append(" · 双击")
        TriggerGesture.LONG_PRESS -> append(" · 长按")
    }
}

internal fun KeyMode.label(): String = when (this) {
    KeyMode.TAP -> "点按"
    KeyMode.HOLD -> "随按随松"
    KeyMode.REPEAT -> "连发"
    KeyMode.KEYBOARD -> "普通键盘"
}

internal fun KeyMode.specialLabel(): String = when (this) {
    KeyMode.KEYBOARD -> "关闭"
    KeyMode.TAP -> "仅执行一次"
    KeyMode.HOLD -> "禁用自动重复"
    KeyMode.REPEAT -> "自定义连发"
}

internal fun SystemAction.label(): String = displayName

internal fun TouchLayout.label(): String = when (this) {
    TouchLayout.PORTRAIT -> "竖屏"
    TouchLayout.LANDSCAPE -> "横屏"
    TouchLayout.SPLIT_PORTRAIT -> "竖屏分屏"
    TouchLayout.SPLIT_LANDSCAPE -> "横屏分屏"
}

internal fun Transport.label(): String = when (this) {
    Transport.HID -> "USB / 蓝牙 HID"
    Transport.TOURBOX_USB -> "TourBox USB"
    Transport.TOURBOX_BLE -> "TourBox 蓝牙"
}

internal fun OutputAction.label(menus: List<ActionMenu> = emptyList()): String = when (this) {
    is OutputAction.OpenMenu -> menus.firstOrNull { it.id == menuId }?.let {
        "${if (it.wheel) "工具轮" else "菜单"} · ${it.name}${if (it.enabled) "" else " · 已停用"}"
    } ?: "自定义菜单"
    is OutputAction.KeyStroke -> listOfNotNull(source?.name, keys.shortcutLabel()).joinToString(" · ") +
        if (mode == KeyMode.TAP || mode == KeyMode.KEYBOARD) "" else " · ${mode.label()}"
    is OutputAction.Q36MotionDial ->
        "体感旋钮 · ${axis.selectorLabel} · ${axis.negativeTiltLabel} ${leftKeys.shortcutLabel()} · ${axis.positiveTiltLabel} ${rightKeys.shortcutLabel()}"
    is OutputAction.GyroMouseDrag -> "体感鼠标 · ${target.label} · ${speed} px/弧度"
    is OutputAction.Macro -> "键盘宏 · ${steps.size} 步"
    is OutputAction.System -> action.label()
    is OutputAction.Touch -> "触屏录制 · ${variants.size} 种布局"
    is OutputAction.PendingTouch -> "触屏动作 · 待重录"
    OutputAction.Passthrough -> "原键透传"
}
