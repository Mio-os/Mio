package com.mine.minechat.feature.knowledge.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.knowledge.R

// 新建知识库弹窗：仅名称输入，配置留到详情页再改
@Composable
internal fun KnowledgeCreateDialog(
    name: String,
    canSubmit: Boolean,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.knowledge_create_title)) },
        text = {
            // 名称输入用公共 EditorTextField
            EditorTextField(
                label = stringResource(R.string.knowledge_name_label),
                value = name,
                onValueChange = onNameChange,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = canSubmit) {
                Text(stringResource(R.string.knowledge_create_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.knowledge_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun KnowledgeCreateDialogPreview() {
    MineChatTheme {
        KnowledgeCreateDialog(
            name = "",
            canSubmit = false,
            onNameChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
