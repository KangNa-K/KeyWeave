package com.knj.keyweave.touch

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.knj.keyweave.model.TouchPoint
import com.knj.keyweave.model.TouchStep
import kotlin.math.roundToInt

internal class TouchRecorderOverlay(
    context: Context,
    private val bounds: TouchArea,
    onStep: (TouchStep) -> Unit,
    onInvalidStroke: (String) -> Unit,
) : FrameLayout(context) {
    data class Action(val title: String, val run: () -> Unit)

    private val surface = CaptureSurface(context, onStep, onInvalidStroke)
    private val toolbar = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(5), dp(4), dp(5), dp(4))
        setBackgroundColor(0xf0202126.toInt())
        isClickable = true
    }
    private val status = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 14f
        setPadding(dp(6), dp(4), dp(6), dp(4))
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val actions = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val toolbarScroll = ScrollView(context).apply {
        isClickable = true
        addView(toolbar)
    }

    init {
        isMotionEventSplittingEnabled = false
        addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        toolbar.addView(status)
        toolbar.addView(actions)
        addView(toolbarScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP))
    }

    fun render(
        message: String,
        previews: List<TouchStep>,
        selectedIndex: Int,
        capturing: Boolean,
        showToolbar: Boolean,
        availableActions: List<Action>,
    ) {
        surface.update(previews, selectedIndex, capturing)
        toolbarScroll.visibility = if (showToolbar) VISIBLE else GONE
        if (!showToolbar) return
        status.text = message
        toolbarScroll.scrollTo(0, 0)
        actions.removeAllViews()
        val columns = ((bounds.width - dp(10)) / dp(82)).coerceAtLeast(2)
        availableActions.chunked(columns).forEach { row ->
            actions.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                row.forEach { action ->
                    addView(Button(context).apply {
                        text = action.title
                        textSize = 13f
                        isAllCaps = false
                        minWidth = 0
                        minHeight = dp(48)
                        setPadding(dp(4), dp(2), dp(4), dp(2))
                        setOnClickListener { action.run() }
                    }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                }
            })
        }
    }

    fun matchesBounds(): Boolean {
        val location = IntArray(2).also(::getLocationOnScreen)
        return width == bounds.width && height == bounds.height &&
            location[0] == bounds.left && location[1] == bounds.top
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private inner class CaptureSurface(
        context: Context,
        private val onStep: (TouchStep) -> Unit,
        private val onInvalidStroke: (String) -> Unit,
    ) : View(context) {
        private var previews = emptyList<TouchStep>()
        private var selectedIndex = -1
        private var capturing = false
        private var pointerId = -1
        private var stroke: TouchStroke? = null
        private var strokeError: String? = null
        private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private val path = Path()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = dp(3).toFloat()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            textSize = dp(12).toFloat()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun update(steps: List<TouchStep>, selectedIndex: Int, capturing: Boolean) {
            previews = steps
            this.selectedIndex = selectedIndex
            this.capturing = capturing
            if (!capturing) clearStroke()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(0x14000000)
            previews.forEachIndexed { index, step ->
                if (index != selectedIndex) renderPath(canvas, step.points, 0x9f71b7ff.toInt(), index + 1)
            }
            previews.getOrNull(selectedIndex)?.let {
                renderPath(canvas, it.points, 0xff6cd8fb.toInt(), selectedIndex + 1)
            }
            stroke?.let { renderPath(canvas, it.points, 0xfffcb866.toInt()) }
        }

        private fun renderPath(canvas: Canvas, points: List<TouchPoint>, color: Int, number: Int? = null) {
            val first = points.firstOrNull() ?: return
            val startX = first.x * (width - 1)
            val startY = first.y * (height - 1)
            paint.color = color
            paint.style = Paint.Style.STROKE
            path.rewind()
            path.moveTo(startX, startY)
            for (index in 1 until points.size) {
                val point = points[index]
                path.lineTo(point.x * (width - 1), point.y * (height - 1))
            }
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
            val last = points.last()
            canvas.drawCircle(last.x * (width - 1), last.y * (height - 1), dp(4).toFloat(), paint)
            val radius = dp(10).toFloat()
            val badgeX = startX.coerceIn(radius, maxOf(radius, width - radius))
            val badgeY = startY.coerceIn(radius, maxOf(radius, height - radius))
            canvas.drawCircle(badgeX, badgeY, radius, paint)
            if (number != null) {
                paint.color = Color.BLACK
                canvas.drawText(number.toString(), badgeX, badgeY - (paint.ascent() + paint.descent()) / 2, paint)
            }
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!capturing) return true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    clearStroke()
                    pointerId = event.getPointerId(0)
                    if (event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) {
                        rejectStroke("请使用手指录制")
                    } else {
                        stroke = TouchStroke(TouchArea(0, 0, width, height), slop)
                        sample(event)
                    }
                }
                MotionEvent.ACTION_MOVE -> sample(event)
                MotionEvent.ACTION_POINTER_DOWN -> rejectStroke("请只使用一根手指")
                MotionEvent.ACTION_UP -> {
                    if (Build.VERSION.SDK_INT >= 33 && event.flags and MotionEvent.FLAG_CANCELED != 0) {
                        clearStroke()
                        invalidate()
                        return true
                    }
                    sample(event)
                    val step = stroke?.finish(event.eventTime - event.downTime, ViewConfiguration.getLongPressTimeout())
                    val error = strokeError
                    clearStroke()
                    if (step == null) {
                        onInvalidStroke(error ?: "请点按或在目标区域内单指滑动，滑动最多 5 秒")
                    } else {
                        if (step.points.size == 1) performClick()
                        onStep(step)
                    }
                }
                MotionEvent.ACTION_CANCEL -> clearStroke()
            }
            invalidate()
            return true
        }

        private fun sample(event: MotionEvent) {
            val current = stroke ?: return
            val index = event.findPointerIndex(pointerId)
            if (index < 0 || event.eventTime - event.downTime > TouchPolicy.MAX_DURATION_MS) {
                rejectStroke("滑动最多 5 秒，请重录")
                return
            }
            for (sample in 0 until event.historySize) {
                if (!current.add(event.getHistoricalX(index, sample), event.getHistoricalY(index, sample))) {
                    rejectStroke("请在目标区域内单指滑动")
                    return
                }
            }
            if (!current.add(event.getX(index), event.getY(index))) rejectStroke("请在目标区域内单指滑动")
        }

        private fun rejectStroke(message: String) {
            stroke = null
            strokeError = message
        }

        private fun clearStroke() {
            stroke = null
            pointerId = -1
            strokeError = null
        }
    }
}

