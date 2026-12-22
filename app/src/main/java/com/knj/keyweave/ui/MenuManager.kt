@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.knj.keyweave.ui

import com.knj.keyweave.model.allRules

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DonutLarge
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.MenuEntry
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.TouchLayout
import com.knj.keyweave.model.TouchVariant

private enum class MenuPrompt { LIST, WHEEL, RENAME, GROUP, DELETE, REMOVE, DISCARD, DISCARD_AND_CLOSE }

private fun <T> List<T>.move(index: Int, target: Int) = toMutableList().apply {
    add(target, removeAt(index))
}

private fun Profile.references(menu: ActionMenu) = allRules.count {
    OutputAction.OpenMenu(menu.id) in it.actions
}

@Composable
internal fun MenuManager(
    profile: Profile,
    apps: List<UiApp>,
    ready: Boolean,
    access: Boolean,
    onBack: () -> Unit,
    dismissRequested: Boolean,
    onDismissHandled: () -> Unit,
    onSelectApp: ((UiApp) -> Unit) -> Unit,
    onRecord: (String, TouchLayout, (TouchVariant) -> Unit) -> Unit,
    onTestTouch: (TouchVariant) -> Unit,
    onUpdate: ((Profile) -> Profile, () -> Unit) -> Unit,
    onConfigureGyro: ((ActionMenu?) -> Unit)? = null,
    pageStatus: @Composable () -> Unit = {},
) {
    val menus = profile.menus
    var selected by key(profile.id) { rememberSaveable { mutableStateOf<String?>(null) } }
    var showWheels by key(profile.id) { rememberSaveable { mutableStateOf(menus.isEmpty() || menus.any { it.wheel }) } }
    val (wheels, lists) = remember(menus) { menus.withIndex().partition { it.value.wheel } }
    val visible = if (showWheels) wheels else lists
    val menu = visible.find { it.value.id == selected }?.value ?: visible.firstOrNull()?.value
    // Include the owner in the saved state key, even when the original menu no longer exists on restore.
    val owner = profile.id to menu?.id
    var group by key(owner) { rememberSaveable { mutableIntStateOf(0) } }
    var prompt by key(owner) { rememberSaveable { mutableStateOf<MenuPrompt?>(null) } }
    var draft by key(owner) { rememberSaveable(stateSaver = MappingDraftSaver) { mutableStateOf<MappingDraft?>(null) } }
    var slot by key(owner) { rememberSaveable { mutableStateOf<Int?>(null) } }
    var name by key(owner) { rememberSaveable { mutableStateOf("") } }
    var icon by key(owner) { rememberSaveable { mutableStateOf("") } }
    var enabled by key(owner) { rememberSaveable { mutableStateOf(true) } }
    var dirty by key(owner) { rememberSaveable { mutableStateOf(false) } }
    val editing = draft
    val original = menu?.items?.find { it.id == editing?.id }

    fun clearEntry() {
        draft = null
        dirty = false
        slot = null
        name = ""
        icon = ""
        enabled = true
        prompt = null
    }

    fun back(wide: Boolean) {
        when {
            !ready -> Unit
            editing != null && dirty -> prompt = MenuPrompt.DISCARD
            editing != null -> clearEntry()
            !wide && selected != null && selected == menu?.id -> selected = null
            else -> onBack()
        }
    }

    fun saveMenus(next: List<ActionMenu>, done: () -> Unit = {}) {
        onUpdate({ current ->
            check(current.menus == menus) { "菜单已变化，请重新操作。" }
            current.copy(menus = next)
        }, done)
    }

    fun replace(next: ActionMenu, done: () -> Unit = {}) {
        saveMenus(menus.map { if (it.id == next.id) next else it }, done)
    }

    fun openEntry(entry: MenuEntry?, absoluteSlot: Int?) {
        if (!ready || editing != null || menu == null) return
        selected = menu.id
        val action = entry?.action
        val target = (action as? OutputAction.Touch)?.variants?.firstOrNull()?.packageName
        val initial = MappingDraft(profile.id, target, id = entry?.id ?: newId())
        draft = if (action == null) initial else MappingDraft.withAction(initial, action)
        name = entry?.name.orEmpty()
        icon = entry?.icon ?: "KEYBOARD_SHORTCUT"
        enabled = entry?.enabled ?: true
        slot = entry?.slot ?: absoluteSlot
        dirty = false
    }

    LaunchedEffect(dismissRequested) {
        if (dismissRequested) {
            onDismissHandled()
            if (ready && prompt == null) {
                if (editing != null && dirty) prompt = MenuPrompt.DISCARD_AND_CLOSE
                else {
                    clearEntry()
                    onBack()
                }
            }
        }
    }
    val wheelState = rememberLazyListState()
    val listState = rememberLazyListState()
    val issue = editing?.let { if (name.isBlank()) "请输入条目名称。" else it.actionIssue() }

    fun saveEntry(done: () -> Unit = {}) {
        if (!ready || editing == null || menu == null || issue != null) return
        val entry = MenuEntry(editing.id, name.trim(), icon, editing.action(), enabled, slot)
        val items = if (original == null) menu.items + entry else menu.items.map { if (it.id == entry.id) entry else it }
        replace(menu.copy(items = items)) {
            clearEntry()
            done()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        val wide = maxWidth >= 840.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val libraryWidth = (maxWidth * .25f).coerceIn(228.dp, 336.dp)
        val propertiesWidth = (maxWidth * .33f).coerceIn(300.dp, 420.dp)
        val root = editing == null && (wide || selected == null || selected != menu?.id)
        WorkspaceBackHandler { back(wide) }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (root) {
                WorkspacePageHeader(Page.MENUS)
            } else {
                WorkbenchBackBar(when {
                    editing != null -> if (original == null) "添加条目" else "编辑条目"
                    menu?.wheel == true -> "环形工具轮"
                    else -> "列表菜单"
                }, ready, onBack = { back(wide) })
            }
            pageStatus()
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (wide || root) {
                    val canChangeMenu = ready && editing == null
                    val scroll = if (showWheels) wheelState else listState
                    val order = remember(scroll, menus, wide) { MenuOrder(scroll, visible) }
                    LaunchedEffect(order, canChangeMenu) { if (canChangeMenu) order.cancel() }
                    fun commitOrder() {
                        if (order.rows == visible) return
                        // Keep the other category in its original slots.
                        val next = menus.toMutableList()
                        visible.forEachIndexed { i, position -> next[position.index] = order.rows[i].value }
                        saveMenus(next)
                    }
                    val size = if (wide) Modifier.width(libraryWidth) else Modifier.weight(1f)
                    ManagementPanel(size.fillMaxHeight(), padding = 12.dp) { corners ->
                        val typeName = if (showWheels) "环形工具轮" else "列表菜单"
                        LazyColumn(state = scroll, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            item {
                                MenuSettings(profile, canChangeMenu, corners, wide, showWheels, wheels.size, lists.size,
                                    onSelect = {
                                        if (it != showWheels) {
                                            selected = null
                                            showWheels = it
                                        }
                                    }) { value -> onUpdate({ it.copy(preferStylus = value) }, {}) }
                                if (!wide && showWheels && onConfigureGyro != null) {
                                    MenuGyroSetup(canChangeMenu) { onConfigureGyro(null) }
                                }
                                MenuHeading(if (wide) "我的菜单" else typeName, canChangeMenu, corners) {
                                    prompt = if (showWheels) MenuPrompt.WHEEL else MenuPrompt.LIST
                                }
                            }
                            if (visible.isEmpty()) item { SupportingText("暂无$typeName，点击「新建」添加。") }
                            itemsIndexed(order.rows, key = { _, entry -> entry.value.id }) { index, entry ->
                                val item = entry.value
                                val dragging = order.draggedId == item.id
                                val placement = if (dragging) Modifier.zIndex(1f).graphicsLayer {
                                    translationY = order.translation()
                                    shadowElevation = 6.dp.toPx()
                                } else Modifier.animateItem()
                                MenuCard(item, profile.references(item), canChangeMenu, placement, corners,
                                    active = wide && item.id == menu?.id,
                                    handle = if (visible.size > 1) {
                                        { MenuDragHandle(item, index, order, canChangeMenu, ::commitOrder) }
                                    } else null,
                                    onOpen = { selected = item.id },
                                    onEnabled = { replace(item.copy(enabled = it)) })
                            }
                            item { SupportingText(MenuBindingHint) }
                        }
                    }
                }
                if (menu == null && wide) {
                    ManagementPanel(Modifier.weight(1f).fillMaxHeight()) {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(if (showWheels) Icons.Outlined.DonutLarge else Icons.AutoMirrored.Outlined.List,
                                null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                            TextButton({ prompt = if (showWheels) MenuPrompt.WHEEL else MenuPrompt.LIST }, enabled = ready) {
                                Text(if (showWheels) "新建环形工具轮" else "新建列表菜单")
                            }
                            if (showWheels && onConfigureGyro != null) MenuGyroSetup(ready) { onConfigureGyro(null) }
                        }
                    }
                }
                if (menu != null && (wide || !root)) {
                    val preview: @Composable () -> Unit = {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val shown = if (editing == null) menu else {
                                val entry = MenuEntry(editing.id, name.ifBlank { "新条目" }, icon,
                                    if (editing.actionIssue() == null) editing.action() else null, enabled, slot)
                                menu.copy(items = if (original == null) menu.items + entry else
                                    menu.items.map { if (it.id == entry.id) entry else it })
                            }
                            MenuFace(shown, group, true, { if (ready && editing == null) group = it }, ::openEntry,
                                if (menu.wheel) Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(1f)
                                else Modifier.widthIn(max = 380.dp).fillMaxWidth(),
                                selectedSlot = if (menu.wheel) slot?.rem(8) else shown.items.indexOfFirst { it.id == editing?.id }.takeIf { it >= 0 })
                            if (editing == null) SupportingText(if (menu.wheel) "点击内圈切换分组，点击外圈编辑槽位。" else "点击条目编辑或调整顺序。")
                        }
                    }
                    val controls: @Composable () -> Unit = {
                        if (editing == null) {
                            SectionTitle(if (wide) "菜单属性" else menu.name)
                            MenuSwitch("启用菜单", menu.enabled, ready) { replace(menu.copy(enabled = it)) }
                            if (menu.wheel) {
                                MenuSwitch("摇杆选择", menu.joystickSelection, ready) { replace(menu.copy(joystickSelection = it)) }
                                SupportingText("拨动左摇杆选择，回中或按 A/L3 确认，L1/R1 切换分组，B 取消。")
                                SupportingText("K 档键盘模式需先在「设备与连接 → 诊断与校准」录入摇杆四个方向和 L/R/B 实体键位。")
                                if (onConfigureGyro != null) {
                                    val explicit = menu.id == selected
                                    MenuGyroSetup(ready, explicit) { onConfigureGyro(menu.takeIf { explicit }) }
                                    if (wide && explicit) {
                                        TextButton({ onConfigureGyro(null) }, enabled = ready) { Text("全局陀螺仪设置") }
                                    }
                                }
                                TextButton({ prompt = MenuPrompt.GROUP }, enabled = ready) {
                                    Text("重命名分组 · ${menu.groups[group]}")
                                }
                            } else {
                                MenuSwitch("执行后保留菜单", menu.keepOpen, ready) { replace(menu.copy(keepOpen = it)) }
                                SupportingText("触屏录制、系统动作和键盘宏执行前会关闭菜单。")
                            }
                            FlowRow {
                                TextButton({ prompt = MenuPrompt.RENAME }, enabled = ready) { Text("重命名") }
                                TextButton({
                                    val copy = menu.copy(id = newId(), name = "${menu.name} 副本",
                                        items = menu.items.map { it.copy(id = newId()) })
                                    saveMenus(menus + copy) { selected = copy.id }
                                }, enabled = ready) { Text("复制") }
                                TextButton({ prompt = MenuPrompt.DELETE }, enabled = ready && profile.references(menu) == 0) {
                                    Text("删除菜单")
                                }
                            }
                            if (profile.references(menu) > 0) SupportingText("已有 ${profile.references(menu)} 个映射引用，解除绑定后可删除。")
                        } else {
                            val index = menu.items.indexOfFirst { it.id == editing.id }
                            if (menu.wheel) SupportingText("${menu.groups[group]} · 第 ${(requireNotNull(slot) % 8) + 1} 格")
                            OutlinedTextField(name, { name = it; dirty = true }, Modifier.fillMaxWidth(),
                                enabled = ready, singleLine = true, label = { Text("条目名称") })
                            MenuSwitch("启用条目", enabled, ready) { enabled = it; dirty = true }
                            if (menu.wheel) FlowRow {
                                val importedIcon = original?.icon?.takeUnless { it in menuIcons }
                                val icons = if (importedIcon == null) menuIcons else menuIcons + (importedIcon to menuIcon(importedIcon))
                                icons.forEach { (key, image) ->
                                    IconToggleButton(icon == key, { icon = key; dirty = true }, enabled = ready,
                                        colors = IconButtonDefaults.iconToggleButtonColors(
                                            checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )) { Icon(image, key) }
                                }
                            }
                            HorizontalDivider()
                            MenuEntryActionEditor(editing, apps, ready, access, { updated ->
                                if (name.isBlank() && updated.kind == ActionKind.KEYS && updated.source != editing.source) {
                                    updated.source?.let { name = it.name }
                                }
                                draft = updated
                                dirty = true
                            },
                                onSelectApp, { target, layout ->
                                    onRecord(target, layout) { variant ->
                                        draft = editing.copy(variants = editing.variants.filterNot { it.layout == layout } + variant)
                                        dirty = true
                                    }
                                }, onTestTouch)
                            if (original != null) {
                                FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                                    if (!menu.wheel) MoveButtons(index, menu.items.size, ready) {
                                        replace(menu.copy(items = menu.items.move(index, it)))
                                    }
                                    TextButton({ prompt = MenuPrompt.REMOVE }, enabled = ready,
                                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                                        Text("删除条目")
                                    }
                                }
                            }
                        }
                    }
                    if (wide) {
                        ManagementPanel(Modifier.weight(1f).fillMaxHeight(), padding = 12.dp) {
                            SectionTitle(if (menu.wheel) "实时预览 · ${menu.name}" else "实时预览")
                            key(menu.id) {
                                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.Center) { preview() }
                            }
                        }
                    }
                    val propertySize = if (wide) Modifier.width(propertiesWidth) else Modifier.weight(1f)
                    ManagementPanel(propertySize.fillMaxHeight()) {
                        key(menu.id, editing?.id) {
                            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (!wide && editing == null) preview()
                                controls()
                            }
                            if (editing != null) {
                                HorizontalDivider()
                                if (issue != null) SupportingText(issue)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    TextButton({ back(wide) }, enabled = ready) { Text("取消") }
                                    Button({ saveEntry() }, enabled = ready && issue == null) { Text("保存条目") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    prompt?.let { request ->
        val initial = when (request) {
            MenuPrompt.RENAME -> menu?.name
            MenuPrompt.GROUP -> menu?.groups?.get(group)
            MenuPrompt.LIST, MenuPrompt.WHEEL -> ""
            else -> null
        }
        var text by rememberSaveable(request) { mutableStateOf(initial.orEmpty()) }
        val leaving = request == MenuPrompt.DISCARD || request == MenuPrompt.DISCARD_AND_CLOSE
        val title = when (request) {
            MenuPrompt.WHEEL -> "新建环形工具轮"
            MenuPrompt.LIST -> "新建列表菜单"
            MenuPrompt.RENAME -> "重命名菜单"
            MenuPrompt.GROUP -> "重命名分组"
            MenuPrompt.DELETE -> "删除「${menu?.name}」及全部条目？"
            MenuPrompt.REMOVE -> "删除「${original?.name}」？"
            MenuPrompt.DISCARD, MenuPrompt.DISCARD_AND_CLOSE -> "保存条目修改？"
        }
        KeyWeaveFormDialog(onDismissRequest = { prompt = null }, title = title,
            text = {
                if (leaving) Text(issue ?: "当前条目有未保存的修改。")
                if (initial != null) OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("名称") },
                )
            },
            confirmButton = {
                TextButton({
                    prompt = null
                    val value = text.trim()
                    when (request) {
                        MenuPrompt.WHEEL, MenuPrompt.LIST -> {
                            val created = ActionMenu(newId(), value, request == MenuPrompt.WHEEL)
                            saveMenus(menus + created) { selected = created.id }
                        }
                        MenuPrompt.DISCARD -> clearEntry()
                        MenuPrompt.DISCARD_AND_CLOSE -> {
                            clearEntry()
                            onBack()
                        }
                        MenuPrompt.RENAME -> menu?.let { replace(it.copy(name = value)) }
                        MenuPrompt.GROUP -> menu?.let {
                            replace(it.copy(groups = it.groups.toMutableList().apply { set(group, value) }))
                        }
                        MenuPrompt.DELETE -> if (menu != null && profile.references(menu) == 0) {
                            saveMenus(menus - menu) { selected = null }
                        }
                        MenuPrompt.REMOVE -> if (menu != null && original != null) {
                            replace(menu.copy(items = menu.items - original)) { clearEntry() }
                        }
                    }
                }, enabled = ready && (initial == null || text.isNotBlank())) {
                    Text(if (leaving) "放弃更改" else "确认")
                }
                if (leaving) {
                    Button({
                        prompt = null
                        saveEntry { if (request == MenuPrompt.DISCARD_AND_CLOSE) onBack() }
                    }, enabled = ready && issue == null) { Text("保存并继续") }
                }
            },
            dismissButton = { TextButton({ prompt = null }) { Text(if (leaving) "继续编辑" else "取消") } },
        )
    }
}

private const val MenuBindingHint = "在映射的执行动作中选择「环形工具轮」或「自定义菜单」即可绑定。"

@Composable
private fun MenuGyroSetup(ready: Boolean, forMenu: Boolean = false, onClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!forMenu) SupportingText("全局陀螺仪设置")
        OutlinedButton(onClick = onClick, enabled = ready, modifier = Modifier.fillMaxWidth()) {
            Text("陀螺仪选择")
        }
        SupportingText("开启陀螺仪控制后，录入「工具轮按住键」。按住并倾斜手柄选择，松开执行。")
        SupportingText("Q36 Pro K 档使用固件体感映射后的摇杆数据，其他手柄使用系统陀螺仪。")
    }
}

