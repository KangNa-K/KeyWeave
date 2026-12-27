package com.knj.keyweave.bridge

import android.hardware.input.InputManager
import android.os.Binder
import android.os.Handler
import android.os.Looper
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardBridgeLifecycleTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = DeviceIdentity("gyro-test", "Test Gyroscope", Transport.HID)

    @Test
    fun bridgeLossClosesEveryGyroAndCancelsSuspendedReaders() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            instrumentation.runOnMainSync {
                val bridge = KeyboardBridge(context, scope)
                val gyros = gyros(bridge)
                val messages = mutableListOf<String>()
                val readers = List(2) {
                    val probe = InputProbe(
                        context.getSystemService(InputManager::class.java),
                        Handler(Looper.getMainLooper()), device, Binder(), messages::add, gyroOnly = true,
                    )
                    val job = scope.launch { awaitCancellation() }
                    // Reproduce an active reader without requiring a physical gyro or Shizuku service.
                    InputProbe::class.java.getDeclaredField("job").apply { isAccessible = true }.set(probe, job)
                    val detach: () -> Unit = { gyros.remove(probe) }
                    InputProbe::class.java.getDeclaredField("detach").apply { isAccessible = true }.set(probe, detach)
                    gyros.add(probe)
                    probe to job
                }

                KeyboardBridge::class.java.getDeclaredMethod("clear", Boolean::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(bridge, false)

                assertTrue(readers.all { (probe, job) -> probe.closed && job.isCancelled })
                assertTrue(gyros.isEmpty())
                assertEquals(List(2) { "Shizuku 桥接已断开" }, messages)
                readers.forEach { (probe, _) -> probe.disconnect() }
                assertEquals(2, messages.size)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun closingBeforeQueuedGyroStartupLeavesNoTrackedReader() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        lateinit var bridge: KeyboardBridge
        lateinit var probe: InputProbe
        try {
            instrumentation.runOnMainSync {
                bridge = KeyboardBridge(context, scope)
                probe = bridge.startGyro(device) {}
                probe.close()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertTrue(probe.closed)
                assertTrue(gyros(bridge).isEmpty())
            }
        } finally {
            scope.cancel()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun gyros(bridge: KeyboardBridge): MutableSet<InputProbe> =
        KeyboardBridge::class.java.getDeclaredField("gyros").apply { isAccessible = true }
            .get(bridge) as MutableSet<InputProbe>
}
