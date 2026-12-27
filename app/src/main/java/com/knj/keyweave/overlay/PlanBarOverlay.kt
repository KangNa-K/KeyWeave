package com.knj.keyweave.overlay

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.os.Build
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.knj.keyweave.model.MappingPlan
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.PlanBarPosition
import com.knj.keyweave.model.PlanBarSettings
import com.knj.keyweave.model.ScopedPlans
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.runtime.WindowTarget
import com.knj.keyweave.ui.ConfiguredManagementTheme
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

internal class PlanBarOverlay(
    service: AccessibilityService,
    private val config: StateFlow<MappingConfig>,
    private val profileId: String,
    private val onSelect: (String) -> Unit,
    private val onPosition: (PlanBarPosition) -> Unit,
) : SavedStateRegistryOwner {
    override val lifecycle = LifecycleRegistry(this)
    private val state = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = state.savedStateRegistry
    private val manager = service.getSystemService(WindowManager::class.java)
    private val view = ComposeView(service)
    private var params: WindowManager.LayoutParams? = null
    private var removed = false
    private var settings by mutableStateOf(PlanBarSettings(deviceId = ""))
    private var group by mutableStateOf<ScopedPlans?>(null)
    private var targetBounds = Rect()
    private var barSize = PlanBarSizePx(1, 1)
    private var labelWidthDp by mutableIntStateOf(0)
    private var resizing: ValueAnimator? = null
    private var dragging = false
    private var visible by mutableStateOf(emptyList<MappingPlan>())
    private var currentPosition = PlanBarPosition()

    private var target: WindowTarget? = null
    private var configured: PlanBarSettings? = null

    fun matches(settings: PlanBarSettings, profileId: String) =
        this.profileId == profileId && this.settings.deviceId == settings.deviceId &&
            this.settings.packageName == settings.packageName

    fun render(target: WindowTarget, settings: PlanBarSettings, group: ScopedPlans) {
        val reset = configured?.collapsed != settings.collapsed ||
            (settings.collapsed && this.group?.activeId != group.activeId)
        configured = settings
        this.target = target
        val collapsed = if (reset) settings.collapsed else this.settings.collapsed
        layout(target, settings.copy(collapsed = collapsed), group)
    }

    private fun layout(target: WindowTarget, settings: PlanBarSettings, group: ScopedPlans) {
        if (removed) return
        val bounds = target.touchBounds
        if (this.settings == settings && this.group == group && targetBounds == bounds &&
            currentPosition == settings.positionFor(target.layout)) return
        val animate = this.settings.collapsed != settings.collapsed && targetBounds == bounds &&
            this.settings.horizontal == settings.horizontal
        dragging = false
        this.settings = settings
        this.group = group
        targetBounds = Rect(bounds)
        val horizontal = settings.horizontal
        val byId = group.plans.associateBy { it.id }
        visible = (settings.order + byId.keys).distinct().filterNot { it in settings.hidden }.mapNotNull(byId::get)
        val metrics = view.resources.displayMetrics
        val paint = android.graphics.Paint().apply { textSize = 14f * metrics.density * view.resources.configuration.fontScale }
        val labels = if (settings.collapsed) listOf(group.active) else visible + group.active
        labelWidthDp = (labels.maxOf { paint.measureText(it.name) } / metrics.density).roundToInt()
        barSize = PlanBarGeometry.size(settings.size, horizontal, metrics.density, visible.size,
            settings.collapsed, labelWidthDp, PlanBarArea(bounds.left, bounds.top, bounds.right, bounds.bottom))
        currentPosition = settings.positionFor(target.layout)
        val position = currentPosition
        val (x, y) = PlanBarGeometry.origin(targetBounds, barSize, horizontal, position)
        val next = params
        if (next == null) {
            state.performRestore(null)
            view.setViewTreeLifecycleOwner(this)
            view.setViewTreeSavedStateRegistryOwner(this)
            lifecycle.currentState = Lifecycle.State.RESUMED
            view.setContent { ConfiguredManagementTheme(config) { Content() } }
            val created = WindowManager.LayoutParams(
                barSize.width, barSize.height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                this.x = x
                this.y = y
                setFitInsetsTypes(0)
                // The system move animation otherwise trails the window resize.
                if (Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
                title = "KeyWeave · 方案栏"
            }
            params = created
            try {
                manager.addView(view, created)
            } catch (failure: RuntimeException) {
                remove()
                throw failure
            }
        } else {
            resizing?.cancel()
            val start = PlanBarSizePx(next.width, next.height)
            if (animate && start != barSize && Build.VERSION.SDK_INT >= 34) {
                resizing = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = if (settings.collapsed) 120L else 160L
                    interpolator = android.view.animation.DecelerateInterpolator()
                    addUpdateListener {
                        val progress = it.animatedFraction
                        val size = PlanBarSizePx(
                            start.width + ((barSize.width - start.width) * progress).roundToInt(),
                            start.height + ((barSize.height - start.height) * progress).roundToInt(),
                        )
                        val (left, top) = PlanBarGeometry.origin(targetBounds, size, horizontal, position)
                        resize(next, size, left, top)
                    }
                    start()
                }
            } else {
                resize(next, barSize, x, y)
            }
        }
    }

    private fun resize(window: WindowManager.LayoutParams, size: PlanBarSizePx, x: Int, y: Int) {
        window.width = size.width
        window.height = size.height
        window.x = x
        window.y = y
        manager.updateViewLayout(view, window)
    }

    fun remove() {
        if (removed) return
        removed = true
        resizing?.cancel()
        if (view.parent != null) runCatching { manager.removeViewImmediate(view) }
        view.disposeComposition()
        lifecycle.currentState = Lifecycle.State.DESTROYED
        params = null
    }

    fun feedback() {
        if (settings.haptics) view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }

    private fun move(x: Int, y: Int) {
        val window = params ?: return
        window.x = x.coerceIn(targetBounds.left, targetBounds.right - barSize.width)
        window.y = y.coerceIn(targetBounds.top, targetBounds.bottom - barSize.height)
        manager.updateViewLayout(view, window)
    }

    @Composable
    private fun Content() {
        val current = group ?: return
        val horizontal = settings.horizontal
        val drag = Modifier.pointerInput(targetBounds, barSize, horizontal) {
            fun snap(save: Boolean) {
                val window = params ?: return
                if (!dragging) return
                dragging = false
                val position = if (save) PlanBarGeometry.position(targetBounds, barSize, horizontal, window.x, window.y)
                    else currentPosition
                val (x, y) = PlanBarGeometry.origin(targetBounds, barSize, horizontal, position)
                move(x, y)
                if (save) onPosition(position)
            }
            detectDragGestures(onDragStart = { dragging = resizing?.isRunning != true }, onDragEnd = { snap(true) },
                onDragCancel = { snap(false) }) { change, delta ->
                change.consume()
                val window = params ?: return@detectDragGestures
                if (dragging) move(window.x + delta.x.roundToInt(), window.y + delta.y.roundToInt())
            }
        }
        PlanBarFace(settings, current.active, visible, labelWidthDp, drag, onSelect) { collapsed ->
            target?.let { layout(it, settings.copy(collapsed = collapsed), current) }
        }
    }
}

