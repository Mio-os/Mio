package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.TextInputDialog
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.feature.chat.ChatDimens
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.SessionListItem
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * 抽屉会话列表：置顶分区 + 按日期（今天 / 昨天 / 月日 / 跨年月日）分区的会话行，每项圆角高亮 + 长按菜单 + 多选勾选 + 重命名对话框。
 * 分组（置顶头 / 日期头 / 会话行）已由 ChatDrawerViewModel 上提完成，此处只按 [SessionListItem] 渲染与置顶 / 重命名 / 删除落库。
 * 多选态（multiSelectMode / selectedIds）由 ChatDrawer 提升持有。
 *
 * **2026-09-25 性能整改（P0）**：原先 `Column + verticalScroll + forEach` 是**全量合成**（每行还各挂一个
 * `BoxWithConstraints`），而 M3 `ModalNavigationDrawer` 的 drawerContent **恒常合成**（关闭时只偏移到屏外）
 * ⇒ 冷启动首帧就背 N 行。现改 `LazyColumn` + `key` + `contentType`：成本降到 O(可见行)。
 * 行渲染已拆到 [DrawerSessionRow]（避破 300 行硬限）。
 *
 * 滚动记忆（[scrollIndex]/[scrollOffset]/[onScrolled]）：寄存方在 ChatDrawerViewModel（**非响应式**普通字段），
 * 因 drawer 场景被 Home 换出时会整体 dispose，纯 remember 的位置会丢。
 *
 * 测宽：列表级**一次** `onSizeChanged` 供全部行的菜单水平偏移（[menuOffsetX]）。
 * 数值与原先逐行 `BoxWithConstraints.maxWidth` 派生值**逐像素相同**：抽屉根 Surface 无水平内距 ⇒
 * 列表宽 == 行宽；且 `DropdownMenu` 的水平位置取锚点 `bounds.left + offsetX`，锚点仍在行左上角（见 [DrawerSessionRow]）。
 *
 * 2026-09-26 ④ B批拆包：主件只留状态 + LazyColumn 编排；滚动记忆效应对拆 [DrawerListScrollMemory]、
 * 会话行落库接线拆 [DrawerSessionItemRow]、重命名对话框拆 [SessionRenameDialogHost]（有效 102 → ~53）。
 */
@Composable
internal fun SessionDrawerList(
    items: List<SessionListItem>,
    selectedSessionId: String?,
    multiSelectMode: Boolean,
    selectedIds: Set<String>,
    onToggleSelect: (String) -> Unit,
    onEnterMultiSelect: (String) -> Unit,
    onSessionClick: (String) -> Unit,
    scrollIndex: Int,
    scrollOffset: Int,
    onScrolled: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 长按菜单锚定的会话 / 重命名目标（仅列表内部状态）
    var menuSessionId by remember { mutableStateOf<String?>(null) }
    var renameTargetId by remember { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState(scrollIndex, scrollOffset)
    // 滚动记忆效应对（首帧空列表补跳 + 位置回写），声明序契约见其 KDoc
    DrawerListScrollMemory(items, listState, scrollIndex, scrollOffset, onScrolled)

    var listWidthPx by remember { mutableIntStateOf(0) }
    val menuOffsetX: Dp = with(LocalDensity.current) { listWidthPx.toDp() } - ChatDimens.drawerMenuWidth - Dimens.spacingS

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { listWidthPx = it.width },
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        items(items, key = { it.key }, contentType = { it.contentTypeTag }) { item ->
            // **列表项动画（2026-10-28 对齐 rikkahub）**：三种 item 一律 `Modifier.animateItem()`——
            // 删一条会话时，被删行原地淡出、其余行 spring 平滑上移（两者重叠），而不是单帧消失 + 下方瞬跳。
            // 成立前提已具备：key = 会话 id / 分区头合成 key（SessionListItem.key），列表 diff 靠它认身份。
            // 位移/淡出/淡入三通道全走 foundation 默认 spring（与 rikkahub ConversationList 同款默认值）。
            // 副作用（已知且正确）：行真正 dispose 会延后到淡出结束 ⇒ DrawerSessionRow 的「幽灵菜单守卫」
            // 也随之晚一个动画时长触发，菜单仍随行一起消失。
            when (item) {
                is SessionListItem.PinnedHeader -> PinnedSectionHeader(modifier = Modifier.animateItem())
                is SessionListItem.DateHeader -> DateSectionHeader(item.date, modifier = Modifier.animateItem())
                is SessionListItem.Item -> DrawerSessionItemRow(
                    session = item.session,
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
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }

    SessionRenameDialogHost(
        targetId = renameTargetId,
        items = items,
        onDismiss = { renameTargetId = null },
    )
}

/**
 * 抽屉滚动记忆效应对（2026-09-26 ④ B批拆包自 [SessionDrawerList]，声明序 = 原主件）：
 * 首帧 items 恒为空（StateFlow initialValue = emptyList）⇒ 构造期给的初始 index 会被空列表吞掉（clamp 到 0）。
 * 首个非空帧补一次；只在「仍停在顶部且记忆位置 > 0」时补，避免覆盖用户已发生的真实滚动。
 * 第二条 = 滚动位置回写（distinctUntilChanged 去抖在寄存方 ChatDrawerViewModel 侧）。
 */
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
            .distinctUntilChanged()
            .collect { (index, offset) -> onScrolled(index, offset) }
    }
}

/**
 * 会话行 + 其长按菜单的落库接线（2026-09-26 ④ B批拆包自 [SessionDrawerList]）：
 * 置顶 / 删除直落库（sessionRepo/selection/scope 注入下沉本件，组合期注入与原主件持有同款），
 * 重命名 / 进多选冒泡回列表层。菜单各动作后 [onMenuDismiss] 同步收菜单，时序与原主件逐字一致。
 */
@Composable
private fun DrawerSessionItemRow(
    session: ChatSession,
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
    modifier: Modifier = Modifier,
) {
    val sessionRepo = koinInject<SessionRepository>()
    val selection = koinInject<ChatSelection>()
    val scope = rememberCoroutineScope()
    DrawerSessionRow(
        session = session,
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
            scope.launch { sessionRepo.setPinned(session.id, !session.pinned) }
            onMenuDismiss()
        },
        onRename = {
            onRenameRequest(session.id)
            onMenuDismiss()
        },
        onDelete = {
            scope.launch {
                sessionRepo.delete(session.id)
                // 删的是当前会话 → 清空选中，让右侧回到空态（否则右侧残留已删会话的消息）
                if (selection.selectedSessionId.value == session.id) selection.clearSession()
            }
            onMenuDismiss()
        },
        // 列表项动画槽（Lazy 侧的 animateItem）：透传进 DrawerSessionRow 的整行根节点
        modifier = modifier,
    )
}

/**
 * 重命名对话框宿主（2026-09-26 ④ B批拆包自 [SessionDrawerList]）：文本初值 = 目标会话现名快照
 * （remember(targetId)，换目标即重置；宿主离组合即弃槽，与原主件 remember 键语义一致）；trim 非空才落库。
 */
@Composable
private fun SessionRenameDialogHost(
    targetId: String?,
    items: List<SessionListItem>,
    onDismiss: () -> Unit,
) {
    if (targetId == null) return
    val sessionRepo = koinInject<SessionRepository>()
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
                scope.launch { sessionRepo.rename(targetId, title) }
            }
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** 重命名会话对话框（委托公共 TextInputDialog，2026-09-18 上提归一）。 */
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
