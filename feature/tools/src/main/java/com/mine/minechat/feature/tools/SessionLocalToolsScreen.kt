package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.feature.tools.component.AgentToolsSection
import com.mine.minechat.feature.tools.component.ImageModelBindDialog
import com.mine.minechat.feature.tools.component.ImageToolsSection
import com.mine.minechat.feature.tools.component.KnowledgeBindDialog
import com.mine.minechat.feature.tools.component.MemoryToolsSection
import com.mine.minechat.feature.tools.component.WorkEnvBindDialog
import com.mine.minechat.feature.tools.component.WorkEnvToolsSection
import org.koin.androidx.compose.koinViewModel

/**
 * 会话·本地工具页（#54 D2）：聊天配置面板「工具 → 本地工具」的**会话版**——分区/开关/换绑全套
 * 复用助手版组件（数据面 = 本会话 config 快照，参数化见各分区 KDoc），写口分流
 * （已建会话 = 快照上改；新聊天态 = 直写助手出厂值）。语义与助手版的分界：本页改**只影响本会话**。
 */
@Composable
fun SessionLocalToolsScreen(
    onBack: () -> Unit = {},
    viewModel: SessionLocalToolsViewModel = koinViewModel(),
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val knowledgeBases by viewModel.knowledgeBases.collectAsStateWithLifecycle()
    val showBindDialog by viewModel.showBindDialog.collectAsStateWithLifecycle()
    val workEnvs by viewModel.workEnvs.collectAsStateWithLifecycle()
    val showWorkEnvBindDialog by viewModel.showWorkEnvBindDialog.collectAsStateWithLifecycle()
    val imageModels by viewModel.imageModels.collectAsStateWithLifecycle()
    val showImageModelBindDialog by viewModel.showImageModelBindDialog.collectAsStateWithLifecycle()

    SettingsPage(title = stringResource(R.string.tools_local_title_session), onBack = onBack) {
        LocalToolsContent(config = config, onToggleTool = viewModel::onToggleTool)
        KnowledgeToolsContent(
            config = config,
            knowledgeBases = knowledgeBases,
            onToggleTool = viewModel::onToggleTool,
            onBindKnowledgeClick = viewModel::onBindKnowledgeClick,
        )
        WorkEnvToolsSection(
            config = config,
            workEnvs = workEnvs,
            onToggleTool = viewModel::onToggleTool,
            onBindWorkEnvClick = viewModel::onBindWorkEnvClick,
        )
        ImageToolsSection(
            config = config,
            imageModels = imageModels,
            onToggleTool = viewModel::onToggleTool,
            onBindImageModelClick = viewModel::onBindImageModelClick,
        )
        MemoryToolsSection(config = config, onToggleTool = viewModel::onToggleTool)
        AgentToolsSection(config = config, onToggleTool = viewModel::onToggleTool)
    }

    config?.let { current ->
        if (showBindDialog) {
            KnowledgeBindDialog(
                knowledgeBases = knowledgeBases,
                currentId = current.knowledgeBaseId,
                onSelect = viewModel::onKnowledgeBaseSelect,
                onDismiss = viewModel::onBindDialogDismiss,
            )
        }
        if (showWorkEnvBindDialog) {
            WorkEnvBindDialog(
                workEnvs = workEnvs,
                currentId = current.workenvId,
                onSelect = viewModel::onWorkEnvSelect,
                onDismiss = viewModel::onWorkEnvBindDialogDismiss,
            )
        }
        if (showImageModelBindDialog) {
            ImageModelBindDialog(
                imageModels = imageModels,
                currentId = current.imageModelId,
                onSelect = viewModel::onImageModelSelect,
                onDismiss = viewModel::onImageModelBindDialogDismiss,
            )
        }
    }
}
