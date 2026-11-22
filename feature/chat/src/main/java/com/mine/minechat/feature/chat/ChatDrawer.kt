package com.mine.minechat.feature.chat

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
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidColor
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.DaylightSchedule
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.component.AssistantSwitcher
import com.mine.minechat.feature.chat.component.DayNightClock
import com.mine.minechat.feature.chat.component.SessionDrawerList
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

// 聊天页侧边栏：顶部助手切换器 → 会话列表（置顶/时间分区）→ 底部多选操作栏（多选态）/ 昼夜时钟卡（常态）。
// active = 抽屉开启：关闭时面板仍保持合成，时钟 tick 与呼吸动画靠它冻结防空转。
// 多选态提升到此层（同时决定顶部/列表/底部三处形态）；顶部槽与底部多选栏已拆私件。
@Composable
fun ChatDrawer(
    active: Boolean,
    onSessionClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selection = koinInject<ChatSelection>()
    val assistantRepo = koinInject<AssistantRepository>()
    val drawerViewModel: ChatDrawerViewModel = koinViewModel()
    val assistants by assistantRepo.assistants.collectAsStateWithLifecycle(initialValue = emptyList())
    val currentAssistantId by selection.currentAssistantId.collectAsStateWithLifecycle()
    val selectedSessionId by selection.selectedSessionId.collectAsStateWithLifecycle()
    // 会话列表（含分区头）已由 ChatDrawerViewModel 上提分组，items 原样转交列表渲染
    val items by drawerViewModel.items.collectAsStateWithLifecycle(initialValue = emptyList())

    val currentAssistant = assistants.find { it.id == currentAssistantId }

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
                assistants = assistants,
                current = currentAssistant,
            )
            SessionDrawerList(
                items = items,
                selectedSessionId = selectedSessionId,
                multiSelectMode = multiSelectMode,
                selectedIds = selectedIds,
                onToggleSelect = { id -> selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id },
                onEnterMultiSelect = { id -> multiSelectMode = true; selectedIds = setOf(id) },
                onSessionClick = onSessionClick,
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
                // 常态底部 = 昼夜时钟卡（active 门控 tick/呼吸动画 + 展开按需重算 + 点击授权/刷新粗定位）。
                // navigationBarsPadding：edge-to-edge 下抬到可用区底边，防数字行被系统导航条压住。
                DrawerDayNightFooter(
                    active = active,
                    drawerViewModel = drawerViewModel,
                    modifier = Modifier.navigationBarsPadding(),
                )
            }
        }
    }
}

// 抽屉顶部槽：多选态 = 「已选择 N + 叉」，常态 = 助手切换器。
@Composable
private fun DrawerHeaderSlot(
    multiSelectMode: Boolean,
    selectedCount: Int,
    onExitMultiSelect: () -> Unit,
    assistants: List<Assistant>,
    current: Assistant?,
) {
    val selection = koinInject<ChatSelection>()
    if (multiSelectMode) {
        MultiSelectHeader(
            count = selectedCount,
            onExit = onExitMultiSelect,
        )
    } else {
        AssistantSwitcher(
            assistants = assistants,
            current = current,
            onSelect = selection::selectAssistant,
        )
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
