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
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R

/**
 * 消息「更多」底部面板（对齐 MR ChatMessageActionsSheet，保留编辑 / 删除两项 + 条件第三项）：
 *   - 复制显示文本（[onCopyDisplay] 非空才露出 = 显示层 ≠ 原文时才有条目）：显示正则皮是渲染期
 *     临时变换、不落库（方案 B），此项复制的即屏上所见的变换后全文；
 *   - 编辑：关闭面板并回调 [onEdit]（编辑对话框由调用方持有，面板销毁不影响其弹出）；
 *   - 删除：**图标与文字同染 error 红**（危险行口径同 `EntityActionSheet` 的 destructive），关闭后回调。
 *
 * **三行是「一组」**（2026-10-28 用户裁定）：走公共 [CardGroup]——首尾 20dp 外圆角、组内 2dp 细缝 +
 * 4dp 内圆角、同一底色，视觉上一个整块；条件项（复制显示文本）消失时首尾圆角自动重算，
 * 不留「少一行的半张卡」。危险语义由红色承担，不再铺 errorContainer 满底色卡片。
 *
 * ⚠ [CardGroup] 的 content lambda **不是 `@Composable` 上下文**（DSL 收集期）：文案必须先在此解析，
 * 再经 [MoreSheetRow] 传入（tools 各分区组件同做法）。
 */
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
        // alpha28 迁移：skipPartiallyExpanded=true ≙ 只留 Hidden/Expanded 两档
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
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

/** 面板单行内容（非 Composable：文案与图标在此定死，DSL 期只负责发射）。 */
private class MoreSheetRow(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
    val destructive: Boolean = false,
)

/** 组内一行：图标（危险行染 error）+ titleMedium 标题；点击即 [MoreSheetRow.onClick]（调用方先收面板）。 */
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
                color = if (item.destructive) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
        },
    )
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
