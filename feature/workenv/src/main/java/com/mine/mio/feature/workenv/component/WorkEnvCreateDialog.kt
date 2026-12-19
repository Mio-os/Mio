package com.mine.mio.feature.workenv.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.workenv.R

// 新建工作环境（独立容器工具链）弹窗：只需输入名称，统一复用公共 TextInputDialog。
@Composable
internal fun WorkEnvCreateDialog(
    name: String,
    canSubmit: Boolean,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    TextInputDialog(
        title = stringResource(R.string.workenv_create_title),
        label = stringResource(R.string.workenv_name_label),
        value = name,
        onValueChange = onNameChange,
        confirmLabel = stringResource(R.string.workenv_create_submit),
        confirmEnabled = canSubmit,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvCreateDialogPreview() {
    MioTheme {
        WorkEnvCreateDialog(
            name = "Python 容器",
            canSubmit = true,
            onNameChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
