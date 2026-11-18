package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.BindingSection
import com.mine.minechat.core.designsystem.component.BindingSectionCard
import com.mine.minechat.core.designsystem.component.ConfigurationBinding
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.configurationBindingItem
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
    onClearKnowledge: () -> Unit,
    onClearWorkspace: () -> Unit,
    onClearImageModel: () -> Unit,
    callItems: CardGroupScope.() -> Unit,
    agentItems: CardGroupScope.() -> Unit,
) {
    BindingSectionCard(BindingSection.Calls) {
        imageBindingItem(config, imageModels, onImageModel, onClearImageModel)
        callItems()
    }
    BindingSectionCard(BindingSection.Agent) {
        agentItems()
        knowledgeBindingItem(config, knowledgeBases, onKnowledge, onClearKnowledge)
        workspaceBindingItem(config, workEnvs, onWorkspace, onClearWorkspace)
    }
}

internal fun CardGroupScope.imageBindingItem(
    config: SessionConfig, models: List<ModelInfo>, onClick: () -> Unit, onClear: () -> Unit,
) {
    configurationBindingItem(
        binding = ConfigurationBinding.ImageModel,
        value = models.firstOrNull { it.id == config.imageModelId }?.name,
        onClick = onClick,
        onClear = onClear.takeIf { config.imageModelId.isNotBlank() },
    )
}

internal fun CardGroupScope.knowledgeBindingItem(
    config: SessionConfig, bases: List<KnowledgeBase>, onClick: () -> Unit, onClear: () -> Unit,
) {
    configurationBindingItem(
        binding = ConfigurationBinding.Knowledge,
        value = bases.firstOrNull { it.id == config.knowledgeBaseId }?.name,
        onClick = onClick,
        onClear = onClear.takeIf { config.knowledgeBaseId.isNotBlank() },
    )
}

internal fun CardGroupScope.workspaceBindingItem(
    config: SessionConfig,
    workEnvs: List<WorkEnv>,
    onClick: () -> Unit,
    onClear: () -> Unit,
    description: @Composable () -> String = { stringResource(ConfigurationBinding.Workspace.description) },
) {
    configurationBindingItem(
        binding = ConfigurationBinding.Workspace,
        value = workEnvs.firstOrNull { it.id == config.workenvId }?.name,
        noneText = { stringResource(if (config.workenvId.isBlank()) R.string.tools_binding_unset else R.string.tools_workspace_invalid) },
        onClick = onClick,
        onClear = onClear.takeIf { config.workenvId.isNotBlank() },
        description = description,
    )
}

@Composable
internal fun sessionWorkspaceBindingDescription(storage: SessionStorageAccess?): String {
    val description = stringResource(ConfigurationBinding.Workspace.description)
    val status = when (storage) {
        SessionStorageAccess.SHARED -> R.string.tools_session_workspace_storage_shared
        SessionStorageAccess.SHARED_UNAVAILABLE -> R.string.tools_session_workspace_storage_unavailable
        SessionStorageAccess.NONE, null -> return description
    }
    return description + "\n" + stringResource(status)
}