internal class TouchStroke(private val area: TouchArea, slop: Float) {
    private val slopSquared = slop * slop
    private var origin: TouchPixel? = null
    private var moved = false
    private val samples = mutableListOf<TouchPoint>()
    val points: List<TouchPoint> get() = samples

    fun add(x: Float, y: Float): Boolean {
        val pixel = TouchPixel(x, y)
        val normalized = area.normalize(pixel) ?: return false
        val first = origin ?: pixel.also { origin = it }
        val dx = x - first.x
        val dy = y - first.y
        if (dx * dx + dy * dy > slopSquared) moved = true
        if (samples.lastOrNull() != normalized) {
            if (samples.size == MAX_RAW_POINTS) return false
            samples.add(normalized)
        }
        return true
    }

    fun finish(durationMs: Long, longPressTimeoutMs: Int): TouchStep? {
        if (samples.isEmpty() || durationMs !in 0..TouchPolicy.MAX_DURATION_MS) return null
        if (!moved || samples.size == 1) {
            if (durationMs >= longPressTimeoutMs) return null
            return TouchStep(listOf(samples.first()), TouchPolicy.TAP_DURATION_MS)
        }
        val points = if (samples.size > TouchPolicy.MAX_POINTS) {
            List(TouchPolicy.MAX_POINTS) { index ->
                samples[(index.toLong() * samples.lastIndex / (TouchPolicy.MAX_POINTS - 1)).toInt()]
            }
        } else samples.toList()
        if (points.all { it == points.first() }) return null
        return TouchStep(points, durationMs.coerceAtLeast(TouchPolicy.MIN_SWIPE_DURATION_MS))
    }

    private companion object {
        const val MAX_RAW_POINTS = 4_096
    }
}
