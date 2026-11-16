package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.BindingBubble
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.WorkEnv

@Composable
internal fun ToolResourceBindingRows(
    config: SessionConfig,
    knowledgeBases: List<KnowledgeBase>,
    workEnvs: List<WorkEnv>,
    imageModels: List<ModelInfo>,
    onKnowledge: () -> Unit,
    onWorkspace: () -> Unit,
    onImageModel: () -> Unit,
) {
    val unbound = stringResource(R.string.tools_binding_unset)
    BindingBubble(
        title = stringResource(R.string.tools_assistant_image_bind),
        boundName = imageModels.firstOrNull { it.id == config.imageModelId }?.name,
        noneText = unbound,
        onClick = onImageModel,
    )
    BindingBubble(
        title = stringResource(R.string.tools_assistant_knowledge_bind),
        boundName = knowledgeBases.firstOrNull { it.id == config.knowledgeBaseId }?.name,
        noneText = unbound,
        onClick = onKnowledge,
    )
    BindingBubble(
        title = stringResource(R.string.tools_assistant_workenv_bind),
        boundName = workEnvs.firstOrNull { it.id == config.workenvId }?.name,
        noneText = if (config.workenvId.isBlank()) unbound else stringResource(R.string.tools_workspace_invalid),
        onClick = onWorkspace,
    )
}
