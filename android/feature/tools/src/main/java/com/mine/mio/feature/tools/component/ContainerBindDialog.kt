package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityOptionRow
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioCheckbox
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.Container
import com.mine.mio.feature.tools.R

// 只列独立 Linux 容器。会话可同时设置项目上下文，再一起应用。
@Composable
internal fun ContainerBindDialog(
    containers: List<Container>,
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
                contextEnabled = it != currentId || workspaceContext
                selected = it
            }
        }
    }
    MioAlertDialog(
        onDismissRequest = { if (!changing) onDismiss() },
        title = { Text(stringResource(R.string.tools_assistant_container_bind)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
            ) {
                if (containers.isEmpty()) {
                    EmptyStateHint(
                        text = stringResource(DesignR.string.common_empty),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = MaterialTheme.mioSpacing.m),
                        scrollable = false,
                    )
                } else {
                    containers.forEach { container ->
                        EntityOptionRow(
                            name = container.name,
                            selected = container.id == selected,
                            onClick = { choose(container.id) },
                        )
                    }
                }
                if (onContextSelect != null && selected.isNotBlank()) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        MioCheckbox(
                            checked = contextEnabled,
                            onCheckedChange = { contextEnabled = it },
                            enabled = !changing,
                        )
                        Text(stringResource(R.string.tools_workspace_context))
                    }
                }
                if (onContextSelect != null && selected != currentId) Text(stringResource(R.string.tools_workspace_rebind_hint))
                if (error != null) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.textColors.danger,
                    )
                }
            }
        },
        confirmButton = {
            if (onContextSelect != null) {
                MioTextButton(
                    enabled = !changing && containers.any { it.id == selected },
                    onClick = { onContextSelect(selected, contextEnabled) },
                ) {
                    Text(stringResource(if (changing) R.string.tools_workspace_changing else R.string.tools_workspace_apply))
                }
            }
        },
        dismissButton = {
            MioTextButton(onClick = onDismiss, enabled = !changing) {
                Text(stringResource(R.string.tools_assistant_container_bind_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun ContainerBindDialogPreview() {
    MioTheme {
        ContainerBindDialog(
            containers = listOf(
                Container(id = "c1", name = "Python 容器"),
                Container(id = "c2", name = "Node 容器"),
            ),
            currentId = "c1",
            onSelect = {},
            onDismiss = {},
        )
    }
}
