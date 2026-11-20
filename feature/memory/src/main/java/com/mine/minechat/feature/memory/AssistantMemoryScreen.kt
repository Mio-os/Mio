package com.mine.minechat.feature.memory

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.ScopedMemoryHistory
import org.koin.androidx.compose.koinViewModel

// 助手记忆页（入口 = 助手详情页·功能配置）：底部两页签「用户画像 / 综合记忆」，顶栏三钮
// （历史 / 沉淀 / 新建）；路由 assistantId 钉死归属。内容本体见 AssistantMemoryContent。
@Composable
fun AssistantMemoryScreen(
    assistantId: String,
    viewModel: ScopedMemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (MemoryFile) -> Unit,
    // 点沉淀会话行 → 进该 MEMORY 子会话页（app 壳接线 SubagentChatRoute）
    onOpenMemorySession: (String) -> Unit = {},
) {
    LaunchedEffect(assistantId) { viewModel.bind(MemoryScope.assistant(assistantId)) }
    val shownByCategory by viewModel.shownByCategory.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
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
        ScopedMemoryHistory(
            scope = MemoryScope.assistant(assistantId),
            changes = viewModel.changes.collectAsStateWithLifecycle().value,
            status = status,
            sessions = sessions,
            onOpenSession = { id -> showHistoryDialog = false; onOpenMemorySession(id) },
            onDismiss = { showHistoryDialog = false },
        )
    }

    AssistantMemoryContent(
        title = stringResource(R.string.memory_title),
        shown = shownByCategory,
        tab = tab,
        onTabSelect = viewModel::onTabSelect,
        onBack = onBack,
        onFileClick = onFileClick,
        onAddFile = { showCreateDialog = true },
        onOrganize = viewModel::organize,
        organizeLabel = stringResource(R.string.assistant_memory_organize),
        onShowHistory = { showHistoryDialog = true },
        onMove = viewModel::onMove,
        onDragFinished = viewModel::onDragFinished,
        onDeleteFile = viewModel::deleteFile,
    )
}

@Preview(showBackground = true)
@Composable
private fun AssistantMemoryScreenPreview() {
    MineChatTheme {
        AssistantMemoryContent(
            title = "记忆",
            shown = mapOf(
                MemoryCategory.PROFILE to listOf(
                    MemoryFile(
                        category = MemoryCategory.PROFILE,
                        name = "用户",
                        content = "---`nname: 用户`n---`n- 称呼TA为「教授」",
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
            organizeLabel = "沉淀角色记忆",
            onShowHistory = {},
            onMove = { _, _ -> },
            onDragFinished = {},
        )
    }
}
