package com.knj.keyweave.overlay

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.ui.ConfiguredManagementTheme
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class ActionFeedbackOverlay(
    private val service: AccessibilityService,
    private val scope: CoroutineScope,
    private val config: StateFlow<MappingConfig>,
) : SavedStateRegistryOwner {
    override val lifecycle = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = savedState.savedStateRegistry
    private val manager = service.getSystemService(WindowManager::class.java)
    private val view = ComposeView(service)
    private var params: WindowManager.LayoutParams? = null
    private var message by mutableStateOf("")
    private var successful by mutableStateOf(true)
    private var visible by mutableStateOf(false)
    private var dismissJob: Job? = null

    fun show(text: String, success: Boolean, bounds: Rect, durationMs: Int) {
        if (text.isBlank() || bounds.isEmpty) return
        message = text
        successful = success
        visible = true
        val density = view.resources.displayMetrics.density
        val metrics = manager.maximumWindowMetrics
        val display = metrics.bounds
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        val window = params ?: WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.RIGHT
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "KeyWeave · 操作提示"
        }.also {
            params = it
            savedState.performRestore(null)
            view.setViewTreeLifecycleOwner(this)
            view.setViewTreeSavedStateRegistryOwner(this)
            lifecycle.currentState = Lifecycle.State.RESUMED
            view.setContent { ConfiguredManagementTheme(config) { Content() } }
        }
        window.x = ActionFeedbackPlacement.trailingOffsetPx(display.right, bounds.right, insets.right, density)
        window.y = ActionFeedbackPlacement.topOffsetPx(bounds.top, display.top + insets.top, density) - display.top
        try {
            if (view.parent == null) manager.addView(view, window) else manager.updateViewLayout(view, window)
        } catch (_: RuntimeException) {
            remove()
            return
        }
        dismissJob?.cancel()
        dismissJob = scope.launch {
            delay(durationMs.toLong())
            visible = false
        }
    }

    fun remove() {
        dismissJob?.cancel()
        dismissJob = null
        visible = false
        if (view.parent != null) runCatching { manager.removeViewImmediate(view) }
        view.disposeComposition()
        lifecycle.currentState = Lifecycle.State.DESTROYED
        params = null
    }

    @androidx.compose.runtime.Composable
    private fun Content() {
        AnimatedVisibility(visible, enter = fadeIn(tween(100)), exit = fadeOut(tween(150))) {
            val colors = MaterialTheme.colorScheme
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = if (successful) colors.surfaceContainer else colors.errorContainer,
                contentColor = if (successful) colors.onSurface else colors.onErrorContainer,
                border = BorderStroke(1.dp, if (successful) colors.outlineVariant else colors.error.copy(alpha = .4f)),
                shadowElevation = 3.dp,
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(if (successful) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                        null, Modifier.size(18.dp), tint = if (successful) colors.tertiary else colors.onErrorContainer)
                    Text(
                        message,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
