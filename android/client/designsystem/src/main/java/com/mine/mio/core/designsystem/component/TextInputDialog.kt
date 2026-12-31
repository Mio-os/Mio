package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 单行文本输入弹窗唯一 A 类门面（派发至 StylePack.compositeRenderer.TextInputDialog）。
@Composable
fun TextInputDialog(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    label: String? = null,
    placeholder: String? = null,
    confirmEnabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    isError: Boolean = false,
    supportingText: String? = null,
) {
    LocalMioStyleKit.current.compositeRenderer.TextInputDialog(
        title = title,
        value = value,
        onValueChange = onValueChange,
        confirmLabel = confirmLabel,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        label = label,
        placeholder = placeholder,
        confirmEnabled = confirmEnabled,
        keyboardType = keyboardType,
        isError = isError,
        supportingText = supportingText,
    )
}

@Preview(showBackground = true)
@Composable
private fun TextInputDialogPreview() {
    MioTheme {
        TextInputDialog(
            title = "重命名会话",
            value = "主线剧情",
            onValueChange = {},
            placeholder = "输入新名称",
            confirmLabel = "确定",
            onConfirm = {},
            onDismiss = {},
        )
    }
}
