package com.mine.minechat.feature.skill.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.skill.R

// 技能内新建条目弹窗：isFile = 新建文件（空文本落盘）/ 新建文件夹
@Composable
internal fun SkillCreateEntryDialog(
    isFile: Boolean,
    name: String,
    canSubmit: Boolean,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (isFile) R.string.skill_create_file else R.string.skill_create_folder,
                ),
            )
        },
        text = {
            EditorTextField(
                label = stringResource(R.string.skill_entry_name_label),
                value = name,
                onValueChange = onNameChange,
                placeholder = if (isFile) {
                    stringResource(R.string.skill_file_name_hint)
                } else {
                    stringResource(R.string.skill_folder_name_hint)
                },
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = canSubmit) {
                Text(stringResource(R.string.skill_create_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.skill_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun SkillCreateEntryDialogPreview() {
    MineChatTheme {
        SkillCreateEntryDialog(
            isFile = true,
            name = "notes.md",
            canSubmit = true,
            onNameChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
