package com.mine.mio.feature.chat

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.model.DaylightSchedule
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.chat.component.DayNightClock
import com.mine.mio.feature.chat.component.DrawerCreateWorkspaceDialog
import com.mine.mio.feature.chat.component.DrawerWorkspaceHeaderBar
import com.mine.mio.feature.chat.component.SessionDrawerList
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

private val DrawerOverlayCorner = 24.dp

// 聊天页侧边栏：顶部工作区切换器（大头像 + 工作区名称 + 靠右下拉箭头，点击弹居中切换浮窗）→
// 当前工作区会话列表（置顶 + 日期独立稳定分区头）→ 底部多选操作栏 / 昼夜时钟卡。
// 覆盖模式下右侧带 24dp 圆角，挤压模式下保持直角贴合页面。
@Composable
fun ChatDrawer(
    active: Boolean,
    onSessionClick: (String) -> Unit,
    roundedEnd: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val selection = koinInject<ChatSelection>()
    val drawerViewModel: ChatDrawerViewModel = koinViewModel()
    val activeNodeId by selection.activeNodeId.collectAsStateWithLifecycle()
    val selectedSessionId by selection.selectedSessionId.collectAsStateWithLifecycle()
    val workspaces by drawerViewModel.workspaces.collectAsStateWithLifecycle()
    val activeWorkspace by drawerViewModel.activeWorkspace.collectAsStateWithLifecycle()
    val items by drawerViewModel.items.collectAsStateWithLifecycle(initialValue = emptyList())
    val createState by drawerViewModel.createWorkspace.collectAsStateWithLifecycle()

    var multiSelectMode by remember(activeNodeId) { mutableStateOf(false) }
    var selectedIds by remember(activeNodeId) { mutableStateOf(emptySet<String>()) }

    val drawerShape = if (roundedEnd) {
        com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit.current.shapes.shapeFor(
            topStart = 0.dp,
            topEnd = DrawerOverlayCorner,
            bottomEnd = DrawerOverlayCorner,
            bottomStart = 0.dp,
        )
    } else {
        RectangleShape
    }
    Surface(
        modifier = modifier
            .fillMaxWidth(0.8f)
            .fillMaxHeight()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface), drawerShape),
        shape = drawerShape,
        color = androidx.compose.ui.graphics.Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            if (multiSelectMode) {
                MultiSelectHeader(
                    count = selectedIds.size,
                    onExit = { multiSelectMode = false; selectedIds = emptySet() },
                )
            } else {
                androidx.compose.runtime.key(activeNodeId) {
                    DrawerWorkspaceHeaderBar(
                        workspaces = workspaces,
                        activeWorkspace = activeWorkspace,
                        onSelectWorkspace = drawerViewModel::selectWorkspace,
                        onAddWorkspaceClick = drawerViewModel::openCreateWorkspace,
                        onRenameWorkspace = drawerViewModel::renameWorkspace,
                        onUpdateWorkspaceAvatar = drawerViewModel::updateWorkspaceAvatar,
                        onDeleteWorkspace = drawerViewModel::deleteWorkspace,
                    )
                }
            }
            androidx.compose.runtime.key(activeNodeId) {
                SessionDrawerList(
                    items = items,
                    selectedSessionId = selectedSessionId,
                    multiSelectMode = multiSelectMode,
                    selectedIds = selectedIds,
                    onToggleSelect = { id -> selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id },
                    onEnterMultiSelect = { id -> multiSelectMode = true; selectedIds = setOf(id) },
                    onSessionClick = onSessionClick,
                    onDeleteRequest = drawerViewModel::deleteSession,
                    scrollIndex = drawerViewModel.drawerScrollIndex,
                    scrollOffset = drawerViewModel.drawerScrollOffset,
                    onScrolled = drawerViewModel::onDrawerScrolled,
                    modifier = Modifier.weight(1f),
                )
            }
            if (multiSelectMode) {
                DrawerMultiSelectFooter(
                    items = items,
                    selectedIds = selectedIds,
                    onDeleteSessions = drawerViewModel::deleteSessions,
                    onExit = { multiSelectMode = false; selectedIds = emptySet() },
                    modifier = Modifier.navigationBarsPadding(),
                )
            } else {
                DrawerDayNightFooter(
                    active = active,
                    drawerViewModel = drawerViewModel,
                    modifier = Modifier.navigationBarsPadding(),
                )
            }
        }
    }

    if (createState.visible) {
        DrawerCreateWorkspaceDialog(
            state = createState,
            onNameChange = drawerViewModel::onCreateWorkspaceNameChange,
            onBrowseDirectory = drawerViewModel::onBrowseCreateDirectory,
            onRefreshDirectory = drawerViewModel::onRefreshCreateDirectory,
            onCreateSubdirectory = drawerViewModel::onCreateSubdirectory,
            onConfirm = drawerViewModel::confirmCreateWorkspace,
            onDismiss = drawerViewModel::dismissCreateWorkspace,
        )
    }
}

