package com.mine.minechat.feature.memory

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SegmentTabAction
import com.mine.minechat.core.designsystem.component.SegmentTabRow
import com.mine.minechat.core.designsystem.component.SheetDetailPage
import com.mine.minechat.core.designsystem.component.TabContentTransition
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.component.tabContentTransform
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.MemoryHistoryDialog
import com.mine.minechat.feature.memory.component.MemoryTabBody
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

/**
 * 会话记忆的**弹窗内页**（配置弹窗「记忆」块单击 → 左滑进本页；2026-10-26 收编原整页路由）：
 * 形状复刻整页记忆页——底部药丸页签条（用户画像 / 综合记忆）+ 两侧动作圆（沉淀历史 / 立即沉淀），
 * 返回头右侧「新建」；走 [SheetDetailPage] 壳（内容自适应 + 上限封顶，与其它详情页一致）。
 *
 * 由 **app 薄壳注入**给 `feature:chat` 的配置弹窗（记忆内容住 feature:memory，禁止 feature 互依赖）。
 * 数据面 = 本会话记忆域（`MemoryScope.session(sid)`，sid 吃 `ChatSelection` 当前会话）。
 */
@Composable
fun SessionMemorySheetPage(
    onBack: () -> Unit,
    /** 点文件 → 收弹窗并进编辑页（app 壳接线 `MemoryFileEditRoute(scope="session")`）。 */
    onOpenFile: (sessionId: String, name: String, category: MemoryCategory) -> Unit,
    viewModel: ScopedMemoryViewModel = koinViewModel(),
) {
    val selection: ChatSelection = koinInject()
    val sessionId by selection.selectedSessionId.collectAsStateWithLifecycle()
    LaunchedEffect(sessionId) { sessionId?.let { viewModel.bind(com.mine.minechat.core.model.MemoryScope.session(it)) } }

    val shownByCategory by viewModel.shownByCategory.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val status by viewModel.consolidationStatus.collectAsStateWithLifecycle()
    val runs by viewModel.runs.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(message) {
        message?.let { snackbarState.show(it); viewModel.consumeMessage() }
    }

    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var showHistoryDialog by rememberSaveable { mutableStateOf(false) }
    val sid = sessionId

    SheetDetailPage(
        title = stringResource(R.string.memory_title_session),
        onBack = onBack,
        // 记忆正文（MemoryTabBody）按页签自持滚动；页面壳统一提供外层滚动 + 按内容量夹页高。
        // ⚠ 必须 true：contentScrollable=false 时壳拿不到「内容自然高」（容器 fillMaxSize），
        // 只能靠调用方猜比例 = 又一次写死高度（2026-10-27 用户第三次抓图）。
        contentScrollable = true,
        actions = {
            IconButton(onClick = { showCreateDialog = true }) {
                Icon(AppIcons.Add, contentDescription = stringResource(R.string.memory_tab_add_file))
            }
        },
        bottomBar = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.segmentTabActionGap),
            ) {
                SegmentTabAction(
                    icon = AppIcons.History,
                    contentDescription = stringResource(R.string.memory_history_title),
                    onClick = { showHistoryDialog = true },
                )
                SegmentTabRow(
                    tabs = listOf(
                        stringResource(R.string.assistant_memory_tab_view),
                        stringResource(R.string.assistant_memory_tab_comprehensive),
                    ),
                    selected = tab,
                    onSelect = viewModel::onTabSelect,
                    modifier = Modifier.weight(1f),
                )
                SegmentTabAction(
                    icon = AppIcons.Refresh,
                    contentDescription = stringResource(R.string.session_memory_organize),
                    onClick = viewModel::organize,
                )
            }
        },
    ) {
        AnimatedContent(
            targetState = tab,
            transitionSpec = { tabContentTransform(TabContentTransition.Slide) },
            contentAlignment = Alignment.TopStart,
            label = "sessionMemoryTab",
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds(),
        ) { animatedTab ->
            val category = memoryCategoryOfTab(animatedTab)
            // 页签内容占满内容区（AnimatedContent 默认按内容高收口 ⇒ 空态 Box 的 weight(1f) 拿不到高度、
            // 提示会贴底）；fillMaxSize 后 MemoryTabBody 的空态居中在整个内容区成立
            Column(modifier = Modifier.fillMaxSize()) {
                MemoryTabBody(
                    category = category,
                    shown = shownByCategory[category].orEmpty(),
                    onFileClick = { name, cat -> sid?.let { onOpenFile(it, name, cat) } },
                    onTogglePin = viewModel::setPinned,
                    onMove = viewModel::onMove,
                    onDragFinished = viewModel::onDragFinished,
                )
            }
        }
    }

    if (showCreateDialog) {
        CreateFileDialog(
            label = stringResource(
                if (tab == 0) R.string.assistant_memory_create_label_view
                else R.string.assistant_memory_create_label_comprehensive,
            ),
            onConfirm = { name ->
                viewModel.createFile(name)
                showCreateDialog = false
            },
            onDismiss = { showCreateDialog = false },
        )
    }

    if (showHistoryDialog) {
        MemoryHistoryDialog(
            status = status,
            runs = runs,
            onClear = viewModel::clearHistory,
            onDismiss = { showHistoryDialog = false },
        )
    }
}
