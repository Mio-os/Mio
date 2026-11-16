package com.mine.minechat.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import com.mine.minechat.core.designsystem.component.EditorTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.feature.tools.R

// 助手绑定工作环境弹窗：单选列表，首项「不绑定」= 解绑；选中即生效并关闭（ViewModel 即时 upsert）。
@Composable
internal fun WorkEnvBindDialog(
    workEnvs: List<WorkEnv>,
    currentId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    workspaceContext: Boolean = false,
    onContextSelect: ((String, Boolean) -> Unit)? = null,
    changing: Boolean = false,
    error: String? = null,
) {
    var selected by remember(currentId) { mutableStateOf(currentId) }
    var contextEnabled by remember(currentId, workspaceContext) { mutableStateOf(workspaceContext) }
    val choose: (String) -> Unit = {
        if (!changing) {
            if (onContextSelect == null) onSelect(it) else {
                contextEnabled = it.isNotBlank() && (it != currentId || workspaceContext)
                selected = it
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!changing) onDismiss() },
        title = { Text(stringResource(R.string.tools_assistant_workenv_bind)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                EntityOptionRow(
                    name = stringResource(R.string.tools_assistant_workenv_bind_none),
                    selected = selected.isBlank(),
                    onClick = { choose("") },
                )
                workEnvs.forEach { env ->
                    EntityOptionRow(
                        name = env.name,
                        selected = env.id == selected,
                        onClick = { choose(env.id) },
                    )
                }
                if (onContextSelect != null && selected.isNotBlank()) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(contextEnabled, { contextEnabled = it }, enabled = !changing)
                        Text(stringResource(R.string.tools_workspace_context))
                    }
                }
                if (onContextSelect != null && selected != currentId) Text(stringResource(R.string.tools_workspace_rebind_hint))
                if (error != null) Text(error)
            }
        },
        confirmButton = {
            if (onContextSelect != null) {
                TextButton(enabled = !changing, onClick = { onContextSelect(selected, contextEnabled) }) {
                    Text(stringResource(if (changing) R.string.tools_workspace_changing else R.string.tools_workspace_apply))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !changing) {
                Text(stringResource(R.string.tools_assistant_workenv_bind_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvBindDialogPreview() {
    MineChatTheme {
        WorkEnvBindDialog(
            workEnvs = listOf(
                WorkEnv(id = "env1", name = "测试区"),
                WorkEnv(id = "env2", name = "长篇企划"),
            ),
            currentId = "env1",
            onSelect = {},
            onDismiss = {},
        )
    }
}


@Composable
internal fun WorkspaceDirectoryDialog(
    initialDirectory: String,
    changing: Boolean,
    rejected: Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var path by rememberSaveable(initialDirectory) { mutableStateOf(initialDirectory) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tools_workspace_directory)) },
        text = {
            Column {
                EditorTextField(
                    value = path,
                    onValueChange = { path = it },
                    label = stringResource(R.string.tools_workspace_directory_path),
                    enabled = !changing,
                    isError = rejected,
                    supportingText = if (rejected) stringResource(R.string.tools_workspace_directory_invalid) else null,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelect(path) }, enabled = !changing && path.trim().startsWith("/")) {
                Text(stringResource(if (changing) R.string.tools_workspace_changing else R.string.tools_workspace_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !changing) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

@Preview
@Composable
private fun WorkspaceDirectoryDialogPreview() {
    MineChatTheme {
        WorkspaceDirectoryDialog("/workspace", false, false, {}, {})
    }
}
