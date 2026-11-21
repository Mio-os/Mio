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

// 通用确认弹窗（非破坏语义）：标题 + 说明 + 主色确认 / 默认色「取消」；文案全参数化。
// 与 ConfirmDeleteDialog 分家：那个确认键恒为 error 红「删除」，本件 = 中性色通用确认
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