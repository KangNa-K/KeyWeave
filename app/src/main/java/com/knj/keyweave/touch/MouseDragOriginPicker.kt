package com.knj.keyweave.touch

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.MainThread
import com.knj.keyweave.model.MouseDragAnchor
import com.knj.keyweave.model.TouchPoint
import com.knj.keyweave.runtime.WindowTarget
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Owns the temporary overlay that records one fixed drag start point in the focused app window. */
@MainThread
internal class MouseDragOriginPicker(
    private val service: AccessibilityService,
    private val targetProvider: () -> WindowTarget?,
    private val displayManager: DisplayManager? = service.getSystemService(DisplayManager::class.java),
    private val windowManager: WindowManager? = service.getSystemService(WindowManager::class.java),
) {
    sealed interface Result {
        data class Picked(val anchor: MouseDragAnchor) : Result
        data object Cancelled : Result
        data class Failed(val reason: Failure) : Result
    }

    enum class Failure { BUSY, ACCESSIBILITY_UNAVAILABLE, WRONG_TARGET, TARGET_CHANGED, OVERLAY_UNAVAILABLE }

    private inner class Session(val target: TouchTarget, val onResult: (Result) -> Unit) {
        var overlay: MouseDragOriginOverlay? = null
        val watchTarget = object : Runnable {
            override fun run() {
                if (active !== this@Session) return
                onTargetChanged()
                if (active === this@Session) main.postDelayed(this, TARGET_CHECK_MS)
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var active: Session? = null

    val isActive: Boolean get() = active != null

    fun start(expectedPackageName: String, expectedLayout: com.knj.keyweave.model.TouchLayout, onResult: (Result) -> Unit): Boolean {
        checkTouchMainThread()
        if (isActive) return reject(onResult, Failure.BUSY)
        val target = readTarget() ?: return reject(onResult, Failure.WRONG_TARGET)
        if (target.packageName != expectedPackageName) return reject(onResult, Failure.WRONG_TARGET)
        if (target.layout != expectedLayout) return reject(onResult, Failure.TARGET_CHANGED)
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
        active?.let(::verifyTarget)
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
        val windows = windowManager ?: run {
            finish(session, Result.Failed(Failure.OVERLAY_UNAVAILABLE))
            return false
        }
        val area = session.target.touchBounds
        val overlay = MouseDragOriginOverlay(
            service,
            bounds = area,
            onPick = { x, y ->
                if (verifyOverlay(session)) pick(session, x, y)
            },
            onCancel = {
                if (verifyOverlay(session)) finish(session, Result.Cancelled)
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
        return try {
            windows.addView(overlay, overlayParams(area))
            true
        } catch (error: RuntimeException) {
            Log.w(TAG, "Unable to attach mouse drag origin picker", error)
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

    private fun pick(session: Session, x: Float, y: Float) {
        val area = session.target.touchBounds
        if (area.width < 2 || area.height < 2) {
            finish(session, Result.Failed(Failure.OVERLAY_UNAVAILABLE))
            return
        }
        val point = TouchPoint(
            (x / (area.width - 1f)).coerceIn(0f, 1f),
            (y / (area.height - 1f)).coerceIn(0f, 1f),
        )
        finish(
            session,
            Result.Picked(
                MouseDragAnchor(
                    packageName = session.target.packageName,
                    layout = session.target.layout,
                    point = point,
                    referenceWidthPx = area.width,
                    referenceHeightPx = area.height,
                ),
            ),
        )
    }

    private fun removeOverlay(session: Session): Boolean {
        val overlay = session.overlay ?: return true
        session.overlay = null
        overlay.visibility = View.INVISIBLE
        val windows = windowManager ?: return true
        return try {
            windows.removeViewImmediate(overlay)
            true
        } catch (error: RuntimeException) {
            if (!overlay.isAttachedToWindow) return true
            Log.w(TAG, "Unable to remove mouse drag origin picker", error)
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
        val removed = removeOverlay(session)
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
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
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
        title = "KeyWeave:MouseDragOrigin"
    }

    private companion object {
        const val TAG = "MouseDragOriginPicker"
        const val TARGET_CHECK_MS = 150L
    }
}

private class MouseDragOriginOverlay(
    context: Context,
    private val bounds: TouchArea,
    private val onPick: (Float, Float) -> Unit,
    private val onCancel: () -> Unit,
) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val hint = TextView(context).apply {
        text = "轻点要作为拖拽起点的位置"
        textSize = 16f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(12), dp(14), dp(12))
        setBackgroundColor(0xdd20252e.toInt())
    }
    private val cancelButton = Button(context).apply {
        text = "取消"
        textSize = 14f
        isAllCaps = false
        setTextColor(Color.WHITE)
        setBackgroundColor(0xdd3a4250.toInt())
        minWidth = 0
        minHeight = 0
        setPadding(dp(12), 0, dp(12), 0)
        setOnClickListener { onCancel() }
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = dp(2).toFloat()
        style = Paint.Style.STROKE
    }
    private var trackedPointer = -1
    private var downX = 0f
    private var downY = 0f
    private var markerX = Float.NaN
    private var markerY = Float.NaN
    private var validTap = true

    init {
        setBackgroundColor(0x66000000)
        isClickable = true
        isMotionEventSplittingEnabled = false
        addView(hint, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            leftMargin = dp(16)
            rightMargin = dp(92)
            topMargin = dp(18)
        })
        addView(cancelButton, LayoutParams(dp(72), dp(44), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(12)
            rightMargin = dp(12)
        })
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                trackedPointer = event.getPointerId(0)
                downX = event.x
                downY = event.y
                markerX = downX
                markerY = downY
                validTap = true
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> validTap = false
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(trackedPointer)
                if (index >= 0) updateMarker(event.getX(index), event.getY(index))
            }
            MotionEvent.ACTION_UP -> {
                val index = event.findPointerIndex(trackedPointer)
                if (index >= 0) {
                    val x = event.getX(index)
                    val y = event.getY(index)
                    updateMarker(x, y)
                    val within = hypot(x - downX, y - downY) <= slop
                    markerX = Float.NaN
                    markerY = Float.NaN
                    invalidate()
                    if (validTap && within) {
                        onPick(x.coerceIn(0f, width - 1f), y.coerceIn(0f, height - 1f))
                    } else {
                        hint.text = "请轻点选择起点"
                    }
                    trackedPointer = -1
                    return true
                }
                trackedPointer = -1
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                trackedPointer = -1
                markerX = Float.NaN
                markerY = Float.NaN
                invalidate()
            }
        }
        return true
    }

    private fun updateMarker(x: Float, y: Float) {
        if (hypot(x - downX, y - downY) > slop) validTap = false
        markerX = x
        markerY = y
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!markerX.isFinite() || !markerY.isFinite()) return
        val radius = dp(18).toFloat()
        canvas.drawCircle(markerX, markerY, radius, markerPaint)
        canvas.drawLine(markerX - radius - dp(10), markerY, markerX + radius + dp(10), markerY, markerPaint)
        canvas.drawLine(markerX, markerY - radius - dp(10), markerX, markerY + radius + dp(10), markerPaint)
    }

    fun matchesBounds(): Boolean {
        val location = IntArray(2).also(::getLocationOnScreen)
        return width == bounds.width && height == bounds.height &&
            location[0] == bounds.left && location[1] == bounds.top
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
