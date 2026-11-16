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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.R
import org.koin.compose.koinInject

@Composable
internal fun ComposerWorkspace(config: SessionConfig?, sessionId: String, onClick: () -> Unit) {
    val selection: ChatSelection = koinInject()
    val draft by selection.draftWorkspace.collectAsStateWithLifecycle()
    val shown = (if (sessionId.isBlank()) draft ?: config else config) ?: return
    if (shown.workenvId.isBlank()) return
    val repository: WorkEnvRepository = koinInject()
    val invalid = stringResource(R.string.chat_workspace_unavailable)
    val label by produceState(initialValue = "", shown.workenvId, shown.workspaceCwd) {
        repository.workEnvs.collect { list ->
            val workspace = list.firstOrNull { it.id == shown.workenvId }
            value = if (workspace == null) invalid else "${workspace.name} · ${shown.workspaceCwd}"
        }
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
