package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.tools.component.AgentToolsSection
import com.mine.minechat.feature.tools.component.ImageModelBindDialog
import com.mine.minechat.feature.tools.component.ImageToolsSection
import com.mine.minechat.feature.tools.component.KnowledgeBindDialog
import com.mine.minechat.feature.tools.component.MemoryToolsSection
import com.mine.minechat.feature.tools.component.WorkEnvBindDialog
import com.mine.minechat.feature.tools.component.WorkEnvToolsSection
import org.koin.androidx.compose.koinViewModel

// 会话级工具内容的无页壳版：供聊天配置弹窗经 app 薄壳以 slot 注入（禁止 feature 互依赖）。
// 与整页入口共用同一份内容件与同一个 ViewModel，只差没有 SettingsPage 页壳。

// 会话·本地工具（六分区）。fallbackConfig = 宿主已知的生效快照，VM 流首帧未到时兜底渲染。
@Composable
fun SessionLocalToolsBody(
    viewModel: SessionLocalToolsViewModel = koinViewModel(),
    fallbackConfig: SessionConfig? = null,
) {
    // 弹窗是独立窗口：直接 collectAsState，采到即用
    val config by viewModel.config.collectAsState()
    val knowledgeBases by viewModel.knowledgeBases.collectAsState()
    val showBindDialog by viewModel.showBindDialog.collectAsState()
    val workEnvs by viewModel.workEnvs.collectAsState()
    val showWorkEnvBindDialog by viewModel.showWorkEnvBindDialog.collectAsState()
    val imageModels by viewModel.imageModels.collectAsState()
    val showImageModelBindDialog by viewModel.showImageModelBindDialog.collectAsState()
    // 空数据可诊断（弹窗内 VM 若被反复重建，这里会反复打同一句且 vm 身份不同）
    LaunchedEffect(config) {
        if (config == null) MineLog.w("ToolsSheet", "local config=null ⇒ 分区全空；vm=${System.identityHashCode(viewModel)}")
    }

    // 展示面：VM 流出值优先；弹窗是独立窗口、首帧可能还没到 ⇒ 用宿主给的生效快照兜底渲染
    val shown = config ?: fallbackConfig
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        LocalToolsContent(config = shown, onToggleTool = viewModel::onToggleTool)
        KnowledgeToolsContent(
            config = shown,
            knowledgeBases = knowledgeBases,
            onToggleTool = viewModel::onToggleTool,
            onBindKnowledgeClick = viewModel::onBindKnowledgeClick,
        )
        WorkEnvToolsSection(
            config = shown,
            workEnvs = workEnvs,
            onToggleTool = viewModel::onToggleTool,
            onBindWorkEnvClick = viewModel::onBindWorkEnvClick,
        )
        ImageToolsSection(
            config = shown,
            imageModels = imageModels,
            onToggleTool = viewModel::onToggleTool,
            onBindImageModelClick = viewModel::onBindImageModelClick,
        )
        MemoryToolsSection(config = shown, onToggleTool = viewModel::onToggleTool)
        AgentToolsSection(config = shown, onToggleTool = viewModel::onToggleTool)
    }

    shown?.let { current ->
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
