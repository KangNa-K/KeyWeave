package com.knj.keyweave.bridge

import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.knj.keyweave.bridge.service.ReflectionInputEventGateway
import com.knj.keyweave.bridge.service.ShellInputProbe
import com.knj.keyweave.bridge.service.ShellStylusReader
import com.knj.keyweave.bridge.IKeyInjection.KEY_OUTPUT_FAILED
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.JoyConRumbleSettings
import com.knj.keyweave.model.JoyConSleepSettings
import com.knj.keyweave.model.Transport

class KeyInjectionService : IKeyInjection.Stub() {
    private var probe: ShellInputProbe? = null
    private val wheels = mutableMapOf<IBinder, ShellInputProbe>()
    private val gyros = mutableMapOf<IBinder, ShellInputProbe>()
    private val sticks = mutableMapOf<IBinder, ShellInputProbe>()
    private val rumbleSessions = mutableMapOf<IBinder, ShellInputProbe>()
    private var probeOwner: IBinder? = null

    @Synchronized
    override fun startInputProbe(
        client: IBinder, descriptor: String, deviceName: String, vendorId: Int, productId: Int,
        listener: IInputProbeListener,
    ): Boolean {
        if (client != this.client || !client.isBinderAlive) return false
        probe?.close()
        val device = DeviceIdentity(descriptor, deviceName, Transport.HID, vendorId, productId)
        val owner = listener.asBinder()
        val next = ShellInputProbe(device, listener::onUpdate, onClosed = {
            synchronized(this) {
                if (probeOwner == owner) {
                    probeOwner = null
                    probe = null
                }
            }
        })
        probeOwner = owner
        probe = next
        next.start()
        return true
    }

    @Synchronized
    override fun startWheels(
        client: IBinder, descriptor: String, deviceName: String, vendorId: Int, productId: Int,
        listener: IInputProbeListener,
    ): Boolean {
        if (client != this.client || !client.isBinderAlive) return false
        val device = DeviceIdentity(descriptor, deviceName, Transport.HID, vendorId, productId)
        val owner = listener.asBinder()
        if (owner in wheels) return false
        val next = ShellInputProbe(device, listener::onUpdate, onClosed = {
            synchronized(this) { wheels.remove(owner) }
        }, wheelsOnly = true)
        wheels[owner] = next
        next.start()
        return true
    }

    @Synchronized
    override fun startGyro(
        client: IBinder, descriptor: String, deviceName: String, vendorId: Int, productId: Int,
        listener: IInputProbeListener,
    ): Boolean {
        if (client != this.client || !client.isBinderAlive) return false
        val device = DeviceIdentity(descriptor, deviceName, Transport.HID, vendorId, productId)
        val owner = listener.asBinder()
        if (owner in gyros) return false
        val next = ShellInputProbe(device, listener::onUpdate, onClosed = {
            synchronized(this) { gyros.remove(owner) }
        }, gyroOnly = true)
        gyros[owner] = next
        next.start()
        return true
    }

    @Synchronized
    override fun startStick(
        client: IBinder, descriptor: String, deviceName: String, vendorId: Int, productId: Int,
        listener: IInputProbeListener,
    ): Boolean {
        if (client != this.client || !client.isBinderAlive) return false
        val device = DeviceIdentity(descriptor, deviceName, Transport.HID, vendorId, productId)
        val owner = listener.asBinder()
        if (owner in sticks) return false
        val next = ShellInputProbe(device, listener::onUpdate, onClosed = {
            synchronized(this) { sticks.remove(owner) }
        }, stickOnly = true)
        sticks[owner] = next
        next.start()
        return true
    }

    @Synchronized
    override fun startJoyConRumble(
        client: IBinder, descriptor: String, deviceName: String, vendorId: Int, productId: Int,
        runtimeId: Int, listener: IInputProbeListener,
    ): Boolean {
        if (client != this.client || !client.isBinderAlive || vendorId != 0x057e ||
            productId !in 0x2006..0x2007 || runtimeId < 0 || descriptor.isBlank() || deviceName.isBlank()
        ) return false
        val owner = listener.asBinder()
        if (owner in rumbleSessions) return false
        val device = DeviceIdentity(descriptor, deviceName, Transport.HID, vendorId, productId)
        val next = ShellInputProbe(device, listener::onUpdate, onClosed = {
            synchronized(this) { rumbleSessions.remove(owner) }
        }, rumbleRuntimeId = runtimeId)
        rumbleSessions[owner] = next
        next.start()
        return true
    }

