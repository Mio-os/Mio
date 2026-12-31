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
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.feature.memory.component.CreateFileDialog
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

// 按工作区作用域显示记忆文件。
@Composable
fun WorkspaceMemoryScreen(
    workspaceId: String,
    viewModel: ScopedMemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (MemoryFile) -> Unit,
) {
    val workspaceRepo: WorkspaceRepository = koinInject<com.mine.mio.core.domain.api.MioApi>().assets.workspaces
    val workspaces by workspaceRepo.workspaces.collectAsStateWithLifecycle(emptyList())
    val workspaceName = workspaces.firstOrNull { it.id == workspaceId }?.name?.takeIf { it.isNotBlank() }
    val pageTitle = workspaceName?.let { stringResource(R.string.memory_title_workspace_named, it) }
        ?: stringResource(R.string.memory_title_workspace)

    LaunchedEffect(workspaceId) { viewModel.bind(MemoryScope.workspace(workspaceId)) }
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
        title = pageTitle,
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
private fun WorkspaceMemoryScreenPreview() {
    MioTheme {
        AssistantMemoryContent(
            title = "记忆",
            shown = mapOf(
                MemoryCategory.PROFILE to listOf(
                    MemoryFile(
                        category = MemoryCategory.PROFILE,
                        name = "项目约定",
                        content = "---\nname: 项目约定\n---\n- 统一使用 Kotlin",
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
