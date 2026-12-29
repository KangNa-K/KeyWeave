package com.knj.keyweave.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxControl.*
import com.knj.keyweave.tourbox.TourBoxPress
import com.knj.keyweave.tourbox.TourBoxWheel

private const val PANEL_MOTION_MS = 260

private val directionControls = listOf(DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT)
internal val wheelControls = linkedMapOf(
    SCROLL_CLICK to listOf(SCROLL_UP, SCROLL_DOWN),
    KNOB_CLICK to listOf(KNOB_CCW, KNOB_CW),
    DIAL_CLICK to listOf(DIAL_CCW, DIAL_CW),
)
private val buttons = listOf(SIDE, TOP, C1, C2, TALL, SHORT, TOUR)

private data class TourBoxBindingKeys(val control: TourBoxControl, val prefix: TourBoxControl? = null) {
    val stableKey: String get() = listOfNotNull(prefix, control).joinToString(":") { it.id }
    val label: String get() = listOfNotNull(prefix, control).joinToString(" → ") { it.label() }
}

private class EditorContentHolder(var content: (@Composable (Modifier) -> Unit)?)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TourBoxWorkbench(
    model: TourBoxDiagramModel,
    rows: List<RuleRow>,
    selected: TourBoxControl?,
    selectedPrefix: TourBoxControl?,
    onSelection: (TourBoxControl?, TourBoxControl?) -> Unit,
    ready: Boolean,
    canConfigure: Boolean,
    connected: Boolean,
    pressedControls: Set<TourBoxControl>,
    physicalSelection: TourBoxPress?,
    editing: Boolean,
    onConnectDevice: () -> Unit,
    onTuneWheel: ((TourBoxWheel) -> Unit)?,
    onEditControl: (TourBoxControl, TourBoxControl?, TriggerGesture) -> Unit,
    onRule: (RuleRow) -> Unit,
    editorContent: (@Composable (Modifier) -> Unit)? = null,
    editorHeroKey: String? = null,
    onEditorBack: () -> Unit = {},
    onOverviewVisible: (Boolean) -> Unit = {},
    intro: TourBoxLaunchIntro? = null,
    usageHeatActive: Boolean = false,
    onUsageHeat: () -> Unit = {},
    onMouseDrags: () -> Unit = {},
    mouseDragCount: Int = 0,
) {
    val allControls = tourBoxControlsFor(model).map { it.id }.toSet()
    val bindings = rows.mapNotNull { row ->
        val trigger = row.rule.trigger
        val control = (trigger.control as? InputControl.TourBox)?.knownControl() ?: return@mapNotNull null
        val prefix = trigger.tourBoxPrefix?.knownControl()
        if (control.id !in allControls || (trigger.tourBoxPrefix != null && prefix?.id !in allControls)) {
            return@mapNotNull null
        }
        TourBoxBindingKeys(control, prefix) to row
    }.groupBy({ it.first }, { it.second })
    val combinations = bindings.keys.filter { it.prefix != null }
    val singles = bindings.filterKeys { it.prefix == null }.mapKeys { it.key.control }
    val menus = LocalMenus.current
    val summaries = remember(singles, menus) { singles.mapValues { (_, entries) -> requireNotNull(entries.bindingPreview(menus)) } }
    val emptyCount = allControls.size - singles.size
    var browserOpen by rememberSaveable { mutableStateOf(false) }
    var lastHandledPress by remember { mutableStateOf<Long?>(null) }
    var combinationTab by rememberSaveable { mutableStateOf(false) }
    var onlyEmpty by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable(model) { mutableStateOf(false) }
    var pendingPrefix by rememberSaveable(model) { mutableStateOf<TourBoxControl?>(null) }
    var combinationKeyFilter by rememberSaveable(model) { mutableStateOf<TourBoxControl?>(null) }
    val singleListState = rememberLazyListState()
    val combinationListState = rememberLazyListState()
    val mapScrollState = rememberScrollState()
    val coroutine = rememberCoroutineScope()
    val detail = selected?.takeIf { it.id in allControls }?.let { TourBoxBindingKeys(it, selectedPrefix) }
    val combinationMode = combinationTab || detail?.prefix != null
    val expanded = detail != null || browserOpen || editorContent != null
    var displayedEditorKey by remember { mutableStateOf<String?>(null) }
    val editorKeyForRender = editorHeroKey ?: displayedEditorKey
    val editorHolder = remember(editorKeyForRender) { EditorContentHolder(editorContent) }
    if (editorContent != null) editorHolder.content = editorContent
    SideEffect { if (editorHeroKey != null) displayedEditorKey = editorHeroKey }
    val reducedMotion = rememberSystemReducedMotion()
    val panelMotionMs = if (reducedMotion) 1 else PANEL_MOTION_MS
    var editorProgress by remember { mutableFloatStateOf(if (editorContent != null) 1f else 0f) }
    LaunchedEffect(editorContent != null, editorKeyForRender) {
        val target = if (editorContent != null) 1f else 0f
        if (editorProgress != target) {
            animate(
                initialValue = editorProgress,
                targetValue = target,
                animationSpec = tween(panelMotionMs, easing = FastOutSlowInEasing),
            ) { value, _ -> editorProgress = value.coerceIn(0f, 1f) }
        }
    }
    val paneExpanded = expanded || editorProgress > .001f
    val overviewVisible = !expanded && !mapScrollState.canScrollBackward
    SideEffect { onOverviewVisible(overviewVisible) }
    val livePress = physicalSelection?.takeIf { ready && canConfigure && !editing && it.sequence != lastHandledPress }
    val liveControl = livePress?.control?.knownControl()?.takeIf { it.id in allControls }
    val livePrefix = livePress?.prefix?.knownControl()?.takeIf { it.id in allControls }
    val visibleCombinations = combinations.filter { keys ->
        combinationKeyFilter == null || keys.control == combinationKeyFilter || keys.prefix == combinationKeyFilter
    }

    // Retain the visible panel through its exit so closing doesn't flash the binding list.
    var displayedDetail by remember { mutableStateOf(detail) }
    SideEffect { if (expanded) displayedDetail = detail }
    val panelDetail = if (expanded) detail else displayedDetail
    val heroDetail = detail ?: displayedDetail

    fun resetDetail() {
        adding = false
        pendingPrefix = null
        lastHandledPress = physicalSelection?.sequence
        onSelection(null, null)
    }

    fun showOverview() {
        browserOpen = false
        combinationTab = false
        onlyEmpty = false
        combinationKeyFilter = null
        resetDetail()
        if (mapScrollState.value != 0) coroutine.launch {
            if (reducedMotion) mapScrollState.scrollTo(0)
            else mapScrollState.animateScrollTo(0, tween(panelMotionMs, easing = FastOutSlowInEasing))
        }
    }

    // Keep mode/detail captures in the callback identity as the workbench recomposes.
    val choose: (TourBoxControl) -> Unit = { control ->
        lastHandledPress = physicalSelection?.sequence
        when {
            editing -> if (!combinationMode && control != selected) onSelection(control, null)
            !combinationMode -> onSelection(control, null)
            adding -> {
                val first = pendingPrefix
                if (detail?.prefix != null) {
                    pendingPrefix = when (control) {
                        detail.control -> detail.prefix
                        detail.prefix -> detail.control.takeUnless { it.rotary }
                        else -> control.takeUnless { it.rotary }
                    }
                    onSelection(null, null)
                } else when {
                    first == control -> pendingPrefix = null
                    first != null -> {
                        pendingPrefix = null
                        onSelection(control, first)
                    }
                    !control.rotary -> pendingPrefix = control
                }
            }
            else -> {
                combinationTab = true
                combinationKeyFilter = control.takeUnless { it == combinationKeyFilter }
                browserOpen = true
                resetDetail()
                combinationListState.requestScrollToItem(0)
            }
        }
    }

    LaunchedEffect(livePress?.sequence, liveControl, livePrefix) {
        if (liveControl == null) return@LaunchedEffect
        lastHandledPress = livePress.sequence
        combinationTab = livePrefix != null
        combinationKeyFilter = null
        adding = false
        pendingPrefix = null
        onSelection(liveControl, livePrefix)
    }

    val savedCombination = detail?.prefix != null && bindings.containsKey(detail)
    LaunchedEffect(editing, savedCombination) {
        if (!editing && savedCombination) {
            adding = false
            pendingPrefix = null
        }
    }

    WorkspaceBackHandler(enabled = ready && !editing && expanded, onBack = ::showOverview)

    val mapHeader: @Composable (Boolean) -> Unit = { compact ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (!expanded) {
                if (connected) {
                    Text("键位总览", Modifier.weight(1f).padding(start = 8.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    if (!compact) SupportingText("未连接")
                    TextButton(onClick = onConnectDevice, enabled = ready) { Text("连接设备", maxLines = 1) }
                    Box(Modifier.weight(1f))
                }
                TextButton(
                    onClick = onMouseDrags,
                    enabled = ready && canConfigure,
                    modifier = Modifier.testTag("tourBoxMouseDragSettings")
                        .semantics { contentDescription = "鼠标拖拽设置，已配置 $mouseDragCount 项" },
                ) { Text("拖拽", maxLines = 1) }
                UsageHeatToggleButton(usageHeatActive, ready, onUsageHeat)
                AllBindingsButton(ready, compact) { browserOpen = true }
            } else {
                Box(Modifier.weight(1f)) {
                    Row(Modifier.widthIn(max = if (compact) 216.dp else 184.dp).fillMaxWidth().selectableGroup()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium)
                        .padding(horizontal = 4.dp)) {
                        listOf(false, true).forEach { combo ->
                            val active = combinationMode == combo
                            val colors = MaterialTheme.colorScheme
                            Box(Modifier.weight(1f).heightIn(min = 48.dp)
                                .selectable(selected = active, enabled = ready && !editing, role = Role.Tab, onClick = {
                                    if (combo != combinationMode) {
                                        browserOpen = true
                                        combinationTab = combo
                                        combinationKeyFilter = null
                                        resetDetail()
                                    }
                                }).padding(vertical = 4.dp).clip(MaterialTheme.shapes.small)
                                .then(if (active) Modifier.background(colors.surfaceContainer) else Modifier),
                                contentAlignment = Alignment.Center) {
                                Text(if (combo) "组合键" else "单键", style = MaterialTheme.typography.labelLarge,
                                    color = if (active) colors.onSurface else colors.onSurfaceVariant, maxLines = 1)
                            }
                        }
                    }
                }
                if (combinationMode) {
                    TextButton(enabled = ready && canConfigure && !editing, onClick = {
                        browserOpen = true
                        combinationTab = true
                        val start = !adding
                        combinationKeyFilter = null
                        resetDetail()
                        adding = start
                    }) {
                        val label = if (adding) "取消添加" else "添加组合"
                        if (compact) {
                            Icon(if (adding) Icons.Outlined.Close else Icons.Outlined.Add, label)
                        } else {
                            if (!adding) Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                            Text(label, maxLines = 1)
                        }
                    }
                } else {
                    EmptyBindingsFilter(onlyEmpty, emptyCount, ready && !editing, compact) {
                        browserOpen = true
                        onlyEmpty = !onlyEmpty
                        resetDetail()
                        singleListState.requestScrollToItem(0)
                    }
                }
            }
        }
    }
    val map: @Composable (Dp) -> Unit = { viewportHeight ->
        val liveDetail = liveControl?.let { TourBoxBindingKeys(it, livePrefix) }
        val diagramDetail = liveDetail ?: detail
        val activeControl = diagramDetail?.control ?: pendingPrefix ?: combinationKeyFilter
        val diagramCombinationMode = if (liveDetail != null) liveDetail.prefix != null else combinationMode
        TourBoxBindingDiagram(
            model = model, actions = summaries, selected = activeControl,
            onlyEmpty = onlyEmpty && !diagramCombinationMode, enabled = ready && (!adding || canConfigure),
            pressedControls = pressedControls + listOfNotNull(liveControl, livePrefix),
            additionalSelection = diagramDetail?.prefix, combinationMode = diagramCombinationMode,
            combinationSummary = bindings[diagramDetail]?.bindingPreview(LocalMenus.current),
            onChoose = choose, onChooseRotary = { face ->
                wheelControls.getValue(face).firstOrNull { it.id in allControls }?.let(choose)
            },
            heroControls = buildSet {
                heroDetail?.prefix?.let(::add)
                heroDetail?.control?.let(::add)
            },
            intro = intro,
            viewportHeight = viewportHeight,
        )
    }

    // Retain the visible panel through its exit so closing doesn't flash the binding list.
    val panelRotation = panelDetail?.control?.takeIf { panelDetail.prefix == null && it.rotary }
        ?.let { control -> wheelControls.entries.firstOrNull { control in it.value } }
    val panel: @Composable (Modifier) -> Unit = { modifier ->
        val interactive = ready && expanded
        ManagementPanel(modifier, padding = 16.dp) { corners ->
            if (panelDetail != null) {
                key(panelRotation?.key ?: panelDetail.stableKey) {
                    LazyColumn(Modifier.fillMaxSize(), userScrollEnabled = interactive) {
                        item {
                            val inputs = panelRotation?.value?.filter { it.id in allControls }?.map { TourBoxBindingKeys(it) }
                                ?: listOf(panelDetail)
                            val wheel = (panelRotation?.key ?: panelDetail.control).tunableWheel().takeIf { panelDetail.prefix == null }
                            if (panelDetail.prefix != null && adding) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (savedCombination) "已有组合" else "新组合", Modifier.weight(1f),
                                        style = MaterialTheme.typography.labelLarge)
                                    if (!panelDetail.control.rotary) {
                                        TextButton(enabled = interactive, onClick = {
                                            onSelection(panelDetail.prefix, panelDetail.control)
                                        }) { Text("交换顺序") }
                                    }
                                }
                            }
                            TourBoxBindingDetail(
                                inputs, model, bindings, interactive && canConfigure,
                                cornerParent = corners,
                                rotation = panelRotation?.key,
                                heroControl = panelDetail.control,
                                onTune = if (wheel != null && onTuneWheel != null && interactive) ({ onTuneWheel(wheel) }) else null,
                                onBack = ::showOverview,
                                backEnabled = interactive,
                                onEdit = { keys, gesture, row ->
                                    if (row != null) onRule(row) else onEditControl(keys.control, keys.prefix, gesture)
                                },
                            )
                        }
                    }
                }
            } else {
                BindingOverviewBack(interactive, ::showOverview)
                combinationKeyFilter?.takeIf { combinationMode }?.let { filter ->
                    FilterChip(selected = true, enabled = interactive, onClick = {
                        combinationKeyFilter = null
                        combinationListState.requestScrollToItem(0)
                    }, label = { Text("包含 ${filter.label()}") })
                }
                if (adding) {
                    SectionTitle(if (pendingPrefix == null) "第一步 · 选择按住键" else "第二步 · 选择触发键")
                    SupportingText(pendingPrefix?.let { "按住 ${it.label()}，再点另一个键或旋转方向" }
                        ?: "从设备图选择一个实体按键，旋转方向只能作为触发键。")
                }
                LazyColumn(
                    Modifier.fillMaxSize(), userScrollEnabled = interactive,
                    state = if (combinationMode) combinationListState else singleListState,
                ) {
                    if (combinationMode) {
                        if (visibleCombinations.isEmpty()) item(key = "empty-combinations") {
                            Box(Modifier.padding(vertical = 12.dp)) {
                                SupportingText(if (combinationKeyFilter == null) "暂无组合绑定" else "没有包含此键的组合")
                            }
                        }
                        items(visibleCombinations, key = { it.stableKey }) { keys ->
                            BindingRow(keys.label, bindings.getValue(keys).bindingPreview(LocalMenus.current)?.description, keys.control, model, true, interactive) {
                                adding = false
                                pendingPrefix = null
                                onSelection(keys.control, keys.prefix)
                            }
                        }
                    } else {
                        fun visible(control: TourBoxControl) = control.id in allControls && (!onlyEmpty || control !in singles)
                        val directions = directionControls.filter(::visible)
                        val clicks = wheelControls.keys.filter(::visible)
                        val rotations = wheelControls.filterValues { keys -> keys.any(::visible) }.keys.toList()
                        val other = buttons.filter(::visible)
                        if (onlyEmpty && emptyCount == 0) item(key = "empty-singles") {
                            Box(Modifier.padding(vertical = 12.dp)) { SupportingText("没有空键") }
                        }
                        if (directions.isNotEmpty()) item(key = "directions") { BindingSection("方向键") }
                        items(directions, key = { it.id }) { control ->
                            BindingRow(control.label(), summaries[control]?.description, control, model, control in singles, interactive) { choose(control) }
                        }
                        if (clicks.isNotEmpty() || rotations.isNotEmpty()) item(key = "wheels") { BindingSection("旋钮与滚轮") }
                        items(clicks, key = { it.id }) { control ->
                            BindingRow(control.label(), summaries[control]?.description, control, model, control in singles, interactive) { choose(control) }
                        }
                        items(rotations, key = { "turn:${it.id}" }) { face ->
                            val keys = wheelControls.getValue(face).filter(::visible)
                            val summary = keys.mapNotNull { direction ->
                                summaries[direction]?.let { "${direction.directionSymbol()} ${it.description}" }
                            }.joinToString(" · ").ifEmpty { null }
                            BindingRow(face.rotationName(), summary, face, model, summary != null, interactive) {
                                choose(keys.first())
                            }
                        }
                        if (other.isNotEmpty()) item(key = "buttons") { BindingSection("按键") }
                        items(other, key = { it.id }) { control ->
                            BindingRow(control.label(), summaries[control]?.description, control, model, control in singles, interactive) { choose(control) }
                        }
                    }
                }
            }
        }
    }
    BindingWorkbenchPanes(paneExpanded, onDismiss = when {
        !ready -> null
        editing -> onEditorBack
        else -> ::showOverview
    }, detailContent = panel, editorContent = editorHolder.content,
        editorProgress = editorProgress,
        heroProgresses = editorKeyForRender?.let { mapOf(it to editorProgress) } ?: emptyMap(),
        panelHeroKeys = buildSet {
            heroDetail?.prefix?.let { add(tourBoxControlHeroKey(it)) }
            heroDetail?.control?.let { add(tourBoxControlHeroKey(it)) }
        }) { modifier, wide, diagramWidth ->
        ManagementPanel(modifier, padding = 0.dp, intro = intro) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val compactHeight = wide && maxHeight < 492.dp
                Column(Modifier.fillMaxSize().padding(vertical = if (compactHeight) 0.dp else 4.dp)) {
                    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                    BoxWithConstraints(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = if (compactHeight) 48.dp else 52.dp).revealWorkspace(intro),
                        contentAlignment = Alignment.Center,
                    ) { mapHeader(maxWidth.value / fontScale < 276f) }
                    // Keep the diagram and its labels at their original width as the card resizes.
                    BoxWithConstraints(
                        Modifier.weight(1f).align(Alignment.CenterHorizontally).width(diagramWidth).padding(horizontal = 12.dp),
                    ) {
                        val diagramViewport = maxHeight
                        Column(
                            Modifier.fillMaxWidth().verticalScroll(mapScrollState)
                                .heightIn(min = if (wide) diagramViewport else 0.dp),
                            verticalArrangement = if (wide) Arrangement.Center else Arrangement.Top,
                        ) {
                            if (adding) SupportingText(detail?.label ?: pendingPrefix?.let { "已选 ${it.label()}，再选择触发键" }
                                ?: "先选择一个要按住的实体键")
                            map(diagramViewport)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BindingWorkbenchPanes(
    expanded: Boolean,
    modifier: Modifier = Modifier,
    animateOnEnter: Boolean = false,
    onDismiss: (() -> Unit)? = null,
    onCollapsed: (() -> Unit)? = null,
    detailContent: @Composable (Modifier) -> Unit,
    editorContent: (@Composable (Modifier) -> Unit)? = null,
    editorProgress: Float = 0f,
    heroProgresses: Map<String, Float> = emptyMap(),
    panelHeroKeys: Set<String> = emptySet(),
    overviewContent: @Composable (Modifier, Boolean, Dp) -> Unit,
) {
    val reducedMotion = rememberSystemReducedMotion()
    val panelMotionMs = if (reducedMotion) 1 else PANEL_MOTION_MS
    val dismiss by rememberUpdatedState(onDismiss)
    val collapsed by rememberUpdatedState(onCollapsed)
    var progress by remember { mutableFloatStateOf(if (expanded && !animateOnEnter) 1f else 0f) }
    val visible by remember { derivedStateOf { progress > 0f } }
    var dragging by remember { mutableStateOf(false) }
    var releaseVelocity by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(expanded, visible) {
        if (!expanded && !visible) collapsed?.invoke()
    }
    LaunchedEffect(expanded, dragging, releaseVelocity) {
        if (dragging) return@LaunchedEffect
        val velocity = releaseVelocity
        val target = if (expanded) 1f else 0f
        if (progress != target) {
            animate(
                initialValue = progress, targetValue = target, initialVelocity = velocity ?: 0f,
                animationSpec = if (reducedMotion) tween(panelMotionMs)
                    else if (velocity == null) tween(panelMotionMs, easing = FastOutSlowInEasing)
                    else spring(visibilityThreshold = .001f),
            ) { value, _ -> progress = value.coerceIn(0f, 1f) }
        }
        releaseVelocity = null
    }
    val resolvedHeroProgresses = heroProgresses + panelHeroKeys.associateWith { progress }
    BindingHeroHost(
        progressByKey = resolvedHeroProgresses,
        modifier = modifier.fillMaxSize().clipToBounds(),
    ) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val fontScale = density.fontScale.coerceAtLeast(1f)
        val effectiveWidth = (LocalWorkspaceWidth.current ?: maxWidth).value / fontScale
        val wide = effectiveWidth >= 840f && maxHeight.value / fontScale >= 220f
        val panelGap = 12.dp
        val detailWidth = when {
            effectiveWidth >= 1100f -> ((maxWidth - panelGap) * .30f).coerceIn(360.dp, 440.dp)
            wide -> ((maxWidth - panelGap) * .36f).coerceIn(320.dp, 360.dp)
            else -> maxWidth
        }
        val overviewWidth = if (wide) maxWidth - detailWidth - panelGap else maxWidth
        val defaultFraction = if (maxHeight >= 540.dp && onCollapsed == null) .50f else .64f
        var sheetFraction by rememberSaveable { mutableFloatStateOf(defaultFraction) }
        LaunchedEffect(visible, expanded) {
            if (!visible && !expanded) sheetFraction = defaultFraction
        }
        val bottomPanelHeight = maxHeight * sheetFraction
        val travel = with(density) { (detailWidth + panelGap).toPx() }
        val overviewPosition = if (wide) {
            Modifier.fillMaxHeight().layout { measurable, constraints ->
                val width = (constraints.maxWidth - travel * progress).roundToInt()
                val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                layout(width, placeable.height) { placeable.placeRelative(0, 0) }
            }
        } else {
            val coveredHeight = with(density) { (bottomPanelHeight + 8.dp).toPx() }
            Modifier.fillMaxWidth().layout { measurable, constraints ->
                val height = (constraints.maxHeight - coveredHeight * progress).roundToInt().coerceAtLeast(0)
                val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                layout(placeable.width, height) { placeable.placeRelative(0, 0) }
            }
        }
        overviewContent(Modifier.align(Alignment.TopStart).then(overviewPosition), wide, overviewWidth)
        if (!expanded && !visible) return@BoxWithConstraints
        val panelPosition = if (wide) {
            Modifier.align(Alignment.CenterEnd).width(detailWidth).fillMaxHeight()
                .offset { IntOffset((travel * (1f - progress)).roundToInt(), 0) }
        } else Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(bottomPanelHeight).graphicsLayer {
            alpha = progress
            translationY = 20.dp.toPx() * (1f - progress)
        }
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
        val gesture = if (!expanded) Modifier.clearAndSetSemantics { hideFromAccessibility() }
        else if (!wide || onDismiss == null) Modifier
        else Modifier.pointerInput(travel, direction) {
            val tracker = VelocityTracker()
            val fling = 700.dp.toPx()
            try {
                detectDragGestures(
                    orientationLock = Orientation.Horizontal,
                    onDragStart = { down, _, _ ->
                        tracker.resetTracking()
                        tracker.addPointerInputChange(down)
                        releaseVelocity = null
                        dragging = true
                    },
                    onDragCancel = {
                        releaseVelocity = 0f
                        dragging = false
                    },
                    onDragEnd = { up ->
                        tracker.addPointerInputChange(up)
                        val velocity = tracker.calculateVelocity().x * direction
                        releaseVelocity = -velocity / travel
                        dragging = false
                        if (velocity >= fling || (progress <= .65f && velocity > -fling)) dismiss?.invoke()
                    },
                ) { change, delta ->
                    tracker.addPointerInputChange(change)
                    progress = (progress - delta.x * direction / travel).coerceIn(0f, 1f)
                }
            } finally {
                dragging = false
            }
        }
        val heightPx = with(density) { maxHeight.toPx().coerceAtLeast(1f) }
        Column(panelPosition.then(gesture).testTag("bindingDetailPane")) {
            if (!wide && onDismiss != null) {
                val handle = rememberDraggableState { delta ->
                    sheetFraction = (sheetFraction - delta / heightPx).coerceIn(.18f, .90f)
                }
                Box(
                    Modifier.fillMaxWidth().height(32.dp)
                        .semantics { contentDescription = "拖动调整详情高度" }
                        .draggable(handle, Orientation.Vertical, enabled = expanded, onDragStopped = { velocity ->
                            if (sheetFraction < .30f || velocity > with(density) { 1150.dp.toPx() }) {
                                dismiss?.invoke()
                            } else sheetFraction = sheetFraction.coerceIn(.40f, .90f)
                        }),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(40.dp, 4.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)))
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Box(
                    Modifier.matchParentSize().graphicsLayer {
                        alpha = (1f - editorProgress).coerceIn(0f, 1f)
                    },
                ) {
                    detailContent(Modifier.fillMaxSize())
                }
                editorContent?.let { content ->
                    Box(
                        Modifier.matchParentSize().graphicsLayer {
                            alpha = editorProgress.coerceIn(0f, 1f)
                        },
                    ) {
                        content(Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun TourBoxBindingDetail(
    inputs: List<TourBoxBindingKeys>,
    model: TourBoxDiagramModel,
    bindings: Map<TourBoxBindingKeys, List<RuleRow>>,
    ready: Boolean,
    cornerParent: NestedCorners,
    rotation: TourBoxControl?,
    heroControl: TourBoxControl?,
    onTune: (() -> Unit)?,
    onBack: () -> Unit,
    backEnabled: Boolean,
    onEdit: (TourBoxBindingKeys, TriggerGesture, RuleRow?) -> Unit,
) {
    val keys = inputs.first()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BindingDetailHeader(rotation?.rotationName() ?: keys.label, backEnabled, "返回设备总览", onBack)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            keys.prefix?.let { prefix ->
                BindingHeroAnchor(
                    key = tourBoxControlHeroKey(prefix),
                    endpoint = BindingHeroEndpoint.TARGET,
                ) {
                    TourBoxControlGlyph(prefix, model, MaterialTheme.colorScheme.primary)
                }
                Text("→", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            (heroControl ?: keys.control).let { control ->
                BindingHeroAnchor(
                    key = tourBoxControlHeroKey(control),
                    endpoint = BindingHeroEndpoint.TARGET,
                ) {
                    TourBoxControlGlyph(control, model, MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (onTune != null) {
            TextButton(onClick = onTune, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp))
                Text("旋钮调参", Modifier.padding(start = 6.dp))
            }
        }
        inputs.forEach { input ->
            if (rotation != null) SectionTitle(input.label)
            val rows = bindings[input].orEmpty().associateBy { it.rule.trigger.gesture }
            val available = TriggerGesture.entries.filterNot { input.control.rotary && it == TriggerGesture.LONG_PRESS }
            val present = available.filter { it in rows }
            val blankPress = present.isEmpty()
            if (blankPress) {
                BindingActionSlot(
                    TriggerGesture.PRESS, null, ready, input.label.takeIf { rotation != null }, cornerParent,
                    heroKey = tourBoxActionHeroKey(input.control, input.prefix, TriggerGesture.PRESS, null),
                    onClick = { onEdit(input, TriggerGesture.PRESS, null) },
                )
            } else present.forEachIndexed { index, gesture ->
                val row = rows[gesture]
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 8.dp))
                BindingActionSlot(
                    gesture, row, ready, input.label.takeIf { rotation != null }, cornerParent,
                    heroKey = tourBoxActionHeroKey(input.control, input.prefix, gesture, row?.rule?.id),
                    onClick = { onEdit(input, gesture, row) },
                )
            }
            if (present.any { it != TriggerGesture.PRESS }) {
                SupportingText("已启用多手势识别，普通动作需要等待手势判定。")
            }
            available.filterNot { it in rows || (blankPress && it == TriggerGesture.PRESS) }.forEach { gesture ->
                TextButton(
                    onClick = { onEdit(input, gesture, null) },
                    enabled = ready,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                    Text("添加${gesture.addActionLabel()}动作", Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

@Composable
internal fun BindingDetailHeader(
    title: String,
    backEnabled: Boolean,
    backLabel: String,
    onBack: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, enabled = backEnabled) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = backLabel)
        }
        Text(
            title,
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    HorizontalDivider()
}

@Composable
internal fun AllBindingsButton(ready: Boolean, compact: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = ready) {
        if (!compact) Icon(Icons.AutoMirrored.Outlined.List, null, Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("全部绑定", Modifier.padding(horizontal = 6.dp), maxLines = 1, color = MaterialTheme.colorScheme.onSurface)
        if (!compact) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun EmptyBindingsFilter(selected: Boolean, count: Int, ready: Boolean, compact: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        selected = selected, enabled = ready, onClick = onClick, shape = MaterialTheme.shapes.small,
        color = if (selected) colors.primaryContainer else colors.surfaceContainer,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Outlined.FilterList, "只看空键".takeIf { compact }, Modifier.size(19.dp))
            if (!compact) Text("只看空键", style = MaterialTheme.typography.labelLarge)
            Text("$count", Modifier.background(colors.surfaceContainerHigh, RoundedCornerShape(6.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun BindingOverviewBack(enabled: Boolean, onBack: () -> Unit) {
    TextButton(onClick = onBack, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
        Text("返回设备总览", Modifier.padding(start = 8.dp))
    }
}

@Composable
internal fun BindingActionSlot(
    gesture: TriggerGesture,
    row: RuleRow?,
    ready: Boolean,
    group: String?,
    cornerParent: NestedCorners,
    status: String? = row?.bindingStatus ?: "应用专属".takeIf { row?.rule?.packageName != null },
    heroKey: String? = null,
    onClick: () -> Unit,
) {
    val slot = cornerParent.child(MaterialTheme.shapes.small)
    val operation = when {
        row == null -> "添加绑定"
        row.inherited -> "查看继承"
        else -> "编辑绑定"
    }
    BindingHeroAnchorIf(heroKey, BindingHeroEndpoint.SOURCE, modifier = Modifier.fillMaxWidth().then(slot.modifier)) {
        Surface(
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = listOfNotNull(group, gesture.label(), operation).joinToString(" · ")
            },
            shape = slot.shape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            onClick = onClick,
            enabled = ready,
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 88.dp).padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(gesture.label(), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (row != null) {
                        row.displayRule.feedbackLabel?.takeIf { it.isNotBlank() }?.let { label ->
                            Text(label, style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        RuleOutput(row.displayRule)
                        status?.let { SupportingText(it) }
                    } else if (ready) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.Add, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                            Text("添加绑定", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    } else SupportingText("未绑定")
                }
                if (ready && row != null) Icon(
                    if (row.inherited) Icons.AutoMirrored.Outlined.KeyboardArrowRight else Icons.Outlined.Edit,
                    contentDescription = null,
                    modifier = Modifier.padding(top = 28.dp).size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun BindingSection(title: String) {
    Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp))
}

@Composable
private fun BindingRow(
    title: String,
    summary: String?,
    control: TourBoxControl,
    model: TourBoxDiagramModel,
    mapped: Boolean,
    ready: Boolean,
    onClick: () -> Unit,
) {
    BindingRow(title, summary, mapped, ready, onClick) {
        TourBoxControlGlyph(control, model, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun BindingRow(
    title: String,
    summary: String?,
    mapped: Boolean,
    ready: Boolean,
    onClick: () -> Unit,
    glyph: @Composable () -> Unit,
) {
    val shape = MaterialTheme.shapes.small
    val corners = rememberNestedCorners(shape)
    val glyphBackground = corners.child(RoundedCornerShape(6.dp))
    Surface(onClick = onClick, enabled = ready, modifier = corners.modifier, shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(32.dp).then(glyphBackground.modifier).clip(glyphBackground.shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                glyph()
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium)
                if (summary != null) SupportingText(summary, maxLines = 2)
            }
            if (mapped) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
            else Icon(Icons.Outlined.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 8.dp))
}

private fun TourBoxControl.rotationName() = when (this) {
    SCROLL_CLICK -> "Scroll 滚动"
    KNOB_CLICK -> "Knob 转动"
    DIAL_CLICK -> "Dial 转动"
    else -> label()
}

internal fun TourBoxControl.directionSymbol() = when (this) {
    SCROLL_UP -> "↑"
    SCROLL_DOWN -> "↓"
    KNOB_CCW, DIAL_CCW -> "↶"
    KNOB_CW, DIAL_CW -> "↷"
    else -> null
}

private fun TourBoxControl.tunableWheel() = when (this) {
    SCROLL_CLICK -> TourBoxWheel.SCROLL
    KNOB_CLICK -> TourBoxWheel.KNOB
    DIAL_CLICK -> TourBoxWheel.DIAL
    else -> null
}

