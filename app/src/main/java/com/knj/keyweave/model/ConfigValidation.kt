package com.knj.keyweave.model

import com.knj.keyweave.runtime.isPhysicalKeyCode
import com.knj.keyweave.runtime.gamepadScanCode
import com.knj.keyweave.runtime.ruleAliases
import com.knj.keyweave.tourbox.TourBoxControl

object ConfigValidation {
    internal val packagePattern = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")
    private const val MAX_HID_SCAN_CODE = 0x2ff

    fun validate(config: MappingConfig) {
        require(config.version == 5) { "不支持的配置版本 ${config.version}" }
        require(config.hidDiagrams.keys.none(String::isBlank)) { "设备图缺少外设标识" }
        config.hidSettings.forEach { (id, settings) ->
            require(id.isNotBlank()) { "外设标识为空" }
            settings.validate()
        }
        validateCustomDevices(config)
        val link = config.pockRefLink
        val delays = 0..PockRefLinkSettings.MAX_DELAY_MS
        require(link.enterMs in delays && link.exitMs in delays) { "PockRef 联动延时超出范围" }
        link.takeover.forEach { (id, control) ->
            require(id.isNotBlank()) { "PockRef 接管键缺少设备标识" }
            val valid = when (control) {
                is InputControl.Key -> !control.isRotation && isPhysicalKeyCode(control.keyCode) && control.scanCode >= 0
                is InputControl.TourBox -> !control.rotary && TourBoxControl.entries.any {
                    it.code == control.code && !it.rotary
                }
            }
            require(valid) { "PockRef 接管键必须是可按住的实体键" }
        }
        config.profiles.forEach { profile ->
            profile.devices.forEach { device ->
                link.takeover[device.id]?.let { control ->
                    require((device.transport == Transport.HID) == (control is InputControl.Key)) {
                        "PockRef 接管键与设备类型不匹配"
                    }
                }
            }
        }
        config.shortcutOverrides.forEach { (app, shortcuts) ->
            require(app.isNotBlank() && shortcuts.keys.none(String::isBlank)) { "软件动作标识为空" }
            shortcuts.values.forEach(::validateKeys)
        }
        require(config.profiles.isNotEmpty()) { "至少需要一个方案" }
        require(config.gestureSettings.doubleClickIntervalMs in 100..800 &&
            config.gestureSettings.longPressThresholdMs in 200..1_200) { "按压识别间隔超出范围" }
        require(config.feedbackSettings.durationMs in 400..5_000) { "操作提示停留时间超出范围" }
        require(config.appearance.customAccentArgb == null || config.appearance.customAccentArgb in 0..0xFFFFFFFFL) {
            "自定义主题色无效"
        }
        require(config.tourBoxHaptics.keys == com.knj.keyweave.tourbox.TourBoxWheel.entries.toSet()) {
            "TourBox 震动设置缺少滚轮或包含无效滚轮"
        }
        require(config.profiles.map { it.id }.distinct().size == config.profiles.size &&
            config.profiles.any { it.id == config.activeProfileId }) { "方案标识重复或活动方案缺失" }
        config.profiles.forEach(::validateProfile)
    }

