package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.theme.Dimens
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

/** 会话·本地工具（六分区：通用/知识库/工作环境/图片/记忆/子代理），写口分流见 [SessionLocalToolsViewModel]。 */
@Composable
fun SessionLocalToolsBody(
    viewModel: SessionLocalToolsViewModel = koinViewModel(),
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val knowledgeBases by viewModel.knowledgeBases.collectAsStateWithLifecycle()
    val showBindDialog by viewModel.showBindDialog.collectAsStateWithLifecycle()
    val workEnvs by viewModel.workEnvs.collectAsStateWithLifecycle()
    val showWorkEnvBindDialog by viewModel.showWorkEnvBindDialog.collectAsStateWithLifecycle()
    val imageModels by viewModel.imageModels.collectAsStateWithLifecycle()
    val showImageModelBindDialog by viewModel.showImageModelBindDialog.collectAsStateWithLifecycle()

    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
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

/** 会话·MCP 工具（server 级勾选，写本会话快照 `enabledMcpTools`）。 */
@Composable
fun SessionMcpToolsBody(
    viewModel: SessionMcpToolsViewModel = koinViewModel(),
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val servers by viewModel.servers.collectAsStateWithLifecycle()
    val connectionStates by viewModel.connectionStates.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refresh() }

    Column(modifier = Modifier) {
        McpToolsContent(
            config = config,
            servers = servers,
            connectionStates = connectionStates,
            toolCounts = viewModel.toolCounts(),
            onToggleServer = viewModel::onToggleServer,
            // 弹窗内没有整页视口：空态按内容高，不让 fillMaxSize 把弹窗撑满
            emptyModifier = Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXl),
        )
    }
}