@Composable
private fun DrawerMultiSelectFooter(
    items: List<SessionListItem>,
    selectedIds: Set<String>,
    onDeleteSessions: (List<String>) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sessionRepo = koinInject<MioApi>().chat.sessions
    val snackbar = rememberAppSnackbarState()
    val scope = rememberCoroutineScope()
    val selectedSessions =
        items.filterIsInstance<SessionListItem.Item>().map { it.session }.filter { it.id in selectedIds }
    val allPinned = selectedSessions.isNotEmpty() && selectedSessions.all { it.pinned }
    val pinLabel = stringResource(if (allPinned) R.string.drawer_unpin else R.string.drawer_pin)
    MultiSelectActions(
        pinLabel = pinLabel,
        enabled = selectedIds.isNotEmpty(),
        onPin = {
            val ids = selectedIds.toList()
            val pin = !allPinned
            scope.launch {
                runSuspendCatching { sessionRepo.setPinned(ids, pin) }
                    .onFailure { err ->
                        MineLog.w("ChatDrawer", "批量更新会话置顶失败", err)
                        snackbar.show(err.message?.takeIf { it.isNotBlank() } ?: "更新置顶状态失败", AppSnackbarType.Error)
                    }
            }
            onExit()
        },
        onDelete = {
            onDeleteSessions(selectedIds.toList())
            onExit()
        },
        modifier = modifier,
    )
}

@Composable
private fun MultiSelectHeader(
    count: Int,
    onExit: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(ChatDimens.drawerItemPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.drawer_selected_count, count),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onExit) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = stringResource(R.string.drawer_exit_multi_select),
            )
        }
    }
}

@Composable
private fun MultiSelectActions(
    pinLabel: String,
    enabled: Boolean,
    onPin: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(ChatDimens.drawerItemPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onPin, enabled = enabled, modifier = Modifier.weight(1f)) {
            Text(text = pinLabel, color = MaterialTheme.textColors.link)
        }
        TextButton(onClick = onDelete, enabled = enabled, modifier = Modifier.weight(1f)) {
            Text(text = stringResource(R.string.drawer_delete), color = MaterialTheme.textColors.danger)
        }
    }
}

@Composable
private fun DrawerDayNightFooter(
    active: Boolean,
    drawerViewModel: ChatDrawerViewModel,
    modifier: Modifier = Modifier,
) {
    val daylight: DaylightSchedule by drawerViewModel.daylight.collectAsStateWithLifecycle()
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) drawerViewModel.refreshDaylight(force = true)
    }
    LaunchedEffect(active) {
        if (active) drawerViewModel.refreshDaylight(force = false)
    }
    DayNightClock(
        active = active,
        schedule = daylight,
        onClick = {
            if (drawerViewModel.hasLocationPermission()) {
                drawerViewModel.refreshDaylight(force = true)
            } else {
                permissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
        },
        modifier = modifier,
    )
}
