package com.mine.mio.feature.chat.component

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.style.mioSpring
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.chat.ChatDimens
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.SessionListItem
import com.mine.mio.feature.chat.SessionSectionHeader
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

private const val drawerItemFadeMillis = 160

// 抽屉会话列表：置顶 + 日期分区渲染会话行，含长按菜单 / 多选 / 重命名；分组数据来自 ChatDrawerViewModel。
// LazyColumn + key + contentType 按可见行渲染；滚动记忆与重命名对话框拆到下方私有组件。
@Composable
internal fun SessionDrawerList(
    items: List<SessionListItem>,
    selectedSessionId: String?,
    multiSelectMode: Boolean,
    selectedIds: Set<String>,
    onToggleSelect: (String) -> Unit,
    onEnterMultiSelect: (String) -> Unit,
    onSessionClick: (String) -> Unit,
    onDeleteRequest: (String) -> Unit,
    scrollIndex: Int,
    scrollOffset: Int,
    onScrolled: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 长按菜单锚定的会话 / 重命名目标（仅列表内部状态）
    var menuSessionId by remember { mutableStateOf<String?>(null) }
    var renameTargetId by remember { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState(scrollIndex, scrollOffset)
    DrawerListScrollMemory(items, listState, scrollIndex, scrollOffset, onScrolled)

    var listWidthPx by remember { mutableIntStateOf(0) }
    val menuOffsetX: Dp = with(LocalDensity.current) { listWidthPx.toDp() } - ChatDimens.drawerMenuWidth - MaterialTheme.mioSpacing.s

    if (items.isEmpty()) {
        Box(
            modifier = modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            EmptyStateHint(
                text = stringResource(R.string.drawer_empty),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        val fadeSpec = mioTween<Float>(drawerItemFadeMillis, easing = FastOutSlowInEasing)
        val placementSpec = mioSpring<IntOffset>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
            visibilityThreshold = IntOffset.VisibilityThreshold,
        )
        LazyColumn(
            state = listState,
            modifier = modifier
                .fillMaxWidth()
                .onSizeChanged { listWidthPx = it.width },
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            items(
                items = items,
                key = { it.key },
                contentType = { item ->
                    when (item) {
                        is SessionListItem.Header -> "section-header"
                        is SessionListItem.Item -> "session-row"
                    }
                },
            ) { item ->
                val itemModifier = Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = fadeSpec,
                        placementSpec = placementSpec,
                        fadeOutSpec = fadeSpec,
                    )
                when (item) {
                    is SessionListItem.Header -> when (val header = item.header) {
                        SessionSectionHeader.Pinned -> PinnedSectionHeader(modifier = itemModifier)
                        is SessionSectionHeader.Date -> DateSectionHeader(header.date, modifier = itemModifier)
                    }
                    is SessionListItem.Item -> DrawerSessionItemRow(
                        session = item.session,
                        mountedAssistant = item.mountedAssistant,
                        selectedSessionId = selectedSessionId,
                        multiSelectMode = multiSelectMode,
                        inSelection = item.session.id in selectedIds,
                        menuOpen = menuSessionId == item.session.id,
                        menuOffsetX = menuOffsetX,
                        onToggleSelect = onToggleSelect,
                        onSessionClick = onSessionClick,
                        onLongClick = { menuSessionId = it },
                        onMenuDismiss = { menuSessionId = null },
                        onEnterMultiSelect = onEnterMultiSelect,
                        onRenameRequest = { id -> renameTargetId = id; menuSessionId = null },
                        onDeleteRequest = onDeleteRequest,
                        modifier = itemModifier,
                    )
                }
            }
        }
    }

    SessionRenameDialogHost(
        targetId = renameTargetId,
        items = items,
        onDismiss = { renameTargetId = null },
    )
}

// 滚动记忆效应对：首帧空列表补跳一次记忆位置，之后持续把滚动位置回写寄存方（ChatDrawerViewModel）。
@Composable
private fun DrawerListScrollMemory(
    items: List<SessionListItem>,
    listState: LazyListState,
    scrollIndex: Int,
    scrollOffset: Int,
    onScrolled: (Int, Int) -> Unit,
) {
    LaunchedEffect(items.isNotEmpty()) {
        if (items.isNotEmpty() && listState.firstVisibleItemIndex == 0 && scrollIndex > 0) {
            listState.scrollToItem(scrollIndex.coerceAtMost(items.lastIndex), scrollOffset)
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) -> onScrolled(index, offset) }
    }
}

