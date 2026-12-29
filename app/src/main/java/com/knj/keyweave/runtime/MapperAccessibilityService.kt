package com.knj.keyweave.runtime

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.knj.keyweave.MapperApplication
import com.knj.keyweave.touch.TouchRecorder
import com.knj.keyweave.touch.MouseDragOriginPicker
import com.knj.keyweave.touch.TouchReplayer

class MapperAccessibilityService : AccessibilityService() {
    private val runtime get() = (application as MapperApplication).runtime
    private var registered = false
    private lateinit var resolver: FocusResolver
    internal lateinit var replayer: TouchReplayer
        private set
    internal lateinit var recorder: TouchRecorder
        private set
    internal lateinit var originPicker: MouseDragOriginPicker
        private set

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            runtime.onFocusEvent()
            if (intent.action == Intent.ACTION_SCREEN_ON) runtime.reevaluateJoyConSleepOnWake()
        }
    }
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            resolver.clearPackageCache()
            runtime.onFocusEvent()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        resolver = FocusResolver(this)
        replayer = TouchReplayer(this, ::resolveFocus)
        recorder = TouchRecorder(this, ::resolveFocus, replayer)
        originPicker = MouseDragOriginPicker(this, ::resolveFocus)
        if (!registered) {
            androidx.core.content.ContextCompat.registerReceiver(this, receiver, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            androidx.core.content.ContextCompat.registerReceiver(this, packageReceiver, IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
        }
        runtime.attach(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { if (registered) runtime.onFocusEvent() }
    override fun onKeyEvent(event: KeyEvent): Boolean = registered && runtime.handleKey(event)
    override fun onInterrupt() { runtime.interrupt(this) }

    internal fun resolveFocus(): WindowTarget? = runCatching { resolver.resolve() }.getOrNull()

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        if (!registered) return
        if (::originPicker.isInitialized) originPicker.cancel()
        runtime.detach(this)
        unregisterReceiver(receiver)
        unregisterReceiver(packageReceiver)
        registered = false
    }
}
