package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.chat.R

// 消息「更多」底部面板：复制显示文本（条件项）/编辑/删除三行走公共 CardGroup 一组，
// 删除行图标与文字同染 error 红；文案需在 Composable 期先解析再传入行 DSL
@Composable
internal fun MessageMoreSheet(
    onDelete: () -> Unit,
    onEdit: () -> Unit,
    onCopyDisplay: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val copyRow = onCopyDisplay?.let {
        MoreSheetRow(
            icon = AppIcons.Chat_CopyOutline,
            label = stringResource(R.string.chat_copy_display),
            onClick = { onDismiss(); it() },
        )
    }
    val editRow = MoreSheetRow(
        icon = AppIcons.Chat_Edit,
        label = stringResource(R.string.chat_edit),
        onClick = { onDismiss(); onEdit() },
    )
    val deleteRow = MoreSheetRow(
        icon = AppIcons.Settings_Delete,
        label = stringResource(R.string.chat_delete),
        destructive = true,
        onClick = { onDismiss(); onDelete() },
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // sheetState 只留 Hidden/Expanded 两档（无半展开档）
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        // dragHandle = null：M3 默认把手的按压发亮/长按 tooltip/点按收面板随包装层整体退役（用户令），
        // 朴素把手作内容首元素补位（InertSheetDragHandle）
        dragHandle = null,
    ) {
        com.mine.minechat.feature.chat.component.InertSheetDragHandle()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.spacingL)
                .padding(top = Dimens.spacingS, bottom = Dimens.spacingL),
        ) {
            CardGroup {
                copyRow?.let { row(it) }
                row(editRow)
                row(deleteRow)
            }
        }
    }
}

// 面板单行内容（非 Composable：文案与图标在此定死，DSL 期只负责发射）
private class MoreSheetRow(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
    val destructive: Boolean = false,
)

// 组内一行：图标（危险行染 error）+ titleMedium 标题；点击即 MoreSheetRow.onClick（调用方先收面板）
private fun CardGroupScope.row(item: MoreSheetRow) {
    this.item(
        onClick = item.onClick,
        leadingContent = {
            Icon(
                imageVector = item.icon,
                contentDescription = null,
                tint = if (item.destructive) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
        headlineContent = {
            Text(
                text = item.label,
                style = MaterialTheme.typography.titleMedium,
                color = if (item.destructive) MaterialTheme.textColors.danger else Color.Unspecified,
            )
        },
    )
}

// 编辑消息对话框：多行公共框（CursorFollowTextField，限高内滚 + 光标跟随）+ 确定/取消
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
            EditorTextField(
                label = null,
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
private fun MessageMoreSheetPreview() {
    MineChatTheme {
        MessageMoreSheet(
            onDelete = {},
            onEdit = {},
            onCopyDisplay = {},
            onDismiss = {},
        )
    }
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
