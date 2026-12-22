package com.knj.keyweave.ui

import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/** Captures one chord from physical key-downs until every key has been released. */
internal class OutputShortcutKeyCapture {
    var isCapturing by mutableStateOf(false)
        private set

    var capturedKeys by mutableStateOf(emptyList<Int>())
        private set

    var error by mutableStateOf<String?>(null)
        private set

    private val pressedKeys = linkedSetOf<PhysicalKey>()
    private val recordedCodes = linkedSetOf<Int>()
    private var captureDeviceId: Int? = null
    private var invalidChord = false

    fun begin() {
        reset()
        capturedKeys = emptyList()
        error = null
        isCapturing = true
    }

    fun cancel() {
        reset()
        isCapturing = false
        capturedKeys = emptyList()
        error = null
    }

    fun stopForFocusLoss() {
        if (!isCapturing) return
        reset()
        isCapturing = false
        error = "焦点已离开录入窗口，请重新开始。"
    }

    fun record(event: KeyEvent): Boolean {
        if (!isCapturing || event.keyCode == KeyEvent.KEYCODE_BACK ||
            event.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD
        ) return false

        if (event.isCanceled) {
            cancel()
            error = "按键录入已中断，请重新开始。"
            return true
        }

        val physicalKey = PhysicalKey(event.deviceId, event.keyCode)
        when (event.action) {
            KeyEvent.ACTION_DOWN -> recordKeyDown(event, physicalKey)
            KeyEvent.ACTION_UP -> recordKeyUp(physicalKey)
        }
        return true
    }

    private fun recordKeyDown(event: KeyEvent, physicalKey: PhysicalKey) {
        if (event.repeatCount > 0 || physicalKey in pressedKeys) return
        if (captureDeviceId != null && captureDeviceId != event.deviceId) {
            invalidChord = true
            error = "组合键必须来自同一台设备。"
            return
        }

        captureDeviceId = event.deviceId
        pressedKeys += physicalKey
        if (event.keyCode !in 1..1024) {
            invalidChord = true
            error = "按键码超出支持范围 1–1024。"
        } else if (event.keyCode !in recordedCodes && recordedCodes.size == 8) {
            invalidChord = true
            error = "组合键最多支持 8 个不同按键。"
        } else {
            recordedCodes += event.keyCode
            error = null
        }
    }

    private fun recordKeyUp(physicalKey: PhysicalKey) {
        pressedKeys -= physicalKey
        if (pressedKeys.isNotEmpty()) return

        captureDeviceId = null
        if (invalidChord) {
            recordedCodes.clear()
            invalidChord = false
            error = "本次组合键无法录入，请重新按键。"
            return
        }
        if (recordedCodes.isEmpty()) return

        capturedKeys = recordedCodes.toList()
        recordedCodes.clear()
        isCapturing = false
    }

    private fun reset() {
        pressedKeys.clear()
        recordedCodes.clear()
        captureDeviceId = null
        invalidChord = false
    }

    private data class PhysicalKey(val deviceId: Int, val keyCode: Int)
}

/** Record in the window hosting the chooser, including an inline workbench editor. */
@Composable
internal fun OutputShortcutWindowKeyCapture(
    capturing: Boolean,
    onKeyEvent: (KeyEvent) -> Boolean,
    onCaptureFocusLost: () -> Unit,
) {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window ?: LocalActivity.current?.window
    val handler by rememberUpdatedState(onKeyEvent)
    val clearCapture by rememberUpdatedState(onCaptureFocusLost)

    LaunchedEffect(window, capturing) {
        if (capturing) window?.decorView?.let { decor ->
            (decor.findFocus() ?: decor).requestFocusFromTouch()
        }
    }

    DisposableEffect(window, capturing) {
        if (!capturing || window == null) return@DisposableEffect onDispose { }
        val previous = window.callback ?: return@DisposableEffect onDispose { }
        val callback = object : Window.Callback by previous {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                handler(event) || previous.dispatchKeyEvent(event)

            override fun onWindowFocusChanged(hasFocus: Boolean) {
                if (!hasFocus) clearCapture()
                previous.onWindowFocusChanged(hasFocus)
            }
        }
        window.callback = callback
        onDispose {
            if (window.callback === callback) window.callback = previous
            clearCapture()
        }
    }
}
