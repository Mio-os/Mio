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
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidColor
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.DaylightSchedule
import com.mine.mio.feature.chat.component.DayNightClock
import com.mine.mio.feature.chat.component.SessionDrawerList
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

// 聊天页侧边栏：顶部会话标题栏（多选态切多选操作头）→ 按工作区分组的会话列表（置顶 + 日常 + 各工作区折叠组）→
// 底部多选操作栏（多选态）/ 昼夜时钟卡（常态）。
@Composable
fun ChatDrawer(
    active: Boolean,
    onSessionClick: (String) -> Unit,
    onNewChatInWorkspace: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val selection = koinInject<ChatSelection>()
    val drawerViewModel: ChatDrawerViewModel = koinViewModel()
    val selectedSessionId by selection.selectedSessionId.collectAsStateWithLifecycle()
    val currentWorkspaceId by selection.currentWorkspaceId.collectAsStateWithLifecycle()
    val items by drawerViewModel.items.collectAsStateWithLifecycle(initialValue = emptyList())

    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }

    // 带 shadowElevation 的 M3 宿主走 containerColor 适配器（§3.5：外层 surface 与内部投影节点分层错位）
    Surface(
        modifier = modifier
            .fillMaxWidth(0.8f)
            .fillMaxHeight(),
        color = solidColor(SchemeColorSlot.Surface),
        shadowElevation = ChatDimens.drawerElevation,
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            DrawerHeaderSlot(
                multiSelectMode = multiSelectMode,
                selectedCount = selectedIds.size,
                onExitMultiSelect = { multiSelectMode = false; selectedIds = emptySet() },
                onNewChatClick = { onNewChatInWorkspace(currentWorkspaceId) },
            )
            SessionDrawerList(
                items = items,
                selectedSessionId = selectedSessionId,
                multiSelectMode = multiSelectMode,
                selectedIds = selectedIds,
                onToggleSelect = { id -> selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id },
                onEnterMultiSelect = { id -> multiSelectMode = true; selectedIds = setOf(id) },
                onSessionClick = onSessionClick,
                onWorkspaceToggle = drawerViewModel::toggleWorkspace,
                onNewChatInWorkspace = onNewChatInWorkspace,
                // 删除策略归 SessionDeletion 用例：UI 只触发，不直接调仓储
                onDeleteRequest = drawerViewModel::deleteSession,
                // 滚动位置寄存 + 落盘：组合期读一次字段作初值，滚动经 onDrawerScrolled 回写（400ms 去抖落盘）
                scrollIndex = drawerViewModel.drawerScrollIndex,
                scrollOffset = drawerViewModel.drawerScrollOffset,
                onScrolled = drawerViewModel::onDrawerScrolled,
                modifier = Modifier.weight(1f),
            )
            if (multiSelectMode) {
                DrawerMultiSelectFooter(
                    items = items,
                    selectedIds = selectedIds,
                    onDeleteSessions = drawerViewModel::deleteSessions,
                    onExit = { multiSelectMode = false; selectedIds = emptySet() },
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
}

// 抽屉顶部槽：多选态 = 「已选择 N + 叉」，常态 = 「会话」标题 + 快捷新建按钮。
@Composable
private fun DrawerHeaderSlot(
    multiSelectMode: Boolean,
    selectedCount: Int,
    onExitMultiSelect: () -> Unit,
    onNewChatClick: () -> Unit,
) {
    if (multiSelectMode) {
        MultiSelectHeader(
            count = selectedCount,
            onExit = onExitMultiSelect,
        )
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(ChatDimens.drawerItemPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.drawer_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onNewChatClick) {
                Icon(
                    imageVector = AppIcons.Chat_New,
                    contentDescription = stringResource(R.string.chat_new_chat),
                )
            }
        }
    }
}

// 抽屉底部多选操作栏：置顶/取消置顶 + 删除（删除走 SessionDeletion 用例）。
// 置顶动态语义：全选中都置顶 → 取消置顶；含任一未置顶 → 置顶。
@Composable
private fun DrawerMultiSelectFooter(
    items: List<SessionListItem>,
    selectedIds: Set<String>,
    onDeleteSessions: (List<String>) -> Unit,
    onExit: () -> Unit,
) {
    val sessionRepo = koinInject<SessionRepository>()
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
            scope.launch { sessionRepo.setPinned(ids, pin) }
            onExit()
        },
        onDelete = {
            // 必须先同步快照：onExit 会立刻清空 selectedIds
            onDeleteSessions(selectedIds.toList())
            onExit()
        },
    )
}

// 顶部多选标题栏：已选择 N 个会话 + 右侧叉号退出多选。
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

// 底部多选操作栏：置顶 / 取消置顶 + 删除（删除走 error 色）。
@Composable
private fun MultiSelectActions(
    pinLabel: String,
    enabled: Boolean,
    onPin: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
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

// 抽屉底部昼夜时钟接线：打开抽屉按需刷新（跨天重算/24h 粗定位）；未授权点击时申请模糊定位权限，已授权点击即强制刷新。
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
