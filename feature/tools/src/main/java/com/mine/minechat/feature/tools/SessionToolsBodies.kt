package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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

/**
 * 会话级工具内容的**无页壳版**（2026-10-26 用户令）：配置弹窗内「工具」块直接左滑进工具页，
 * 页内底部两页签（本地工具 / MCP）。
 *
 * 为什么住这里：弹窗在 `feature:chat`，工具内容在 `feature:tools`，架构**禁止 feature 互依赖**
 * ⇒ 由 app 薄壳把本件作为 slot 注入弹窗（与 `entryProvider` 同类的装配职责）。
 *
 * 与 [SessionLocalToolsScreen] / [SessionMcpToolsScreen] 共用同一份内容件与同一个 ViewModel，
 * 差别只有「没有 SettingsPage 页壳」（顶栏与滚动由宿主给）：整页入口与弹窗内页签渲染完全一致。
 */

/** 会话·本地工具（六分区：通用/知识库/工作环境/图片/记忆/子代理），写口分流见 [SessionLocalToolsViewModel]。
 *  [fallbackConfig]：宿主（配置弹窗）已知的生效快照——弹窗是独立窗口，VM 流首帧可能还没到，
 *  此时用宿主这份兜底渲染，避免「页面看着一个工具都没有」；一旦 VM 流出值就以它为准。 */
@Composable
fun SessionLocalToolsBody(
    viewModel: SessionLocalToolsViewModel = koinViewModel(),
    fallbackConfig: SessionConfig? = null,
) {
    // 弹窗是独立窗口：不吃 lifecycle 门槛（collectAsStateWithLifecycle 在窗口态可能不启动采集），
    // 直接 collectAsState —— 弹窗生命周期短，采到即用。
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

/** 会话·MCP 工具（server 级勾选，写本会话快照 `enabledMcpTools`）；[fallbackConfig] 同 [SessionLocalToolsBody]。 */
@Composable
fun SessionMcpToolsBody(
    viewModel: SessionMcpToolsViewModel = koinViewModel(),
    fallbackConfig: SessionConfig? = null,
) {
    val config by viewModel.config.collectAsState()
    val servers by viewModel.servers.collectAsState()
    val connectionStates by viewModel.connectionStates.collectAsState()
    LaunchedEffect(Unit) { viewModel.refresh() }
    LaunchedEffect(config, servers.size) {
        if (config == null) MineLog.w("ToolsSheet", "mcp config=null ⇒ 勾选页空；vm=${System.identityHashCode(viewModel)}")
    }

    Column(modifier = Modifier) {
        McpToolsContent(
            config = config ?: fallbackConfig,
            servers = servers,
            connectionStates = connectionStates,
            toolCounts = viewModel.toolCounts(),
            onToggleServer = viewModel::onToggleServer,
            // 弹窗内没有整页视口：空态按内容高，不让 fillMaxSize 把弹窗撑满
            emptyModifier = Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXl),
        )
    }
}
