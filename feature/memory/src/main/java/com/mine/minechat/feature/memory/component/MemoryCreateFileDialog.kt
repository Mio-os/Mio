package com.mine.minechat.feature.memory.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.memory.R

/**
 * 新建记忆文件弹窗（M3-5 顶栏「+」，全局/助手两页复用）：单字段（文件名）；
 * 落点前缀由调用方以 [label] 提示（全局 = /profile/ 或 /world/；助手 = /user-view/ 或 /characters/）。
 * 状态自持，确认回抛名字。
 */
@Composable
internal fun CreateFileDialog(
    label: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.memory_create_file_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }) { Text(stringResource(R.string.memory_create_file_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.memory_create_file_cancel)) }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun CreateFileDialogPreview() {
    MineChatTheme {
        CreateFileDialog(label = "文件名（存入 /profile/）", onConfirm = {}, onDismiss = {})
    }
}
