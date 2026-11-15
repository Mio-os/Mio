package com.mine.minechat.feature.voice.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.feature.voice.R

// 选模板后直接创建并打开配置。
@Composable
internal fun VoiceProtocolSheet(
    protocols: List<VoiceProtocol>,
    kind: VoiceKind,
    onSelect: (VoiceProtocol) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = Dimens.spacingXl),
        ) {
            Text(
                text = stringResource(R.string.voice_create_protocol_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
            )
            Column(
                modifier = Modifier
                    .padding(horizontal = Dimens.spacingL)
                    .verticalScroll(rememberScrollState()),
            ) {
                protocols.forEach { protocol ->
                    EntityOptionRow(
                        name = protocol.label,
                        subtitle = protocol.defaultPath(kind),
                        selected = false,
                        onClick = { onSelect(protocol) },
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun VoiceProtocolSheetPreview() {
    MineChatTheme {
        VoiceProtocolSheet(
            protocols = listOf(VoiceProtocol.OpenAICompat, VoiceProtocol.MiMo),
            kind = VoiceKind.TTS,
            onSelect = {},
            onDismiss = {},
        )
    }
}