@Composable
private fun MenuSettings(
    profile: Profile, ready: Boolean, corners: NestedCorners, wide: Boolean,
    showWheels: Boolean, wheelCount: Int, listCount: Int,
    onSelect: (Boolean) -> Unit, onStylus: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.Layers, null, tint = MaterialTheme.colorScheme.primary)
            Text(profile.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val category: @Composable (Boolean, Modifier, Boolean) -> Unit = { wheel, modifier, showIcon ->
            val active = wheel == showWheels
            val colors = MaterialTheme.colorScheme
            val button = corners.child(MaterialTheme.shapes.medium)
            Surface(onClick = { onSelect(wheel) }, enabled = ready, shape = button.shape,
                modifier = modifier.then(button.modifier).semantics { selected = active },
                color = if (active) colors.primaryContainer else colors.surfaceContainerLow,
                contentColor = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant) {
                Row(Modifier.heightIn(min = 48.dp).padding(horizontal = if (wide) 14.dp else 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (showIcon) Icon(if (wheel) Icons.Outlined.DonutLarge else Icons.AutoMirrored.Outlined.List,
                        null, Modifier.size(20.dp))
                    Text(if (wheel) "环形工具轮" else "列表菜单", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text((if (wheel) wheelCount else listCount).toString(), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (!wide) MenuSwitch("优先在笔尖位置弹出", profile.preferStylus, ready, onStylus)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fontScale = LocalDensity.current.fontScale
            if (wide || maxWidth < 248.dp * fontScale) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    category(true, Modifier.fillMaxWidth(), true)
                    category(false, Modifier.fillMaxWidth(), true)
                }
            } else {
                val showIcons = maxWidth >= 312.dp * fontScale
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    category(true, Modifier.weight(1f), showIcons)
                    category(false, Modifier.weight(1f), showIcons)
                }
            }
        }
        if (wide) {
            HorizontalDivider(Modifier.padding(top = 6.dp))
            MenuSwitch("优先在笔尖位置弹出", profile.preferStylus, ready, onStylus)
        }
    }
}

@Composable
private fun MenuHeading(typeName: String, ready: Boolean, corners: NestedCorners, onCreate: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(typeName, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        val button = corners.child(MaterialTheme.shapes.medium, centeredInTouchTarget = true)
        FilledTonalButton(onClick = onCreate, enabled = ready, shape = button.shape, modifier = button.modifier,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer)) {
            Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("新建")
        }
    }
}

