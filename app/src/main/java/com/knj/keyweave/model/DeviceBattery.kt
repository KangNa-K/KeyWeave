package com.knj.keyweave.model

data class DeviceBattery(
    val percent: Int? = null,
    val chargeState: ChargeState? = null,
    val approximate: Boolean = false,
    val joyConLevel: JoyConLevel? = null,
    val tourBoxLevel: TourBoxLevel? = null,
) {
    init {
        require(listOfNotNull(percent, joyConLevel, tourBoxLevel).size == 1)
        require(percent == null || percent in 0..100)
    }

    enum class ChargeState { CHARGING, DISCHARGING, NOT_CHARGING, FULL }
    enum class JoyConLevel(val estimatedPercent: Int) {
        EMPTY(0), CRITICAL(25), LOW(50), MEDIUM(75), FULL(100),
    }
    enum class TourBoxLevel { FULL, HIGH, MEDIUM, LOW, CRITICAL }
}

internal fun joyConBattery(status: Int): DeviceBattery? {
    if (status !in 0..255) return null
    val level = DeviceBattery.JoyConLevel.entries.getOrNull(status shr 5) ?: return null
    return DeviceBattery(
        joyConLevel = level,
        chargeState = DeviceBattery.ChargeState.CHARGING.takeIf { status and 0x10 != 0 },
    )
}

data class JoyConBatterySample(val status: Int, val voltageMillivolts: Int?) {
    val level: DeviceBattery.JoyConLevel? get() = joyConBattery(status)?.joyConLevel
    val charging: Boolean get() = status and 0x10 != 0
}

internal object BluetoothBatteryLevel {
    const val SERVICE_UUID = "0000180f-0000-1000-8000-00805f9b34fb"
    const val LEVEL_UUID = "00002a19-0000-1000-8000-00805f9b34fb"

    fun parse(value: ByteArray): DeviceBattery? {
        if (value.size != 1) return null
        val percent = value[0].toInt() and 0xff
        return percent.takeIf { it in 0..100 }?.let(::DeviceBattery)
    }
}
