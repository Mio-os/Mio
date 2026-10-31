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
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.feature.voice.R

/**
 * **新建云配置**弹窗（与提供商新建弹窗同构）。
 *
 * ## 先选协议、再取名
 *
 * 点加号后第一步就是把「这条配置走哪种协议」定下来（识别：OpenAI 兼容 / 小米 MiMo；
 * 合成：只有 OpenAI 兼容 ⇒ 不显示选择行）。**创建即定型**：协议决定端点、报文与音频载体，
 * 事后改 = 换一套东西，入口只留「删除重建」——与提供商 API 格式同口径。
 *
 * 名称以下全部下放到配置页；服务地址 / 路径在创建时按所选协议**自动填好**（不再有
 * 「服务地址 / 自定义服务地址」两个字段）。
 */
@Composable
internal fun VoiceCreateDialog(
    protocols: List<VoiceProtocol>,
    protocol: VoiceProtocol,
    name: String,
    canSubmit: Boolean,
    onProtocolSelect: (VoiceProtocol) -> Unit,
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
                // 只有一个协议可选（TTS）时不摆单选行：没有选择就没有误导
                if (protocols.size > 1) {
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                        SegmentedChoiceRow(
                            options = protocols,
                            selected = protocol,
                            onSelect = onProtocolSelect,
                            label = { it.label },
                        )
                        Text(
                            text = stringResource(R.string.voice_create_protocol_fixed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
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
            protocols = listOf(VoiceProtocol.OpenAICompat, VoiceProtocol.XiaomiMiMo),
            protocol = VoiceProtocol.OpenAICompat,
            name = "",
            canSubmit = false,
            onProtocolSelect = {},
            onNameChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
