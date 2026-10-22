package com.mine.minechat.feature.tools

import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.tools.local.HANIME_TOOL_ID
import com.mine.minechat.core.tools.local.MOEGIRL_TOOL_ID
import com.mine.minechat.feature.tools.R
import com.mine.minechat.feature.tools.component.AgentToolsSection
import com.mine.minechat.feature.tools.component.ImageModelBindDialog
import com.mine.minechat.feature.tools.component.ImageToolsSection
import com.mine.minechat.feature.tools.component.KnowledgeBindDialog
import com.mine.minechat.feature.tools.component.MemoryToolsSection
import com.mine.minechat.feature.tools.component.WorkEnvBindDialog
import com.mine.minechat.feature.tools.component.WorkEnvToolsSection
import org.koin.androidx.compose.koinViewModel

/**
 * 助手·本地工具开关页（纯开关页，无页签）：勾选把工具组 id 写进 [Assistant.localTools]，
 * 即时 upsert、无保存按钮。聊天配置栏「工具」弹窗与助手详情入口直达本页
 * （MCP 姊妹页见 [AssistantMcpToolsScreen]；旧页签合一页已退役——弹窗本身就是页签）。
 * 知识分区 = RAG 搜索开关 + 绑定知识库行；工作环境分区 = 文件工具开关 + 绑定工作环境行；
 * 生图分区 = 图片生成开关 + 绑定生图模型行（三分区同款：软引用换绑，弹窗单选即生效）。
 */
@Composable
fun AssistantLocalToolsScreen(
    assistantId: String,
    viewModel: AssistantLocalToolsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val knowledgeBases by viewModel.knowledgeBases.collectAsStateWithLifecycle()
    val showBindDialog by viewModel.showBindDialog.collectAsStateWithLifecycle()
    val workEnvs by viewModel.workEnvs.collectAsStateWithLifecycle()
    val showWorkEnvBindDialog by viewModel.showWorkEnvBindDialog.collectAsStateWithLifecycle()
    val imageModels by viewModel.imageModels.collectAsStateWithLifecycle()
    val showImageModelBindDialog by viewModel.showImageModelBindDialog.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    SettingsPage(title = stringResource(R.string.tools_local_title), onBack = onBack) {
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
        // Agent 分区（2026-10-22 合并）：派发子代理 / 任务清单 / 定时唤醒三开关同区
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

/** 搜索分区（无状态纯函数，Preview 用）：萌娘百科在上、Hanime1 在下；助手页与会话页共用（#54 internal）。 */
@Composable
internal fun LocalToolsContent(
    config: SessionConfig?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val c = config ?: return
    CardGroup(title = { Text(stringResource(R.string.tools_local_section_search)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_local_group_moegirl)) },
            supportingContent = { Text(stringResource(R.string.tools_local_group_moegirl_desc)) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(MOEGIRL_TOOL_ID),
                    onCheckedChange = { onToggleTool(MOEGIRL_TOOL_ID, it) },
                )
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.tools_local_group_hanime)) },
            supportingContent = { Text(stringResource(R.string.tools_local_group_hanime_desc)) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(HANIME_TOOL_ID),
                    onCheckedChange = { onToggleTool(HANIME_TOOL_ID, it) },
                )
            },
        )
    }
}

/** 知识分区：RAG 搜索开关 + 绑定知识库行（副标题显示已绑库名 / 未绑定）；助手页与会话页共用（#54 internal）。 */
@Composable
internal fun KnowledgeToolsContent(
    config: SessionConfig?,
    knowledgeBases: List<KnowledgeBase>,
    onToggleTool: (String, Boolean) -> Unit,
    onBindKnowledgeClick: () -> Unit,
) {
    val c = config ?: return
    val boundName = knowledgeBases.find { it.id == c.knowledgeBaseId }?.name
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_knowledge_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_assistant_knowledge_group)) },
            supportingContent = { Text(stringResource(R.string.tools_assistant_knowledge_group_desc)) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(KNOWLEDGE_TOOL_ID),
                    onCheckedChange = { onToggleTool(KNOWLEDGE_TOOL_ID, it) },
                )
            },
        )
        item(
            onClick = onBindKnowledgeClick,
            headlineContent = { Text(stringResource(R.string.tools_assistant_knowledge_bind)) },
            supportingContent = {
                Text(boundName ?: stringResource(R.string.tools_assistant_knowledge_bind_none))
            },
            trailingContent = {
                Icon(
                    imageVector = AppIcons.Chevron_Right,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                )
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantLocalToolsPreview() {
    MineChatTheme {
        val config = SessionConfig(
            localTools = listOf(MOEGIRL_TOOL_ID),
            knowledgeBaseId = "kb1", workenvId = "env1", imageModelId = "img1",
        )
        val kbs = listOf(KnowledgeBase(id = "kb1", name = "世界观设定"))
        LocalToolsContent(config = config, onToggleTool = { _, _ -> })
        KnowledgeToolsContent(
            config = config,
            knowledgeBases = kbs,
            onToggleTool = { _, _ -> },
            onBindKnowledgeClick = {},
        )
        WorkEnvToolsSection(
            config = config,
            workEnvs = listOf(WorkEnv(id = "env1", name = "测试区")),
            onToggleTool = { _, _ -> },
            onBindWorkEnvClick = {},
        )
        ImageToolsSection(
            config = config,
            imageModels = listOf(
                ModelInfo(id = "img1", wireId = "Kwai-Kolors/Kolors", name = "Kolors", providerId = "p1", providerName = "SiliconFlow", type = ModelType.IMAGE),
            ),
            onToggleTool = { _, _ -> },
            onBindImageModelClick = {},
        )
        MemoryToolsSection(config = config, onToggleTool = { _, _ -> })
        AgentToolsSection(config = config, onToggleTool = { _, _ -> })
    }
}