    private fun validateCustomDevices(config: MappingConfig) {
        val templates = config.customDevices
        require(templates.map { it.id }.distinct().size == templates.size &&
            templates.all { it.id.isNotBlank() }) { "自定义设备标识重复或为空" }
        val boundTemplateByDevice = mutableMapOf<String, String>()
        val devicesById = config.profiles.asSequence().flatMap { profile ->
            profile.devices.asSequence()
        }.groupBy { it.id }
        templates.forEach { template ->
            require(template.name.isNotBlank()) { "自定义设备名称为空" }
            with(template.photoLayout) {
                require(scale in DevicePhotoLayout.scaleRange && stretch in DevicePhotoLayout.stretchRange &&
                    offsetX in DevicePhotoLayout.offsetRange && offsetY in DevicePhotoLayout.offsetRange &&
                    opacity in 0f..1f) { "照片底图参数超出范围" }
            }
            require(template.boundDeviceIds.size <= 1) {
                "一个自定义设备模板只能绑定一台 HID 设备"
            }
            require(template.width.isNormalizedDimension() && template.width > 0f &&
                template.height.isNormalizedDimension() && template.height > 0f) {
                "自定义设备尺寸必须是 0 到 1 之间的归一化值"
            }
            require(template.boundDeviceIds.distinct().size == template.boundDeviceIds.size &&
                template.boundDeviceIds.all { id ->
                    id.isNotBlank() && devicesById[id].orEmpty().all { it.transport == Transport.HID } &&
                        devicesById[id].orEmpty().isNotEmpty()
                }) {
                "自定义设备绑定的设备标识无效"
            }
            template.boundDeviceIds.forEach { deviceId ->
                require(boundTemplateByDevice.put(deviceId, template.id) == null) {
                    "同一 HID 设备不能同时绑定多个自定义设备模板"
                }
            }
            require(template.controls.map { it.id }.distinct().size == template.controls.size) {
                "自定义设备控件标识重复"
            }
            template.controls.forEach { control ->
                require(control.id.isNotBlank() && control.label.isNotBlank()) {
                    "自定义设备控件名称或标识为空"
                }
                require(control.x.isNormalizedDimension() && control.y.isNormalizedDimension() &&
                    control.width.isNormalizedDimension() && control.width > 0f &&
                    control.height.isNormalizedDimension() && control.height > 0f &&
                    control.x + control.width <= 1f &&
                    control.y + control.height <= 1f) {
                    "自定义设备控件几何范围无效"
                }
                require(control.rotation.isFinite()) { "自定义设备控件旋转角度无效" }
            }
            validateCustomSignals(template.controls)
        }
    }

    internal fun validateCustomSignals(controls: List<CustomDeviceControl>) {
        val signals = mutableListOf<InputControl.Key>()
        controls.forEach { control ->
            if (control.kind == CustomControlKind.BUTTON || control.kind == CustomControlKind.KEY) {
                require(control.positive == null && control.negative == null) { "按键类控件只能配置按压信号" }
            }
            control.press?.let {
                require(!it.isRotation) { "请按下实体控件录入按压信号" }
            }
            control.positive?.let { validateDirection(control.kind, it, true) }
            control.negative?.let { validateDirection(control.kind, it, false) }
            // Many macro pads send ordinary keystrokes or USB button slots for each detent.
            listOfNotNull(control.press, control.positive, control.negative).forEach { signal ->
                validateCustomSignal(signal)
                signals += signal
            }
        }
        validateCustomSignalsAreUnique(signals)
    }

    // Check when binding or changing modes. Older templates must still load so users can recalibrate them.
    internal fun validateCustomMapping(template: CustomDeviceTemplate, device: DeviceIdentity, settings: HidSettings) {
        val resolved = mutableMapOf<Int, String>()
        for (control in template.controls) {
            for (signal in listOfNotNull(control.press, control.positive, control.negative)) {
                val key = device.resolveCustomSignal(settings, signal) ?: continue
                val previous = resolved.put(key.keyCode, control.label)
                require(previous == null) {
                    "「$previous」与「${control.label}」在当前模式下触发同一按键，请先校准实体控件或切换扫描码模式。"
                }
            }
        }
    }

    private fun validateDirection(kind: CustomControlKind, signal: InputControl.Key, positive: Boolean) {
        val axis = signal.keyCode.hidAxis() ?: return
        val usesDialAxis = kind == CustomControlKind.KNOB || kind == CustomControlKind.DIAL
        require(usesDialAxis == (axis == 7)) { "录入的轴与控件类型不匹配" }
        require(signal == axisKey(axis, positive)) { "请按所选方向转动控件" }
    }

    private fun validateCustomSignal(signal: InputControl.Key) {
        require(signal.scanCode in 0..MAX_HID_SCAN_CODE &&
            (signal.keyCode.hidAxis()?.let { signal.scanCode == 0 } == true ||
                signal.keyCode.hidStickSlot()?.let { signal.scanCode == 0 } == true ||
                signal.keyCode.hidSlot()?.let { signal.scanCode == 0 } == true ||
                signal.keyCode in 1..1024 ||
                signal.keyCode == 0 && signal.scanCode > 0 ||
                gamepadScanCode(signal.keyCode)?.let { it == signal.scanCode } == true)) {
            "自定义设备包含无效的 HID 信号"
        }
    }

