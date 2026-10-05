package com.mine.minechat.feature.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.feature.assistant.R

/**
 * 列表三点操作（委托公共 EntityActionSheet，2026-09-18 上提归一）：复制 / 导出 / 删除，
 * 首字/图片头像头。导出 = 角色卡 V2 JSON（内嵌私有书/私有正则，2026-10-02）。
 * 默认助手只显示「复制 / 导出」。
 */
@Composable
internal fun AssistantActionSheet(
    assistant: AssistantListItem,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    EntityActionSheet(
        title = assistant.name,
        actions = listOfNotNull(
            SheetAction(
                icon = AppIcons.Chat_CopyOutline,
                label = stringResource(R.string.assistant_copy),
                onClick = onCopy,
            ),
            SheetAction(
                icon = AppIcons.Composer_File,
                label = stringResource(R.string.assistant_export),
                onClick = onExport,
            ),
            if (!assistant.isDefault) {
                SheetAction(
                    icon = AppIcons.Settings_Delete,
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

/**
 * 新建助手弹窗（对齐提供商新建弹窗 + MR AssistantCreationSheet 的导入按钮排）：
 * 上方名称输入框；下方左「角色卡 PNG」右「角色卡 JSON」两个导入按钮（选文件解析成功即建并跳详情，
 * 缺的字段保持空）；名称直填点「创建」建空卡助手。导入按钮不依赖名称是否填写。
 */
@Composable
internal fun AssistantCreateDialog(
    name: String,
    onNameChange: (String) -> Unit,
    onImportClick: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.assistant_create)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.assistant_name_label)) },
                    singleLine = true,
                )
                // 左 PNG 右 JSON（左实底右描边，各带 MIME 过滤）；配色对齐预设/世界书新建弹窗
                // ——左主色实底 Button + 右默认描边 OutlinedButton（2026-09-18 用户拍板，结构仍左右）
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Button(onClick = { onImportClick("image/png") }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.assistant_import_png))
                    }
                    OutlinedButton(onClick = { onImportClick("application/json") }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.assistant_import_json))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.assistant_create_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.assistant_cancel))
            }
        },
    )
}
