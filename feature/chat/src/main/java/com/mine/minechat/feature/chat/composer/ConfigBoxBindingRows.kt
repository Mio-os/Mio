package com.mine.minechat.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.R
import org.koin.compose.koinInject

@Composable
internal fun ConfigBoxBindingRows(config: SessionConfig?, sessionId: String, onClick: () -> Unit) {
    ConfigBoxRow(
        leadingIcon = { ConfigBoxIcon(AppIcons.Assistant_TavernBinding) },
        title = stringResource(R.string.chat_config_binding),
        value = bindingModeValue(config),
        onClick = onClick,
    )
    val workspaceConfig = if (sessionId.isBlank()) {
        val selection: ChatSelection = koinInject()
        val draft by selection.draftWorkspace.collectAsStateWithLifecycle()
        draft ?: config
    } else {
        config
    }
    if (workspaceConfig == null || workspaceConfig.workenvId.isBlank()) return

    val repository: WorkEnvRepository = koinInject()
    val workspaces by repository.workEnvs.collectAsStateWithLifecycle(initialValue = null)
    val name = workspaces?.firstOrNull { it.id == workspaceConfig.workenvId }?.name
    val title = when {
        name != null -> name
        workspaces == null -> stringResource(R.string.chat_config_workspace)
        else -> stringResource(R.string.chat_workspace_unavailable)
    }
    ConfigBoxRow(
        leadingIcon = { ConfigBoxIcon(AppIcons.Workenv_Folder) },
        title = title,
        value = compactWorkspacePath(workspaceConfig.workspaceCwd),
        singleLineTitle = true,
        onClick = onClick,
    )
}

internal fun compactWorkspacePath(path: String): String {
    val lastSlash = path.lastIndexOf('/')
    return if (lastSlash > 0) "...${path.substring(lastSlash)}" else path
}
