package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 新建 + 导入双按钮弹窗（全项目唯一标准）：名称输入 + 「新建」主色实底 + 「导入」描边次按钮；
// 文案全参数化，名称草稿由调用方持有，本组件无状态
@Composable
fun CreateImportDialog(
    title: String,
    nameLabel: String,
    createLabel: String,
    importLabel: String,
    name: String,
    onNameChange: (String) -> Unit,
    onCreateClick: () -> Unit,
    onImportClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(nameLabel) },
                    singleLine = true,
                )
                Button(onClick = onCreateClick, modifier = Modifier.fillMaxWidth()) {
                    Text(createLabel)
                }
                OutlinedButton(onClick = onImportClick, modifier = Modifier.fillMaxWidth()) {
                    Text(importLabel)
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun CreateImportDialogPreview() {
    MineChatTheme {
        CreateImportDialog(
            title = "添加预设",
            nameLabel = "预设名称",
            createLabel = "新建预设",
            importLabel = "导入预设文件",
            name = "翻译预设",
            onNameChange = {},
            onCreateClick = {},
            onImportClick = {},
            onDismiss = {},
        )
    }
}
