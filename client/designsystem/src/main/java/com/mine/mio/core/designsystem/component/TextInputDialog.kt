package com.mine.mio.core.designsystem.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.theme.MioTheme

// 单行文本输入弹窗（全项目唯一标准）：标题 + 单行输入 + 右下确认（门控）+ 左下「取消」；
// label / placeholder 可选；文案全参数化，文本草稿由调用方持有，本组件无状态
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            EditorTextField(
                label = label,
                value = value,
                onValueChange = onValueChange,
                placeholder = placeholder,
                keyboardType = keyboardType,
                isError = isError,
                supportingText = supportingText,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = confirmEnabled) {
                Text(confirmLabel)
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
