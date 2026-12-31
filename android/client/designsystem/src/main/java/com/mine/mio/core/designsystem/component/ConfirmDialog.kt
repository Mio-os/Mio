package com.mine.mio.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.styleColors

// 通用确认弹窗唯一 A 类门面（派发至 StylePack.compositeRenderer.ConfirmDialog）。
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmColor: Color = MaterialTheme.styleColors.colorScheme.primary,
) {
    LocalMioStyleKit.current.compositeRenderer.ConfirmDialog(
        title = title,
        message = message,
        confirmLabel = confirmLabel,
        onDismiss = onDismiss,
        onConfirm = onConfirm,
        confirmColor = confirmColor,
    )
}

@Preview(showBackground = true)
@Composable
private fun ConfirmDialogPreview() {
    MioTheme {
        ConfirmDialog(
            title = "取消选择",
            message = "确定取消选择吗？取消后此处将变为「未选择」。",
            confirmLabel = "确定",
            onDismiss = {},
            onConfirm = {},
        )
    }
}
