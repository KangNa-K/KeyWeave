package com.knj.keyweave.bridge.service

import android.os.SystemClock
import android.util.Log
import java.io.Closeable
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit.MILLISECONDS
import kotlin.math.abs

/** The clock includes time spent in system suspend. Input frames only reset it on meaningful changes. */
internal class JoyConIdleActivity(private val now: () -> Long) {
    private val keys = mutableSetOf<Int>()
    private val sticks = mutableSetOf<Boolean>()
    private var rawButtonsHeld = false
    private var lastActivity = now()

    fun restart() {
        lastActivity = now()
    }

    fun key(code: Int, value: Int) {
        when (value) {
            0 -> keys.remove(code)
            1, 2 -> keys.add(code)
            else -> return
        }
        restart()
    }

    fun buttons(held: Boolean) {
        if (rawButtonsHeld == held) return
        rawButtonsHeld = held
        restart()
    }

    fun stick(right: Boolean, x: Float, y: Float) {
        val wasHeld = right in sticks
        val held = maxOf(abs(x), abs(y)) >= if (wasHeld) .18f else .25f
        if (held == wasHeld) return
        if (held) sticks.add(right) else sticks.remove(right)
        restart()
    }

    fun remaining(timeoutMs: Long): Long? =
        if (rawButtonsHeld || keys.isNotEmpty() || sticks.isNotEmpty()) null
        else (timeoutMs - (now() - lastActivity)).coerceAtLeast(0)
}

internal class JoyConIdleSleep(
    val runtimeId: Int,
    private val instance: String,
    private val isStillConnected: () -> Boolean,
    private val report: (String) -> Unit,
) : Closeable {
    private val activity = JoyConIdleActivity(SystemClock::elapsedRealtime)
    private var lease: JoyConHidReader.Lease? = null
    private var task: ScheduledFuture<*>? = null
    private var timeoutMs = 0L
    private var inUse = false
    private var closed = false
    private var sleepRequested = false
    private var checking = false
    private var generation = 0L
    private val observeButtons: (Boolean) -> Unit = { held ->
        synchronized(this) {
            if (lease != null && !closed) {
                activity.buttons(held)
                schedule()
            }
        }
    }

    @Synchronized
    fun configure(idleMinutes: Int, inUse: Boolean) {
        if (closed) return
        val nextTimeout = idleMinutes * 60_000L
        if (timeoutMs == nextTimeout && this.inUse == inUse) {
            // The executor's delay excludes system suspend. Recheck the elapsed
            // deadline when Android wakes the display.
            if (lease != null && !inUse && !sleepRequested && !checking) {
                invalidateTimer()
                schedule()
            }
            return
        }
        val changedTimeout = nextTimeout != timeoutMs
        timeoutMs = nextTimeout
        this.inUse = inUse
        invalidateTimer()
        activity.restart()
        if (timeoutMs == 0L) {
            release()
            sleepRequested = false
            return
        }
        if (lease == null && changedTimeout) {
            val opened = runCatching { JoyConHidReader.open(instance) }.getOrNull()
            if (opened == null || !opened.reader.canWrite) {
                opened?.close()
                report("系统未开放 Joy-Con HID 写入权限，或手柄连接已变化")
                return
            }
            lease = opened
            activity.buttons(opened.reader.watchButtons(observeButtons) == true)
            Log.i("KeyWeaveJoyConSleep", "Automatic sleep enabled for InputDevice $runtimeId after $idleMinutes min")
        }
        if (lease == null || sleepRequested) return
        report(if (inUse) "正在使用体感，已暂停休眠计时" else "自动休眠已启用")
        schedule()
    }

    @Synchronized
    fun key(code: Int, value: Int) {
        activity.key(code, value)
        schedule()
    }

    @Synchronized
    fun stick(right: Boolean, x: Float, y: Float) {
        activity.stick(right, x, y)
        schedule()
    }

    private fun schedule() {
        if (closed || timeoutMs == 0L || inUse || sleepRequested || task != null) return
        val reader = lease?.reader ?: return
        val delay = activity.remaining(timeoutMs) ?: return
        val expected = generation
        task = scheduler.schedule({ onDeadline(reader, expected) }, delay, MILLISECONDS)
    }

    private fun onDeadline(reader: JoyConHidReader, expected: Long) {
        synchronized(this) {
            if (generation != expected) return
            if (activity.remaining(timeoutMs) != 0L) {
                task = null
                schedule()
                return
            }
            checking = true
        }
        // The fresh reply covers buttons held before the input reader started.
        val buttonsHeld = if (isStillConnected()) reader.queryButtons() else null
        synchronized(this) {
            if (generation != expected) return
            checking = false
            task = null
            if (activity.remaining(timeoutMs) != 0L) {
                schedule()
                return
            }
            if (buttonsHeld == true) {
                activity.restart()
                schedule()
                return
            }
            sleepRequested = true
            if (buttonsHeld == null || !isStillConnected() || !reader.requestSleep()) {
                Log.w("KeyWeaveJoyConSleep", "Unable to confirm controller state or send sleep to InputDevice $runtimeId")
                report("无法确认手柄状态或发送休眠指令，请重新连接后重试")
                release()
                return
            }
            Log.i("KeyWeaveJoyConSleep", "Sleep command sent to InputDevice $runtimeId")
            report("已发送休眠指令，等待手柄断开")
            task = scheduler.schedule({
                synchronized(this) {
                    if (!closed && isStillConnected()) report("手柄仍保持连接，请重新连接后重试")
                }
            }, 3_000, MILLISECONDS)
        }
    }

    private fun invalidateTimer() {
        generation++
        checking = false
        task?.cancel(false)
        task = null
    }

    private fun release() {
        val opened = lease ?: return
        lease = null
        opened.reader.stopWatchingButtons(observeButtons)
        opened.close()
    }

    @Synchronized
    override fun close() {
        closed = true
        invalidateTimer()
        release()
    }

    private companion object {
        val scheduler = ScheduledThreadPoolExecutor(2) { task ->
            Thread(task, "keyweave-joycon-sleep").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}
