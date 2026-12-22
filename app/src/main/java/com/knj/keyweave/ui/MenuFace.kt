package com.knj.keyweave.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.MenuEntry
import com.knj.keyweave.overlay.CustomMenuPointPx
import com.knj.keyweave.overlay.CustomMenuRadialLayout
import com.knj.keyweave.overlay.ToolWheelGesture
import com.knj.keyweave.overlay.ToolWheelTarget
import com.knj.keyweave.overlay.toolWheelTarget
import com.knj.keyweave.runtime.WheelSelection
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

internal val menuIcons: Map<String, ImageVector> = mapOf(
    "KEYBOARD_SHORTCUT" to Icons.Outlined.Keyboard,
    "BRUSH" to Icons.Outlined.Brush,
    "ERASER" to Icons.Outlined.AutoFixNormal,
    "SMUDGE" to Icons.Outlined.BlurOn,
    "COLOR_WHEEL" to Icons.Outlined.Palette,
    "EYEDROPPER" to Icons.Outlined.Colorize,
    "FILL" to Icons.Outlined.FormatColorFill,
    "LAYERS" to Icons.Outlined.Layers,
    "SELECTION" to Icons.Outlined.SelectAll,
    "MOVE" to Icons.Outlined.OpenWith,
    "UNDO" to Icons.AutoMirrored.Outlined.Undo,
    "REDO" to Icons.AutoMirrored.Outlined.Redo,
    "CUT" to Icons.Outlined.ContentCut,
    "COPY" to Icons.Outlined.ContentCopy,
    "PASTE" to Icons.Outlined.ContentPaste,
    "SAVE" to Icons.Outlined.Save,
    "CLEAR" to Icons.Outlined.Delete,
    "TOOLS" to Icons.Outlined.Build,
    "SETTINGS" to Icons.Outlined.Settings,
    "QUICK_ACCESS" to Icons.Outlined.Star,
)

private val MenuEntry.available get() = enabled && action != null
internal fun menuIcon(icon: String): ImageVector = menuIcons[icon] ?: when (icon) {
    "MATERIALS", "PHOTO_LIBRARY", "REFERENCE" -> Icons.Outlined.Collections
    "CLOSE_FILE" -> Icons.Outlined.Close
    "LIQUIFY", "TRANSFORM_MESH" -> Icons.Outlined.GridOn
    "WILLOW_BRUSH", "SUB_TOOL", "PEN_PRESSURE" -> Icons.Outlined.Edit
    "FILTER", "IMAGE_ADJUST" -> Icons.Outlined.Tune
    "PAINT_BUCKET", "GRADIENT_FILL" -> Icons.Outlined.FormatColorFill
    "SHAPE" -> Icons.Outlined.Category
    "TEXT", "FONT" -> Icons.Outlined.TextFields
    "ANIMATION", "TIMELAPSE_RECORD", "TIMELAPSE_EXPORT" -> Icons.Outlined.Movie
    "IMPORT", "OPEN_FILE", "DEVICE_STORAGE" -> Icons.Outlined.FolderOpen
    "SYMMETRY", "FLIP_HORIZONTAL", "FLIP_VERTICAL" -> Icons.Outlined.Flip
    "GUIDE", "RULER", "CONNECTOR_LINE" -> Icons.Outlined.Straighten
    "NAVIGATOR" -> Icons.Outlined.Explore
    "THREE_D" -> Icons.Outlined.ViewInAr
    "SAVE_AS" -> Icons.Outlined.SaveAs
    "CANVAS_ADJUST", "IMAGE_SIZE", "CANVAS_SIZE", "CROP" -> Icons.Outlined.Crop
    "CANVAS_STAMP" -> Icons.Outlined.ContentPaste
    "COLOR_SETTINGS" -> Icons.Outlined.Palette
    "NEW_FILE", "NEW_LAYER" -> Icons.AutoMirrored.Outlined.NoteAdd
    "LAYER_GROUP", "LAYER_PROPERTIES" -> Icons.Outlined.Layers
    "RESTORE", "HISTORY" -> Icons.Outlined.History
    "ROTATE_CANVAS", "ROTATE_90", "ROTATE_180" -> Icons.AutoMirrored.Outlined.RotateRight
    "EXPORT_IMAGE", "COMIC_EXPORT", "VECTOR_EXPORT", "SHARE" -> Icons.Outlined.Share
    "SMARTPHONE" -> Icons.Outlined.Smartphone
    "MODIFIER_KEYS" -> Icons.Outlined.Keyboard
    "SELECTION_INVERT", "SELECTION_EXPAND", "SELECTION_SHRINK", "DESELECT" -> Icons.Outlined.SelectAll
    "CLEAR_OUTSIDE" -> Icons.Outlined.DeleteOutline
    "TRANSFORM_SCALE", "TRANSFORM_FREE" -> Icons.Outlined.OpenWith
    "COMMAND_BAR", "MENU_BAR" -> Icons.Outlined.Menu
    "AUTO_ACTION" -> Icons.Outlined.PlayArrow
    "INFORMATION" -> Icons.Outlined.Info
    "ENVIRONMENT", "CANVAS_PROPERTIES", "TOOL_PROPERTIES", "SUB_TOOL_ADVANCED" -> Icons.Outlined.Settings
    else -> if (icon.startsWith("FORMAT_")) Icons.Outlined.Image else Icons.Outlined.Build
}

