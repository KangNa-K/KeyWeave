package com.knj.keyweave.touch

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import com.knj.keyweave.model.TouchStep
import com.knj.keyweave.model.TouchVariant
import com.knj.keyweave.runtime.WindowTarget

/** Serializes Android gesture dispatch for both mapped actions and recorder trials. */
@MainThread
class TouchReplayer(
    private val service: AccessibilityService,
    private val targetProvider: () -> WindowTarget?,
) {
    sealed interface Result {
        data object Completed : Result
        data object Cancelled : Result
        data class Failed(val reason: Failure, val stepIndex: Int? = null) : Result
    }

    enum class Failure {
        BUSY, DISABLED, ACCESSIBILITY_UNAVAILABLE, WRONG_TARGET, WRONG_LAYOUT, GEOMETRY_MISMATCH,
        INVALID_STEPS, TARGET_CHANGED, DISPATCH_REJECTED, SYSTEM_CANCELLED, CALLBACK_TIMEOUT,
    }

    private inner class Run(
        val target: TouchTarget,
        val steps: List<TouchStep>,
        val onResult: (Result) -> Unit,
    ) {
        var index = 0
        var awaitingCallback = false
        var stopResult: Result? = null
        val dispatch = Runnable { if (active === this && stopResult == null) dispatchNext(this) }
        val timeout = Runnable { finish(this, stopResult ?: Result.Failed(Failure.CALLBACK_TIMEOUT, index)) }
        val watchTarget = object : Runnable {
            override fun run() {
                if (active !== this@Run || stopResult != null) return
                onTargetChanged()
                if (active === this@Run && stopResult == null) main.postDelayed(this, TARGET_CHECK_MS)
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val displayManager = service.getSystemService(DisplayManager::class.java)
    private var active: Run? = null
    private var reservedForRecording = false

    val isBusy: Boolean get() = active != null || reservedForRecording

    fun canPlay(variant: TouchVariant): Boolean {
        checkTouchMainThread()
        return !isBusy && validate(variant, readTarget()) == null
    }

    /** Returns true when Android accepts the first gesture. All outcomes are posted to the main thread. */
    fun play(variant: TouchVariant, onResult: (Result) -> Unit = {}): Boolean {
        checkTouchMainThread()
        if (isBusy) return reject(onResult, Failure.BUSY)
        return begin(variant, readTarget(), onResult)
    }

    /** Stops the sequence after any gesture already handed to Android has ended. */
    fun cancel() {
        checkTouchMainThread()
        active?.let { stop(it, Result.Cancelled) }
    }

    fun onTargetChanged() {
        checkTouchMainThread()
        val run = active ?: return
        if (run.stopResult == null && readTarget() != run.target) {
            stop(run, Result.Failed(Failure.TARGET_CHANGED, run.index))
        }
    }

    internal fun reserveForRecording(): Boolean {
        if (isBusy) return false
        reservedForRecording = true
        return true
    }

    internal fun releaseRecording() {
        reservedForRecording = false
    }

    internal fun playTrial(variant: TouchVariant, target: TouchTarget, onResult: (Result) -> Unit): Boolean {
        if (!reservedForRecording || active != null) return reject(onResult, Failure.BUSY)
        val live = readTarget()
        if (live != target) return reject(onResult, Failure.TARGET_CHANGED)
        return begin(variant, live, onResult)
    }

    internal fun canDispatch(): Boolean = try {
        val capabilities = service.serviceInfo?.capabilities ?: 0
        (capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0
    } catch (error: RuntimeException) {
        Log.w(TAG, "Unable to read gesture capability", error)
        false
    }

    private fun readTarget(): TouchTarget? = TouchTarget.read(displayManager, targetProvider)

    private fun validate(variant: TouchVariant, target: TouchTarget?): Failure? = when {
        !variant.enabled -> Failure.DISABLED
        !canDispatch() -> Failure.ACCESSIBILITY_UNAVAILABLE
        target == null || target.packageName != variant.packageName -> Failure.WRONG_TARGET
        target.layout != variant.layout -> Failure.WRONG_LAYOUT
        !TouchPolicy.matchesGeometry(variant, target.touchBounds) -> Failure.GEOMETRY_MISMATCH
        !TouchPolicy.isValid(variant) -> Failure.INVALID_STEPS
        else -> null
    }

    private fun begin(variant: TouchVariant, target: TouchTarget?, onResult: (Result) -> Unit): Boolean {
        validate(variant, target)?.let { return reject(onResult, it) }
        val run = Run(requireNotNull(target), variant.steps.map { it.copy(points = it.points.toList()) }, onResult)
        active = run
        main.postDelayed(run.watchTarget, TARGET_CHECK_MS)
        dispatchNext(run)
        return run.awaitingCallback
    }

    private fun dispatchNext(run: Run) {
        val index = run.index
        if (readTarget() != run.target) {
            finish(run, Result.Failed(Failure.TARGET_CHANGED, index))
            return
        }
        val step = run.steps[index]
        val accepted = try {
            val path = Path()
            step.points.forEachIndexed { pointIndex, normalized ->
                val point = run.target.touchBounds.project(normalized)
                if (pointIndex == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, step.durationMs))
                .build()
            service.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) = onGestureEnded(run, index, true)
                override fun onCancelled(gestureDescription: GestureDescription) = onGestureEnded(run, index, false)
            }, main)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Unable to dispatch gesture", error)
            false
        }
        if (accepted) {
            run.awaitingCallback = true
            main.postDelayed(run.timeout, step.durationMs + CALLBACK_GRACE_MS)
        } else {
            finish(run, Result.Failed(Failure.DISPATCH_REJECTED, index))
        }
    }

    private fun onGestureEnded(run: Run, index: Int, completed: Boolean) {
        if (active !== run || run.index != index || !run.awaitingCallback) return
        run.awaitingCallback = false
        main.removeCallbacks(run.timeout)
        val stopResult = run.stopResult
        when {
            stopResult != null -> finish(run, stopResult)
            !completed -> finish(run, Result.Failed(Failure.SYSTEM_CANCELLED, index))
            readTarget() != run.target -> finish(run, Result.Failed(Failure.TARGET_CHANGED, index))
            index == run.steps.lastIndex -> finish(run, Result.Completed)
            else -> {
                run.index++
                val delay = run.steps[run.index].delayBeforeMs
                if (delay == 0L) dispatchNext(run) else main.postDelayed(run.dispatch, delay)
            }
        }
    }

    private fun stop(run: Run, result: Result) {
        if (run.stopResult != null) return
        run.stopResult = result
        main.removeCallbacks(run.watchTarget)
        if (!run.awaitingCallback) finish(run, result)
    }

    private fun finish(run: Run, result: Result) {
        if (active !== run) return
        active = null
        main.removeCallbacks(run.dispatch)
        main.removeCallbacks(run.timeout)
        main.removeCallbacks(run.watchTarget)
        main.post { run.onResult(result) }
    }

    private fun reject(onResult: (Result) -> Unit, reason: Failure): Boolean {
        main.post { onResult(Result.Failed(reason)) }
        return false
    }

    private companion object {
        const val TAG = "TouchReplayer"
        const val TARGET_CHECK_MS = 150L
        const val CALLBACK_GRACE_MS = 1_500L
    }
}

internal fun checkTouchMainThread() {
    check(Looper.myLooper() == Looper.getMainLooper()) { "Touch controllers require the main thread" }
}
