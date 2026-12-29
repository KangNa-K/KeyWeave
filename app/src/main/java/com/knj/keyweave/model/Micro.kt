package com.knj.keyweave.model

import com.knj.keyweave.runtime.gamepadScanCode

private val microName = Regex("""(?i)\b8bitdo\s+micro\b""")

internal val DeviceIdentity.isMicro: Boolean
    get() = transport == Transport.HID && (vendorId == 0x2dc8 && productId in 0x9020..0x9021 || microName.containsMatchIn(name))

internal val DeviceIdentity.microKeyboard: Boolean
    get() = productId == 0x9021 || name.contains("keyboard", ignoreCase = true)

internal fun DeviceIdentity.readMicroKeys(settings: HidSettings) = isMicro &&
    (settings.mode == HidMode.SCAN_CODE || settings.mode == HidMode.AUTO && !microKeyboard)

// Android sends a key code alongside the scan. Match the same key as the evdev reader.
internal fun DeviceIdentity.resolveHidKey(settings: HidSettings, signal: InputControl.Key): InputControl.Key? {
    val raw = if (signal.scanCode > 0 && readMicroKeys(settings)) InputControl.Key(0, signal.scanCode) else signal
    val effective = if (isJoyCon2Ble && settings.mode == HidMode.USB_BUTTONS) settings.copy(mode = HidMode.AUTO) else settings
    return effective.resolve(raw)
}

// Linux BTN_DPAD_*, BTN_SOUTH/EAST, BTN_NORTH/WEST, TL/TR, TL2/TR2, SELECT/START.
// Firmware-specific keys can be learned even if they have no default position.
private val microDefaults = listOf(
    InputControl.Key(19, 544), InputControl.Key(20, 545), InputControl.Key(21, 546), InputControl.Key(22, 547),
    InputControl.Key(96, 304), InputControl.Key(97, 305), InputControl.Key(99, 307), InputControl.Key(100, 308),
    InputControl.Key(102, 310), InputControl.Key(103, 311), InputControl.Key(104, 312), InputControl.Key(105, 313),
    InputControl.Key(109, 314), InputControl.Key(108, 315), null, InputControl.Key(110, 316),
)

internal fun DeviceIdentity.padControls(settings: HidSettings): Map<Int, InputControl.Key> = buildMap {
    settings.bindings.filter { it.slot in 1..30 }.forEach { binding ->
        resolveHidKey(settings, binding.signal)?.let { put(binding.slot, it) }
    }
    joyConLayout()?.joyConControls()?.forEach { (slot, signal) ->
        val control = resolveHidKey(settings, signal) ?: return@forEach
        if (slot !in keys && values.none { it.keyCode == control.keyCode }) put(slot, control)
    }
    if (isQ36ProKMode() && settings.q36InputEnabled && settings.mode != HidMode.USB_BUTTONS) {
        (1..16).forEach { slot ->
            val signal = settings.q36SignalForSlot(slot) ?: return@forEach
            val control = settings.resolve(signal) ?: return@forEach
            if (control.keyCode.hidSlot() == null && slot !in keys) put(slot, control)
        }
    }
    if (!readMicroKeys(settings) || microKeyboard) return@buildMap
    microDefaults.forEachIndexed { index, signal ->
        if (signal == null) return@forEachIndexed
        val control = settings.resolve(InputControl.Key(0, signal.scanCode)) ?: return@forEachIndexed
        if (control.keyCode.hidSlot() == null && index + 1 !in keys) put(index + 1, control)
    }
}

internal fun microDefaultForScan(scan: Int) = microDefaults.firstOrNull { it?.scanCode == scan }

// Older AUTO rules stored Android key codes. Prefer the recorded scan over the
// Android layout, which can vary by firmware. Only infer missing scans for known buttons.
internal fun HidSettings.migrateMicroKey(key: InputControl.Key): InputControl.Key? {
    val encoded = gamepadScanCode(key.keyCode)
    if (key.keyCode !in 1..1024 && encoded == null) return key
    val scan = key.scanCode.takeIf { it != 0 } ?: encoded ?: run {
        val matches = bindings.filter { it.signal.keyCode == key.keyCode }
        if (matches.size > 1) return null
        matches.singleOrNull()?.signal?.scanCode
            ?: microDefaults.firstOrNull { it?.keyCode == key.keyCode }?.scanCode
            ?: return key
    }
    return resolve(if (scan == 0) key else InputControl.Key(0, scan)) ?: key
}

internal fun MappingConfig.migrateLegacyMicro(): MappingConfig {
    val auto = HidSettings()
    fun eligible(device: DeviceIdentity): Boolean {
        val settings = hidSettings[device.id] ?: auto
        return settings.mode == HidMode.AUTO && device.readMicroKeys(settings)
    }

    fun migrateRules(rules: List<Rule>, deviceIds: Set<String>): List<Rule> {
        // Reserve existing triggers first, even if a legacy rule comes earlier in the file.
        val occupied = rules.mapTo(mutableSetOf()) { Triple(it.deviceId, it.packageName, it.trigger.normalized()) }
        return rules.map { rule ->
            if (rule.deviceId !in deviceIds) return@map rule
            val settings = hidSettings[rule.deviceId] ?: auto
            val trigger = rule.trigger
            val key = trigger.control as? InputControl.Key ?: return@map rule
            val control = settings.migrateMicroKey(key) ?: key
            val prefix = trigger.prefix?.let(settings::migrateMicroKey) ?: trigger.prefix
            if (control.keyCode == prefix?.keyCode) return@map rule
            val migrated = trigger.copy(control = control, prefix = prefix)
            if (occupied.add(Triple(rule.deviceId, rule.packageName, migrated.normalized()))) {
                rule.copy(trigger = migrated)
            } else rule
        }
    }

    val devices = profiles.flatMap { it.devices }.groupBy { it.id }
    val takeover = pockRefLink.takeover.mapValues { (id, control) ->
        if (control is InputControl.Key && devices[id]?.all(::eligible) == true) {
            (hidSettings[id] ?: auto).migrateMicroKey(control) ?: control
        } else control
    }
    val migrated = profiles.map { profile ->
        val deviceIds = profile.devices.filter(::eligible).mapTo(mutableSetOf()) { it.id }
        if (deviceIds.isEmpty()) return@map profile
        val plans = profile.scopedPlans.map { group ->
            group.copy(plans = group.plans.map { it.copy(rules = migrateRules(it.rules, deviceIds)) })
        }
        val rules = migrateRules(profile.rules, deviceIds)
        profile.copy(rules = profile.compatibleMicroRules(rules), scopedPlans = plans)
    }
    return copy(profiles = migrated, pockRefLink = pockRefLink.copy(takeover = takeover))
}

// A global prefix or AB gesture can collide with an app override even when
// individual triggers are unique. Retry only the affected profile one rule at a time.
private fun Profile.compatibleMicroRules(migrated: List<Rule>): List<Rule> {
    fun valid(candidate: List<Rule>): Boolean = try {
        ConfigValidation.validate(MappingConfig(activeProfileId = id, profiles = listOf(copy(rules = candidate))))
        true
    } catch (_: IllegalArgumentException) {
        false
    }
    if (rules == migrated || valid(migrated)) return migrated
    val accepted = rules.toMutableList()
    migrated.forEachIndexed { index, rule ->
        if (rule != rules[index]) {
            accepted[index] = rule
            if (!valid(accepted)) accepted[index] = rules[index]
        }
    }
    return accepted
}
