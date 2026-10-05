package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 单行文本输入弹窗（全项目唯一标准）：标题 + 单行 OutlinedTextField +
 * 右下确认（[confirmLabel] / [confirmEnabled] 门控）+ 左下「取消」（common_cancel）。
 * [label] 浮动标签、[placeholder] 占位提示均可选（各调用点二选一或都不用）。
 * 文案全参数化，零业务逻辑；文本草稿由调用方持有（或在其薄包装内自持），本组件无状态。
 * 两次法则：背景图 URL 输入 / 会话重命名 / 正则组重命名三份同构私有副本 →
 * 上提归一（2026-09-18）。多行编辑（消息编辑弹窗）不属本组件形态，不收编。
 */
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
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                label = label?.let { { Text(it) } },
                placeholder = placeholder?.let { { Text(it) } },
                singleLine = true,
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
    MineChatTheme {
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