    private fun validateCustomSignalsAreUnique(signals: List<InputControl.Key>) {
        val withoutScan = mutableSetOf<Int>()
        val scans = mutableSetOf<Int>()
        val withScan = mutableSetOf<Int>()
        signals.forEach { signal ->
            val unique = if (signal.scanCode == 0) {
                withoutScan.add(signal.keyCode) && signal.keyCode !in withScan
            } else {
                scans.add(signal.scanCode) && signal.keyCode !in withoutScan
            }
            require(unique) { "自定义设备控件的 HID 信号重复" }
            withScan += signal.keyCode
        }
    }

    private fun Float.isNormalizedDimension(): Boolean = isFinite() && this in 0f..1f

    private fun validateProfile(profile: Profile) {
        require(profile.id.isNotBlank() && profile.name.isNotBlank()) { "方案名称或标识为空" }
        require(profile.planBars.map { it.deviceId to it.packageName }.distinct().size == profile.planBars.size) {
            "悬浮方案条设备和应用设置重复"
        }
        val deviceIds = profile.devices.map { it.id }.toSet()
        profile.planBars.forEach { bar ->
            require(packagePattern.matches(bar.packageName) && deviceIds.contains(bar.deviceId)) {
                "悬浮方案条范围或设备无效"
            }
            val planIds = profile.plansFor(bar.deviceId, bar.packageName).plans.map { it.id }.toSet()
            require(bar.opacity in .2f..1f && bar.order.distinct().size == bar.order.size &&
                bar.order.all { it in planIds } && bar.hidden.all { it in bar.order }) {
                "悬浮方案条设置无效"
            }
            require(bar.portrait.fraction in 0f..1f && bar.landscape.fraction in 0f..1f) {
                "悬浮方案条位置无效"
            }
        }
        val menus = profile.menus.associateBy { it.id }
        require(menus.size == profile.menus.size) { "菜单标识重复" }
        profile.menus.forEach { menu ->
            require(menu.id.isNotBlank() && menu.name.isNotBlank()) { "菜单名称或标识为空" }
            require(menu.items.map { it.id }.distinct().size == menu.items.size) { "菜单条目标识重复" }
            if (menu.wheel) {
                require(menu.groups.size == 3 && menu.groups.none(String::isBlank)) { "工具轮需要三个命名分组" }
                require(menu.items.all { it.slot in 0..23 } && menu.items.distinctBy { it.slot }.size == menu.items.size) {
                    "工具轮槽位重复或超出范围"
                }
            } else require(menu.items.all { it.slot == null }) { "列表不能包含工具轮槽位" }
            menu.items.forEach { entry ->
                require(entry.id.isNotBlank() && entry.name.isNotBlank()) { "条目名称或标识为空" }
                val action = entry.action
                if (action != null) {
                    require(action !is OutputAction.OpenMenu && action != OutputAction.Passthrough &&
                        action !is OutputAction.Q36MotionDial &&
                        (action !is OutputAction.KeyStroke || action.mode == KeyMode.TAP)) { "菜单仅支持单次动作" }
                    validateAction(action, (action as? OutputAction.Touch)?.variants?.firstOrNull()?.packageName)
                }
            }
        }
        val devices = profile.devices.associateBy { it.id }
        require(devices.size == profile.devices.size && devices.keys.none(String::isBlank)) { "设备标识重复或为空" }
        require(profile.tourBoxMouseDrags.map { it.id }.distinct().size == profile.tourBoxMouseDrags.size &&
            profile.tourBoxMouseDrags.all { it.id.isNotBlank() }) { "模拟鼠标拖拽标识重复或为空" }
        profile.tourBoxMouseDrags.forEach(::validateMouseDrag)
        profile.tourBoxMouseDrags.forEachIndexed { index, drag ->
            require(profile.tourBoxMouseDrags.drop(index + 1).none(drag::conflictsWith)) {
                "同一应用中，同一个按住键和旋钮不能重复配置模拟鼠标拖拽"
            }
        }
        require(profile.scopedPlans.distinctBy { it.deviceId to it.packageName }.size == profile.scopedPlans.size) { "设备方案范围重复" }
        profile.scopedPlans.forEach { group ->
            require(group.deviceId in devices && (group.packageName == null || packagePattern.matches(group.packageName))) { "方案范围无效" }
            require(group.plans.distinctBy { it.id }.size == group.plans.size &&
                group.plans.distinctBy { it.name }.size == group.plans.size &&
                group.plans.any { it.id == group.activeId && it.rules.isEmpty() }) { "方案重复或活动方案无效" }
            group.plans.forEach { plan ->
                require(plan.id.isNotBlank() && plan.name.isNotBlank() && plan.rules.all(group::owns)) { "方案名称或映射范围无效" }
                require(plan.rules.distinctBy { it.trigger.normalized() }.size == plan.rules.size) { "方案内触发键重复" }
            }
        }
        val allRules = profile.allRules
        require(allRules.map { it.id }.toSet().size == allRules.size) { "映射标识重复" }
        allRules.forEach { rule ->
            require(rule.id.isNotBlank()) { "映射标识为空" }
            require(rule.packageName == null || packagePattern.matches(rule.packageName)) { "应用包名无效" }
            val device = requireNotNull(devices[rule.deviceId]) { "映射缺少关联设备" }
            validateSendMode(rule)
            rule.actions.forEach { action ->
                validateTrigger(rule.trigger, device, action)
                if (action is OutputAction.Q36MotionDial) {
                    require(device.supportsQ36MotionDial(rule.trigger, rule.sendMode)) {
                        "体感旋钮需要外接 HID 设备，并使用实体按键、按下触发和标准发送"
                    }
                }
                if (action is OutputAction.GyroMouseDrag) {
                    require(device.supportsGyroMouseDrag(rule.trigger, rule.sendMode)) {
                        "体感鼠标需要外接 HID 设备，并使用实体按键、按下触发和标准发送"
                    }
                }
                if (action is OutputAction.PendingTouch) {
                    require(rule.packageName != null && action.label.isNotBlank()) { "待重录映射缺少应用或按键名称" }
                }
                if (action is OutputAction.OpenMenu) require(action.menuId in menus) { "映射引用的菜单不存在" }
                if (action is OutputAction.OpenMenu && action.gyroWheel) {
                    require(isGyroButtonKeyCode(action.wheelSelectionButtonCode)) { "工具轮内圈切换键无效" }
                    val trigger = rule.trigger.control as? InputControl.Key
                    val triggerCode = trigger?.keyCode
                    require(action.wheelSelectionButtonCode == 0 || action.wheelSelectionButtonCode != triggerCode) {
                        "工具轮内圈切换键不能与触发键相同"
                    }
                }
                validateAction(action, rule.packageName)
            }
        }
        val rulesByDevice = profile.rules.groupBy { it.deviceId }
        rulesByDevice.values.forEach { rules ->
            require(rules.map { it.packageName to it.trigger.normalized() }.toSet().size == rules.size) {
                "同一设备和应用范围内已经有这个触发键"
            }
        }
        profile.devices.forEach { device ->
            val scopes = (device.ruleAliases() + device.id).flatMap { rulesByDevice[it].orEmpty() }
                .filter { it.enabled }.groupBy { it.packageName }
            val global = scopes[null].orEmpty().associateBy { it.trigger.normalized() }
            checkPrefixes(global.values)
            scopes.forEach { (packageName, overrides) ->
                if (packageName != null) {
                    val local = overrides.associateBy { it.trigger.normalized() }
                    checkPrefixes((global + local).values)
                }
            }
        }
    }

