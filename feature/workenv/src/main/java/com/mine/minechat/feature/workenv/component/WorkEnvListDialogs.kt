package com.mine.minechat.feature.workenv.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.WorkEnvUiState

/**
 * 列表页两弹窗（自 WorkEnvScreen 拆出守 200 行门）：起名创建 + 删除确认。
 * 状态全部来自 [WorkEnvUiState]，关闭共用 onDialogDismiss。
 */
@Composable
internal fun WorkEnvListDialogs(
    uiState: WorkEnvUiState,
    onCreateNameChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    if (uiState.showCreateDialog) {
        WorkEnvCreateDialog(
            name = uiState.createName,
            canSubmit = uiState.canCreate,
            onNameChange = onCreateNameChange,
            onDismiss = onDialogDismiss,
            onConfirm = onCreateConfirm,
        )
    }
    uiState.deleteTarget?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.workenv_delete_title),
            message = stringResource(
                R.string.workenv_delete_message,
                target.workEnv.name,
                target.stats.fileCount,
            ),
            onDismiss = onDialogDismiss,
            onConfirm = onDeleteConfirm,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvListDialogsPreview() {
    MineChatTheme {
        WorkEnvListDialogs(
            uiState = WorkEnvUiState(showCreateDialog = true, createName = "测试区"),
            onCreateNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteConfirm = {},
        )
    }
}
