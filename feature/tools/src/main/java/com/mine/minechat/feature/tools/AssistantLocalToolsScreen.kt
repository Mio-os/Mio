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
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.domain.tool.TODO_TOOL_ID
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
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
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    val knowledgeBases by viewModel.knowledgeBases.collectAsStateWithLifecycle()
    val showBindDialog by viewModel.showBindDialog.collectAsStateWithLifecycle()
    val workEnvs by viewModel.workEnvs.collectAsStateWithLifecycle()
    val showWorkEnvBindDialog by viewModel.showWorkEnvBindDialog.collectAsStateWithLifecycle()
    val imageModels by viewModel.imageModels.collectAsStateWithLifecycle()
    val showImageModelBindDialog by viewModel.showImageModelBindDialog.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    SettingsPage(title = stringResource(R.string.tools_local_title), onBack = onBack) {
        LocalToolsContent(assistant = assistant, onToggleTool = viewModel::onToggleTool)
        KnowledgeToolsContent(
            assistant = assistant,
            knowledgeBases = knowledgeBases,
            onToggleTool = viewModel::onToggleTool,
            onBindKnowledgeClick = viewModel::onBindKnowledgeClick,
        )
        WorkEnvToolsSection(
            assistant = assistant,
            workEnvs = workEnvs,
            onToggleTool = viewModel::onToggleTool,
            onBindWorkEnvClick = viewModel::onBindWorkEnvClick,
        )
        ImageToolsSection(
            assistant = assistant,
            imageModels = imageModels,
            onToggleTool = viewModel::onToggleTool,
            onBindImageModelClick = viewModel::onBindImageModelClick,
        )
        MemoryToolsSection(assistant = assistant, onToggleTool = viewModel::onToggleTool)
        AgentToolsSection(assistant = assistant, onToggleTool = viewModel::onToggleTool)
        TodoToolsContent(assistant = assistant, onToggleTool = viewModel::onToggleTool)
        ScheduleToolsContent(assistant = assistant, onToggleTool = viewModel::onToggleTool)
    }

    assistant?.let { current ->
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

/** 搜索分区（无状态纯函数，Preview 用）：分区头「搜索」（2026-09-18 用户拍板补齐，与知识分区同款）；萌娘百科在上、Hanime1 在下（与列表页装配顺序一致）。 */
@Composable
private fun LocalToolsContent(
    assistant: Assistant?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val a = assistant ?: return
    CardGroup(title = { Text(stringResource(R.string.tools_local_section_search)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_local_group_moegirl)) },
            supportingContent = { Text(stringResource(R.string.tools_local_group_moegirl_desc)) },
            trailingContent = {
                Switch(
                    checked = a.localTools.contains(MOEGIRL_TOOL_ID),
                    onCheckedChange = { onToggleTool(MOEGIRL_TOOL_ID, it) },
                )
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.tools_local_group_hanime)) },
            supportingContent = { Text(stringResource(R.string.tools_local_group_hanime_desc)) },
            trailingContent = {
                Switch(
                    checked = a.localTools.contains(HANIME_TOOL_ID),
                    onCheckedChange = { onToggleTool(HANIME_TOOL_ID, it) },
                )
            },
        )
    }
}

/** 知识分区：RAG 搜索开关 + 绑定知识库行（副标题显示已绑库名 / 未绑定）。 */
@Composable
private fun KnowledgeToolsContent(
    assistant: Assistant?,
    knowledgeBases: List<KnowledgeBase>,
    onToggleTool: (String, Boolean) -> Unit,
    onBindKnowledgeClick: () -> Unit,
) {
    val a = assistant ?: return
    val boundName = knowledgeBases.find { it.id == a.knowledgeBaseId }?.name
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_knowledge_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_assistant_knowledge_group)) },
            supportingContent = { Text(stringResource(R.string.tools_assistant_knowledge_group_desc)) },
            trailingContent = {
                Switch(
                    checked = a.localTools.contains(KNOWLEDGE_TOOL_ID),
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

/** 任务清单分区（T2）：todo_write 开关（清单落会话内存态，不落库，UI 落聊天页进度卡）。 */
@Composable
private fun TodoToolsContent(
    assistant: Assistant?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val a = assistant ?: return
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_todo_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_local_group_todo)) },
            supportingContent = { Text(stringResource(R.string.tools_local_group_todo_desc)) },
            trailingContent = {
                Switch(
                    checked = a.localTools.contains(TODO_TOOL_ID),
                    onCheckedChange = { onToggleTool(TODO_TOOL_ID, it) },
                )
            },
        )
    }
}

@Composable
private fun ScheduleToolsContent(
    assistant: Assistant?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val a = assistant ?: return
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_schedule_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_local_group_schedule)) },
            supportingContent = { Text(stringResource(R.string.tools_local_group_schedule_desc)) },
            trailingContent = {
                Switch(
                    checked = a.localTools.contains(SCHEDULE_TOOL_ID),
                    onCheckedChange = { onToggleTool(SCHEDULE_TOOL_ID, it) },
                )
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantLocalToolsPreview() {
    MineChatTheme {
        val assistant = Assistant(
            id = "a1", name = "默认助手", avatar = "", systemPrompt = "你好",
            modelId = "claude-sonnet", localTools = listOf(MOEGIRL_TOOL_ID),
            knowledgeBaseId = "kb1", workenvId = "env1", imageModelId = "img1",
        )
        val kbs = listOf(KnowledgeBase(id = "kb1", name = "世界观设定"))
        LocalToolsContent(assistant = assistant, onToggleTool = { _, _ -> })
        KnowledgeToolsContent(
            assistant = assistant,
            knowledgeBases = kbs,
            onToggleTool = { _, _ -> },
            onBindKnowledgeClick = {},
        )
        WorkEnvToolsSection(
            assistant = assistant,
            workEnvs = listOf(WorkEnv(id = "env1", name = "测试区")),
            onToggleTool = { _, _ -> },
            onBindWorkEnvClick = {},
        )
        ImageToolsSection(
            assistant = assistant,
            imageModels = listOf(
                ModelInfo(id = "img1", wireId = "Kwai-Kolors/Kolors", name = "Kolors", providerId = "p1", providerName = "SiliconFlow", type = ModelType.IMAGE),
            ),
            onToggleTool = { _, _ -> },
            onBindImageModelClick = {},
        )
        MemoryToolsSection(assistant = assistant, onToggleTool = { _, _ -> })
        AgentToolsSection(assistant = assistant, onToggleTool = { _, _ -> })
    }
}
