package com.mine.minechat.feature.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SegmentTabAction
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.MemoryHistoryDialog
import com.mine.minechat.feature.memory.component.MemoryReorderableList
import com.mine.minechat.feature.memory.component.PinSwitch
import com.mine.minechat.feature.memory.component.memoryFileItems
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.androidx.compose.koinViewModel
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * 助手记忆页（M3 后演进·三级同构「记忆」，入口 = 助手详情页·功能配置第三项）：
 * 底部两页签「用户画像（默认，这个角色眼中的你）/ 综合记忆」——按 category 列过滤；
 * 顶栏右侧三钮 [History=沉淀历史弹窗][⟳=沉淀角色记忆][+ = 新建页签栏文件]；
 * body 只放记忆本体——空态一行「暂无记忆」不画气泡；路由 assistantId 钉死归属，标题与全局页统一就叫「记忆」。
 */
@Composable
fun AssistantMemoryScreen(
    assistantId: String,
    viewModel: ScopedMemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
) {
    // #55 收口：单 VM + bind 域——助手页路由 assistantId 钉死
    LaunchedEffect(assistantId) { viewModel.bind(MemoryScope.assistant(assistantId)) }
    val files by viewModel.files.collectAsStateWithLifecycle()
    val shownFiles by viewModel.shownFiles.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val status by viewModel.consolidationStatus.collectAsStateWithLifecycle()
    val runs by viewModel.runs.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbarState = remember { AppSnackbarState() }
    LaunchedEffect(message) {
        message?.let { snackbarState.show(it); viewModel.consumeMessage() }
    }

    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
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

    var showHistoryDialog by rememberSaveable { mutableStateOf(false) }
    if (showHistoryDialog) {
        MemoryHistoryDialog(
            status = status,
            runs = runs,
            onClear = viewModel::clearHistory,
            onDismiss = { showHistoryDialog = false },
        )
    }

    AssistantMemoryContent(
        title = stringResource(R.string.memory_title),
        files = files,
        shownFiles = shownFiles,
        tab = tab,
        onTabSelect = viewModel::onTabSelect,
        onBack = onBack,
        onFileClick = onFileClick,
        onAddFile = { showCreateDialog = true },
        onOrganize = viewModel::organize,
        organizeLabel = stringResource(R.string.assistant_memory_organize),
        onShowHistory = { showHistoryDialog = true },
        onTogglePin = viewModel::setPinned,
        onMove = viewModel::onMove,
        onDragFinished = viewModel::onDragFinished,
        snackbarHost = { AppSnackbarHost(snackbarState) },
    )
}

/**
 * 记忆页内容本体（#55 提升 internal：三级薄壳共用——助手/会话页喂各自 VM 的产物，
 * 标题/文案由薄壳定；组件只认数据 + 回调，同 #54 工具页纪律）。
 *
 * 列表 = **可拖拽排序的常驻池序**（[shownFiles] 已按「常驻在前按 sortOrder / 非常驻在后按名」排好）：
 * 整卡长按即拖拽（同提供商页先例），拖拽结束一次性写回 sortOrder。
 * 行尾 Switch = 常驻注入开关（进 `{{memory_*}}`/`{{profile_*}}` 池）。
 */
@Composable
internal fun AssistantMemoryContent(
    title: String,
    /** 当前域全部文件（VM 原始流；[shownFiles] 是它的页签过滤 + 池序视图）。 */
    files: List<MemoryFile>,
    tab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
    onAddFile: () -> Unit,
    onOrganize: () -> Unit,
    /** 沉淀钮描述（薄壳定域语义：助手「沉淀角色记忆」/ 会话「立即沉淀本会话」）。 */
    organizeLabel: String,
    onShowHistory: () -> Unit = {},
    /** 当前页签的展示列表（池序）；null = 组件自行从 [files] 过滤（Preview/测试便利）。 */
    shownFiles: List<MemoryFile>? = null,
    onTogglePin: ((MemoryFile, Boolean) -> Unit)? = null,
    onMove: ((Int, Int) -> Unit)? = null,
    onDragFinished: (() -> Unit)? = null,
    snackbarHost: @Composable () -> Unit = {},
) {
    SettingsTabsPage(
        title = title,
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.assistant_memory_tab_view),
            stringResource(R.string.assistant_memory_tab_comprehensive),
        ),
        selectedTab = tab,
        onTabSelect = onTabSelect,
        horizontalPadding = true,
        snackbarHost = snackbarHost,
        // 顶栏只留「新建」；历史/手动沉淀挪到底部两圆（2026-10-22，与提供商页同语言）
        topBarActions = {
            IconButton(onClick = onAddFile) {
                Icon(AppIcons.Add, contentDescription = stringResource(R.string.memory_tab_add_file))
            }
        },
        bottomBarLeading = {
            SegmentTabAction(
                icon = AppIcons.History,
                contentDescription = stringResource(R.string.memory_history_title),
                onClick = onShowHistory,
            )
        },
        bottomBarTrailing = {
            SegmentTabAction(
                icon = AppIcons.Refresh,
                contentDescription = organizeLabel,
                onClick = onOrganize,
            )
        },
    ) { animatedTab ->
        val viewTab = animatedTab == 0
        val shown = shownFiles
            ?: files.filter { (it.category == MemoryCategory.PROFILE) == viewTab }
        if (shown.isEmpty()) {
            // 空态居中（对齐 MCP / 知识库等页；2026-10-22 用户令）
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.memory_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        } else if (onMove != null && onTogglePin != null) {
            MemoryReorderableList(
                files = shown,
                onFileClick = onFileClick,
                onTogglePin = onTogglePin,
                onMove = onMove,
                onDragFinished = onDragFinished,
                modifier = Modifier.weight(1f),
            )
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    // 底部避让悬浮页签药丸（骨架规约：宿主滚动容器自持 segmentTabClearance）
                    .padding(top = Dimens.spacingM, bottom = Dimens.segmentTabClearance),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                CardGroup {
                    memoryFileItems(files = shown, onFileClick = onFileClick, onTogglePin = onTogglePin)
                }
            }
        }
    }
}

/**
 * 常驻池可拖拽列表见 [com.mine.minechat.feature.memory.component.MemoryReorderableList]
 * （自本文件拆出，守单文件 300 行硬上限）。
 */

@Preview(showBackground = true)
@Composable
private fun AssistantMemoryScreenPreview() {
    MineChatTheme {
        AssistantMemoryContent(
            title = "记忆",
            files = listOf(
                MemoryFile(
                    category = MemoryCategory.PROFILE,
                    name = "用户",
                    content = "---`nname: 用户`n---`n- 称呼TA为「教授」",
                    updatedAt = System.currentTimeMillis(),
                ),
            ),
            tab = 0,
            onTabSelect = {},
            onBack = {},
            onFileClick = { _, _ -> },
            onAddFile = {},
            onOrganize = {},
            organizeLabel = "沉淀角色记忆",
            onShowHistory = {},
        )
    }
}
