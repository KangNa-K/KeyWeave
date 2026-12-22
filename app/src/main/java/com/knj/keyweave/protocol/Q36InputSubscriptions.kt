package com.knj.keyweave.protocol

import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException

internal interface Q36InputConnection : Closeable {
    fun close(onClosed: () -> Unit)
}

internal class Q36InputSubscriptions(
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 },
    private val dispatch: (() -> Unit) -> Unit,
) {
    constructor(dispatch: (() -> Unit) -> Unit) : this({ System.nanoTime() / 1_000_000 }, dispatch)

    private val streams = mutableMapOf<String, Stream>()

    fun observe(
        descriptor: String,
        open: ((ByteArray) -> Unit, (String) -> Unit) -> Closeable,
        onFrame: (ByteArray) -> Unit,
        onFailure: (String) -> Unit,
    ): Closeable {
        val subscriber = Subscriber(onFrame, onFailure)
        fun subscribe() {
            if (subscriber.closed.get()) return
            val existing = streams[descriptor]
            if (existing?.closed == true) {
                existing.afterClose.add(::subscribe)
                return
            }
            val stream = existing ?: Stream(descriptor).also { streams[descriptor] = it }
            stream.subscribers.add(subscriber)
            subscriber.stream = stream
            if (existing != null) {
                val frame = stream.latestFrame
                if (frame != null && nowMillis() - stream.latestFrameAtMillis in 0L..100L) {
                    deliver(subscriber, frame)
                }
                return
            }
            try {
                val reader = open({ frame ->
                    val receivedAtMillis = nowMillis()
                    val copy = frame.copyOf()
                    dispatch { deliver(stream, copy, receivedAtMillis) }
                }, { message -> dispatch { finish(stream, message) } })
                stream.reader = reader
                if (stream.closed) closeReader(stream)
            } catch (_: CancellationException) {
                finish(stream, null)
                released(stream)
            } catch (error: Exception) {
                finish(stream, error.message ?: "Q36 实时输入订阅失败")
                released(stream)
            }
        }
        dispatch(::subscribe)
        return Closeable {
            if (subscriber.closed.compareAndSet(false, true)) dispatch { remove(subscriber) }
        }
    }

    private fun deliver(stream: Stream, frame: ByteArray, receivedAtMillis: Long) {
        if (stream.closed) return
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
        val reader = stream.reader
            ?: return // A synchronous startup failure is closed once open() returns its reader.
        stream.reader = null
        if (reader is Q36InputConnection) {
            runCatching { reader.close { dispatch { released(stream) } } }
                .onFailure { released(stream) }
        } else {
            runCatching { reader.close() }
            released(stream)
        }
    }

    private fun released(stream: Stream) {
        if (!streams.remove(stream.descriptor, stream)) return
        val waiting = stream.afterClose.toList()
        stream.afterClose.clear()
        waiting.forEach { it() }
    }

    private class Subscriber(val onFrame: (ByteArray) -> Unit, val onFailure: (String) -> Unit) {
        val closed = AtomicBoolean()
        var stream: Stream? = null
    }

    private class Stream(val descriptor: String) {
        val subscribers = linkedSetOf<Subscriber>()
        val afterClose = mutableListOf<() -> Unit>()
        var reader: Closeable? = null
        var latestFrame: ByteArray? = null
        var latestFrameAtMillis = 0L
        var closed = false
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
) : Closeable {
    private var started = false
    private var initializing = false
    private var closed = false
    private var writing = false
    private var due = false
    private var serial = 0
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
        due = true
        poll()
    }

    private fun poll() {
        if (closed || writing || !due) return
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
                afterWrite()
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
        initializing = false
        writing = false
        due = false
    }
}
