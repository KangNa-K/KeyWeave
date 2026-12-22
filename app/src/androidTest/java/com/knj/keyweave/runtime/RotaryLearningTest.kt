package com.knj.keyweave.runtime

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.MapperApplication
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.Transport
import com.knj.keyweave.tourbox.TourBoxControl
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RotaryLearningTest {
    @Test fun learningRecapturesATourBoxPressAfterItsReleaseWasLost() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtime = (context.applicationContext as MapperApplication).runtime
        val device = DeviceIdentity("stuck-learning-ble", "TourBox Lite", Transport.TOURBOX_BLE)
        val control = InputControl.TourBox(TourBoxControl.TOP.code)
        val input = MapperRuntime::class.java.getDeclaredMethod(
            "handleTourBox", DeviceIdentity::class.java, InputControl.TourBox::class.java,
            Boolean::class.javaPrimitiveType, Long::class.javaPrimitiveType,
        ).apply { isAccessible = true }

        withContext(Dispatchers.Main.immediate) {
            // Simulate a press whose release was lost before the user starts recording.
            input.invoke(runtime, device, control, true, SystemClock.uptimeMillis())
            val result = async(start = CoroutineStart.UNDISPATCHED) { runtime.learn(device.id) }
            input.invoke(runtime, device, control, true, SystemClock.uptimeMillis() + 1)
            try {
                val learned = withTimeout(1_000) { result.await() }
                assertEquals(device, learned.device)
                assertEquals(control, learned.control)
            } finally {
                runtime.cancelLearn()
                result.cancel()
            }
        }
    }

    @Test fun delayedRotaryInputStillCompletesLearningAndProbe() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtime = (context.applicationContext as MapperApplication).runtime
        val control = InputControl.TourBox(TourBoxControl.KNOB_CW.code, rotary = true)
        val input = MapperRuntime::class.java.getDeclaredMethod(
            "handleTourBox", DeviceIdentity::class.java, InputControl.TourBox::class.java,
            Boolean::class.javaPrimitiveType, Long::class.javaPrimitiveType,
        ).apply { isAccessible = true }

        withContext(Dispatchers.Main.immediate) {
            val devices = listOf(
                DeviceIdentity("learning-usb", "TourBox", Transport.TOURBOX_USB),
                DeviceIdentity("learning-ble", "TourBox", Transport.TOURBOX_BLE),
            )
            for (device in devices) {
                // Exercise unrestricted capture, device filtering and the transport alias used by older mappings.
                for (filter in listOf(null, device.id, device.ruleAliases().single())) {
                    for (probe in listOf(false, true)) {
                        val result = async(start = CoroutineStart.UNDISPATCHED) { runtime.learn(filter, probe) }
                        val receivedAt = SystemClock.uptimeMillis() - 100
                        try {
                            if (filter != null) {
                                val unrelated = DeviceIdentity("other", "Keyboard", Transport.HID)
                                input.invoke(runtime, unrelated, control, true, receivedAt)
                                input.invoke(runtime, unrelated, control, false, receivedAt)
                                assertFalse(result.isCompleted)
                            }
                            input.invoke(runtime, device, control, true, receivedAt)
                            input.invoke(runtime, device, control, false, receivedAt)
                            val learned = withTimeout(1_000) { result.await() }
                            assertEquals(device, learned.device)
                            assertEquals(control, learned.control)
                        } finally {
                            runtime.cancelLearn()
                            result.cancel()
                        }
                    }
                }
            }
        }
    }
}
