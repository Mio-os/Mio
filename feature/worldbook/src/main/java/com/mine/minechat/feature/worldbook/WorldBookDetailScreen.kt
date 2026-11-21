package com.mine.minechat.feature.worldbook

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.feature.worldbook.R
import com.mine.minechat.feature.worldbook.component.WorldBookEntriesTab
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

// 世界书详情页：套 SettingsTabsPage 骨架；名称草稿无保存按钮，离开路径前统一冲刷落库。
// fallback = 列表页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管；
// onEntryClick 带整条目（条目编辑页首帧兜底快照）。
@Composable
fun WorldBookDetailScreen(
    bookId: String,
    fallback: WorldBook? = null,
    viewModel: WorldBookDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onEntryClick: (WorldBookEntry) -> Unit = {},
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    LaunchedEffect(bookId) { viewModel.load(bookId) }

    // 返回 = 先冲刷头部草稿再出栈
    val saveAndBack: () -> Unit = {
        scope.launch {
            viewModel.saveIfDirty()
            onBack()
        }
    }
    // 栈顶门：非栈顶时禁用 BackHandler，避免转场期间手势误触发 saveAndBack
    BackHandler(enabled = LocalNavForeground.current) { saveAndBack() }

    WorldBookDetailContent(
        uiState = uiState,
        onBack = saveAndBack,
        onNameChange = viewModel::onNameChange,
        onEntryClick = { entryId ->
            scope.launch {
                viewModel.saveIfDirty()
                viewModel.entryOf(entryId)?.let(onEntryClick)
            }
        },
        onCreateEntry = {
            scope.launch {
                viewModel.saveIfDirty()
                viewModel.onCreateEntry { entryId -> viewModel.entryOf(entryId)?.let(onEntryClick) }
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
        // 单页形态：无动画，字号恒 0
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
