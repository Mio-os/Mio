package com.mine.minechat.feature.regex.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.component.TextInputDialog
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.feature.regex.R

/**
 * 三点操作弹层（委托公共 EntityActionSheet，2026-09-18 上提归一）：重命名 / 导出 / 删除。
 * 导出 = 整组一文件 `{regex_scripts:[...]}`（与多选导入同键面，往返无损；
 * 2026-10-02 D2 决议：单脚本不设导出口）。
 */
@Composable
internal fun RegexGroupActionSheet(
    group: RegexGroup,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    EntityActionSheet(
        title = group.name,
        actions = listOf(
            SheetAction(
                icon = AppIcons.Settings_Edit,
                label = stringResource(R.string.regex_group_rename),
                onClick = onRename,
            ),
            SheetAction(
                icon = AppIcons.Composer_File,
                label = stringResource(R.string.regex_group_export),
                onClick = onExport,
            ),
            SheetAction(
                icon = AppIcons.Settings_Delete,
                label = stringResource(R.string.regex_group_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
    )
}

/** 重命名弹窗（委托公共 TextInputDialog，2026-09-18 上提归一）：预填当前组名，确认回传新名（留空由 VM 回落默认名）。 */
@Composable
internal fun RegexGroupRenameDialog(
    group: RegexGroup,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(group.id) { mutableStateOf(group.name) }
    TextInputDialog(
        title = stringResource(R.string.regex_group_rename),
        value = name,
        onValueChange = { name = it },
        label = stringResource(R.string.regex_group_name_label),
        confirmLabel = stringResource(R.string.regex_group_rename_confirm),
        onConfirm = { onConfirm(name) },
        onDismiss = onDismiss,
    )
}

@Preview(showBackground = true)
@Composable
private fun RegexGroupRenameDialogPreview() {
    MineChatTheme {
        RegexGroupRenameDialog(
            group = RegexGroup(id = "g1", name = "去思维链套装", scriptCount = 3),
            onConfirm = {},
            onDismiss = {},
        )
    }
}
