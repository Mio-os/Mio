package com.mine.mio.feature.memory.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.memory.R

// 新建记忆文件弹窗（全局/助手页复用）：单字段文件名，状态自持，统一复用公共 TextInputDialog 并禁空提交。
@Composable
internal fun CreateFileDialog(
    label: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    TextInputDialog(
        title = stringResource(R.string.memory_create_file_title),
        label = label,
        value = name,
        onValueChange = { name = it },
        confirmLabel = stringResource(R.string.memory_create_file_confirm),
        confirmEnabled = name.isNotBlank(),
        onConfirm = { onConfirm(name) },
        onDismiss = onDismiss,
    )
}

@Preview(showBackground = true)
@Composable
private fun CreateFileDialogPreview() {
    MioTheme {
        CreateFileDialog(label = "文件名（存入 /profile/）", onConfirm = {}, onDismiss = {})
    }
}
