package com.mine.minechat.feature.memory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.MemoryHistoryDialog
import org.koin.androidx.compose.koinViewModel

/**
 * 会话记忆页（#55，三级同构「记忆」的会话级薄壳）：复用 [AssistantMemoryContent] 全套内容
 * （两页签/新建/历史/沉淀），数据面 = 本会话桶（VM 吃 ChatSelection）；点文件 → 编辑页
 * `scope="session"`（sessionId 由 [onFileClick] 上抛给壳接线）。标题「记忆 · 本会话」。
 */
@Composable
fun SessionMemoryScreen(
    onBack: () -> Unit = {},
    onFileClick: (sessionId: String, name: String, category: MemoryCategory) -> Unit,
    viewModel: SessionMemoryViewModel = koinViewModel(),
) {
    val sessionId by viewModel.sessionId.collectAsStateWithLifecycle()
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

    val sid = sessionId
    AssistantMemoryContent(
        title = stringResource(R.string.memory_title_session),
        files = files,
        tab = tab,
        onTabSelect = viewModel::onTabSelect,
        onBack = onBack,
        onFileClick = { name, category -> sid?.let { onFileClick(it, name, category) } },
        onAddFile = { showCreateDialog = true },
        onOrganize = viewModel::organize,
        organizeLabel = stringResource(R.string.session_memory_organize),
        onShowHistory = { showHistoryDialog = true },
        snackbarHost = { AppSnackbarHost(snackbarState) },
    )
}