    private fun validateSendMode(rule: Rule) {
        val trigger = rule.trigger
        when (rule.sendMode) {
            SendMode.STANDARD, SendMode.RELEASE -> require(rule.extraActions.isEmpty()) { "当前触发方式仅支持一个动作" }
            SendMode.AB -> {
                require(trigger.gesture == TriggerGesture.PRESS && trigger.prefixControl == null &&
                    !trigger.control.isRotation) { "AB 模式仅支持单个实体键单击" }
                require(rule.extraActions.size == 1) { "AB 模式需要按下和松手两个动作" }
            }
            SendMode.ROTATION -> require(rule.extraActions.isNotEmpty()) { "轮换模式至少需要两个动作" }
        }
        if (rule.sendMode == SendMode.STANDARD) return
        require(OutputAction.Passthrough !in rule.actions) { "原键透传仅支持标准模式" }
        require(rule.actions.none { it is OutputAction.KeyStroke && it.mode == KeyMode.KEYBOARD }) {
            "普通键盘输出仅支持标准触发方式"
        }
        if (rule.sendMode == SendMode.RELEASE || rule.sendMode == SendMode.AB) {
            require(trigger.gesture != TriggerGesture.LONG_PRESS) { "抬起发送不支持长按手势" }
            require(rule.actions.none { it is OutputAction.KeyStroke && it.mode != KeyMode.TAP }) {
                "抬起发送和 AB 模式仅支持点按输出"
            }
        }
    }

