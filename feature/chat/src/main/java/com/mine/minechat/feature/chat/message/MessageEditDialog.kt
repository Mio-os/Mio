package com.mine.minechat.feature.chat.message

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R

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
private fun MessageEditDialogPreview() {
    MineChatTheme {
        MessageEditDialog(
            initial = "帮我看看这段代码有什么问题",
            onConfirm = {},
            onDismiss = {},
        )
    }
}
