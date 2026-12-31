package com.mine.mio.feature.container.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.container.R
import com.mine.mio.feature.container.ContainerSummary
import com.mine.mio.feature.container.ContainerUiState

// 列表三点动作弹层（委托公共 EntityActionSheet）：删除转确认弹窗。
@Composable
internal fun ContainerActionSheet(
    summary: ContainerSummary,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    EntityActionSheet(
        title = summary.container.name,
        actions = listOf(
            SheetAction(
                icon = iconPack.resolve(MioIconKey.Delete),
                label = stringResource(R.string.container_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
        avatarText = summary.container.name.take(1),
    )
}

// 列表页弹窗：创建工作环境 + 删除确认。
@Composable
internal fun ContainerListDialogs(
    uiState: ContainerUiState,
    onCreateNameChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    if (uiState.showCreateDialog) {
        ContainerCreateDialog(
            name = uiState.createName,
            canSubmit = uiState.canCreate,
            onNameChange = onCreateNameChange,
            onDismiss = onDialogDismiss,
            onConfirm = onCreateConfirm,
        )
    }
    uiState.deleteTarget?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.container_delete_title),
            message = stringResource(R.string.container_delete_container_message, target.container.name),
            onDismiss = onDialogDismiss,
            onConfirm = onDeleteConfirm,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ContainerListDialogsPreview() {
    MioTheme {
        ContainerListDialogs(
            uiState = ContainerUiState(showCreateDialog = true, createName = "Python 容器"),
            onCreateNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteConfirm = {},
        )
    }
}
