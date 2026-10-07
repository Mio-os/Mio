package com.mine.minechat.feature.workenv.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.WorkEnvSummary
import com.mine.minechat.feature.workenv.WorkEnvUiState

/**
 * 列表三点动作弹层（委托公共 EntityActionSheet，全项目唯一标准）：删除（转确认弹窗），
 * 首字头像头。2026-10-07 前三点直连删除确认（跳过弹层层，六列表页唯二漏网）——用户拍板归一。
 */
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
