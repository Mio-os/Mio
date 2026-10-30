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
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.feature.voice.R

/** 新建弹窗最大高度（字段多时内滚，不撑破屏幕）。 */
private val CreateDialogMaxHeight = 480.dp

/**
 * 新建语音配置弹窗：名称 + 模型 + 基址 + 密钥（与 [com.mine.minechat.feature.provider.component.ProviderCreateDialog] 同款 AlertDialog 形态）。
 *
 * ## 为什么只有四个字段
 *
 * 其余（端点路径 / 音频格式 / 分段上限 / 音色）都有合理默认，创建后再调。
 * 新建阶段塞八个字段会让人不知道哪些必填——**先让它能跑起来**。
 *
 * 名称与模型**必填**（`canSubmit` 控制提交按钮）：没有模型名这条配置毫无意义。
 * 基址留空 = 该方向默认（OpenAI）；密钥留空 = 无鉴权（自建服务常态）。
 */
@Composable
internal fun VoiceCreateDialog(
    kind: VoiceKind,
    name: String,
    model: String,
    baseUrl: String,
    apiKey: String,
    canSubmit: Boolean,
    onNameChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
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
                EditorTextField(
                    label = stringResource(R.string.voice_model),
                    value = model,
                    onValueChange = onModelChange,
                    placeholder = stringResource(
                        if (kind == VoiceKind.TTS) R.string.voice_model_placeholder
                        else R.string.voice_asr_model_placeholder,
                    ),
                )
                EditorTextField(
                    label = stringResource(R.string.voice_create_base_url),
                    value = baseUrl,
                    onValueChange = onBaseUrlChange,
                    placeholder = VoiceProfile.defaultBaseUrl(kind),
                )
                EditorTextField(
                    label = stringResource(R.string.voice_create_api_key),
                    value = apiKey,
                    onValueChange = onApiKeyChange,
                    placeholder = stringResource(R.string.voice_create_api_key_hint),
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

/** 删除确认（复用公共 ConfirmDeleteDialog，与提供商同款文案结构）。 */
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
            model = "",
            baseUrl = "",
            apiKey = "",
            canSubmit = false,
            onNameChange = {},
            onModelChange = {},
            onBaseUrlChange = {},
            onApiKeyChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
