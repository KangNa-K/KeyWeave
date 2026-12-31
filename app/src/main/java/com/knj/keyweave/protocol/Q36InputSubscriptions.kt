package com.knj.keyweave.protocol

import com.knj.keyweave.model.DeviceBattery
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal interface Q36InputConnection : Closeable {
    fun close(onClosed: () -> Unit)
    fun readBattery(onRead: (DeviceBattery?) -> Unit) = onRead(null)
}

internal data class Q36BatteryReadResult(val handled: Boolean, val battery: DeviceBattery?)

internal class Q36InputSubscriptions(
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 },
    private val dispatch: (() -> Unit) -> Unit,
) {
    constructor(dispatch: (() -> Unit) -> Unit) : this({ System.nanoTime() / 1_000_000 }, dispatch)

    private val streams = mutableMapOf<String, Stream>()
    private val suspensions = mutableMapOf<String, Int>()

    fun observe(
        descriptor: String,
        open: ((ByteArray) -> Unit, (String) -> Unit) -> Closeable,
        onFrame: (ByteArray) -> Unit,
        onFailure: (String) -> Unit,
        onSuspended: () -> Unit = {},
    ): Closeable {
        val subscriber = Subscriber(onFrame, onFailure, onSuspended)
        fun subscribe() {
            if (subscriber.closed.get()) return
            val existing = streams[descriptor]
            if (existing?.closed == true) {
                existing.afterClose[subscriber] = ::subscribe
                return
            }
            val stream = existing ?: Stream(descriptor, open).also {
                it.paused = suspensions.containsKey(descriptor)
                streams[descriptor] = it
            }
            stream.subscribers.add(subscriber)
            subscriber.stream = stream
            if (existing != null) {
                val frame = stream.latestFrame.takeUnless { stream.paused }
                if (frame != null && nowMillis() - stream.latestFrameAtMillis in 0L..100L) {
                    deliver(subscriber, frame)
                }
                return
            }
            openReader(stream)
        }
        dispatch(::subscribe)
        return Closeable {
            if (subscriber.closed.compareAndSet(false, true)) dispatch { remove(subscriber) }
        }
    }

    suspend fun <T> withSuspended(descriptor: String, action: suspend () -> T): T {
        var reserved = false
        try {
            val readerClosed = suspendCancellableCoroutine<CompletableDeferred<Unit>?> { continuation ->
                dispatch {
                    if (!continuation.isActive) return@dispatch
                    suspensions[descriptor] = (suspensions[descriptor] ?: 0) + 1
                    reserved = true
                    val stream = streams[descriptor]
                    val readerClosed = stream?.readerClosed
                    if (stream != null && !stream.closed && !stream.paused) {
                        stream.paused = true
                        stream.subscribers.toList().forEach { subscriber ->
                            runCatching(subscriber.onSuspended)
                        }
                        closeReader(stream)
                    }
                    continuation.resume(readerClosed)
                }
            }
            readerClosed?.await()
            return action()
        } finally {
            dispatch { if (reserved) releaseSuspension(descriptor) }
        }
    }

    // Called on the same dispatcher as observe and withSuspended.
    fun hasInputReservation(descriptor: String): Boolean {
        val stream = streams[descriptor] ?: return false
        return stream.subscribers.any { !it.closed.get() } || stream.afterClose.keys.any { !it.closed.get() }
    }

    suspend fun readBattery(descriptor: String): Q36BatteryReadResult = suspendCancellableCoroutine { continuation ->
        dispatch {
            if (!continuation.isActive) return@dispatch
            val connection = streams[descriptor]?.reader as? Q36InputConnection
            if (connection == null) {
                continuation.resume(Q36BatteryReadResult(handled = false, battery = null))
                return@dispatch
            }
            connection.readBattery { battery ->
                dispatch {
                    if (continuation.isActive) {
                        continuation.resume(Q36BatteryReadResult(handled = true, battery = battery))
                    }
                }
            }
        }
    }

    private fun openReader(stream: Stream) {
        if (stream.closed || stream.paused || stream.readerClosed != null) return
        val readerClosed = CompletableDeferred<Unit>()
        stream.readerClosed = readerClosed
        val reader = try {
            stream.open({ frame ->
                val receivedAtMillis = nowMillis()
                val copy = frame.copyOf()
                dispatch { deliver(stream, copy, receivedAtMillis) }
            }, { message -> dispatch { finish(stream, message) } })
        } catch (_: CancellationException) {
            finish(stream, null)
            readerReleased(stream, readerClosed)
            return
        } catch (error: Exception) {
            finish(stream, error.message ?: "Q36 实时输入订阅失败")
            readerReleased(stream, readerClosed)
            return
        }
        stream.reader = reader
        if (stream.closed || stream.paused) closeReader(stream)
    }

    private fun deliver(stream: Stream, frame: ByteArray, receivedAtMillis: Long) {
        if (stream.closed || stream.paused) return
        val stick = Q36VendorInputCodec.decodeStick(frame)
        if (stick == null && Q36VendorInputCodec.decodeKeys(frame) == null) return
        if (stick != null) {
            stream.latestFrame = frame
            stream.latestFrameAtMillis = receivedAtMillis
        }
        for (subscriber in stream.subscribers.toList()) {
            deliver(subscriber, frame)
        }
    }

    private fun deliver(subscriber: Subscriber, frame: ByteArray) {
        if (subscriber.closed.get()) return
        try {
            subscriber.onFrame(frame.copyOf())
        } catch (_: CancellationException) {
            if (subscriber.closed.compareAndSet(false, true)) remove(subscriber)
        } catch (error: Exception) {
            if (subscriber.closed.compareAndSet(false, true)) {
                remove(subscriber)
                runCatching { subscriber.onFailure(error.message ?: "Q36 输入回调失败") }
            }
        }
    }

    private fun remove(subscriber: Subscriber) {
        val stream = subscriber.stream ?: return
        subscriber.stream = null
        stream.subscribers.remove(subscriber)
        if (stream.subscribers.isEmpty()) stop(stream)
    }

    private fun finish(stream: Stream, message: String?) {
        if (stream.closed) return
        val subscribers = stream.subscribers.toList()
        stream.subscribers.clear()
        stop(stream)
        for (subscriber in subscribers) {
            subscriber.stream = null
            if (subscriber.closed.compareAndSet(false, true) && message != null) {
                runCatching { subscriber.onFailure(message) }
            }
        }
    }

    private fun stop(stream: Stream) {
        if (stream.closed) return
        stream.closed = true
        stream.latestFrame = null
        closeReader(stream)
    }

    private fun closeReader(stream: Stream) {
        val readerClosed = stream.readerClosed
        if (readerClosed == null) {
            if (stream.closed) released(stream)
            return
        }
        // A reader being opened or closed still owns the same completion signal.
        val reader = stream.reader ?: return
        stream.reader = null
        val onClosed = { dispatch { readerReleased(stream, readerClosed) } }
        runCatching {
            if (reader is Q36InputConnection) reader.close(onClosed) else {
                reader.close()
                onClosed()
            }
        }.onFailure { onClosed() }
    }

    private fun readerReleased(stream: Stream, readerClosed: CompletableDeferred<Unit>) {
        if (stream.readerClosed !== readerClosed) return
        stream.readerClosed = null
        try {
            if (stream.closed) released(stream) else resumeIfUnreserved(stream)
        } finally {
            readerClosed.complete(Unit)
        }
    }

    private fun released(stream: Stream) {
        if (!streams.remove(stream.descriptor, stream)) return
        val waiting = stream.afterClose.values.toList()
        stream.afterClose.clear()
        waiting.forEach { it() }
    }

    private fun releaseSuspension(descriptor: String) {
        val count = suspensions[descriptor] ?: return
        if (count > 1) {
            suspensions[descriptor] = count - 1
            return
        }
        suspensions.remove(descriptor)
        streams[descriptor]?.let(::resumeIfUnreserved)
    }

    private fun resumeIfUnreserved(stream: Stream) {
        if (suspensions.containsKey(stream.descriptor)) return
        if (!stream.closed && stream.paused && stream.readerClosed == null && stream.subscribers.isNotEmpty()) {
            stream.paused = false
            openReader(stream)
        }
    }

    private class Subscriber(
        val onFrame: (ByteArray) -> Unit,
        val onFailure: (String) -> Unit,
        val onSuspended: () -> Unit,
    ) {
        val closed = AtomicBoolean()
        var stream: Stream? = null
    }

    private class Stream(
        val descriptor: String,
        val open: ((ByteArray) -> Unit, (String) -> Unit) -> Closeable,
    ) {
        val subscribers = linkedSetOf<Subscriber>()
        val afterClose = linkedMapOf<Subscriber, () -> Unit>()
        var reader: Closeable? = null
        var readerClosed: CompletableDeferred<Unit>? = null
        var latestFrame: ByteArray? = null
        var latestFrameAtMillis = 0L
        var closed = false
        var paused = false
    }
}

