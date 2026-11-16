package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.feature.tools.component.ImageModelBindDialog
import com.mine.minechat.feature.tools.component.KnowledgeBindDialog
import com.mine.minechat.feature.tools.component.WorkEnvBindDialog
import com.mine.minechat.feature.tools.component.WorkspaceDirectoryDialog
import com.mine.minechat.feature.tools.component.WorkspaceSourcesDialog
import org.koin.androidx.compose.koinViewModel

// 会话级工具内容的无页壳版：供聊天配置弹窗经 app 薄壳以 slot 注入（禁止 feature 互依赖）。
// 与整页入口共用同一份内容件与同一个 ViewModel，只差没有 SettingsPage 页壳。

// 会话·本地工具。fallbackConfig = 宿主已知的生效快照，VM 流首帧未到时兜底渲染。
@Composable
fun SessionLocalToolsBody(
    viewModel: SessionLocalToolsViewModel = koinViewModel(),
    fallbackConfig: SessionConfig? = null,
) {
    // 弹窗是独立窗口：直接 collectAsState，采到即用
    val config by viewModel.config.collectAsState()
    val knowledgeBases by viewModel.knowledgeBases.collectAsState()
    val workEnvs by viewModel.workEnvs.collectAsState()
    val imageModels by viewModel.imageModels.collectAsState()

    // 展示面：VM 流出值优先；未回时宿主快照兜底、快照也缺（进程恢复）时全默认同构占位——
    // 分区结构首帧恒在，数据到场只做等高换装，禁空→满裸弹
    val shown = config ?: fallbackConfig ?: SessionConfig()
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        ToolToggleSections(
            config = shown,
            onToggleTool = viewModel::onToggleTool,
            knowledgeBases = knowledgeBases,
            workEnvs = workEnvs,
            imageModels = imageModels,
            onBindKnowledgeClick = viewModel::onBindKnowledgeClick,
            onBindWorkEnvClick = viewModel::onBindWorkEnvClick,
            onBindImageModelClick = viewModel::onBindImageModelClick,
            onWorkDirectoryClick = viewModel::openWorkDirectory,
            onProjectSourcesClick = viewModel::openWorkspaceSources,
        )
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
