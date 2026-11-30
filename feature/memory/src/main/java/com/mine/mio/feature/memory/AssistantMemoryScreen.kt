package com.mine.mio.feature.memory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.feature.memory.component.CreateFileDialog
import org.koin.androidx.compose.koinViewModel

// 按当前作用域显示记忆文件。
@Composable
fun AssistantMemoryScreen(
    assistantId: String,
    viewModel: ScopedMemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (MemoryFile) -> Unit,
) {
    LaunchedEffect(assistantId) { viewModel.bind(MemoryScope.assistant(assistantId)) }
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
        title = stringResource(R.string.memory_title),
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

@Preview(showBackground = true)
@Composable
private fun AssistantMemoryScreenPreview() {
    MioTheme {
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
            onMove = { _, _ -> },
            onDragFinished = {},
        )
    }
}
