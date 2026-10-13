package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R

// 更多面板私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
// 面板行按钮：图标 + 标题（对齐 MR ChatMessageActionsSheet 的 16dp 间距 + 16dp 内边距）
private val MoreSheetRowPadding = 16.dp
private val MoreSheetRowSpacing = 16.dp
private val MoreSheetIconPadding = 4.dp

/**
 * 消息「更多」底部面板（对齐 MR ChatMessageActionsSheet，保留编辑 / 删除两项 + 条件第三项）：
 *   - 复制显示文本（[onCopyDisplay] 非空才露出 = 显示层 ≠ 原文时才有条目）：显示正则皮是渲染期
 *     临时变换、不落库（方案 B），此项复制的即屏上所见的变换后全文；
 *   - 编辑：关闭面板并回调 [onEdit]（编辑对话框由调用方持有，面板销毁不影响其弹出）；
 *   - 删除：errorContainer 底色卡片行，关闭面板后回调。
 */
@Composable
internal fun MessageMoreSheet(
    onDelete: () -> Unit,
    onEdit: () -> Unit,
    onCopyDisplay: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // alpha28 迁移：skipPartiallyExpanded=true ≙ 只留 Hidden/Expanded 两档
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL)
                .padding(bottom = Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(MoreSheetRowSpacing),
        ) {
            // 复制显示文本（条件项：显示层 ≠ 原文才露出）
            if (onCopyDisplay != null) {
                Card(
                    onClick = {
                        onDismiss()
                        onCopyDisplay()
                    },
                    shape = MaterialTheme.shapes.medium,
                ) {
                    MoreSheetRow(
                        icon = AppIcons.Chat_CopyOutline,
                        text = stringResource(R.string.chat_copy_display),
                    )
                }
            }
            // 编辑
            Card(
                onClick = {
                    onDismiss()
                    onEdit()
                },
                shape = MaterialTheme.shapes.medium,
            ) {
                MoreSheetRow(
                    icon = AppIcons.Chat_Edit,
                    text = stringResource(R.string.chat_edit),
                )
            }
            // 删除（error 容器底色，对齐 MR）
            Card(
                onClick = {
                    onDismiss()
                    onDelete()
                },
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
            ) {
                MoreSheetRow(
                    icon = AppIcons.Settings_Delete,
                    text = stringResource(R.string.chat_delete),
                )
            }
        }
    }
}

/** 面板行：图标 + 标题（titleMedium）。 */
@Composable
private fun MoreSheetRow(icon: ImageVector, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MoreSheetRowSpacing),
        modifier = Modifier
            .fillMaxWidth()
            .padding(MoreSheetRowPadding),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.padding(MoreSheetIconPadding),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

/** 编辑消息对话框：多行公共框（CursorFollowTextField，限高内滚 + 光标跟随）+ 确定/取消。 */
@Composable
internal fun MessageEditDialog(
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_edit)) },
        text = {
            CursorFollowTextField(
                value = draft,
                onValueChange = { draft = it },
                minLines = 3,
                maxLines = 8,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(draft) }) {
                Text(stringResource(R.string.drawer_rename_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.drawer_rename_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun MessageEditDialogPreview() {
    MineChatTheme {
        MessageEditDialog(
            initial = "帮我看看这段代码有什么问题",
            onConfirm = {},
            onDismiss = {},
        )
    }
}
