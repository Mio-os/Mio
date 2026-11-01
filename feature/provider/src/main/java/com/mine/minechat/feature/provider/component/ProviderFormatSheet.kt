package com.mine.minechat.feature.provider.component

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
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.R

/**
 * 新建第一步：**底部 API 格式选择弹层**（用户令 2026-10-31）。
 *
 * 四档：OpenAI chat completions / OpenAI response / 谷歌 Gemini / Anthropic Claude。
 * 两个 OpenAI 名字只差一个词，**必须带副标题显接口路径**，否则用户只能瞎点。
 *
 * 形态对齐语音页的协议弹层与公共实体弹层：标题 + 分割线 + 单选行；
 * 点行即选、选完由调用方转入名称弹窗。格式**创建即定型**（换格式 = 删除重建），
 * 页面不再额外提示这一句。
 */
@Composable
internal fun ProviderFormatSheet(
    selected: ProviderType,
    onSelect: (ProviderType) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = Dimens.spacingXl),
        ) {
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

/** 格式行的品牌图标名（与 Provider 图标同一套 assets/BrandIconResolver）。 */
internal fun providerFormatIconName(type: ProviderType): String = when (type) {
    ProviderType.OpenAI -> "openai"
    ProviderType.OpenAIResponses -> "openai"
    ProviderType.Google -> "gemini"
    ProviderType.Claude -> "claude"
}

/** 每档的一行说明（端点 + 一句话定位），见 [ProviderFormatSheet] 注释。 */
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
            onDismiss = {},
        )
    }
}
