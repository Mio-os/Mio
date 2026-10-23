package com.mine.minechat.feature.worldbook

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.worldbook.R
import com.mine.minechat.feature.worldbook.component.WorldBookEntriesTab
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

/**
 * 世界书详情页：套 [SettingsTabsPage] 骨架（键盘 inset 由骨架统一消费），
 * 单页形态（2026-09-18 页签合并：铲「条目 / 设置」双页签，名称头上移进列表，与预设条目页签同构）。
 * 头部草稿（名称）无保存按钮——
 * 任何离开路径（系统返回 / 顶栏返回 / 进条目编辑 / 新建条目）前统一冲刷落库。
 */
@Composable
fun WorldBookDetailScreen(
    bookId: String,
    viewModel: WorldBookDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onEntryClick: (String, String) -> Unit = { _, _ -> },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    LaunchedEffect(bookId) { viewModel.load(bookId) }

    // 返回 = 先冲刷头部草稿再出栈（dirty 判断在 VM 内，无改动直接过）
    val saveAndBack: () -> Unit = {
        scope.launch {
            viewModel.saveIfDirty()
            onBack()
        }
    }
    // 栈顶门（2026-10-16 手势被吞根治）：本页有 push 子页入口（进条目编辑 / 新建），
    // 转场期间手势被无条件 enabled 的 BackHandler 吞掉会误触发 saveAndBack（pop 刚
    // push 的子页）——以 [LocalNavForeground] 加门，非栈顶时禁用
    BackHandler(enabled = LocalNavForeground.current) { saveAndBack() }

    WorldBookDetailContent(
        uiState = uiState,
        onBack = saveAndBack,
        onNameChange = viewModel::onNameChange,
        onEntryClick = { entryId ->
            scope.launch {
                viewModel.saveIfDirty()
                onEntryClick(bookId, entryId)
            }
        },
        onCreateEntry = {
            scope.launch {
                viewModel.saveIfDirty()
                viewModel.onCreateEntry { entryId -> onEntryClick(bookId, entryId) }
            }
        },
        onToggleEntry = viewModel::onToggleEntry,
        onDeleteEntry = viewModel::onDeleteEntry,
        onMove = viewModel::onMove,
        onDragFinished = viewModel::onDragFinished,
    )
}

@Composable
private fun WorldBookDetailContent(
    uiState: WorldBookDetailUiState,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onEntryClick: (String) -> Unit,
    onCreateEntry: () -> Unit,
    onToggleEntry: (String, Boolean) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDragFinished: () -> Unit,
) {
    SettingsTabsPage(
        title = uiState.name.ifBlank { stringResource(R.string.worldbook_detail_title) },
        onBack = onBack,
    ) { _ ->
        // 单页形态（tabs = null）：无动画，字号恒 0
        WorldBookEntriesTab(
            name = uiState.name,
            entries = uiState.entries,
            onNameChange = onNameChange,
            onEntryClick = onEntryClick,
            onCreateEntry = onCreateEntry,
            onToggleEntry = onToggleEntry,
            onDeleteEntry = onDeleteEntry,
            onMove = onMove,
            onDragFinished = onDragFinished,
            modifier = Modifier.weight(1f),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorldBookDetailScreenPreview() {
    MineChatTheme {
        WorldBookDetailContent(
            uiState = WorldBookDetailUiState(
                bookId = "w1",
                name = "主线设定集",
                entries = listOf(
                    WorldBookEntryListItem("e1", "王城地理", keyCount = 3, constant = false, sortOrder = 0, enabled = true),
                    WorldBookEntryListItem("e2", "", keyCount = 0, constant = true, sortOrder = 1, enabled = false),
                ),
                loaded = true,
            ),
            onBack = {},
            onNameChange = {},
            onEntryClick = {},
            onCreateEntry = {},
            onToggleEntry = { _, _ -> },
            onDeleteEntry = {},
            onMove = { _, _ -> },
            onDragFinished = {},
        )
    }
}
