package com.mine.minechat.feature.workenv.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.WorkEnvDetailUiState

/**
 * 文件条目三点动作弹层（委托公共 EntityActionSheet，全项目唯一标准）：删除（转确认弹窗），
 * 纯文字头（文件无头像语义）。2026-10-07 前三点直连删除确认——与两列表页同病同治。
 */
@Composable
internal fun WorkEnvFileActionSheet(
    entry: WorkEnvFileEntry,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    EntityActionSheet(
        title = entry.name,
        actions = listOf(
            SheetAction(
                icon = AppIcons.Settings_Delete,
                label = stringResource(R.string.workenv_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
    )
}

/**
 * 详情页两枚删除确认弹窗（删文件/目录 + 删整个工作区；互斥出现，关闭共用 onDialogDismiss）。
 * 自 Screen 拆出守 200 行门；文案全走 feature strings（删工作区明示名称 + 文件数）。
 */
@Composable
internal fun WorkEnvDetailDialogs(
    uiState: WorkEnvDetailUiState,
    onDialogDismiss: () -> Unit,
    onDeleteFileConfirm: () -> Unit,
    onDeleteEnvConfirm: () -> Unit,
) {
    uiState.deleteFileTarget?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.workenv_delete_file_title),
            message = stringResource(R.string.workenv_delete_file_message, target.name),
            onDismiss = onDialogDismiss,
            onConfirm = onDeleteFileConfirm,
        )
    }
    if (uiState.showDeleteEnvDialog) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.workenv_delete_title),
            message = stringResource(
                R.string.workenv_delete_message,
                uiState.name,
                uiState.stats.fileCount,
            ),
            onDismiss = onDialogDismiss,
            onConfirm = onDeleteEnvConfirm,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvDetailDialogsPreview() {
    MineChatTheme {
        WorkEnvDetailDialogs(
            uiState = WorkEnvDetailUiState(
                envId = "env1",
                name = "测试区",
                stats = WorkEnvStats(fileCount = 3, totalBytes = 45 * 1024),
                deleteFileTarget = WorkEnvFileEntry(
                    name = "大纲.md",
                    relPath = "大纲.md",
                    isDirectory = false,
                    sizeBytes = 12 * 1024,
                ),
            ),
            onDialogDismiss = {},
            onDeleteFileConfirm = {},
            onDeleteEnvConfirm = {},
        )
    }
}
