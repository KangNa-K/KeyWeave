package com.knj.keyweave.bridge.service

import android.os.Binder
import android.os.RemoteCallbackList
import android.os.SystemClock
import com.knj.keyweave.bridge.IStylusListener
import com.knj.keyweave.bridge.StylusSnapshot
import com.knj.keyweave.bridge.StylusSnapshotWire
import java.io.Closeable


internal class ShellStylusReader : Closeable {
    private val lock = Any()
    private var closed = false
    private var current: Subscription? = null

    private inner class Subscription {
        var starting = true
        val callbacks = object : RemoteCallbackList<IStylusListener>() {
            override fun onCallbackDied(callback: IStylusListener) = releaseIfEmpty(this@Subscription)
        }
        val session = ReadOnlyStylusSession(
            clock = SystemClock::uptimeMillis,
            onChanged = { notify(this, it) },
            onStopped = {
                synchronized(lock) {
                    callbacks.kill()
                    if (current === this) current = null
                }
            },
        )
    }

    fun listen(listener: IStylusListener?): Boolean = withShellIdentity {
        if (listener == null) return@withShellIdentity false
        val subscription = synchronized(lock) {
            if (closed) return@withShellIdentity false
            current?.let {
                return@withShellIdentity !it.starting && it.session.isRunning && it.callbacks.register(listener)
            }
            Subscription().also {
                if (!it.callbacks.register(listener)) return@withShellIdentity false
                current = it
            }
        }
        val started = subscription.session.start()
        val success = synchronized(lock) {
            subscription.starting = false
            started && !closed && current === subscription && subscription.session.isRunning &&
                subscription.callbacks.registeredCallbackCount > 0
        }
        if (!success) subscription.session.close()
        success
    }

    fun unlisten(listener: IStylusListener?) = withShellIdentity {
        val subscription = synchronized(lock) {
            current?.also { if (listener != null) it.callbacks.unregister(listener) }
        }
        if (subscription != null) releaseIfEmpty(subscription)
    }


    fun read(): LongArray? = synchronized(lock) { current?.session?.snapshot()?.let(StylusSnapshotWire::encode) }

    private fun releaseIfEmpty(subscription: Subscription) {
        val stop = synchronized(lock) {
            if (current !== subscription || subscription.callbacks.registeredCallbackCount > 0) false
            else { current = null; true }
        }
        if (stop) subscription.session.close()
    }

    private fun notify(subscription: Subscription, frame: StylusSnapshot) {
        val targets = synchronized(lock) {
            if (closed || current !== subscription) return
            val count = subscription.callbacks.beginBroadcast()
            try {
                List(count) { subscription.callbacks.getBroadcastItem(it) }
            } finally {
                subscription.callbacks.finishBroadcast()
            }
        }
        val wire = StylusSnapshotWire.encode(frame)
        targets.forEach { listener ->
            try {
                listener.onStylusChanged(wire)
            } catch (_: Exception) {
                subscription.callbacks.unregister(listener)
            }
        }
        releaseIfEmpty(subscription)
    }

    override fun close() {
        val subscription = synchronized(lock) {
            closed = true
            current.also { current = null; it?.callbacks?.kill() }
        }
        subscription?.session?.close()
    }

    private inline fun <T> withShellIdentity(block: () -> T): T {
        val identity = Binder.clearCallingIdentity()
        return try { block() } finally { Binder.restoreCallingIdentity(identity) }
    }
}