private val MenuEntry.image get() = menuIcon(icon)

@Composable
internal fun MenuFace(
    menu: ActionMenu,
    group: Int,
    editing: Boolean,
    onGroup: (Int) -> Unit,
    onEntry: (MenuEntry?, Int?) -> Unit,
    modifier: Modifier = Modifier,
    onClose: () -> Unit = {},
    onDrag: (Offset) -> Unit = {},
    selectedSlot: Int? = null,
    wheelSelection: WheelSelection? = null,
) {
    if (menu.wheel) {
        MenuWheel(
            menu, group.coerceIn(0, 2), editing, onGroup, onEntry, modifier, onClose, onDrag,
            selectedSlot, wheelSelection,
        )
    } else {
        MenuList(menu, editing, onEntry, modifier, onClose, onDrag, selectedSlot.takeIf { editing })
    }
}

@Composable
private fun MenuList(
    menu: ActionMenu,
    editing: Boolean,
    onEntry: (MenuEntry?, Int?) -> Unit,
    modifier: Modifier,
    onClose: () -> Unit,
    onDrag: (Offset) -> Unit,
    selectedIndex: Int?,
) {
    val drag by rememberUpdatedState(onDrag)
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.large
    val corners = rememberNestedCorners(shape)
    Surface(
        modifier.then(corners.modifier), shape = shape, color = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = if (editing) 1.dp else 3.dp,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (editing) "列表 · ${menu.name}" else menu.name,
                    Modifier.weight(1f).then(
                        if (editing) Modifier else Modifier.pointerInput(Unit) {
                            detectDragGestures { change, delta ->
                                change.consume()
                                drag(delta)
                            }
                        },
                    ).padding(vertical = 12.dp),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!editing) {
                    IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "关闭") }
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 12.dp))
            Column(
                Modifier.heightIn(max = 384.dp).verticalScroll(rememberScrollState())
                    .padding(start = 6.dp, end = 6.dp, bottom = 6.dp),
            ) {
                menu.items.forEachIndexed { index, entry ->
                    key(entry.id) {
                        MenuRow(corners, entry, selectedIndex == null && (editing || entry.available), selectedIndex == index) {
                            onEntry(entry, null)
                        }
                    }
                }
                if (editing && selectedIndex == null) {
                    MenuRow(corners, null, true) { onEntry(null, null) }
                } else if (menu.items.isEmpty()) {
                    Text("暂无条目", Modifier.padding(14.dp), color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun MenuRow(
    corners: NestedCorners, entry: MenuEntry?, enabled: Boolean, active: Boolean = false, onClick: () -> Unit,
) {
    val child = corners.child(MaterialTheme.shapes.medium)
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val highlighted = pressed || active
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().then(child.modifier).clip(child.shape)
            .background(if (highlighted) colors.primaryContainer else colors.surfaceContainer)
            .semantics { selected = active }
            .clickable(interactions, indication = null, enabled = enabled, onClick = onClick)
            .alpha(if (entry?.available == false && !highlighted) .5f else 1f)
            .padding(horizontal = 10.dp).heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(entry?.image ?: Icons.Outlined.Add, null, Modifier.size(18.dp),
            tint = if (highlighted || entry == null) colors.primary else colors.onSurfaceVariant)
        Text(
            entry?.name ?: "添加条目", Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            color = if (highlighted) colors.onPrimaryContainer else if (entry == null) colors.primary else colors.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        entry?.let { it.action?.label() ?: "待配置" }?.let { summary ->
            Text(
                summary, Modifier.weight(1f), textAlign = TextAlign.End,
                style = MaterialTheme.typography.bodySmall,
                color = if (highlighted) colors.onPrimaryContainer else colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MenuWheel(
    menu: ActionMenu,
    group: Int,
    editing: Boolean,
    onGroup: (Int) -> Unit,
    onEntry: (MenuEntry?, Int?) -> Unit,
    modifier: Modifier,
    onClose: () -> Unit,
    onDrag: (Offset) -> Unit,
    selectedSlot: Int?,
    wheelSelection: WheelSelection?,
) {
    val colors = MaterialTheme.colorScheme
    val entries = remember(menu.items) { menu.items.associateBy { it.slot } }
    var candidate by remember { mutableStateOf<Int?>(null) }
    val shownCandidate = wheelSelection?.slot?.takeIf { it in 0..7 } ?: selectedSlot ?: candidate
    var pressedGroup by remember { mutableStateOf<Int?>(null) }
    val drag by rememberUpdatedState(onDrag)
    val activate by rememberUpdatedState<(ToolWheelTarget) -> Unit> { target ->
        when (target) {
            ToolWheelTarget.Center, ToolWheelTarget.Outside -> if (!editing) onClose()
            is ToolWheelTarget.Group -> onGroup(target.index)
            is ToolWheelTarget.Sector -> {
                val slot = group * 8 + target.slot
                val entry = entries[slot]
                if (editing || entry?.available == true) onEntry(entry, slot)
            }
        }
    }
    BoxWithConstraints(
        modifier.aspectRatio(1f).pointerInput(menu.id, group, editing) {
            val gesture = ToolWheelGesture(viewConfiguration.touchSlop)
            awaitEachGesture {
                val down = awaitFirstDown()
                val radius = minOf(size.width, size.height) / 2f
                val layout = CustomMenuRadialLayout(CustomMenuPointPx(size.width / 2f, size.height / 2f), radius)
                val start = layout.toolWheelTarget(down.position.x, down.position.y)
                down.consume()
                gesture.begin(start, down.position.x, down.position.y)
                candidate = gesture.candidate
                pressedGroup = gesture.pressedGroup
                var dragging = false
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        val point = change.position
                        val target = layout.toolWheelTarget(point.x, point.y)
                        val delta = change.positionChange()
                        change.consume()
                        if (!change.pressed) {
                            if (!dragging) gesture.release(target, point.x, point.y)?.let(activate)
                            break
                        }
                        if (!editing && start is ToolWheelTarget.Group &&
                            (point - down.position).getDistance() > viewConfiguration.touchSlop
                        ) dragging = true
                        if (dragging) {
                            pressedGroup = null
                            drag(delta)
                        } else {
                            gesture.move(target, point.x, point.y)
                            candidate = gesture.candidate
                            pressedGroup = gesture.pressedGroup
                        }
                    }
                } finally {
                    gesture.cancel()
                    candidate = null
                    pressedGroup = null
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        val diameter = minOf(maxWidth, maxHeight)
        val radial = remember { CustomMenuRadialLayout(CustomMenuPointPx(0f, 0f), 1f) }
        val outer = (1f + radial.outerBandStart) / 2f
        val inner = (radial.neutralRadius + radial.outerBandStart) / 2f
        Spacer(Modifier.size(diameter).shadow(3.dp, CircleShape).drawWithCache {
            val radius = size.minDimension / 2f
            val halfGap = minOf(1.dp.toPx(), radius * .012f)
            val corner = minOf(7.dp.toPx(), radius * .06f)
            val hub = radius * radial.neutralRadius
            val boundary = radius * radial.outerBandStart
            fun ring(count: Int, sweep: Float, from: Float, to: Float) = List(count) { index ->
                menuSector(Offset(size.width / 2f, size.height / 2f), from + halfGap, to - halfGap,
                    -90f + sweep * (index - .5f), sweep, halfGap, corner)
            }
            val sectors = ring(8, radial.sectorDegrees, boundary, radius)
            val groups = ring(3, radial.groupDegrees, hub, boundary)
            onDrawBehind {
                drawCircle(colors.outlineVariant)
                sectors.forEachIndexed { index, path ->
                    drawPath(path, when {
                        index == shownCandidate -> colors.primary
                        entries[group * 8 + index] == null -> colors.surfaceContainerHigh
                        else -> colors.surfaceContainer
                    })
                }
                groups.forEachIndexed { index, path ->
                    drawPath(path, if (index == (pressedGroup ?: group)) colors.primaryContainer
                        else colors.surfaceContainerLow)
                }
                drawCircle(if (shownCandidate == null) colors.surfaceContainer else colors.primaryContainer, hub - halfGap)
            }
        })
        fun position(index: Int, sweep: Float, distance: Float): Modifier {
            val radians = Math.toRadians((index * sweep).toDouble())
            val offset = diameter * (distance / 2f)
            return Modifier.absoluteOffset(offset * sin(radians).toFloat(), offset * -cos(radians).toFloat())
        }
        repeat(3) { index ->
            Text(
                menu.groups.getOrNull(index) ?: "组 ${index + 1}",
                position(index, radial.groupDegrees, inner).widthIn(max = diameter * .22f).semantics {
                    selected = index == group
                    onClick { onGroup(index); true }
                },
                color = if (index == (pressedGroup ?: group)) colors.onPrimaryContainer else colors.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Crossfade(group, Modifier.size(diameter), animationSpec = tween(150), label = "Menu group") { page ->
            Box(
                Modifier.fillMaxSize().then(if (page == group) Modifier else Modifier.clearAndSetSemantics {}),
                contentAlignment = Alignment.Center,
            ) {
                repeat(8) { index ->
                    val entry = entries[page * 8 + index]
                    val highlighted = shownCandidate == index && page == group
                    val tint = when {
                        entry?.available == true -> colors.onSurface
                        entry == null -> colors.onSurfaceVariant.copy(alpha = .56f)
                        else -> colors.onSurfaceVariant.copy(alpha = .75f)
                    }
                    Column(
                        position(index, radial.sectorDegrees, outer).widthIn(max = diameter * .2f)
                            .semantics(mergeDescendants = true) {
                                selected = highlighted
                                if (editing || entry?.available == true) {
                                    onClick { activate(ToolWheelTarget.Sector(index)); true }
                                } else disabled()
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (entry != null || editing) {
                            Icon(entry?.image ?: Icons.Outlined.Add, if (entry == null) "添加条目" else null,
                                Modifier.size(minOf(24.dp, diameter * .075f)), if (highlighted) colors.onPrimary else tint)
                        }
                        if (entry != null) {
                            Text(entry.name, color = if (highlighted) colors.onPrimary else tint,
                                style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        val preview = shownCandidate?.let { entries[group * 8 + it] }
        if (shownCandidate != null) {
            Column(Modifier.widthIn(max = diameter * .19f).clearAndSetSemantics {},
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(preview?.image ?: if (editing) Icons.Outlined.Add else Icons.Outlined.Remove,
                    null, Modifier.size(diameter * .08f), colors.primary)
                Text(preview?.name ?: if (editing) "添加" else "空位", color = colors.onPrimaryContainer,
                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else if (!editing) {
            Icon(Icons.Outlined.Close, "关闭", Modifier.size(diameter * .08f).semantics {
                onClick { onClose(); true }
            }, tint = colors.onSurfaceVariant)
        }
    }
}

private fun menuSector(
    center: Offset,
    inner: Float,
    outer: Float,
    start: Float,
    sweep: Float,
    halfGap: Float,
    corner: Float,
): Path = Path().apply {
    if (outer <= inner) return@apply
    val end = start + sweep
    fun trim(radius: Float) = Math.toDegrees(asin(((halfGap + corner) / radius).toDouble())).toFloat()
    val outerTrim = trim(outer - corner)
    val innerTrim = trim(inner + corner)
    fun fillet(radius: Float, angle: Float, from: Float, degrees: Float) {
        val radians = Math.toRadians(angle.toDouble())
        val pivot = center + Offset(cos(radians).toFloat(), sin(radians).toFloat()) * radius
        arcTo(Rect(pivot, corner), from, degrees, false)
    }
    arcTo(Rect(center, outer), start + outerTrim, sweep - 2 * outerTrim, true)
    fillet(outer - corner, end - outerTrim, end - outerTrim, 90f + outerTrim)
    fillet(inner + corner, end - innerTrim, end + 90f, 90f - innerTrim)
    arcTo(Rect(center, inner), end - innerTrim, 2 * innerTrim - sweep, false)
    fillet(inner + corner, start + innerTrim, start + innerTrim + 180f, 90f - innerTrim)
    fillet(outer - corner, start + outerTrim, start - 90f, 90f + outerTrim)
    close()
}
