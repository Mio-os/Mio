package com.mine.minechat.feature.tools.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.feature.tools.R
import com.mine.minechat.feature.tools.SessionLocalToolsViewModel.WorkspaceSources
import com.mine.minechat.core.domain.workspace.WorkspaceInstructionNotice.Reason

@Composable
internal fun WorkspaceSourcesDialog(sources: WorkspaceSources, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tools_workspace_sources)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (sources.instructions.isEmpty() && sources.skills.isEmpty() && sources.notices.isEmpty()) {
                    Text(stringResource(R.string.tools_workspace_sources_empty))
                }
                sources.instructions.forEach { (file, enabled) ->
                    Text(if (enabled) file else stringResource(R.string.tools_workspace_source_inactive, file))
                }
                sources.skills.forEach { Text(it) }
                sources.notices.forEach { notice ->
                    val label = when (notice.reason) {
                        Reason.OVERRIDDEN -> R.string.tools_workspace_source_overridden
                        Reason.UNREADABLE -> R.string.tools_workspace_source_unreadable
                        Reason.IMPORT_LIMIT -> R.string.tools_workspace_source_limit
                    }
                    Text(stringResource(label, notice.path))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
        },
    )
}