    @Synchronized
    override fun pulseJoyCon(
        client: IBinder, listener: IInputProbeListener, lowAmplitudeCode: Int, highAmplitudeCode: Int,
        durationMs: Int, requestedAtMs: Long,
    ): Boolean {
        if (client != this.client || !client.isBinderAlive ||
            lowAmplitudeCode !in 0..JoyConRumbleSettings.MAX_AMPLITUDE_CODE ||
            highAmplitudeCode !in 0..JoyConRumbleSettings.MAX_AMPLITUDE_CODE ||
            durationMs !in JoyConRumbleSettings.MIN_DURATION_MS..JoyConRumbleSettings.MAX_DURATION_MS
        ) return false
        return rumbleSessions[listener.asBinder()]
            ?.pulseRumble(lowAmplitudeCode, highAmplitudeCode, durationMs, requestedAtMs) == true
    }

    @Synchronized
    override fun cancelJoyConRumble(client: IBinder, listener: IInputProbeListener) {
        if (client == this.client) rumbleSessions[listener.asBinder()]?.cancelRumble()
    }

    @Synchronized
    override fun stopJoyConRumble(client: IBinder, listener: IInputProbeListener) {
        if (client == this.client) rumbleSessions[listener.asBinder()]?.close()
    }

    override fun configureJoyConSleep(
        client: IBinder, listener: IInputProbeListener, runtimeId: Int, idleMinutes: Int, inUse: Boolean,
    ) {
        if (idleMinutes != 0 && idleMinutes !in JoyConSleepSettings.durations) return
        val stream = synchronized(this) {
            if (client != this.client || !client.isBinderAlive) return
            wheels[listener.asBinder()]
        }
        stream?.configureJoyConSleep(runtimeId, idleMinutes, inUse)
    }

    private fun stopReaders() {
        rumbleSessions.values.toList().forEach { it.close() }
        probe?.close()
        wheels.values.toList().forEach { it.close() }
        gyros.values.toList().forEach { it.close() }
        sticks.values.toList().forEach { it.close() }
    }

    @Synchronized
    override fun stopInputProbe(listener: IInputProbeListener) {
        wheels[listener.asBinder()]?.close()
        if (probeOwner == listener.asBinder()) probe?.close()
    }

    @Synchronized
    override fun stopGyro(listener: IInputProbeListener) {
        gyros.remove(listener.asBinder())?.close()
    }

    @Synchronized
    override fun stopStick(listener: IInputProbeListener) {
        sticks.remove(listener.asBinder())?.close()
    }

    private val stylus = ShellStylusReader()
    override fun listenStylus(listener: IStylusListener?) =
        synchronized(this) { client != null } && stylus.listen(listener)
    override fun unlistenStylus(listener: IStylusListener?) = stylus.unlisten(listener)
    override fun readStylusSnapshot() = stylus.read()
    private val gateway = ReflectionInputEventGateway()
    private val keys = KeyboardKeyState(SystemClock::uptimeMillis, gateway::inject)
    private var client: IBinder? = null
    private val clientDied = IBinder.DeathRecipient {
        synchronized(this) {
            stopReaders()
            keys.releaseAll()
            client = null
        }
    }

    @Synchronized
    override fun attachClient(client: IBinder): Boolean {
        if (this.client === client) return true
        if (this.client != null) return false
        return runCatching {
            client.linkToDeath(clientDied, 0)
            this.client = client
            true
        }.getOrDefault(false)
    }

    override fun isReady(): Boolean = gateway.warmUp()

    @Synchronized
    override fun press(owner: Long, keyCodes: IntArray, targetUid: Int): Int {
        if (!canInjectKeys(keyCodes, targetUid)) return KEY_OUTPUT_FAILED
        return keys.press(owner, keyCodes, targetUid)
    }

    @Synchronized
    override fun release(owner: Long, sendKeyUps: Boolean): Boolean = keys.release(owner, sendKeyUps)

    @Synchronized
    override fun tap(
        owner: Long, keyCodes: IntArray, targetUid: Int,
        triggerProbe: IBinder?, triggerSlot: Int, triggerAtNanos: Long,
    ): Int {
        if (Build.VERSION.SDK_INT < 34 || !canInjectKeys(keyCodes, targetUid)) return KEY_OUTPUT_FAILED
        if (triggerProbe != null && wheels[triggerProbe]?.isJoyConHeld(triggerSlot, triggerAtNanos) != true) {
            return KEY_OUTPUT_FAILED
        }
        return keys.tap(owner, keyCodes, targetUid) { SystemClock.sleep(18) }
    }

    private fun canInjectKeys(keyCodes: IntArray, targetUid: Int): Boolean =
        client != null && keyCodes.size in 1..8 &&
            keyCodes.all { it in 1..1024 } && keyCodes.distinct().size == keyCodes.size &&
            (Build.VERSION.SDK_INT < 34 || targetUid >= 0)

    @Synchronized
    override fun repeat(owner: Long, repeatCount: Int, flags: Int): Int =
        if (client != null) keys.repeat(owner, repeatCount, flags) else KEY_OUTPUT_FAILED

    @Synchronized
    override fun releaseAll(): Boolean = keys.releaseAll()

    override fun destroy() {
        synchronized(this) { stopReaders() }
        stylus.close()
        releaseAll()
        kotlin.system.exitProcess(0)
    }

}
