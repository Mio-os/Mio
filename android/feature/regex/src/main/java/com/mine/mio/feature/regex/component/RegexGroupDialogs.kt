package com.mine.mio.feature.regex.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.feature.regex.R

// 三点操作弹层：重命名 / 导出 / 删除
@Composable
internal fun RegexGroupActionSheet(
    group: RegexGroup,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    EntityActionSheet(
        title = group.name,
        actions = listOf(
            SheetAction(
                icon = iconPack.resolve(MioIconKey.SettingsEdit),
                label = stringResource(R.string.regex_group_rename),
                onClick = onRename,
            ),
            SheetAction(
                icon = iconPack.resolve(MioIconKey.Export),
                label = stringResource(R.string.regex_group_export),
                onClick = onExport,
            ),
            SheetAction(
                icon = iconPack.resolve(MioIconKey.Delete),
                label = stringResource(R.string.regex_group_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
    )
}

// 重命名弹窗：预填当前组名，确认回传新名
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
    MioTheme {
        RegexGroupRenameDialog(
            group = RegexGroup(id = "g1", name = "去思维链套装", scriptCount = 3),
            onConfirm = {},
            onDismiss = {},
        )
    }
}