private class MenuOrder(val scroll: LazyListState, private val original: List<IndexedValue<ActionMenu>>) {
    var rows by mutableStateOf(original)
    var draggedId by mutableStateOf<String?>(null)
    private var top by mutableFloatStateOf(0f)
    private var height = 0

    private fun draggedRow() = scroll.layoutInfo.visibleItemsInfo.find { it.key == draggedId }

    fun start(id: String) {
        val row = scroll.layoutInfo.visibleItemsInfo.find { it.key == id } ?: return
        top = row.offset.toFloat()
        height = row.size
        draggedId = id
    }

    fun translation() = draggedRow()?.let { top - it.offset } ?: 0f

    fun drag(delta: Float) {
        top += delta
        val row = draggedRow() ?: return
        val layout = scroll.layoutInfo
        // Keep a fast drag targeting the nearest visible menu even beyond the viewport.
        val center = (top + height / 2f).coerceIn(layout.viewportStartOffset.toFloat(), layout.viewportEndOffset.toFloat())
        val target = layout.visibleItemsInfo.minByOrNull {
            if (it.key is String) kotlin.math.abs(center - it.offset - it.size / 2f) else Float.MAX_VALUE
        } ?: return
        if (target.key == row.key) return
        val from = rows.indexOfFirst { it.value.id == row.key }
        val to = rows.indexOfFirst { it.value.id == target.key }
        if (from < 0 || to < 0) return
        // Anchor the viewport when the first visible key changes position.
        if (minOf(row.index, target.index) == scroll.firstVisibleItemIndex) {
            scroll.requestScrollToItem(scroll.firstVisibleItemIndex, scroll.firstVisibleItemScrollOffset)
        }
        rows = rows.move(from, to)
    }

