package com.mine.mio.feature.skill.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.skill.R

// 新建技能弹窗：仅名称输入（名称 = 目录名；SKILL.md 与附属文件在详情页自建），统一复用公共 TextInputDialog
@Composable
internal fun SkillCreateDialog(
    name: String,
    canSubmit: Boolean,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    TextInputDialog(
        title = stringResource(R.string.skill_create_title),
        label = stringResource(R.string.skill_name_label),
        value = name,
        onValueChange = onNameChange,
        confirmLabel = stringResource(R.string.skill_create_submit),
        confirmEnabled = canSubmit,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Preview(showBackground = true)
@Composable
private fun SkillCreateDialogPreview() {
    MioTheme {
        SkillCreateDialog(
            name = "写作风格",
            canSubmit = true,
            onNameChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
