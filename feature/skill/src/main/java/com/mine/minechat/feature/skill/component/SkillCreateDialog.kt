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

// 新建技能弹窗：仅名称输入（名称 = 目录名；SKILL.md 与附属文件在详情页自建，2026-11-10 用户裁定）
@Composable
internal fun SkillCreateDialog(
    name: String,
    canSubmit: Boolean,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.skill_create_title)) },
        text = {
            EditorTextField(
                label = stringResource(R.string.skill_name_label),
                value = name,
                onValueChange = onNameChange,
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
private fun SkillCreateDialogPreview() {
    MineChatTheme {
        SkillCreateDialog(
            name = "写作风格",
            canSubmit = true,
            onNameChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