internal class Q36InputShutdown(
    private val schedule: (Long, () -> Unit) -> Unit,
    private val request: (ByteArray) -> Boolean,
    private val release: () -> Unit,
) {
    private var started = false
    private var closed = false
    private var exitSubmitted = false

    fun close(restoreInput: Boolean, waitForWrite: Boolean) {
        if (started) return
        started = true
        if (!restoreInput && !waitForWrite) return finish()
        schedule(1_000L) { if (!exitSubmitted) finish() }
        val restore = {
            if (restoreInput) submitExit() else finish()
        }
        if (waitForWrite) schedule(120L, restore) else restore()
    }

    private fun submitExit() {
        if (closed || exitSubmitted) return
        val accepted = try {
            request(byteArrayOf(0x10, 0x04, 0x07, 0x00))
        } catch (_: Exception) {
            return finish()
        }
        // No-response writes use the same submission window as input polling.
        if (accepted) {
            exitSubmitted = true
            schedule(120L, ::finish)
        } else {
            schedule(120L, ::submitExit)
        }
    }

    private fun finish() {
        if (closed) return
        closed = true
        release()
    }
}

internal class Q36InputPolling(
    private val schedule: (Long, () -> Unit) -> Unit,
    private val request: (ByteArray, () -> Unit) -> Boolean,
    private val onFrame: (ByteArray) -> Unit,
    private val onFailure: (String) -> Unit,
    private val onStarted: () -> Unit = {},
) : Closeable {
    private var started = false
    private var initializing = false
    private var closed = false
    private var paused = false
    private var writing = false
    private var due = false
    private var serial = 0
    private val pauseWaiters = mutableListOf<() -> Unit>()
    var receivedFrame = false
        private set

    fun initialize() {
        if (started || initializing || closed) return
        initializing = true
        initializeRequest(0)
    }

    private fun initializeRequest(index: Int) {
        if (closed) return
        val frame = when (index) {
            0 -> byteArrayOf(0x10, 0x14, 0x54)
            1 -> byteArrayOf(0x10, 0x03, 0x02)
            else -> {
                initializing = false
                start()
                return
            }
        }
        send(frame) { initializeRequest(index + 1) }
    }

    fun start() {
        if (started || closed || initializing) return
        started = true
        onStarted()
        due = true
        poll()
    }

    fun pauseUntilIdle(onIdle: () -> Unit) {
        if (closed) {
            onIdle()
            return
        }
        paused = true
        due = false
        if (writing) pauseWaiters += onIdle else onIdle()
    }

    fun resume() {
        if (closed || !paused) return
        paused = false
        pauseWaiters.clear()
        if (started) {
            due = true
            poll()
        }
    }

    private fun poll() {
        if (closed || paused || writing || !due) return
        due = false
        val current = serial + 1
        schedule(500L) {
            if (!closed && serial == current) {
                due = true
                poll()
            }
        }
        send(byteArrayOf(0x10, 0x04, 0x07, 0x03), ::poll)
    }

    private fun send(frame: ByteArray, afterWrite: () -> Unit) {
        if (closed || writing) return
        writing = true
        val current = ++serial
        schedule(3_000L) {
            if (!closed && writing && serial == current) fail("Q36 实时输入请求写入超时")
        }
        if (!request(frame) {
            if (!closed && writing && serial == current) {
                writing = false
                if (paused) {
                    val waiters = pauseWaiters.toList()
                    pauseWaiters.clear()
                    waiters.forEach { it() }
                } else afterWrite()
            }
        }) fail("无法发送 Q36 实时输入请求")
    }

    fun accept(frame: ByteArray) {
        if (closed || !started) return
        if (Q36VendorInputCodec.decodeStick(frame) == null &&
            Q36VendorInputCodec.decodeKeys(frame) == null
        ) return
        receivedFrame = true
        onFrame(frame.copyOf())
    }

    fun checkInitialTimeout() {
        if (!closed && !receivedFrame) fail("未收到 Q36 完整实时输入帧，请检查 K 档连接与固件设置")
    }

    private fun fail(message: String) {
        if (closed) return
        close()
        onFailure(message)
    }

    override fun close() {
        closed = true
        pauseWaiters.clear()
        paused = false
        initializing = false
        writing = false
        due = false
    }
}
