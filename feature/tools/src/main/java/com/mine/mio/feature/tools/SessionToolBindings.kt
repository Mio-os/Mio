package com.mine.mio.feature.tools

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.BindingSection
import com.mine.mio.core.designsystem.component.BindingSectionCard
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.ConfigurationBinding
import com.mine.mio.core.designsystem.component.HostDirectoryBrowserPanel
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.component.rememberConfigurationModelBinding
import com.mine.mio.core.domain.tool.PermissionEnvironment
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.feature.tools.component.KnowledgeBindDialog
import com.mine.mio.feature.tools.component.WorkEnvBindDialog
import com.mine.mio.feature.tools.component.WorkspaceSourcesDialog

@Composable
fun SessionToolBindings(
    viewModel: SessionLocalToolsViewModel,
    fallbackConfig: SessionConfig?,
    callItems: CardGroupScope.() -> Unit,
    agentItems: CardGroupScope.() -> Unit,
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(viewModel, snackbar) { viewModel.events.collect { snackbar.show(it) } }
    val shown = config ?: fallbackConfig ?: SessionConfig()
    val knowledgeBases by viewModel.knowledgeBases.collectAsStateWithLifecycle()
    val workEnvs by viewModel.workEnvs.collectAsStateWithLifecycle()
    val imageModels by viewModel.imageModels.collectAsStateWithLifecycle()
    val environment by viewModel.workspaceEnvironment.collectAsStateWithLifecycle(PermissionEnvironment())
    val storage = environment.storage.takeIf { environment.workspaceId == shown.workenvId }
    val image = rememberConfigurationModelBinding(ConfigurationBinding.ImageModel, shown.imageModelId,
        imageModels, viewModel::onImageModelSelect)
    val advanced = advancedProfileBinding(shown.advancedImageProfileId, viewModel::onAdvancedImageSelect)
    val video = videoProfileBinding(shown.videoProfileId, viewModel::onVideoSelect)
    BindingSectionCard(BindingSection.Calls) {
        image()
        advanced()
        video()
        callItems()
    }
    BindingSectionCard(BindingSection.Agent) {
        agentItems()
        knowledgeBindingItem(shown, knowledgeBases, viewModel::onBindKnowledgeClick) { viewModel.onKnowledgeBaseSelect("") }
        workspaceBindingItem(
            config = shown,
            workEnvs = workEnvs,
            onClick = viewModel::onBindWorkEnvClick,
            onClear = viewModel::onWorkEnvClear,
        )
        if (shown.workspaceContext) {
            item(
                headlineContent = { Text(stringResource(R.string.tools_workspace_sources)) },
                onClick = viewModel::openWorkspaceSources,
            )
        }
    }
    SessionToolDialogs(viewModel, shown, knowledgeBases, workEnvs)
}

@Composable
private fun SessionToolDialogs(
    viewModel: SessionLocalToolsViewModel,
    shown: SessionConfig,
    knowledgeBases: List<KnowledgeBase>,
    workEnvs: List<WorkEnv>,
) {
    val showBindDialog by viewModel.showBindDialog.collectAsStateWithLifecycle()
    val showWorkEnvDialog by viewModel.showWorkEnvBindDialog.collectAsStateWithLifecycle()
    val workspaceSources by viewModel.workspaceSources.collectAsStateWithLifecycle()

    if (showBindDialog) {
        KnowledgeBindDialog(
            knowledgeBases = knowledgeBases,
            currentId = shown.knowledgeBaseId,
            onSelect = viewModel::onKnowledgeBaseSelect,
            onDismiss = viewModel::onBindDialogDismiss,
        )
    }
    if (showWorkEnvDialog) {
        WorkEnvBindDialog(
            workEnvs = workEnvs,
            currentId = shown.workenvId,
            onSelect = { viewModel.onWorkEnvSelect(it) },
            onDismiss = viewModel::onWorkEnvBindDialogDismiss,
        )
    }
    workspaceSources?.let {
        WorkspaceSourcesDialog(it, viewModel::closeWorkspaceSources)
    }
}

// 主聊天左上角「工作目录」纯文件浏览器：只列目录与文件，不支持切换工作区目录；点击文件交由上层打开（文本进内置编辑器、二进制交外部应用）。
@Composable
fun SessionDirectoryEditor(
    viewModel: SessionLocalToolsViewModel,
    onBack: () -> Unit,
    onOpenFile: (path: String, displayName: String) -> Unit,
) {
    val pickerState by viewModel.directoryPicker.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(viewModel) { viewModel.openWorkDirectory() }
    HostDirectoryBrowserPanel(
        title = stringResource(R.string.tools_workspace_directory),
        loaded = pickerState.loaded,
        loading = pickerState.loading,
        creating = pickerState.creating,
        roots = pickerState.roots,
        listing = pickerState.listing,
        isRemoteHost = pickerState.isRemoteHost,
        errorText = pickerState.error,
        onBrowse = viewModel::onBrowseDirectory,
        onRefresh = viewModel::onRefreshDirectoryPicker,
        onCreateDirectory = viewModel::onCreateDirectory,
        onBack = onBack,
        onFileClick = { entry -> onOpenFile(entry.path, entry.name) },
        footer = null,
    )
}
