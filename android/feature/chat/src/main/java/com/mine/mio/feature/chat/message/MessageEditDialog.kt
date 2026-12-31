package com.mine.mio.feature.chat.message

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.R
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioTextButton

// 编辑消息对话框：多行公共框（CursorFollowTextField，限高内滚 + 光标跟随）+ 确定/取消
@Composable
internal fun MessageEditDialog(
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    MioAlertDialog(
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
            MioTextButton(onClick = { onConfirm(draft) }) {
                Text(stringResource(R.string.drawer_rename_confirm))
            }
        },
        dismissButton = {
            MioTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.drawer_rename_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun MessageEditDialogPreview() {
    MioTheme {
        MessageEditDialog(
            initial = "帮我看看这段代码有什么问题",
            onConfirm = {},
            onDismiss = {},
        )
    }
}
