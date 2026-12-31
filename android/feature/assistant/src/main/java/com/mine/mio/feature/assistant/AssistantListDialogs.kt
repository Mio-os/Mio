package com.mine.mio.feature.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.feature.assistant.R
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 列表三点操作：复制 / 导出 / 删除；默认助手不显示删除。
@Composable
internal fun AssistantActionSheet(
    assistant: AssistantListItem,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    EntityActionSheet(
        title = assistant.name,
        actions = listOfNotNull(
            SheetAction(
                icon = iconPack.resolve(MioIconKey.Copy),
                label = stringResource(R.string.assistant_copy),
                onClick = onCopy,
            ),
            SheetAction(
                icon = iconPack.resolve(MioIconKey.Export),
                label = stringResource(R.string.assistant_export),
                onClick = onExport,
            ),
            if (!assistant.isDefault) {
                SheetAction(
                    icon = iconPack.resolve(MioIconKey.Delete),
                    label = stringResource(R.string.assistant_delete),
                    destructive = true,
                    onClick = onDelete,
                )
            } else {
                null
            },
        ),
        onDismiss = onDismiss,
        avatarText = assistant.name.take(1),
        avatarImage = assistant.avatar.takeIf { it.isNotBlank() },
    )
}

// 新建助手弹窗：名称输入框 + 左「角色卡 PNG」右「角色卡 JSON」导入按钮。
@Composable
internal fun AssistantCreateDialog(
    name: String,
    onNameChange: (String) -> Unit,
    onImportClick: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    MioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.assistant_create)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l)) {
                EditorTextField(
                    label = stringResource(R.string.assistant_name_label),
                    value = name,
                    onValueChange = onNameChange,
                )
                // 左 PNG 右 JSON，各带 MIME 过滤
                Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
                    MioButton(onClick = { onImportClick("image/png") }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.assistant_import_png))
                    }
                    MioOutlinedButton(onClick = { onImportClick("application/json") }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.assistant_import_json))
                    }
                }
            }
        },
        confirmButton = {
            MioTextButton(onClick = onConfirm, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.assistant_create_confirm))
            }
        },
        dismissButton = {
            MioTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.assistant_cancel))
            }
        },
    )
}
