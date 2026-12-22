package com.knj.keyweave.bridge.service

import android.os.Build
import android.os.IBinder
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import com.knj.keyweave.bridge.PlannedKeyEvent
import java.lang.reflect.Method

internal class ReflectionInputEventGateway {
    private val inputManager: Any by lazy {
        val serviceManager = Class.forName("android.os.ServiceManager")
        val inputBinder = serviceManager
            .getMethod("getService", String::class.java)
            .invoke(null, "input") as IBinder

        val stub = Class.forName("android.hardware.input.IInputManager\$Stub")
        stub.getMethod("asInterface", IBinder::class.java).invoke(null, inputBinder)
            ?: error("IInputManager.asInterface returned null")
    }

    private val injectMethod: Method by lazy {
        val manager = Class.forName("android.hardware.input.IInputManager")
        val int = Int::class.javaPrimitiveType
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.getMethod("injectInputEventToTarget", InputEvent::class.java, int, int)
        } else {
            manager.getMethod("injectInputEvent", InputEvent::class.java, int)
        }
    }

    fun warmUp(): Boolean = runCatching {
        inputManager
        injectMethod
    }.isSuccess

    fun inject(event: PlannedKeyEvent, targetUid: Int): Boolean = runCatching {
        val keyEvent = event.toAndroidKeyEvent()
        val mode = INJECT_INPUT_EVENT_MODE_WAIT_FOR_RESULT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            injectMethod.invoke(inputManager, keyEvent, mode, targetUid) == true
        } else {
            injectMethod.invoke(inputManager, keyEvent, mode) == true
        }
    }.getOrDefault(false)

    companion object {
        private const val INJECT_INPUT_EVENT_MODE_WAIT_FOR_RESULT = 1
    }
}

internal fun PlannedKeyEvent.toAndroidKeyEvent(): KeyEvent = KeyEvent(
    downTime,
    eventTime,
    action,
    keyCode,
    repeatCount,
    metaState,
    KeyCharacterMap.VIRTUAL_KEYBOARD,
    0,
    KeyEvent.FLAG_FROM_SYSTEM or flags,
    InputDevice.SOURCE_KEYBOARD,
)