    suspend fun autoScroll(maxStep: Float) {
        while (draggedId != null) {
            withFrameNanos { }
            val layout = scroll.layoutInfo
            val overflow = when {
                top < layout.viewportStartOffset -> top - layout.viewportStartOffset
                top + height > layout.viewportEndOffset -> top + height - layout.viewportEndOffset
                else -> 0f
            }
            if (overflow != 0f && scroll.scrollBy(overflow.coerceIn(-maxStep, maxStep)) != 0f) drag(0f)
        }
    }

    fun cancel() {
        draggedId = null
        rows = original
    }
}

@Composable
private fun MenuDragHandle(menu: ActionMenu, index: Int, order: MenuOrder, ready: Boolean, commit: () -> Unit) {
    val active = order.draggedId == menu.id
    val step = with(LocalDensity.current) { 12.dp.toPx() }
    if (active) LaunchedEffect(order) { order.autoScroll(step) }
    val save by rememberUpdatedState(commit)
    val gestures = if (!ready) Modifier else Modifier.pointerInput(order, menu.id) {
        try {
            detectVerticalDragGestures(
                onDragStart = { order.start(menu.id) },
                onDragCancel = order::cancel,
                onDragEnd = {
                    order.draggedId = null
                    save()
                },
            ) { change, delta ->
                change.consume()
                order.drag(delta)
            }
        } finally {
            if (order.draggedId == menu.id) order.cancel()
        }
    }
    Icon(Icons.Outlined.DragHandle, "拖动排序，${menu.name}",
        modifier = Modifier.padding(end = 8.dp).size(48.dp).then(gestures).semantics {
            if (ready) customActions = buildList {
                fun moveTo(target: Int): Boolean {
                    order.rows = order.rows.move(index, target)
                    commit()
                    return true
                }
                if (index > 0) add(CustomAccessibilityAction("上移") { moveTo(index - 1) })
                if (index < order.rows.lastIndex) add(CustomAccessibilityAction("下移") { moveTo(index + 1) })
            }
        }.padding(12.dp),
        tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun MenuCard(
    menu: ActionMenu, references: Int, ready: Boolean,
    modifier: Modifier, corners: NestedCorners, active: Boolean,
    handle: (@Composable () -> Unit)?, onOpen: () -> Unit, onEnabled: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val card = corners.child(MaterialTheme.shapes.medium)
    val background = if (active) colors.primaryContainer else colors.surfaceContainerLow
    Surface(modifier = modifier.fillMaxWidth().then(card.modifier), shape = card.shape,
        color = background) {
        BoxWithConstraints {
            val controlsWidth = if (handle != null) 120.dp else 64.dp
            val fontScale = LocalDensity.current.fontScale
            val stacked = maxWidth < controlsWidth + 114.dp * fontScale
            val showIcon = maxWidth >= controlsWidth + 186.dp * fontScale
            val actions: @Composable () -> Unit = {
                Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    handle?.invoke()
                    Switch(menu.enabled, onEnabled, enabled = ready,
                        modifier = Modifier.semantics { contentDescription = "启用${menu.name}" })
                }
            }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(onClick = onOpen, enabled = ready, modifier = Modifier.weight(1f).semantics { selected = active },
                        color = background) {
                        Row(Modifier.padding(14.dp).alpha(if (menu.enabled) 1f else .6f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (showIcon) {
                                Surface(shape = CircleShape, color = colors.primary.copy(alpha = .12f)) {
                                    Icon(if (menu.wheel) Icons.Outlined.DonutLarge else Icons.AutoMirrored.Outlined.List,
                                        null, Modifier.padding(10.dp).size(22.dp), tint = colors.primary)
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(menu.name, style = MaterialTheme.typography.titleMedium, fontSize = 16.sp,
                                    color = if (active) colors.onPrimaryContainer else colors.onSurface,
                                    fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${menu.items.size} 项 · $references 个绑定", fontSize = 13.sp,
                                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                    if (!stacked) actions()
                }
                if (stacked) Box(Modifier.align(Alignment.End).padding(bottom = 4.dp)) { actions() }
            }
        }
    }
}

@Composable
private fun MenuSwitch(title: String, value: Boolean, ready: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value, enabled = ready, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Switch(value, null, enabled = ready)
    }
}

@Composable
private fun MoveButtons(index: Int, count: Int, ready: Boolean, move: (Int) -> Unit) {
    IconButton({ move(index - 1) }, enabled = ready && index > 0) { Icon(Icons.Outlined.ArrowUpward, "上移") }
    IconButton({ move(index + 1) }, enabled = ready && index < count - 1) { Icon(Icons.Outlined.ArrowDownward, "下移") }
}