// 会话行 + 长按菜单的接线：置顶 / 创建分支 / 删除直落库，重命名 / 进多选冒泡回列表层。
@Composable
private fun DrawerSessionItemRow(
    session: ChatSession,
    mountedAssistant: Assistant?,
    selectedSessionId: String?,
    multiSelectMode: Boolean,
    inSelection: Boolean,
    menuOpen: Boolean,
    menuOffsetX: Dp,
    onToggleSelect: (String) -> Unit,
    onSessionClick: (String) -> Unit,
    onLongClick: (String) -> Unit,
    onMenuDismiss: () -> Unit,
    onEnterMultiSelect: (String) -> Unit,
    onRenameRequest: (String) -> Unit,
    onDeleteRequest: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val api = koinInject<MioApi>()
    val sessionRepo = api.chat.sessions
    val forkRepo = api.chat.sessionFork
    val snackbar = rememberAppSnackbarState()
    val scope = rememberCoroutineScope()
    DrawerSessionRow(
        session = session,
        mountedAssistant = mountedAssistant,
        selectedSessionId = selectedSessionId,
        multiSelectMode = multiSelectMode,
        inSelection = inSelection,
        menuOpen = menuOpen,
        menuOffsetX = menuOffsetX,
        onClick = {
            if (multiSelectMode) onToggleSelect(session.id) else onSessionClick(session.id)
        },
        onLongClick = { if (!multiSelectMode) onLongClick(session.id) },
        onMenuDismiss = onMenuDismiss,
        onMultiSelect = {
            onEnterMultiSelect(session.id)
            onMenuDismiss()
        },
        onTogglePin = {
            scope.launch {
                runSuspendCatching { sessionRepo.setPinned(session.id, !session.pinned) }
                    .onFailure { err ->
                        MineLog.w("SessionDrawer", "切换置顶失败 sessionId=${session.id}", err)
                        snackbar.show(err.message ?: "切换置顶失败", AppSnackbarType.Error)
                    }
            }
            onMenuDismiss()
        },
        onRename = {
            onRenameRequest(session.id)
            onMenuDismiss()
        },
        onBranch = {
            // 创建分支 = 全量拷贝（会话行 + 配置快照 + 整棵消息树，含压缩前历史）；新行经列表流上屏
            scope.launch {
                runSuspendCatching { forkRepo.branchSession(session.id) }
                    .onFailure { err ->
                        MineLog.w("SessionDrawer", "创建会话分支失败 sessionId=${session.id}", err)
                        snackbar.show(err.message ?: "创建分支失败", AppSnackbarType.Error)
                    }
            }
            onMenuDismiss()
        },
        onDelete = {
            // 删除策略归 SessionDeletion 用例（取消生成/事务删库/附属清理/选中回落），UI 只触发
            onDeleteRequest(session.id)
            onMenuDismiss()
        },
        // 列表项动画槽（Lazy 侧的 animateItem）：透传进 DrawerSessionRow 的整行根节点
        modifier = modifier,
    )
}

// 重命名对话框宿主：初值取目标会话现名，trim 非空才落库。
@Composable
private fun SessionRenameDialogHost(
    targetId: String?,
    items: List<SessionListItem>,
    onDismiss: () -> Unit,
) {
    if (targetId == null) return
    val sessionRepo = koinInject<MioApi>().chat.sessions
    val snackbar = rememberAppSnackbarState()
    val scope = rememberCoroutineScope()
    var renameText by remember(targetId) {
        mutableStateOf(
            items.filterIsInstance<SessionListItem.Item>()
                .firstOrNull { it.session.id == targetId }?.session?.title.orEmpty()
        )
    }
    RenameDialog(
        value = renameText,
        onValueChange = { renameText = it },
        onConfirm = {
            val title = renameText.trim()
            if (title.isNotEmpty()) {
                scope.launch {
                    runSuspendCatching { sessionRepo.rename(targetId, title) }
                        .onFailure { err ->
                            MineLog.w("SessionDrawer", "重命名会话失败 sessionId=$targetId", err)
                            snackbar.show(err.message ?: "重命名失败", AppSnackbarType.Error)
                        }
                }
            }
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

// 重命名会话对话框。
@Composable
private fun RenameDialog(
    value: String,
    onValueChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    TextInputDialog(
        title = stringResource(R.string.drawer_rename_title),
        value = value,
        onValueChange = onValueChange,
        placeholder = stringResource(R.string.drawer_rename_hint),
        confirmLabel = stringResource(R.string.drawer_rename_confirm),
        confirmEnabled = value.isNotBlank(),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