    private fun validateMouseDrag(drag: TourBoxMouseDragBinding) {
        require(!drag.modifier.rotary && TourBoxControl.entries.any {
            it.code == drag.modifier.code && !it.rotary
        }) { "模拟鼠标拖拽的按住键无效" }
        require(drag.stepsPerDetent in 1..8) { "模拟鼠标拖拽步进必须在 1 到 8 格之间" }
        require(drag.anchors.distinctBy { it.packageName to it.layout }.size == drag.anchors.size) {
            "同一应用和窗口布局只能保存一个拖拽起点"
        }
        drag.anchors.forEach { anchor ->
            require(packagePattern.matches(anchor.packageName)) { "模拟鼠标拖拽的应用包名无效" }
            require(anchor.referenceWidthPx >= 2 && anchor.referenceHeightPx >= 2) {
                "模拟鼠标拖拽起点缺少有效的参考窗口尺寸"
            }
            require(anchor.point.x.isFinite() && anchor.point.y.isFinite() &&
                anchor.point.x in 0f..1f && anchor.point.y in 0f..1f) {
                "模拟鼠标拖拽起点超出窗口范围"
            }
        }
    }

    private fun validateMouseDrag(anchors: List<MouseDragAnchor>, speed: Int, label: String) {
        require(speed in 80..600) { "${label}速度必须在 80 到 600 之间" }
        require(anchors.distinctBy { it.packageName to it.layout }.size == anchors.size) {
            "${label}同一应用和窗口布局只能保存一个拖拽起点"
        }
        anchors.forEach { anchor ->
            require(packagePattern.matches(anchor.packageName)) { "${label}的应用包名无效" }
            require(anchor.referenceWidthPx >= 2 && anchor.referenceHeightPx >= 2) {
                "${label}起点缺少有效的参考窗口尺寸"
            }
            require(anchor.point.x.isFinite() && anchor.point.y.isFinite() &&
                anchor.point.x in 0f..1f && anchor.point.y in 0f..1f) {
                "${label}起点超出窗口范围"
            }
        }
    }

    private fun checkPrefixes(rules: Collection<Rule>) {
        val abKeys = rules.filter { it.sendMode == SendMode.AB }.map { it.trigger.control.normalized() }.toSet()
        require(rules.none {
            it.sendMode != SendMode.AB && (
                it.trigger.control.normalized() in abKeys ||
                    it.trigger.prefixControl?.normalized() in abKeys
                )
        }) {
            "AB 模式的按键不能同时用于其他手势或组合键"
        }
        val prefixes = rules.filter { it.action != OutputAction.Passthrough }
            .mapNotNullTo(mutableSetOf()) { it.trigger.prefixControl?.normalized() }
        require(rules.none { rule ->
            rule.trigger.prefixControl == null && rule.trigger.control.normalized() in prefixes &&
                (rule.action == OutputAction.Passthrough || rule.trigger.gesture == TriggerGesture.LONG_PRESS ||
                    rule.sendMode == SendMode.AB ||
                    rule.actions.any { action ->
                        action is OutputAction.Q36MotionDial || action is OutputAction.GyroMouseDrag ||
                            action is OutputAction.KeyStroke && action.mode != KeyMode.TAP
                    })
        }) {
            "作为组合前缀的单键仅支持松开后触发的动作"
        }
    }

