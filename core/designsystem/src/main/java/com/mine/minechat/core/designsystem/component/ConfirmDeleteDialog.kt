package com.mine.minechat.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 删除确认弹窗（全项目唯一标准）：标题 + 警示文案 + error 红「删除」/ 默认色「取消」；
// 文案全参数化，骨架委托 ConfirmDialog。非破坏性确认用 ConfirmDialog 本体，别借本件
@Composable
fun ConfirmDeleteDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ConfirmDialog(
        title = title,
        message = message,
        confirmLabel = stringResource(R.string.common_delete),
        onDismiss = onDismiss,
        onConfirm = onConfirm,
        confirmColor = MaterialTheme.colorScheme.error,
    )
}

@Preview(showBackground = true)
@Composable
private fun ConfirmDeleteDialogPreview() {
    MineChatTheme {
        ConfirmDeleteDialog(
            title = "删除预设",
            message = "「角色扮演增强」将被永久删除，此操作不可恢复。",
            onDismiss = {},
            onConfirm = {},
        )
    }
}
