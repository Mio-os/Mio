package com.mine.mio.feature.workenv.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.workenv.R
import com.mine.mio.feature.workenv.WorkEnvSummary
import com.mine.mio.feature.workenv.WorkEnvUiState

// 列表三点动作弹层（委托公共 EntityActionSheet）：删除转确认弹窗。
@Composable
internal fun WorkEnvActionSheet(
    summary: WorkEnvSummary,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    EntityActionSheet(
        title = summary.workEnv.name,
        actions = listOf(
            SheetAction(
                icon = AppIcons.Settings_Delete,
                label = stringResource(R.string.workenv_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
        avatarText = summary.workEnv.name.take(1),
    )
}

// 列表页弹窗：创建工作区（含目录选择）+ 删除确认 + 全局容器安装弹窗。
@Composable
internal fun WorkEnvListDialogs(
    uiState: WorkEnvUiState,
    onCreateNameChange: (String) -> Unit,
    onOpenDirectoryPicker: () -> Unit,
    onBrowseDirectory: (String) -> Unit,
    onSelectCreateHostPath: (String) -> Unit,
    onCloseDirectoryPicker: () -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteConfirm: () -> Unit,
    onInstallUrlChange: (String) -> Unit = {},
    onInstallConfirm: () -> Unit = {},
) {
    if (uiState.showCreateDialog) {
        WorkEnvCreateDialog(
            name = uiState.createName,
            hostPath = uiState.createHostPath,
            error = uiState.createError,
            canSubmit = uiState.canCreate,
            onNameChange = onCreateNameChange,
            onPickDirectoryClick = onOpenDirectoryPicker,
            onClearDirectory = { onSelectCreateHostPath("") },
            onDismiss = onDialogDismiss,
            onConfirm = onCreateConfirm,
        )
    }
    if (uiState.showDirectoryPicker) {
        WorkEnvDirectoryPickerDialog(
            roots = uiState.directoryRoots,
            listing = uiState.directoryListing,
            loading = uiState.directoryLoading,
            onBrowse = onBrowseDirectory,
            onSelect = onSelectCreateHostPath,
            onDismiss = onCloseDirectoryPicker,
        )
    }
    uiState.deleteTarget?.let { target ->
        val message = if (target.workEnv.hostPath.isNotBlank()) {
            stringResource(R.string.workenv_delete_host_message, target.workEnv.name)
        } else {
            stringResource(
                R.string.workenv_delete_message,
                target.workEnv.name,
                target.stats.fileCount,
            )
        }
        ConfirmDeleteDialog(
            title = stringResource(R.string.workenv_delete_title),
            message = message,
            onDismiss = onDialogDismiss,
            onConfirm = onDeleteConfirm,
        )
    }
    if (uiState.showInstallDialog) {
        WorkEnvContainerInstallDialog(
            isReinstall = uiState.installIsReinstall,
            url = uiState.installUrl,
            onUrlChange = onInstallUrlChange,
            onConfirm = onInstallConfirm,
            onDismiss = onDialogDismiss,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvListDialogsPreview() {
    MioTheme {
        WorkEnvListDialogs(
            uiState = WorkEnvUiState(showCreateDialog = true, createName = "测试区"),
            onCreateNameChange = {},
            onOpenDirectoryPicker = {},
            onBrowseDirectory = {},
            onSelectCreateHostPath = {},
            onCloseDirectoryPicker = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteConfirm = {},
        )
    }
}
