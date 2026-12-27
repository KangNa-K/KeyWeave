package com.knj.keyweave.runtime

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.InputDevice

/** Reads only the sensor exposed by a particular input device. */
internal class GamepadGyroscope(
    private val onAcceleration: (Int, Float, Float, Float, Long) -> Unit = { _, _, _, _, _ -> },
    private val onSample: (Int, Float, Float, Float, Long) -> Unit,
) {
    private data class Registration(
        val manager: SensorManager,
        val sensor: Sensor,
        val accelerationSensor: Sensor?,
        val listener: SensorEventListener,
    )

    private val registrations = mutableMapOf<Int, Registration>()

    fun available(deviceId: Int): Boolean = sensorFor(deviceId) != null

    fun start(deviceId: Int): Boolean {
        if (deviceId in registrations) return true
        val (manager, sensor) = runCatching { sensorFor(deviceId) }.getOrNull() ?: return false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.size < 3 || event.timestamp <= 0) return
                if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                    onAcceleration(deviceId, event.values[0], event.values[1], event.values[2], event.timestamp)
                } else {
                    val raw = event.sensor.type == Sensor.TYPE_GYROSCOPE_UNCALIBRATED
                    if (raw && event.values.size < 6) return
                    fun value(i: Int) = event.values[i] - if (raw) event.values[i + 3] else 0f
                    val x = value(0)
                    val y = value(1)
                    val z = value(2)
                    if (x.isFinite() && y.isFinite() && z.isFinite()) onSample(deviceId, x, y, z, event.timestamp)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (!runCatching { manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME) }.getOrDefault(false)) return false
        val accelerationSensor = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (accelerationSensor != null) {
            runCatching { manager.registerListener(listener, accelerationSensor, SensorManager.SENSOR_DELAY_GAME) }
        }
        registrations[deviceId] = Registration(manager, sensor, accelerationSensor, listener)
        return true
    }

    fun stop(deviceId: Int) {
        registrations.remove(deviceId)?.let { it.manager.unregisterListener(it.listener) }
    }

    fun stopAll() {
        registrations.keys.toList().forEach(::stop)
    }

    private fun sensorFor(deviceId: Int): Pair<SensorManager, Sensor>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val manager = InputDevice.getDevice(deviceId)?.sensorManager ?: return null
        val sensor = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
            ?: manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE_UNCALIBRATED)
            ?: return null
        return manager to sensor
    }
}
