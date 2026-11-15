package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.mine.minechat.core.designsystem.component.BrandIconType
import com.mine.minechat.core.designsystem.component.EntityIconBackground
import com.mine.minechat.core.designsystem.component.EntityIconSpec
import com.mine.minechat.core.designsystem.component.EntityIconStyle
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ChatChannelPreset
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.R

// 新建第一步：底部 API 格式选择弹层（四档，点行即选）。
@Composable
internal fun ProviderFormatSheet(
    selected: ProviderType,
    onSelect: (ProviderType) -> Unit,
    onPreset: (ChatChannelPreset) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = Dimens.spacingXl),
        ) {
            PresetRows(onPreset)
            Text(
                text = stringResource(R.string.provider_format_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.spacingS))
            Column(modifier = Modifier.padding(horizontal = Dimens.spacingL)) {
                ProviderType.entries.forEach { type ->
                    EntityOptionRow(
                        name = providerTypeName(type),
                        subtitle = stringResource(providerFormatSubtitle(type)),
                        selected = type == selected,
                        onClick = { onSelect(type) },
                        icon = EntityIconSpec(
                            name = providerFormatIconName(type),
                            type = BrandIconType.Provider,
                            style = EntityIconStyle(
                                size = Dimens.entityOptionRowAvatarSize,
                                contentSize = Dimens.entityOptionRowAvatarSize,
                                background = EntityIconBackground.None,
                            ),
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun PresetRows(onPreset: (ChatChannelPreset) -> Unit) {
    Text(
        text = stringResource(R.string.provider_official_channels),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
    )
    Column(modifier = Modifier.padding(horizontal = Dimens.spacingL)) {
        ChatChannelPreset.entries.forEach { preset ->
            EntityOptionRow(
                name = preset.title,
                subtitle = providerTypeName(ProviderType.OpenAI),
                selected = false,
                onClick = { onPreset(preset) },
            )
        }
    }
    HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.spacingS))
}

// 格式行的品牌图标名。
internal fun providerFormatIconName(type: ProviderType): String = when (type) {
    ProviderType.OpenAI -> "openai"
    ProviderType.OpenAIResponses -> "openai"
    ProviderType.Google -> "gemini"
    ProviderType.Claude -> "claude"
}

// 每档的一行说明（端点 + 定位）。
internal fun providerFormatSubtitle(type: ProviderType): Int = when (type) {
    ProviderType.OpenAI -> R.string.provider_format_subtitle_openai
    ProviderType.OpenAIResponses -> R.string.provider_format_subtitle_responses
    ProviderType.Google -> R.string.provider_format_subtitle_gemini
    ProviderType.Claude -> R.string.provider_format_subtitle_claude
}

@Preview(showBackground = true)
@Composable
private fun ProviderFormatSheetPreview() {
    MineChatTheme {
        ProviderFormatSheet(
            selected = ProviderType.OpenAI,
            onSelect = {},
            onPreset = {},
            onDismiss = {},
        )
    }
}
