package com.mine.minechat.feature.tools

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.BindingSection
import com.mine.minechat.core.designsystem.component.BindingSectionCard
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.bindingItem
import com.mine.minechat.core.domain.tool.PermissionEnvironment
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
    callItems: CardGroupScope.() -> Unit,
    agentItems: CardGroupScope.() -> Unit,
) {
    val config by viewModel.config.collectAsState()
    val shown = config ?: fallbackConfig ?: SessionConfig()
    val knowledgeBases by viewModel.knowledgeBases.collectAsState()
    val workEnvs by viewModel.workEnvs.collectAsState()
    val imageModels by viewModel.imageModels.collectAsState()
    val environment by viewModel.workspaceEnvironment.collectAsStateWithLifecycle(PermissionEnvironment())
    val storage = environment.storage.takeIf { environment.workspaceId == shown.workenvId }
    val advanced = advancedProfileBinding(shown.advancedImageProfileId, viewModel::onAdvancedImageSelect)
    val video = videoProfileBinding(shown.videoProfileId, viewModel::onVideoSelect)
    BindingSectionCard(BindingSection.Calls) {
        imageBindingItem(shown, imageModels, viewModel::onBindImageModelClick) { viewModel.onImageModelSelect("") }
        advanced()
        video()
        callItems()
    }
    BindingSectionCard(BindingSection.Agent) {
        agentItems()
        knowledgeBindingItem(shown, knowledgeBases, viewModel::onBindKnowledgeClick) { viewModel.onKnowledgeBaseSelect("") }
        workspaceBindingItem(shown, workEnvs, viewModel::onBindWorkEnvClick, viewModel::onWorkEnvClear) {
            sessionWorkspaceBindingDescription(storage)
        }
        if (workEnvs.any { it.id == shown.workenvId }) {
            bindingItem(
                title = { stringResource(R.string.tools_workspace_directory) },
                boundName = shown.workspaceCwd,
                noneText = { "" },
                onClick = viewModel::openWorkDirectory,
            )
            if (shown.workspaceContext) {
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
