package com.mine.minechat.feature.tools

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.BindingBubble
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.feature.tools.component.ImageModelBindDialog
import com.mine.minechat.feature.tools.component.KnowledgeBindDialog
import com.mine.minechat.feature.tools.component.WorkEnvBindDialog
import com.mine.minechat.feature.tools.component.WorkspaceDirectoryDialog
import com.mine.minechat.feature.tools.component.WorkspaceSourcesDialog

@Composable
fun SessionToolBindings(
    viewModel: SessionLocalToolsViewModel,
    fallbackConfig: SessionConfig?,
) {
    val config by viewModel.config.collectAsState()
    val shown = config ?: fallbackConfig ?: SessionConfig()
    val knowledgeBases by viewModel.knowledgeBases.collectAsState()
    val workEnvs by viewModel.workEnvs.collectAsState()
    val imageModels by viewModel.imageModels.collectAsState()
    ToolResourceBindingRows(
        config = shown,
        knowledgeBases = knowledgeBases,
        workEnvs = workEnvs,
        imageModels = imageModels,
        onKnowledge = viewModel::onBindKnowledgeClick,
        onWorkspace = viewModel::onBindWorkEnvClick,
        onImageModel = viewModel::onBindImageModelClick,
    )
    if (workEnvs.any { it.id == shown.workenvId }) {
        BindingBubble(
            title = stringResource(R.string.tools_workspace_directory),
            boundName = shown.workspaceCwd,
            noneText = "",
            onClick = viewModel::openWorkDirectory,
        )
        if (shown.workspaceContext) {
            CardGroup {
                item(
                    headlineContent = { Text(stringResource(R.string.tools_workspace_sources)) },
                    onClick = viewModel::openWorkspaceSources,
                )
            }
        }
    }
    SessionToolDialogs(viewModel, shown, knowledgeBases, workEnvs, imageModels)
}

@Composable
private fun SessionToolDialogs(
    viewModel: SessionLocalToolsViewModel,
    shown: SessionConfig,
    knowledgeBases: List<KnowledgeBase>,
    workEnvs: List<WorkEnv>,
    imageModels: List<ModelInfo>,
) {
    val showBindDialog by viewModel.showBindDialog.collectAsState()
    val showWorkEnvBindDialog by viewModel.showWorkEnvBindDialog.collectAsState()
    val workspaceChanging by viewModel.workspaceChanging.collectAsState()
    val showWorkDirectoryDialog by viewModel.showWorkDirectoryDialog.collectAsState()
    val directoryRejected by viewModel.workDirectoryRejected.collectAsState()
    val workspaceError by viewModel.workspaceError.collectAsState()
    val workspaceSources by viewModel.workspaceSources.collectAsState()
    val showImageModelBindDialog by viewModel.showImageModelBindDialog.collectAsState()

    if (showBindDialog) {
        KnowledgeBindDialog(
            knowledgeBases = knowledgeBases,
            currentId = shown.knowledgeBaseId,
            onSelect = viewModel::onKnowledgeBaseSelect,
            onDismiss = viewModel::onBindDialogDismiss,
        )
    }
    if (showWorkEnvBindDialog) {
        WorkEnvBindDialog(
            workEnvs = workEnvs,
            currentId = shown.workenvId,
            onSelect = { viewModel.onWorkEnvSelect(it, shown.workspaceContext || it != shown.workenvId) },
            onDismiss = viewModel::onWorkEnvBindDialogDismiss,
            workspaceContext = shown.workspaceContext,
            onContextSelect = viewModel::onWorkEnvSelect,
            changing = workspaceChanging,
            error = workspaceError,
        )
    }
    if (showWorkDirectoryDialog) {
        WorkspaceDirectoryDialog(
            initialDirectory = shown.workspaceCwd,
            changing = workspaceChanging,
            rejected = directoryRejected,
            onSelect = viewModel::changeWorkDirectory,
            onDismiss = viewModel::closeWorkDirectory,
        )
    }
    if (showImageModelBindDialog) {
        ImageModelBindDialog(
            imageModels = imageModels,
            currentId = shown.imageModelId,
            onSelect = viewModel::onImageModelSelect,
            onDismiss = viewModel::onImageModelBindDialogDismiss,
        )
    }
    workspaceSources?.let {
        WorkspaceSourcesDialog(it, viewModel::closeWorkspaceSources)
    }
}
