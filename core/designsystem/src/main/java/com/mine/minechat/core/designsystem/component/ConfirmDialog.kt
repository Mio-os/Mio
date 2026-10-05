package com.mine.minechat.core.designsystem.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 通用确认弹窗（**非破坏语义**）：标题 + 说明 + 主色 [confirmLabel] / 默认色「取消」。
 * 文案与按钮字全参数化（由调用方 feature 的 strings 提供），零业务逻辑——与 [ConfirmDeleteDialog] 同一体例。
 *
 * 为什么与 [ConfirmDeleteDialog] 分家而不是给它加个 label 参数：那个件的确认键**恒为 error 红「删除」**，
 * 那是它存在的全部意义（「全项目唯一删除确认」）。「取消选择」这类动作借用它 ⇒ 红按钮 + 「删除」字样，
 * 用户会以为要删模型 —— 语义相反。故：本件 = 通用确认（中性色），[ConfirmDeleteDialog] = 破坏性确认（红），
 * 两者共用同一份 AlertDialog 骨架（后者委托本件实现），不出现第二份同构私有副本。
 */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmColor: Color = MaterialTheme.colorScheme.primary,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(text = confirmLabel, color = confirmColor)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun ConfirmDialogPreview() {
    MineChatTheme {
        ConfirmDialog(
            title = "取消选择",
            message = "确定取消选择吗？取消后此处将变为「未选择」。",
            confirmLabel = "确定",
            onDismiss = {},
            onConfirm = {},
        )
    }
}