package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.minechat.core.domain.tool.WEBGRAB_TOOL_ID
import com.mine.minechat.feature.tools.R
import com.mine.minechat.feature.tools.component.ImageModelBindDialog
import com.mine.minechat.feature.tools.component.KnowledgeBindDialog
import com.mine.minechat.feature.tools.component.WorkEnvBindDialog
import org.koin.androidx.compose.koinViewModel

// 助手·本地工具开关页（纯开关页，无页签）：勾选把工具组 id 写进 Assistant.localTools，即时 upsert、无保存按钮。
// 知识/工作环境/生图三分区 = 开关 + 软引用绑定行（弹窗单选即生效）。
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
        ToolToggleSections(
            config = config,
            onToggleTool = viewModel::onToggleTool,
            knowledgeBases = knowledgeBases,
            workEnvs = workEnvs,
            imageModels = imageModels,
            onBindKnowledgeClick = viewModel::onBindKnowledgeClick,
            onBindWorkEnvClick = viewModel::onBindWorkEnvClick,
            onBindImageModelClick = viewModel::onBindImageModelClick,
        )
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

@Preview(showBackground = true)
@Composable
private fun AssistantLocalToolsPreview() {
    MineChatTheme {
        val config = SessionConfig(
            localTools = listOf(MOEGIRL_TOOL_ID, WEBGRAB_TOOL_ID),
            knowledgeBaseId = "kb1", workenvId = "env1", imageModelId = "img1",
        )
        ToolToggleSections(
            config = config,
            onToggleTool = { _, _ -> },
            knowledgeBases = listOf(KnowledgeBase(id = "kb1", name = "世界观设定")),
            workEnvs = listOf(WorkEnv(id = "env1", name = "测试区")),
            imageModels = listOf(
                ModelInfo(id = "img1", wireId = "Kwai-Kolors/Kolors", name = "Kolors", providerId = "p1", providerName = "SiliconFlow", type = ModelType.IMAGE),
            ),
            onBindKnowledgeClick = {},
            onBindWorkEnvClick = {},
            onBindImageModelClick = {},
        )
    }
}
