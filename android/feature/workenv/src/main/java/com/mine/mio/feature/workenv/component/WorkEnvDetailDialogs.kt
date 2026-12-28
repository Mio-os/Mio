package com.mine.mio.feature.workenv.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvStats
import com.mine.mio.feature.workenv.R
import com.mine.mio.feature.workenv.WorkEnvDetailUiState

// 文件条目三点动作弹层（委托公共 EntityActionSheet）：删除转确认弹窗。
@Composable
internal fun WorkEnvFileActionSheet(
    entry: WorkEnvFileEntry,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    EntityActionSheet(
        title = entry.name,
        actions = listOf(
            SheetAction(
                icon = iconPack.resolve(MioIconKey.Delete),
                label = stringResource(R.string.workenv_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
    )
}

// 详情页弹窗：容器安装/重装弹窗 + 删文件/目录确认弹窗。
@Composable
internal fun WorkEnvDetailDialogs(
    uiState: WorkEnvDetailUiState,
    onDialogDismiss: () -> Unit,
    onDeleteFileConfirm: () -> Unit,
    onInstallUrlChange: (String) -> Unit = {},
    onInstallConfirm: () -> Unit = {},
) {
    if (uiState.showInstallDialog) {
        WorkEnvContainerInstallDialog(
            isReinstall = uiState.installIsReinstall,
            url = uiState.installUrl,
            onUrlChange = onInstallUrlChange,
            onConfirm = onInstallConfirm,
            onDismiss = onDialogDismiss,
        )
    }
    uiState.deleteFileTarget?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.workenv_delete_file_title),
            message = stringResource(R.string.workenv_delete_file_message, target.name),
            onDismiss = onDialogDismiss,
            onConfirm = onDeleteFileConfirm,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvDetailDialogsPreview() {
    MioTheme {
        WorkEnvDetailDialogs(
            uiState = WorkEnvDetailUiState(
                envId = "env1",
                name = "Python 容器",
                stats = WorkEnvStats(fileCount = 3, totalBytes = 45 * 1024),
                deleteFileTarget = WorkEnvFileEntry(
                    name = "script.py",
                    relPath = "root/script.py",
                    isDirectory = false,
                    sizeBytes = 12 * 1024,
                ),
            ),
            onDialogDismiss = {},
            onDeleteFileConfirm = {},
        )
    }
}
