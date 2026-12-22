package com.knj.keyweave.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.allRules
import com.knj.keyweave.model.pendingTasks
import kotlinx.coroutines.launch

internal enum class Page(val title: String, val icon: ImageVector?) {
    MAPPINGS("映射工作台", Icons.Outlined.Keyboard),
    DEVICES("设备与连接", Icons.Outlined.Devices),
    PRESETS("软件预设", Icons.Outlined.Apps),
    MENUS("自定义菜单", Icons.AutoMirrored.Outlined.List),
    USAGE("使用统计", Icons.Outlined.BarChart),
    SETTINGS("设置与更新", Icons.Outlined.Settings),
    CUSTOM_DEVICE("自定义设备", null),
}

private val LocalOpenNavigation = compositionLocalOf<(() -> Unit)?> { null }
private val LocalDrawerVisible = compositionLocalOf { false }

internal val DrawerState.isShowing: Boolean
    get() = isOpen || targetValue == DrawerValue.Open

// Pane breakpoints use the window width before page margins and system insets.
internal val LocalWorkspaceWidth = compositionLocalOf<Dp?> { null }

internal fun workspaceHorizontalMargin(width: Dp) = if (width >= 840.dp) 16.dp else 12.dp
internal val WorkspaceMaxWidth = 1600.dp
internal val WorkspaceVerticalMargin = 8.dp
internal val WorkspaceHeaderPadding = 4.dp

// A page may be composed after the drawer and otherwise receive Back before it.
@Composable
internal fun WorkspaceBackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    BackHandler(enabled = enabled && !LocalDrawerVisible.current, onBack = onBack)
}

@Composable
internal fun RowScope.WorkspaceMenuButton() {
    val open = LocalOpenNavigation.current ?: return
    // Larger text can increase the row height. Keep the touch target anchored to the top.
    IconButton(onClick = open, modifier = Modifier.align(Alignment.Top).size(48.dp)) {
        Icon(Icons.Outlined.Menu, "打开导航")
    }
}

@Composable
internal fun WorkspacePageHeader(page: Page) {
    Row(Modifier.padding(WorkspaceHeaderPadding), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WorkspaceMenuButton()
        Text(page.title, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun WorkspaceNavigation(
    drawer: DrawerState,
    page: Page,
    config: MappingConfig,
    ready: Boolean,
    onProfile: (String) -> Unit,
    onCreateProfile: () -> Unit,
    onPage: (Page) -> Unit,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    fun close() {
        scope.launch { drawer.close() }
    }
    val open: () -> Unit = {
        if (ready) {
            keyboard?.hide()
            scope.launch { drawer.open() }
        }
    }
    val hidden = Modifier.clearAndSetSemantics { hideFromAccessibility() }
    BoxWithConstraints {
        val sheetWidth = (maxWidth * .85f).coerceAtMost(288.dp)
        // On extra-wide windows the workspace is centered inside the scaffold's safe area.
        val insets = ScaffoldDefaults.contentWindowInsets.asPaddingValues()
        val direction = LocalLayoutDirection.current
        val safeWidth = maxWidth - insets.calculateLeftPadding(direction) - insets.calculateRightPadding(direction)
        val sheetStart = (safeWidth - WorkspaceMaxWidth).coerceAtLeast(0.dp) / 2
        val drawerVisible = drawer.isShowing
        ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = drawer.isOpen,
            drawerContent = {
                ModalDrawerSheet(
                    modifier = Modifier.padding(start = sheetStart).width(sheetWidth)
                        .then(if (drawer.isClosed) hidden else Modifier),
                    drawerContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Text("键织", Modifier.fillMaxWidth().padding(start = 24.dp, top = 20.dp, end = 24.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.titleLarge)
                    Column(Modifier.verticalScroll(rememberScrollState())
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val profiles = remember(config.profiles) {
                            config.profiles.map { profile ->
                                WorkbenchChoice(profile.id, profile.name,
                                    detail = { "${profile.allRules.size} 条映射 · ${profile.pendingTasks.size} 条待处理" })
                            }
                        }
                        WorkbenchPicker("选择配置组", profiles,
                            config.activeProfileId, ready, selectedDescription = "当前配置组", onPick = { id ->
                                close()
                                if (id != null) onProfile(id)
                            }, extraLabel = "新建配置组", onExtra = {
                                close()
                                onCreateProfile()
                            }, icon = Icons.Outlined.Layers, modifier = Modifier.fillMaxWidth())
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Page.entries.forEach { target ->
                            val icon = target.icon ?: return@forEach
                            NavigationDrawerItem(
                                selected = page == target,
                                colors = NavigationDrawerItemDefaults.colors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                icon = { Icon(icon, null, Modifier.size(22.dp)) },
                                label = { Text(target.title) },
                                shape = MaterialTheme.shapes.medium,
                                onClick = {
                                    close()
                                    if (page != target) onPage(target)
                                },
                            )
                        }
                    }
                }
            },
        ) {
            CompositionLocalProvider(
                LocalOpenNavigation provides open,
                LocalWorkspaceWidth provides maxWidth,
                LocalDrawerVisible provides drawerVisible,
            ) {
                Column(if (drawerVisible) hidden else Modifier) { content() }
            }
            BackHandler(enabled = drawerVisible, onBack = ::close)
        }
    }
}
