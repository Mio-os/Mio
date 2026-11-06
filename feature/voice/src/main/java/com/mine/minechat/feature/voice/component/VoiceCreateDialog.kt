package com.mine.minechat.feature.voice.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.voice.R

// 新建第二步：名称输入弹窗，只取名，其余字段进配置页。
@Composable
internal fun VoiceCreateDialog(
    name: String,
    canSubmit: Boolean,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.voice_create_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                EditorTextField(
                    label = stringResource(R.string.voice_create_name),
                    value = name,
                    onValueChange = onNameChange,
                    placeholder = stringResource(R.string.voice_create_name_placeholder),
                )
                Text(
                    text = stringResource(R.string.voice_create_name_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = canSubmit) {
                Text(stringResource(R.string.voice_create_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.voice_create_cancel))
            }
        },
    )
}

// 删除确认弹窗（复用公共 ConfirmDeleteDialog）。
@Composable
internal fun VoiceDeleteDialog(
    name: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ConfirmDeleteDialog(
        title = stringResource(R.string.voice_delete_title),
        message = stringResource(R.string.voice_delete_message, name),
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

@Preview(showBackground = true)
@Composable
private fun VoiceCreateDialogPreview() {
    MineChatTheme {
        VoiceCreateDialog(
            name = "",
            canSubmit = false,
            onNameChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
