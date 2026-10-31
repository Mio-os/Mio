package com.mine.minechat.feature.voice.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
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
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.feature.voice.R

/**
 * 新建第一步：**底部协议选择弹层**（用户令 2026-10-31——点加号先出弹层选协议，选完再输名称）。
 *
 * 形态对齐公共实体弹层（`EntityActionSheet` 的头/分割线节奏）：标题 + 分割线 + 单选行
 * （公共 [EntityOptionRow]：首字头像 + 名称 + 单选圆圈），点行即选、选完由调用方关层进名称弹窗。
 *
 * 只有该方向协议多于一个时才出现（ASR = OpenAI 兼容 / 小米 MiMo；TTS 只有一项，调用方直接跳过）。
 */
@Composable
internal fun VoiceProtocolSheet(
    protocols: List<VoiceProtocol>,
    selected: VoiceProtocol,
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
            HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.spacingS))
            Column(modifier = Modifier.padding(horizontal = Dimens.spacingL)) {
                protocols.forEach { protocol ->
                    EntityOptionRow(
                        name = protocol.label,
                        selected = protocol == selected,
                        onClick = { onSelect(protocol) },
                    )
                }
                Text(
                    text = stringResource(R.string.voice_create_protocol_fixed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Dimens.spacingS),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun VoiceProtocolSheetPreview() {
    MineChatTheme {
        VoiceProtocolSheet(
            protocols = listOf(VoiceProtocol.OpenAICompat, VoiceProtocol.XiaomiMiMo),
            selected = VoiceProtocol.OpenAICompat,
            onSelect = {},
            onDismiss = {},
        )
    }
}
