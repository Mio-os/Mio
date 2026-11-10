package com.mine.minechat.feature.skill.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.skill.R

// 新建技能弹窗：名称（= 目录名）+ 描述（写入 frontmatter，供模型分流）
@Composable
internal fun SkillCreateDialog(
    name: String,
    description: String,
    canSubmit: Boolean,
    onNameChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.skill_create_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                EditorTextField(
                    label = stringResource(R.string.skill_name_label),
                    value = name,
                    onValueChange = onNameChange,
                )
                EditorTextField(
                    label = stringResource(R.string.skill_description_label),
                    value = description,
                    onValueChange = onDescriptionChange,
                    placeholder = stringResource(R.string.skill_description_hint),
                )
            }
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
            description = "",
            canSubmit = true,
            onNameChange = {},
            onDescriptionChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