    private fun validateTrigger(trigger: Trigger, device: DeviceIdentity, action: OutputAction) {
        require(trigger.prefix == null || trigger.tourBoxPrefix == null) { "组合只能有一个前缀" }
        when (val control = trigger.control) {
            is InputControl.Key -> {
                require(device.transport == Transport.HID && isPhysicalKeyCode(control.keyCode) && control.scanCode >= 0) { "实体按键无效" }
                require(trigger.tourBoxPrefix == null) { "组合键必须使用同一设备的控件" }
                trigger.prefix?.let { prefix ->
                    require(!prefix.isRotation && isPhysicalKeyCode(prefix.keyCode) && prefix.keyCode != control.keyCode && prefix.scanCode >= 0) { "组合前缀无效" }
                }
            }
            is InputControl.TourBox -> {
                require(device.transport != Transport.HID && control.code in 0..255) { "TourBox 控件无效" }
                require(trigger.prefix == null) { "组合键必须使用同一设备的控件" }
                trigger.tourBoxPrefix?.let { prefix ->
                    require(!prefix.rotary && prefix.code in 0..255 && prefix.code != control.code) { "TourBox 组合前缀无效" }
                }

            }
        }
        if (trigger.control.isRotation) {
            require(action !is OutputAction.KeyStroke || action.mode == KeyMode.TAP) { "旋钮只支持点按输出" }
            require(trigger.gesture != TriggerGesture.LONG_PRESS) { "旋钮方向没有持续按住状态，不能设置长按触发" }
        }
        require(action != OutputAction.Passthrough || trigger.gesture == TriggerGesture.PRESS) {
            "原键透传只支持按下触发"
        }
    }

    private fun validateAction(action: OutputAction, packageName: String?) {
        when (action) {
            is OutputAction.OpenMenu -> require(isGyroButtonKeyCode(action.wheelSelectionButtonCode)) {
                "工具轮内圈切换键无效"
            }
            OutputAction.Passthrough, is OutputAction.System, is OutputAction.PendingTouch -> Unit
            is OutputAction.KeyStroke -> {
                validateKeys(action.keys)
                require(action.holdDelayMs in 100..2_000 && action.intervalMs in 50..1_000) { "连发间隔超出范围" }
            }
            is OutputAction.Q36MotionDial -> {
                validateKeys(action.leftKeys)
                validateKeys(action.rightKeys)
            }
            is OutputAction.GyroMouseDrag -> validateMouseDrag(action.anchors, action.speed, "体感鼠标")
            is OutputAction.Macro -> {
                require(action.steps.size in 1..50 && action.steps.any { it is MacroStep.Keys }) { "宏需要至少一个键盘步骤，最多 50 步" }
                val waits = action.steps.filterIsInstance<MacroStep.Wait>()
                require(waits.all { it.millis in 0..5_000 } && waits.sumOf { it.millis } <= 60_000) { "宏等待时间超出范围" }
                action.steps.filterIsInstance<MacroStep.Keys>().forEach { validateKeys(it.keys) }
            }
            is OutputAction.Touch -> {
                require(packageName != null && packagePattern.matches(packageName) && action.variants.isNotEmpty() &&
                    action.variants.all { it.packageName == packageName } &&
                    action.variants.map { it.layout }.distinct().size == action.variants.size) { "触屏动作须绑定应用，每种布局只能保留一组录制" }
                action.variants.forEach(::validateTouchVariant)
            }
        }
    }

    private fun validateKeys(keys: List<Int>) {
        require(validKeyboardKeys(keys)) { "键盘动作包含无效或重复键码" }
    }

    internal fun validKeyboardKeys(keys: List<Int>): Boolean =
        keys.size in 1..8 && keys.all { it in 1..1024 } && keys.distinct().size == keys.size
}
