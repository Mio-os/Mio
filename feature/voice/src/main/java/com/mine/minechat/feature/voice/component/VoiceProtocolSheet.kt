package com.mine.minechat.feature.voice.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.component.providerBrandIconSpec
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
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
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
                        icon = providerBrandIconSpec(protocol.iconName()),
                        selected = false,
                        onClick = { onSelect(protocol) },
                    )
                }
            }
        }
    }
}

internal fun VoiceProtocol.iconName(): String = when (this) {
    VoiceProtocol.OpenAICompat -> "openai"
    VoiceProtocol.MiMo -> "xiaomimimo"
    VoiceProtocol.Gemini -> "gemini"
    VoiceProtocol.DeepSeek -> "deepseek"
    VoiceProtocol.MiniMax -> "minimax"
    VoiceProtocol.Qwen -> "alibabacloud"
    VoiceProtocol.Grok -> "grok"
    VoiceProtocol.ElevenLabs -> "elevenlabs"
    VoiceProtocol.StepFun -> "stepfun"
    VoiceProtocol.FishAudio -> "fishaudio"
    VoiceProtocol.Doubao -> "doubao"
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
