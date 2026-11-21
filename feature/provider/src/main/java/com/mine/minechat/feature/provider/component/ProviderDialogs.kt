package com.mine.minechat.feature.provider.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.R

// 提供商类型显示名。
@Composable
internal fun providerTypeName(type: ProviderType): String = when (type) {
    ProviderType.OpenAI -> stringResource(R.string.provider_type_openai)
    ProviderType.OpenAIResponses -> stringResource(R.string.provider_type_openai_responses)
    ProviderType.Google -> stringResource(R.string.provider_type_google)
    ProviderType.Claude -> stringResource(R.string.provider_type_claude)
}

// 三点动作弹层：仅删除，关弹层后进确认弹窗。
@Composable
internal fun ProviderActionSheet(
    provider: Provider,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    EntityActionSheet(
        title = provider.name,
        actions = listOf(
            SheetAction(
                icon = AppIcons.Settings_Delete,
                label = stringResource(R.string.provider_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
    )
}

@Preview(showBackground = true)
@Composable
private fun ProviderActionSheetPreview() {
    MineChatTheme {
        ProviderActionSheet(
            provider = Provider("1", "OpenAI", ProviderType.OpenAI),
            onDelete = {},
            onDismiss = {},
        )
    }
}
