package com.mine.mio.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.BindingSection
import com.mine.mio.core.designsystem.component.BindingSectionCard
import com.mine.mio.core.designsystem.component.ConfigurationBinding
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.configurationBindingItem
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.SessionConfig

@Composable
internal fun ToolResourceBindingRows(
    config: SessionConfig,
    knowledgeBases: List<KnowledgeBase>,
    containers: List<Container>,
    onKnowledge: () -> Unit,
    onWorkspace: () -> Unit,
    onClearKnowledge: () -> Unit,
    onClearWorkspace: () -> Unit,
    callItems: CardGroupScope.() -> Unit,
    agentItems: CardGroupScope.() -> Unit,
    showLinuxContainer: Boolean = true,
) {
    BindingSectionCard(BindingSection.Calls) {
        callItems()
    }
    BindingSectionCard(BindingSection.Agent) {
        agentItems()
        knowledgeBindingItem(config, knowledgeBases, onKnowledge, onClearKnowledge)
        if (showLinuxContainer) {
            workspaceBindingItem(config, containers, onWorkspace, onClearWorkspace)
        }
    }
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
    containers: List<Container>,
    onClick: (() -> Unit)?,
    onClear: (() -> Unit)?,
    description: @Composable () -> String = { stringResource(ConfigurationBinding.Workspace.description) },
) {
    configurationBindingItem(
        binding = ConfigurationBinding.Workspace,
        value = containers.firstOrNull { it.id == config.containerId }?.name,
        noneText = { stringResource(if (config.containerId.isBlank()) R.string.tools_binding_unset else R.string.tools_workspace_invalid) },
        onClick = onClick,
        onClear = onClear?.takeIf { config.containerId.isNotBlank() },
        description = description,
    )
}
