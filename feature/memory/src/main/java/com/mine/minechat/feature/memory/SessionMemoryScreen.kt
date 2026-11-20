package com.mine.minechat.feature.memory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.ScopedMemoryHistory
import org.koin.androidx.compose.koinViewModel

// 会话记忆页（入口 = 聊天配置盒「记忆」）：与全局/助手共用 AssistantMemoryContent 身体，
// 只换 scope 绑定与文案；路由 sessionId 钉死归属（点文件 → MemoryFileEditRoute scope=session）。
@Composable
fun SessionMemoryScreen(
    sessionId: String,
    viewModel: ScopedMemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (MemoryFile) -> Unit,
    // 点沉淀会话行 → 进该 MEMORY 子会话页（app 壳接线 SubagentChatRoute）
    onOpenMemorySession: (String) -> Unit = {},
) {
    LaunchedEffect(sessionId) {
        if (sessionId.isNotBlank()) viewModel.bind(MemoryScope.session(sessionId))
    }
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
            scope = MemoryScope.session(sessionId),
            changes = viewModel.changes.collectAsStateWithLifecycle().value,
            status = status,
            sessions = sessions,
            onOpenSession = { id -> showHistoryDialog = false; onOpenMemorySession(id) },
            onDismiss = { showHistoryDialog = false },
        )
    }

    AssistantMemoryContent(
        title = stringResource(R.string.memory_title_session),
        shown = shownByCategory,
        tab = tab,
        onTabSelect = viewModel::onTabSelect,
        onBack = onBack,
        onFileClick = onFileClick,
        onAddFile = { showCreateDialog = true },
        onOrganize = viewModel::organize,
        organizeLabel = stringResource(R.string.session_memory_organize),
        onShowHistory = { showHistoryDialog = true },
        onMove = viewModel::onMove,
        onDragFinished = viewModel::onDragFinished,
        onDeleteFile = viewModel::deleteFile,
    )
}
