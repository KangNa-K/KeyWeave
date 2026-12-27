package com.knj.keyweave.touch

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.annotation.MainThread
import com.knj.keyweave.MapperApplication
import com.knj.keyweave.model.AppearanceSettings
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchStep
import com.knj.keyweave.model.TouchVariant
import com.knj.keyweave.runtime.WindowTarget

/** Owns the temporary overlay for an explicitly requested recording in the focused app. */
@MainThread
class TouchRecorder(
    private val service: AccessibilityService,
    private val targetProvider: () -> WindowTarget?,
    private val replayer: TouchReplayer,
) {
    sealed interface Result {
        data class Saved(val variant: TouchVariant) : Result
        data object Cancelled : Result
        data class Failed(val reason: Failure) : Result
    }

    enum class Failure { BUSY, ACCESSIBILITY_UNAVAILABLE, WRONG_TARGET, TARGET_CHANGED, OVERLAY_UNAVAILABLE }

    private inner class Session(val target: TouchTarget, val onResult: (Result) -> Unit) {
        val steps = mutableListOf<TouchStep>()
        var selected = 0
        var capturing = true
        var draft: TouchStep? = null
        var captureDelay: Long? = null
        var editingDelay = false
        var overlay: TouchRecorderOverlay? = null
        var toolbarHidden = false
        var trialSubmitted = false
        var notice: String? = null
        val trial = Runnable { playTrial(this) }
        val showToolbar = Runnable {
            toolbarHidden = false
            if (active === this) render(this)
        }
        val watchTarget = object : Runnable {
            override fun run() {
                if (active !== this@Session) return
                onTargetChanged()
                if (active === this@Session) main.postDelayed(this, TARGET_CHECK_MS)
            }
        }

        fun variant() = TouchVariant(
            packageName = target.packageName,
            layout = target.layout,
            steps = steps.toList(),
            referenceWidthPx = target.touchBounds.width,
            referenceHeightPx = target.touchBounds.height,
            enabled = true,
        )
    }

    private val main = Handler(Looper.getMainLooper())
    private val displayManager = service.getSystemService(DisplayManager::class.java)
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var active: Session? = null

    val isActive: Boolean get() = active != null

    /** Call after the user initiates recording and the named app has focus on the default display. */
    fun start(expectedPackageName: String, onResult: (Result) -> Unit): Boolean =
        start(expectedPackageName, expectedLayout = null, onResult)

    /** Pins the first target snapshot to the layout the user chose in the editor. */
    fun start(expectedPackageName: String, expectedLayout: TouchLayout?, onResult: (Result) -> Unit): Boolean {
        checkTouchMainThread()
        if (isActive || replayer.isBusy) return reject(onResult, Failure.BUSY)
        if (!replayer.canDispatch()) return reject(onResult, Failure.ACCESSIBILITY_UNAVAILABLE)
        val target = readTarget()?.takeIf { it.packageName == expectedPackageName }
            ?: return reject(onResult, Failure.WRONG_TARGET)
        if (expectedLayout != null && target.layout != expectedLayout) return reject(onResult, Failure.TARGET_CHANGED)
        if (!replayer.reserveForRecording()) return reject(onResult, Failure.BUSY)
        val session = Session(target, onResult)
        active = session
        if (!attachOverlay(session)) return false
        main.postDelayed(session.watchTarget, TARGET_CHECK_MS)
        return true
    }

    fun cancel() {
        checkTouchMainThread()
        active?.let { finish(it, Result.Cancelled) }
    }

    fun onTargetChanged() {
        checkTouchMainThread()
        val session = active ?: return
        if (!verifyTarget(session)) return
        session.overlay?.let {
            it.applyAppearance(currentAppearance())
            if (it.isLaidOut && !it.matchesBounds()) finish(session, Result.Failed(Failure.OVERLAY_UNAVAILABLE))
        }
    }

    private fun readTarget(): TouchTarget? = TouchTarget.read(displayManager, targetProvider)

    private fun verifyTarget(session: Session): Boolean {
        if (active !== session) return false
        if (readTarget() == session.target) return true
        finish(session, Result.Failed(Failure.TARGET_CHANGED))
        return false
    }

    private fun attachOverlay(session: Session): Boolean {
        if (!verifyTarget(session)) return false
        val windows = windowManager
        if (windows == null) {
            finish(session, Result.Failed(Failure.OVERLAY_UNAVAILABLE))
            return false
        }
        val area = session.target.touchBounds
        val overlay = TouchRecorderOverlay(
            service, area,
            onStep = { step -> captureStep(session, step) },
            onInvalidStroke = { message ->
                if (verifyOverlay(session)) {
                    session.toolbarHidden = false
                    main.removeCallbacks(session.showToolbar)
                    session.notice = message
                    render(session)
                }
            },
        )
        overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (session.overlay === overlay && !overlay.matchesBounds()) {
                main.post {
                    if (session.overlay === overlay && !overlay.matchesBounds()) {
                        finish(session, Result.Failed(Failure.OVERLAY_UNAVAILABLE))
                    }
                }
            }
        }
        overlay.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                main.post {
                    if (session.overlay === view) finish(session, Result.Failed(Failure.OVERLAY_UNAVAILABLE))
                }
            }
        })
        session.overlay = overlay
        render(session)
        return try {
            windows.addView(overlay, overlayParams(area))
            true
        } catch (error: RuntimeException) {
            Log.w(TAG, "Unable to attach touch recorder", error)
            finish(session, Result.Failed(Failure.OVERLAY_UNAVAILABLE))
            false
        }
    }

    private fun verifyOverlay(session: Session): Boolean {
        if (!verifyTarget(session)) return false
        if (session.overlay?.matchesBounds() == true) return true
        finish(session, Result.Failed(Failure.OVERLAY_UNAVAILABLE))
        return false
    }

    private fun captureStep(session: Session, step: TouchStep) {
        if (!session.capturing || !verifyOverlay(session)) return
        session.capturing = false
        val delay = when {
            session.selected == 0 -> 0L
            else -> session.captureDelay ?: session.steps.getOrNull(session.selected)?.delayBeforeMs ?: DEFAULT_DELAY_MS
        }
        session.draft = step.copy(delayBeforeMs = delay)
        session.toolbarHidden = false
        main.removeCallbacks(session.showToolbar)
        session.notice = null
        render(session)
    }

    private fun confirmStep(session: Session, draft: TouchStep) {
        if (session.selected == session.steps.size) session.steps.add(draft)
        else session.steps[session.selected] = draft
        select(session, (session.selected + 1).coerceAtMost(TouchPolicy.MAX_STEPS - 1))
    }

    private fun select(session: Session, index: Int) {
        session.selected = index
        session.draft = null
        session.captureDelay = null
        session.capturing = index == session.steps.size
        session.editingDelay = false
        session.notice = null
        render(session)
    }

    private fun redoStep(session: Session) {
        session.captureDelay = session.draft?.delayBeforeMs
        session.draft = null
        session.capturing = true
        session.editingDelay = false
        session.notice = null
        render(session)
    }

    private fun hideToolbar(session: Session) {
        session.toolbarHidden = true
        render(session)
        main.postDelayed(session.showToolbar, TOOLBAR_HIDDEN_MS)
    }

    private fun render(session: Session) {
        val overlay = session.overlay ?: return
        val index = session.selected
        val draft = session.draft
        val confirmed = session.steps.getOrNull(index)
        val actions = mutableListOf<TouchRecorderOverlay.Action>()
        fun action(title: String, run: () -> Unit) {
            actions += TouchRecorderOverlay.Action(title) {
                if (verifyOverlay(session)) run()
            }
        }
        fun editDelay(step: TouchStep) {
            session.draft = step
            session.editingDelay = true
            render(session)
        }
        when {
            session.editingDelay && draft != null -> {
                DELAY_OPTIONS_MS.forEach { delay ->
                    action("$delay ms") {
                        session.draft = draft.copy(delayBeforeMs = delay)
                        session.editingDelay = false
                        render(session)
                    }
                }
                action("返回预览") {
                    session.editingDelay = false
                    render(session)
                }
            }
            draft != null -> {
                action("确认") { confirmStep(session, draft) }
                action("重录") { redoStep(session) }
                action("取消本步") { select(session, index) }
                if (index > 0) action("间隔 ${draft.delayBeforeMs} ms") { editDelay(draft) }
            }
            else -> {
                if (index > 0) action("上一步") { select(session, index - 1) }
                if (index < session.steps.lastIndex ||
                    (confirmed != null && session.steps.size < TouchPolicy.MAX_STEPS)
                ) action("下一步") { select(session, index + 1) }
                if (session.capturing) {
                    action("隐藏工具栏") { hideToolbar(session) }
                    if (confirmed != null) action("取消重录") { select(session, index) }
                } else if (confirmed != null) {
                    action("重录本步") { redoStep(session) }
                    if (index > 0) action("间隔 ${confirmed.delayBeforeMs} ms") { editDelay(confirmed) }
                }
                if (session.steps.isNotEmpty() && !(session.capturing && confirmed != null)) {
                    action("试运行") { startTrial(session) }
                    action("保存") { finish(session, Result.Saved(session.variant())) }
                }
                action("退出录制") { finish(session, Result.Cancelled) }
            }
        }
        val previews = session.steps.toMutableList()
        if (draft != null) {
            if (index == previews.size) previews.add(draft) else previews[index] = draft
        }
        val stepText = when {
            session.editingDelay -> "选择上一步结束后的等待时间"
            draft != null -> "${stepName(draft)}预览"
            session.capturing -> "点按或单指滑动"
            confirmed != null -> "${stepName(confirmed)} · ${confirmed.durationMs} ms"
            else -> ""
        }
        val status = "${layoutName(session.target.layout)}  ·  第 ${index + 1} 步  ·  ${session.notice ?: stepText}"
        overlay.applyAppearance(currentAppearance())
        overlay.render(status, previews, index, session.capturing, !session.toolbarHidden, actions)
    }

    private fun currentAppearance(): AppearanceSettings = runCatching {
        (service.application as? MapperApplication)?.configStore?.config?.value?.appearance
    }.getOrNull() ?: AppearanceSettings()

    private fun startTrial(session: Session) {
        if (!removeOverlay(session)) {
            finish(session, Result.Failed(Failure.OVERLAY_UNAVAILABLE))
            return
        }
        main.postDelayed(session.trial, OVERLAY_SETTLE_MS)
    }

    private fun playTrial(session: Session) {
        if (!verifyTarget(session)) return
        session.trialSubmitted = true
        replayer.playTrial(session.variant(), session.target) onTrialResult@{ result ->
            if (!verifyTarget(session)) return@onTrialResult
            session.trialSubmitted = false
            if (result is TouchReplayer.Result.Failed && result.reason == TouchReplayer.Failure.TARGET_CHANGED) {
                finish(session, Result.Failed(Failure.TARGET_CHANGED))
                return@onTrialResult
            }
            session.notice = when (result) {
                TouchReplayer.Result.Completed -> "试运行完成"
                TouchReplayer.Result.Cancelled -> "试运行已取消"
                is TouchReplayer.Result.Failed -> result.stepIndex?.let { "试运行在第 ${it + 1} 步停止" }
                    ?: "试运行未能启动"
            }
            attachOverlay(session)
        }
    }

    private fun removeOverlay(session: Session): Boolean {
        val overlay = session.overlay ?: return true
        session.overlay = null
        overlay.visibility = View.INVISIBLE
        val windows = requireNotNull(windowManager)
        return try {
            windows.removeViewImmediate(overlay)
            true
        } catch (error: RuntimeException) {
            if (!overlay.isAttachedToWindow) return true
            Log.w(TAG, "Unable to remove touch recorder", error)
            val params = overlayParams(session.target.touchBounds)
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { windows.updateViewLayout(overlay, params) }
            runCatching { windows.removeView(overlay) }
            false
        }
    }

    private fun finish(session: Session, result: Result) {
        if (active !== session) return
        active = null
        main.removeCallbacks(session.watchTarget)
        main.removeCallbacks(session.showToolbar)
        main.removeCallbacks(session.trial)
        if (session.trialSubmitted) replayer.cancel()
        val removed = removeOverlay(session)
        replayer.releaseRecording()
        val outcome = if (removed) result else Result.Failed(Failure.OVERLAY_UNAVAILABLE)
        main.post { session.onResult(outcome) }
    }

    private fun reject(onResult: (Result) -> Unit, failure: Failure): Boolean {
        main.post { onResult(Result.Failed(failure)) }
        return false
    }

    private fun overlayParams(area: TouchArea) = WindowManager.LayoutParams(
        area.width,
        area.height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        x = area.left
        y = area.top
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        windowAnimations = 0
        title = "KeyWeave:TouchRecorder"
    }

    private fun layoutName(layout: TouchLayout): String = when (layout) {
        TouchLayout.PORTRAIT -> "竖屏"
        TouchLayout.LANDSCAPE -> "横屏"
        TouchLayout.SPLIT_PORTRAIT -> "竖屏分屏"
        TouchLayout.SPLIT_LANDSCAPE -> "横屏分屏"
    }

    private fun stepName(step: TouchStep) = if (step.points.size == 1) "点按" else "滑动"

    private companion object {
        const val TAG = "TouchRecorder"
        const val TARGET_CHECK_MS = 250L
        const val OVERLAY_SETTLE_MS = 120L
        const val TOOLBAR_HIDDEN_MS = 5_000L
        const val DEFAULT_DELAY_MS = 250L
        val DELAY_OPTIONS_MS = listOf(0L, 100L, DEFAULT_DELAY_MS, 500L, 1_000L, 2_000L, TouchPolicy.MAX_DELAY_MS)
    }
}
