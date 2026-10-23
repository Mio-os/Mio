package com.mine.minechat.feature.memory

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.MemoryHistoryDialog
import org.koin.androidx.compose.koinViewModel

/**
 * 设置页·全局记忆（三级同构「记忆」）：底部两页签「用户画像（默认）/ 综合记忆」；
 * 顶栏 +「新建」/ 底部两圆 [History=沉淀历史][⟳=立即沉淀]。
 * **身体 = 三级共用 [AssistantMemoryContent]**（#55 收口：导出整体撤除〔用户 2026-10-23 令〕，
 * 全局页归一无差异面）；body 只放记忆本体——空态一行「暂无记忆」不画气泡。
 */
@Composable
fun MemoryScreen(
    viewModel: ScopedMemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
) {
    // #55 收口：单 VM + bind 域——全局页恒 global()
    LaunchedEffect(Unit) { viewModel.bind(MemoryScope.global()) }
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
        title = stringResource(R.string.memory_title),
        files = files,
        shownFiles = shownFiles,
        tab = tab,
        onTabSelect = viewModel::onTabSelect,
        onBack = onBack,
        onFileClick = onFileClick,
        onAddFile = { showCreateDialog = true },
        onOrganize = viewModel::organize,
        organizeLabel = stringResource(R.string.memory_consolidation_organize),
        onShowHistory = { showHistoryDialog = true },
        onTogglePin = viewModel::setPinned,
        onMove = viewModel::onMove,
        onDragFinished = viewModel::onDragFinished,
        snackbarHost = { AppSnackbarHost(snackbarState) },
    )
}

/**
 * 全局页身体 = 共用内容本体 [AssistantMemoryContent]（#55 收口：导出撤后无差异面，三级薄壳共用一套；
 * 页签文案值与原 memory_tab_* 同为「用户画像/综合记忆」，显示零变化）。薄壳转发见上。
 */
@Composable
private fun MemoryScreenContent(
    title: String,
    files: List<MemoryFile>,
    tab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
    onAddFile: () -> Unit,
    onOrganize: () -> Unit,
    organizeLabel: String,
    onShowHistory: () -> Unit = {},
    shownFiles: List<MemoryFile>? = null,
    onTogglePin: ((MemoryFile, Boolean) -> Unit)? = null,
    onMove: ((Int, Int) -> Unit)? = null,
    onDragFinished: (() -> Unit)? = null,
    snackbarHost: @Composable () -> Unit = {},
) = AssistantMemoryContent(
    title = title,
    files = files,
    tab = tab,
    onTabSelect = onTabSelect,
    onBack = onBack,
    onFileClick = onFileClick,
    onAddFile = onAddFile,
    onOrganize = onOrganize,
    organizeLabel = organizeLabel,
    onShowHistory = onShowHistory,
    shownFiles = shownFiles,
    onTogglePin = onTogglePin,
    onMove = onMove,
    onDragFinished = onDragFinished,
    snackbarHost = snackbarHost,
)

/** 弹窗件 = component/（CreateFileDialog 新建 + MemoryHistoryDialog 历史，守 Screen 200 软门拆出）。 */

@Preview(showBackground = true)
@Composable
private fun MemoryScreenPreview() {
    MineChatTheme {
        AssistantMemoryContent(
            title = "记忆",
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
            organizeLabel = "立即沉淀",
            onShowHistory = {},
        )
    }
}
