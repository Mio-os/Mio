package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.textColors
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
        name != null -> stringResource(R.string.chat_config_workspace_name, name)
        workspaces == null -> stringResource(R.string.chat_config_workspace)
        else -> stringResource(R.string.chat_workspace_unavailable)
    }
    DropdownMenuItem(
        leadingIcon = { ConfigBoxIcon(AppIcons.Workenv_Folder) },
        text = {
            Column {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = workspaceConfig.workspaceCwd,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                )
            }
        },
        onClick = onClick,
    )
}
