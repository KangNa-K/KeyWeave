package com.knj.keyweave.bridge.service

import android.os.Build
import android.os.IBinder
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import com.knj.keyweave.bridge.PlannedMotionEvent
import com.knj.keyweave.bridge.PlannedKeyEvent
import java.lang.reflect.InvocationTargetException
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

    private val injectToTargetMethod: Method? by lazy {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return@lazy null
        runCatching {
            Class.forName("android.hardware.input.IInputManager").getMethod(
                "injectInputEventToTarget", InputEvent::class.java,
                Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            )
        }.getOrNull()
    }

    private val setActionButton: Method? by lazy {
        runCatching { MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType) }.getOrNull()
    }

    private val setDisplayId: Method? by lazy {
        runCatching { MotionEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType) }.getOrNull()
    }

    internal val supportsTargetedMouseInjection: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            injectToTargetMethod != null && setActionButton != null && setDisplayId != null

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

    internal fun injectMouse(
        event: PlannedMotionEvent,
        buttonState: Int,
        actionButton: Int,
        targetUid: Int,
    ): MouseDragExecutor.Injection {
        val inject = injectToTargetMethod ?: return MouseDragExecutor.Injection.REJECTED
        val setDisplay = setDisplayId ?: return MouseDragExecutor.Injection.REJECTED
        val setButton = setActionButton ?: return MouseDragExecutor.Injection.REJECTED
        val properties = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
        val coordinates = MotionEvent.PointerCoords().apply {
            x = event.x
            y = event.y
            pressure = if (buttonState == 0) 0f else 1f
        }
        val motion = MotionEvent.obtain(
            event.downTime, event.eventTime, event.action, 1,
            arrayOf(properties), arrayOf(coordinates),
            0, buttonState, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        return try {
            setDisplay.invoke(motion, Display.DEFAULT_DISPLAY)
            if (actionButton != 0) setButton.invoke(motion, actionButton)
            val delivered = inject.invoke(
                inputManager, motion, INJECT_INPUT_EVENT_MODE_WAIT_FOR_RESULT, targetUid,
            ) as Boolean
            if (delivered) MouseDragExecutor.Injection.DELIVERED else MouseDragExecutor.Injection.UNKNOWN
        } catch (error: InvocationTargetException) {
            when (error.cause) {
                is IllegalArgumentException, is SecurityException -> MouseDragExecutor.Injection.REJECTED
                else -> MouseDragExecutor.Injection.UNKNOWN
            }
        } catch (_: ReflectiveOperationException) {
            MouseDragExecutor.Injection.UNKNOWN
        } finally {
            motion.recycle()
        }
    }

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