@Composable
internal fun PlanBarFace(
    settings: PlanBarSettings, active: MappingPlan, visible: List<MappingPlan>, labelWidthDp: Int, drag: Modifier,
    onSelect: (String) -> Unit, onCollapsed: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val horizontal = settings.horizontal
    val collapsed = settings.collapsed || visible.isEmpty()
    Surface(Modifier.fillMaxSize(), shape = MaterialTheme.shapes.large,
        color = (if (collapsed) colors.primaryContainer else colors.surfaceContainer).copy(alpha = settings.opacity),
        border = BorderStroke(1.dp, if (collapsed) colors.primary.copy(alpha = .45f) else colors.outlineVariant)) {
        if (collapsed) {
            Box(Modifier.fillMaxSize().then(drag)
                .semantics { contentDescription = "展开方案栏" }
                .clickable(role = Role.Button) { onCollapsed(false) },
                contentAlignment = Alignment.Center) {
                Text(active.name, style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold, color = colors.onPrimaryContainer,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            return@Surface
        }
        val scroll = rememberScrollState()
        val cellWidth = PlanBarGeometry.cellWidth(settings.size, labelWidthDp).dp
        val cellHeight = PlanBarGeometry.cellHeight(settings.size).dp
        val buttons: @Composable () -> Unit = {
            visible.forEach { plan ->
                val selected = active.id == plan.id
                val background by animateColorAsState(
                    colors.primaryContainer.copy(alpha = if (selected) 1f else 0f), tween(120),
                )
                val shape = MaterialTheme.shapes.medium
                val cell = if (horizontal) {
                    Modifier.fillMaxHeight().width(cellWidth)
                } else {
                    Modifier.fillMaxWidth().height(cellHeight)
                }
                val control = when {
                    selected -> cell.then(drag).semantics { contentDescription = "收起方案栏" }
                        .selectable(true, role = Role.Tab) { onCollapsed(true) }
                    active.id in settings.hidden -> {
                        val item = if (plan == visible.first()) cell.then(drag) else cell
                        item.combinedClickable(
                            role = Role.Tab,
                            onClick = { onSelect(plan.id) },
                            onLongClickLabel = "收起方案栏",
                            onLongClick = { onCollapsed(true) },
                        )
                    }
                    else -> cell.selectable(false, role = Role.Tab) { onSelect(plan.id) }
                }
                Box(control
                    .padding(4.dp).clip(shape).background(background)
                    .border(1.dp, colors.primary.copy(alpha = background.alpha * .42f), shape)
                    .padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                    Text(plan.name, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                        color = if (selected) colors.onPrimaryContainer else colors.onSurface,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (horizontal) {
            Row(Modifier.horizontalScroll(scroll)) { buttons() }
        } else {
            Column(Modifier.verticalScroll(scroll)) { buttons() }
        }
    }
}

private fun PlanBarSettings.positionFor(layout: TouchLayout): PlanBarPosition =
    if (layout == TouchLayout.LANDSCAPE || layout == TouchLayout.SPLIT_LANDSCAPE) landscape else portrait
