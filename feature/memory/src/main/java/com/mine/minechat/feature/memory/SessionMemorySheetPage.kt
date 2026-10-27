package com.mine.minechat.feature.memory

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
 * 返回头右侧「新建」；走 [SheetDetailPage] 壳（内容自然高夹 [40%, 80%] 连续钳制，与其它详情页一致）。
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
        // 记忆正文 = 静态卡列：滚动与页脚避让全由壳负责（壳滚路径量内容自然高 → 每加一条页高真长一条）。
        // ⚠ 拖拽排序在此退役（2026-10-27 用户拍板保动态撑高）：LazyColumn 有界必填满、量不出自然高
        // （4 条文件也被顶到 80% 封顶 + 底部死白），整页记忆（MemoryScreen）仍保留拖拽。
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
        // 页签副本**wrap-content**（禁 fillMaxSize/weight）：壳量的是内容自然高，任何"撑满被测容器"
        // 的写法都会把量高顶成分配高 ⇒ 页高死档 80%（2026-10-27 事故）。
        // 空态居中 / 40% 下限 / 80% 封顶全由壳兜，这里只管把列表内容按自然高摆出来。
        AnimatedContent(
            targetState = tab,
            transitionSpec = { tabContentTransform(TabContentTransition.Slide) },
            contentAlignment = Alignment.TopStart,
            label = "sessionMemoryTab",
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds(),
        ) { animatedTab ->
            Column(modifier = Modifier.fillMaxWidth()) {
                val category = memoryCategoryOfTab(animatedTab)
                MemoryTabBody(
                    category = category,
                    shown = shownByCategory[category].orEmpty(),
                    onFileClick = { name, cat -> sid?.let { onOpenFile(it, name, cat) } },
                    onTogglePin = viewModel::setPinned,
                    // onMove = null ⇒ 静态卡列分支（拖拽退役，见 SheetDetailPage 调用点注释）
                    onMove = null,
                    onDragFinished = null,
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
