package com.mine.minechat.feature.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.feature.tools.component.ImageModelBindDialog
import com.mine.minechat.feature.tools.component.KnowledgeBindDialog
import com.mine.minechat.feature.tools.component.WorkEnvBindDialog
import org.koin.androidx.compose.koinViewModel

/**
 * 助手·工具绑定页（#67：原「助手·本地工具开关」页的绑定三件收编于此——工具开关已全局化〔池子〕，
 * 知识库 / 工作环境 / 生图模型仍是**助手级运行资源**〔Assistant.knowledgeBaseId/workenvId/imageModelId
 * 软引用列〕，随助手走不随池子走）：三行绑定入口，点击弹对应单选弹窗，选中即生效（无保存按钮）。
 */
@Composable
fun AssistantToolBindingsScreen(
    assistantId: String,
    viewModel: AssistantToolBindingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    val knowledgeBases by viewModel.knowledgeBases.collectAsStateWithLifecycle()
    val workEnvs by viewModel.workEnvs.collectAsStateWithLifecycle()
    val imageModels by viewModel.imageModels.collectAsStateWithLifecycle()
    val showBind by viewModel.showBindDialog.collectAsStateWithLifecycle()
    val showWorkEnvBind by viewModel.showWorkEnvBindDialog.collectAsStateWithLifecycle()
    val showImageModelBind by viewModel.showImageModelBindDialog.collectAsStateWithLifecycle()

    AssistantToolBindingsContent(
        assistant = assistant,
        knowledgeBases = knowledgeBases,
        workEnvs = workEnvs,
        imageModels = imageModels,
        showBind = showBind,
        showWorkEnvBind = showWorkEnvBind,
        showImageModelBind = showImageModelBind,
        onBack = onBack,
        onBindKnowledgeClick = viewModel::onBindKnowledgeClick,
        onKnowledgeBaseSelect = viewModel::onKnowledgeBaseSelect,
        onBindDialogDismiss = viewModel::onBindDialogDismiss,
        onBindWorkEnvClick = viewModel::onBindWorkEnvClick,
        onWorkEnvSelect = viewModel::onWorkEnvSelect,
        onWorkEnvBindDialogDismiss = viewModel::onWorkEnvBindDialogDismiss,
        onBindImageModelClick = viewModel::onBindImageModelClick,
        onImageModelSelect = viewModel::onImageModelSelect,
        onImageModelBindDialogDismiss = viewModel::onImageModelBindDialogDismiss,
    )
}

@Composable
private fun AssistantToolBindingsContent(
    assistant: Assistant?,
    knowledgeBases: List<KnowledgeBase>,
    workEnvs: List<WorkEnv>,
    imageModels: List<ModelInfo>,
    showBind: Boolean,
    showWorkEnvBind: Boolean,
    showImageModelBind: Boolean,
    onBack: () -> Unit,
    onBindKnowledgeClick: () -> Unit,
    onKnowledgeBaseSelect: (String) -> Unit,
    onBindDialogDismiss: () -> Unit,
    onBindWorkEnvClick: () -> Unit,
    onWorkEnvSelect: (String) -> Unit,
    onWorkEnvBindDialogDismiss: () -> Unit,
    onBindImageModelClick: () -> Unit,
    onImageModelSelect: (String) -> Unit,
    onImageModelBindDialogDismiss: () -> Unit,
) {
    val none = stringResource(R.string.tools_bind_none)
    val current = assistant
    val kbName = knowledgeBases.firstOrNull { it.id == current?.knowledgeBaseId }?.name
        ?: if (current?.knowledgeBaseId.orEmpty().isNotBlank()) current?.knowledgeBaseId.orEmpty() else none
    val envName = workEnvs.firstOrNull { it.id == current?.workenvId }?.name
        ?: if (current?.workenvId.orEmpty().isNotBlank()) current?.workenvId.orEmpty() else none
    val modelName = imageModels.firstOrNull { it.id == current?.imageModelId }?.name
        ?: if (current?.imageModelId.orEmpty().isNotBlank()) current?.imageModelId.orEmpty() else none

    SettingsPage(
        title = stringResource(R.string.tools_bindings_title),
        onBack = onBack,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
            bindRow(
                icon = AppIcons.Settings_Knowledge,
                title = stringResource(R.string.tools_assistant_knowledge_group),
                bound = kbName,
                onClick = onBindKnowledgeClick,
            )
            bindRow(
                icon = AppIcons.Settings_WorkEnv,
                title = stringResource(R.string.tools_assistant_workenv_group),
                bound = envName,
                onClick = onBindWorkEnvClick,
            )
            bindRow(
                icon = AppIcons.Settings_Tools,
                title = stringResource(R.string.tools_assistant_image_group),
                bound = modelName,
                onClick = onBindImageModelClick,
            )
        }
    }

    if (showBind) {
        KnowledgeBindDialog(
            knowledgeBases = knowledgeBases,
            currentId = current?.knowledgeBaseId.orEmpty(),
            onSelect = onKnowledgeBaseSelect,
            onDismiss = onBindDialogDismiss,
        )
    }
    if (showWorkEnvBind) {
        WorkEnvBindDialog(
            workEnvs = workEnvs,
            currentId = current?.workenvId.orEmpty(),
            onSelect = onWorkEnvSelect,
            onDismiss = onWorkEnvBindDialogDismiss,
        )
    }
    if (showImageModelBind) {
        ImageModelBindDialog(
            imageModels = imageModels,
            currentId = current?.imageModelId.orEmpty(),
            onSelect = onImageModelSelect,
            onDismiss = onImageModelBindDialogDismiss,
        )
    }
}

@Composable
private fun bindRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, bound: String, onClick: () -> Unit) {
    ListItem(
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(Dimens.iconMedium),
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        headlineContent = { Text(title) },
        supportingContent = { Text(bound) },
        trailingContent = {},
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Preview(showBackground = true)
@Composable
private fun AssistantToolBindingsPreview() {
    MineChatTheme {
        AssistantToolBindingsContent(
            assistant = Assistant(id = "a1", name = "默认助手", avatar = "", systemPrompt = "", modelId = "m1"),
            knowledgeBases = listOf(KnowledgeBase(id = "kb1", name = "世界观设定")),
            workEnvs = listOf(WorkEnv(id = "e1", name = "默认工作区")),
            imageModels = listOf(ModelInfo(id = "m2", wireId = "img-1", name = "生图模型", providerId = "p1", type = ModelType.IMAGE)),
            showBind = false,
            showWorkEnvBind = false,
            showImageModelBind = false,
            onBack = {},
            onBindKnowledgeClick = {},
            onKnowledgeBaseSelect = {},
            onBindDialogDismiss = {},
            onBindWorkEnvClick = {},
            onWorkEnvSelect = {},
            onWorkEnvBindDialogDismiss = {},
            onBindImageModelClick = {},
            onImageModelSelect = {},
            onImageModelBindDialogDismiss = {},
        )
    }
}
