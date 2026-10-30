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
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.feature.voice.R

/**
 * **新建云配置**弹窗（用户令：只填名称，其余进详情页配）。
 *
 * 与提供商新建同构：一个名称框 + 创建/取消。名称是唯一必填——
 * 模型、地址、密钥全部下放到详情页，避免「新建时就要懂整条链路」。
 *
 * @param kind 由点加号时所在页签决定，只用来在标题旁标明建的是哪一类配置。
 */
@Composable
internal fun VoiceCreateDialog(
    kind: VoiceKind,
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
                Text(
                    text = if (kind == VoiceKind.TTS) {
                        stringResource(R.string.voice_tts_section)
                    } else {
                        stringResource(R.string.voice_asr_section)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                EditorTextField(
                    label = stringResource(R.string.voice_create_name),
                    value = name,
                    onValueChange = onNameChange,
                    placeholder = stringResource(R.string.voice_create_name_placeholder),
                )
                Text(
                    text = stringResource(R.string.voice_create_name_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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

/** 删除确认（复用公共 ConfirmDeleteDialog，与提供商同款）。 */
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
            kind = VoiceKind.TTS,
            name = "",
            canSubmit = false,
            onNameChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
