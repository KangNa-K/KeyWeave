package com.knj.keyweave.runtime

import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.knj.keyweave.bridge.KeyboardBridge
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/** Serializes blocking Shizuku calls off the main thread and retries a failed mouse release. */
internal class BridgeMouseDragPort(
    private val bridge: KeyboardBridge,
    private val onFailure: (token: Long, stage: MouseDragPortFailure) -> Unit,
) : MouseDragPort {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "keyweave-mouse-drag").apply { isDaemon = true }
    }
    private val tokens = mutableMapOf<Long, IBinder>()

    override fun begin(token: Long, targetUid: Int, x: Float, y: Float, button: Int): Boolean = submit {
        val remote = bridge.lease()
        if (remote == null || Build.VERSION.SDK_INT < 34) {
            report(token, MouseDragPortFailure.START)
            return@submit
        }
        val binder = Binder()
        tokens[token] = binder
        val started = runCatching { remote.beginMouseDrag(binder, targetUid, x, y, button) }.getOrDefault(false)
        if (!started) {
            tokens.remove(token)
            report(token, MouseDragPortFailure.START)
        }
    }

    override fun move(token: Long, x: Float, y: Float): Boolean = submit {
        val binder = tokens[token] ?: return@submit
        val remote = bridge.lease()
        if (remote == null) {
            tokens.remove(token)
            report(token, MouseDragPortFailure.MOVE)
            return@submit
        }
        val moved = runCatching { remote.moveMouseDrag(binder, x, y) }.getOrDefault(false)
        if (!moved) {
            runCatching { remote.endMouseDrag(binder, true) }
            tokens.remove(token)
            report(token, MouseDragPortFailure.MOVE)
        }
    }

    override fun end(token: Long, cancel: Boolean): Boolean = submit {
        val binder = tokens.remove(token) ?: return@submit
        endWithRetry(token, binder, cancel, attempt = 0)
    }

    private fun endWithRetry(token: Long, binder: IBinder, cancel: Boolean, attempt: Int) {
        if (worker.isShutdown) return
        val remote = bridge.lease()
        val ended = remote != null && runCatching { remote.endMouseDrag(binder, cancel || attempt > 0) }.getOrDefault(false)
        if (ended) return
        if (attempt < MAX_RELEASE_ATTEMPTS && !worker.isShutdown) {
            runCatching {
                worker.schedule(
                    { endWithRetry(token, binder, cancel, attempt + 1) },
                    RELEASE_RETRY_DELAY_MS,
                    TimeUnit.MILLISECONDS,
                )
            }.onFailure { report(token, MouseDragPortFailure.RELEASE) }
        } else {
            report(token, MouseDragPortFailure.RELEASE)
        }
    }

    private fun report(token: Long, stage: MouseDragPortFailure) {
        main.post { onFailure(token, stage) }
    }

    private fun submit(block: () -> Unit): Boolean = try {
        worker.execute(block)
        true
    } catch (_: RejectedExecutionException) {
        false
    }

    fun shutdown() {
        worker.shutdownNow()
    }

    private companion object {
        const val MAX_RELEASE_ATTEMPTS = 6
        const val RELEASE_RETRY_DELAY_MS = 40L
    }
}
