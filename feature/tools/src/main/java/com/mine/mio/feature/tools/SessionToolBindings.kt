package com.mine.mio.feature.tools

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.BindingSection
import com.mine.mio.core.designsystem.component.BindingSectionCard
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.domain.tool.PermissionEnvironment
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.feature.tools.component.ImageModelBindDialog
import com.mine.mio.feature.tools.component.KnowledgeBindDialog
import com.mine.mio.feature.tools.component.WorkEnvBindDialog
import com.mine.mio.feature.tools.component.WorkspaceDirectorySheet
import com.mine.mio.feature.tools.component.WorkspaceSourcesDialog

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

@Composable
fun SessionDirectoryEditor(viewModel: SessionLocalToolsViewModel, dismiss: () -> Unit) {
    val pickerState by viewModel.directoryPicker.collectAsStateWithLifecycle()
    val changing by viewModel.workspaceChanging.collectAsStateWithLifecycle()
    val rejected by viewModel.workDirectoryRejected.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(viewModel) { viewModel.openWorkDirectory() }
    WorkspaceDirectorySheet(
        state = pickerState,
        changing = changing,
        rejected = rejected,
        onBrowse = viewModel::onBrowseDirectory,
        onUp = viewModel::onBrowseParent,
        onRefresh = viewModel::onRefreshDirectoryPicker,
        onCreateDirectory = viewModel::onCreateDirectory,
        onSelect = { viewModel.changeWorkDirectory(it, dismiss) },
        onResetDefault = { viewModel.changeWorkDirectory("", dismiss) },
        onDismiss = dismiss,
    )
}
