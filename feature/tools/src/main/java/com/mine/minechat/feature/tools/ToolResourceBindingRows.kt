package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.Text
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.bindingItem
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionStorageAccess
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
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_image_bind)) }) {
        imageBindingItem(config, imageModels, onImageModel)
    }
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_knowledge_bind)) }) {
        knowledgeBindingItem(config, knowledgeBases, onKnowledge)
    }
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_workenv_bind)) }) {
        workspaceBindingItem(config, workEnvs, onWorkspace)
    }
}

internal fun CardGroupScope.imageBindingItem(
    config: SessionConfig,
    models: List<ModelInfo>,
    onClick: () -> Unit,
    description: (@Composable () -> String)? = null,
) {
    bindingItem(
        title = { stringResource(R.string.tools_assistant_image_bind) },
        boundName = models.firstOrNull { it.id == config.imageModelId }?.name,
        noneText = { stringResource(R.string.tools_binding_unset) },
        onClick = onClick,
        description = description,
    )
}

internal fun CardGroupScope.knowledgeBindingItem(
    config: SessionConfig,
    bases: List<KnowledgeBase>,
    onClick: () -> Unit,
    description: (@Composable () -> String)? = null,
) {
    bindingItem(
        title = { stringResource(R.string.tools_assistant_knowledge_bind) },
        boundName = bases.firstOrNull { it.id == config.knowledgeBaseId }?.name,
        noneText = { stringResource(R.string.tools_binding_unset) },
        onClick = onClick,
        description = description,
    )
}

internal fun CardGroupScope.workspaceBindingItem(
    config: SessionConfig,
    workEnvs: List<WorkEnv>,
    onClick: () -> Unit,
    description: (@Composable () -> String)? = null,
) {
    bindingItem(
        title = { stringResource(R.string.tools_assistant_workenv_bind) },
        boundName = workEnvs.firstOrNull { it.id == config.workenvId }?.name,
        noneText = { stringResource(if (config.workenvId.isBlank()) R.string.tools_binding_unset else R.string.tools_workspace_invalid) },
        onClick = onClick,
        description = description,
    )
}

@Composable
internal fun sessionWorkspaceBindingDescription(storage: SessionStorageAccess?): String {
    val description = stringResource(R.string.tools_session_workspace_binding_desc)
    val status = when (storage) {
        SessionStorageAccess.SHARED -> R.string.tools_session_workspace_storage_shared
        SessionStorageAccess.SHARED_UNAVAILABLE -> R.string.tools_session_workspace_storage_unavailable
        SessionStorageAccess.NONE, null -> return description
    }
    return description + "\n" + stringResource(status)
}
