package com.mine.minechat.feature.memory

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.MemoryHistoryDialog
import org.koin.androidx.compose.koinViewModel

// 设置页·全局记忆：底部两页签「用户画像（默认）/ 综合记忆」；顶栏 + 新建、底部历史与立即沉淀。
// 身体 = 三级共用 AssistantMemoryContent。
@Composable
fun MemoryScreen(
    viewModel: ScopedMemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (MemoryFile) -> Unit,
    // 点沉淀会话行 → 进该 MEMORY 子会话页（app 壳接线 SubagentChatRoute）
    onOpenMemorySession: (String) -> Unit = {},
    page: (@Composable (() -> Unit, @Composable ColumnScope.() -> Unit) -> Unit)? = null,
) {
    LaunchedEffect(Unit) { viewModel.bind(MemoryScope.global()) }
    val shownByCategory by viewModel.shownByCategory.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    var restoredTab by rememberSaveable { mutableIntStateOf(tab) }
    LaunchedEffect(Unit) { viewModel.onTabSelect(restoredTab) }
    val status by viewModel.consolidationStatus.collectAsStateWithLifecycle()
    val sessions by viewModel.memorySessions.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbarState = rememberAppSnackbarState()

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
            sessions = sessions,
            onOpenSession = { id -> showHistoryDialog = false; onOpenMemorySession(id) },
            onDismiss = { showHistoryDialog = false },
        )
    }

    AssistantMemoryContent(
        title = stringResource(R.string.memory_title),
        page = page,
        shown = shownByCategory,
        tab = tab,
        onTabSelect = { selected ->
            restoredTab = selected
            viewModel.onTabSelect(selected)
        },
        onBack = onBack,
        onFileClick = onFileClick,
        onAddFile = { showCreateDialog = true },
        onOrganize = viewModel::organize,
        organizeLabel = stringResource(R.string.memory_consolidation_organize),
        onShowHistory = { showHistoryDialog = true },
        onMove = viewModel::onMove,
        onDragFinished = viewModel::onDragFinished,
        onDeleteFile = viewModel::deleteFile,
    )
}

@Preview(showBackground = true)
@Composable
private fun MemoryScreenPreview() {
    MineChatTheme {
        AssistantMemoryContent(
            title = "记忆",
            shown = mapOf(
                MemoryCategory.PROFILE to listOf(
                    MemoryFile(
                        category = MemoryCategory.PROFILE,
                        name = "饮食",
                        content = "---\nname: 饮食\n---\n- 不吃香菜",
                        updatedAt = System.currentTimeMillis(),
                    ),
                ),
                MemoryCategory.COMPREHENSIVE to emptyList(),
            ),
            tab = 0,
            onTabSelect = {},
            onBack = {},
            onFileClick = { },
            onAddFile = {},
            onOrganize = {},
            organizeLabel = "立即沉淀",
            onShowHistory = {},
            onMove = { _, _ -> },
            onDragFinished = {},
        )
    }
}
