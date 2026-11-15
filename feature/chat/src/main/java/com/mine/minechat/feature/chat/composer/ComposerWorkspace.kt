package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.domain.tool.PermissionEnvironmentSource
import com.mine.minechat.feature.chat.R
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import org.koin.compose.koinInject

@Composable
internal fun ComposerWorkspace(workspaceId: String, sessionId: String, onClick: () -> Unit) {
    if (workspaceId.isBlank()) return
    val repository: WorkEnvRepository = koinInject()
    val permissions: PermissionEnvironmentSource = koinInject()
    val invalid = stringResource(R.string.chat_workspace_unavailable)
    val label by produceState(initialValue = "", workspaceId, sessionId) {
        val environment = if (sessionId.isBlank()) flowOf(null) else permissions.observe(sessionId)
        combine(repository.workEnvs, environment) { list, current ->
            val workspace = list.firstOrNull { it.id == workspaceId } ?: return@combine invalid
            val cwd = if (current?.workspaceId == workspaceId) current.projectCwd else repository.projectCwd(workspaceId)
            val directory = workspace.projectDirectory.substringAfterLast('/').takeIf { it.isNotBlank() }
            val label = if (cwd == null) invalid else directory?.let { "$it ($cwd)" } ?: cwd
            "${workspace.name} · $label"
        }.collect { value = it }
    }
    AnimatedVisibility(label.isNotBlank()) {
        Text(
            text = label,
            modifier = Modifier.clickable(onClick = onClick).padding(horizontal = Dimens.spacingL),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
