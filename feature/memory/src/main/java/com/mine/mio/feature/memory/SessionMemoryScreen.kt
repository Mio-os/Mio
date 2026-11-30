package com.mine.mio.feature.memory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.feature.memory.component.CreateFileDialog
import org.koin.androidx.compose.koinViewModel

// 按当前作用域显示记忆文件。
@Composable
fun SessionMemoryScreen(
    sessionId: String,
    viewModel: ScopedMemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (MemoryFile) -> Unit,
) {
    LaunchedEffect(sessionId) {
        if (sessionId.isNotBlank()) viewModel.bind(MemoryScope.session(sessionId))
    }
    val shownByCategory by viewModel.shownByCategory.collectAsStateWithLifecycle()
    val loaded by viewModel.loaded.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val extractionSettings by viewModel.extractionSettings.collectAsStateWithLifecycle()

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

    AssistantMemoryContent(
        title = stringResource(R.string.memory_title_session),
        shown = shownByCategory,
        tab = tab,
        onTabSelect = viewModel::onTabSelect,
        onBack = onBack,
        onFileClick = onFileClick,
        onAddFile = { showCreateDialog = true },
        onMove = viewModel::onMove,
        onDragFinished = viewModel::onDragFinished,
        onDeleteFile = viewModel::deleteFile,
        loaded = loaded,
        extractionSettings = extractionSettings,
        onAutoExtractToggle = viewModel::onAutoExtractToggle,
        onExtractModelSelect = viewModel::onExtractModelSelect,
        onExtractPresetSelect = viewModel::onExtractPresetSelect,
    )
}
