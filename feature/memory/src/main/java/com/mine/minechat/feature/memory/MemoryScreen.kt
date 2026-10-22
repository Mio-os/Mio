package com.mine.minechat.feature.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SegmentTabAction
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.MemoryHistoryDialog
import com.mine.minechat.feature.memory.component.memoryFileItems
import org.koin.androidx.compose.koinViewModel

/**
 * 设置页·全局记忆（三级同构「记忆」）：底部两页签「用户画像（默认）/ 综合记忆」；
 * 顶栏右侧三钮 [History=沉淀历史弹窗（这条路的历史 + 状态，可清空）][⟳=立即沉淀][+ = 新建页签前缀文件]；
 * body 只放记忆本体——空态一行「暂无记忆」不画气泡。导出入口已撤（VM zip 逻辑保留待用）。
 */
@Composable
fun MemoryScreen(
    viewModel: MemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
) {
    val files by viewModel.files.collectAsStateWithLifecycle()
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
                if (tab == 1) R.string.memory_create_file_label_world
                else R.string.memory_create_file_label_profile,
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

    MemoryScreenContent(
        files = files,
        tab = tab,
        onTabSelect = viewModel::onTabSelect,
        onBack = onBack,
        onFileClick = onFileClick,
        onAddFile = { showCreateDialog = true },
        onOrganize = viewModel::organize,
        onShowHistory = { showHistoryDialog = true },
        snackbarHost = { AppSnackbarHost(snackbarState) },
    )
}

@Composable
private fun MemoryScreenContent(
    files: List<MemoryFile>,
    tab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
    onAddFile: () -> Unit,
    onOrganize: () -> Unit,
    onShowHistory: () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
) {
    SettingsTabsPage(
        title = stringResource(R.string.memory_title),
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.memory_tab_profile),
            stringResource(R.string.memory_tab_world),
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
                contentDescription = stringResource(R.string.memory_consolidation_organize),
                onClick = onOrganize,
            )
        },
    ) {
        // 3 级 × 2 栏：tab0 用户画像（PROFILE）；tab1 综合记忆（COMPREHENSIVE）——按 category 列过滤
        val profileTab = tab == 0
        val shown = files.filter { (it.category == MemoryCategory.PROFILE) == profileTab }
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
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(top = Dimens.spacingM),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                CardGroup {
                    memoryFileItems(files = shown, onFileClick = onFileClick)
                }
            }
        }
    }
}

/** 弹窗件 = component/（CreateFileDialog 新建 + MemoryHistoryDialog 历史，守 Screen 200 软门拆出）。 */

@Preview(showBackground = true)
@Composable
private fun MemoryScreenPreview() {
    MineChatTheme {
        MemoryScreenContent(
            files = listOf(
                MemoryFile(
                    category = MemoryCategory.PROFILE,
                    name = "饮食",
                    content = "---\nname: 饮食\n---\n- 不吃香菜",
                    updatedAt = System.currentTimeMillis(),
                ),
            ),
            tab = 0,
            onTabSelect = {},
            onBack = {},
            onFileClick = { _, _ -> },
            onAddFile = {},
            onOrganize = {},
            onShowHistory = {},
        )
    }
}
