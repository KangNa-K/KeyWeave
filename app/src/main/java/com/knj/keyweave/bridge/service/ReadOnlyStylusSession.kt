package com.knj.keyweave.bridge.service

import com.knj.keyweave.bridge.StylusSnapshot
import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean


internal class ReadOnlyStylusSession(
    private val clock: () -> Long,
    private val onChanged: (StylusSnapshot) -> Unit,
    private val onStopped: () -> Unit,
    private val launch: (List<String>) -> Process = { args -> ProcessBuilder(args).redirectErrorStream(true).start() },
    private val startupCheckMillis: Long = 60L,
) : Closeable {
    private val lock = Any()
    private val stopped = AtomicBoolean()
    private val processes = linkedSetOf<Process>()
    private var ioThread: Thread? = null
    private var timerThread: Thread? = null
    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "keyweave-stylus-read").apply { isDaemon = true; ioThread = this }
    }
    private val timer = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "keyweave-stylus-notify").apply { isDaemon = true; timerThread = this }
    }
    @Volatile private var latest: StylusSnapshot? = null
    private var delivered: StylusSnapshot? = null
    private var lastDeliveryAt = 0L
    private var pending: ScheduledFuture<*>? = null

    val isRunning: Boolean get() = !stopped.get()

    fun snapshot(): StylusSnapshot? = latest.takeUnless { stopped.get() }


    fun start(): Boolean = try {
        val output = capabilities(listOf(GETEVENT, "-pl"))
        var opened = false
        for (device in GeteventStylusDevices.parse(output)) {
            if (stopped.get()) break
            val stream = runCatching { spawn(listOf(GETEVENT, "-plt", "-c", "0", device.path)) }.getOrNull() ?: continue
            if (stream.waitFor(startupCheckMillis, TimeUnit.MILLISECONDS)) {
                dispose(stream)
                continue
            }
            val reader = stream.inputStream.bufferedReader()
            val current = try {
                streamDevice(reader, device.path)
            } catch (_: Exception) {
                dispose(stream)
                continue
            }
            val parser = GeteventStylusParser(current)
            io.execute {
                try {
                    if (parser.hasObservedContact) acceptFrame(parser.snapshot(clock()))
                    reader.use {
                        while (!stopped.get()) {
                            val line = reader.readLine() ?: break
                            val frame = parser.accept(line, clock())
                            if (frame != null && parser.hasObservedContact) acceptFrame(frame)
                        }
                    }
                } catch (_: Exception) {
                    return@execute
                } finally {
                    close()
                }
            }
            opened = !stopped.get()
            break
        }
        if (!opened) close()
        opened
    } catch (_: Exception) {
        close()
        false
    }

    private fun streamDevice(reader: BufferedReader, path: String): StylusDevice {
        val header = io.submit<StylusDevice> {
            val text = StringBuilder()
            var complete = false
            while (!complete) {
                val line = reader.readLine() ?: throw IOException("Missing getevent stream header")
                if (text.length + line.length > MAX_CAPABILITIES_CHARS) throw IOException("Oversized getevent capabilities")
                text.appendLine(line)
                complete = line.trim() == "input props:"
            }
            GeteventStylusDevices.parse(text.toString()).singleOrNull { it.path == path }
                ?: throw IOException("Invalid stylus stream header")
        }
        return try {
            header.get(DISCOVERY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } finally {
            if (!header.isDone) header.cancel(true)
        }
    }

    private fun capabilities(command: List<String>): String {
        val discovery = spawn(command)
        val output = io.submit<String> {
            discovery.inputStream.bufferedReader().use { reader ->
                val text = StringBuilder()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (text.length + line.length > MAX_CAPABILITIES_CHARS) throw IOException("Oversized getevent capabilities")
                    text.appendLine(line)
                }
                text.toString()
            }
        }.get(DISCOVERY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        if (!discovery.waitFor(DISCOVERY_TIMEOUT_MS, TimeUnit.MILLISECONDS) || discovery.exitValue() != 0) {
            throw IOException("getevent discovery failed")
        }
        dispose(discovery)
        return output
    }

    private fun spawn(arguments: List<String>): Process {
        val process = launch(arguments)
        synchronized(lock) {
            if (!stopped.get()) {
                processes += process
                return process
            }
        }
        destroy(process)
        throw IOException("Stylus subscription closed")
    }

    private fun dispose(process: Process) {
        synchronized(lock) { processes.remove(process) }
        destroy(process)
    }

    private fun acceptFrame(frame: StylusSnapshot) {
        synchronized(lock) {
            if (stopped.get()) return
            latest = frame
            val previous = delivered
            val boundary = previous == null || previous.inRange != frame.inRange || previous.touching != frame.touching
            if (boundary || clock() - lastDeliveryAt >= POSITION_INTERVAL_MS) {
                pending?.cancel(false)
                pending = null
                markDelivered(frame)
                timer.execute { if (!stopped.get()) onChanged(frame) }
            } else if (pending == null) {
                pending = timer.schedule({
                    val next = synchronized(lock) {
                        pending = null
                        latest?.takeUnless { stopped.get() }?.also(::markDelivered)
                    }
                    if (next != null && !stopped.get()) onChanged(next)
                }, (POSITION_INTERVAL_MS - (clock() - lastDeliveryAt)).coerceAtLeast(1L), TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun markDelivered(frame: StylusSnapshot) {
        delivered = frame
        lastDeliveryAt = clock()
    }

    override fun close() {
        if (!stopped.compareAndSet(false, true)) return
        val children = synchronized(lock) {
            latest = null
            delivered = null
            pending?.cancel(false)
            pending = null
            processes.toList().also { processes.clear() }
        }
        children.forEach(::destroy)
        io.shutdownNow()
        timer.shutdownNow()
        onStopped()

        var interrupted = Thread.interrupted()
        try {
            if (Thread.currentThread() !== ioThread) io.awaitTermination(200L, TimeUnit.MILLISECONDS)
            if (Thread.currentThread() !== timerThread) timer.awaitTermination(200L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            interrupted = true
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    internal fun workersTerminatedForTest(): Boolean = io.isTerminated && timer.isTerminated

    private fun destroy(process: Process) {
        runCatching { process.destroyForcibly() }
        runCatching { process.inputStream.close() }
        runCatching { process.errorStream.close() }
        runCatching { process.outputStream.close() }
    }

    companion object {
        private const val GETEVENT = "/system/bin/getevent"
        private const val DISCOVERY_TIMEOUT_MS = 1_500L
        private const val MAX_CAPABILITIES_CHARS = 512 * 1024
        private const val POSITION_INTERVAL_MS = 16L
    }
}
