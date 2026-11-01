package com.mine.minechat.feature.datadetails

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.entityAvatarStyle
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.AssistantUsage
import com.mine.minechat.feature.datadetails.R
import org.koin.androidx.compose.koinViewModel

@Composable
fun AssistantUsageScreen(
    viewModel: AssistantUsageViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val usages by viewModel.usages.collectAsStateWithLifecycle()
    AssistantUsageScreenContent(usages = usages, onBack = onBack)
}

@Composable
private fun AssistantUsageScreenContent(
    usages: List<AssistantUsage>,
    onBack: () -> Unit,
) {
    SettingsPage(title = stringResource(R.string.datadetails_assistant_usage), onBack = onBack) {
        CardGroup {
            if (usages.isEmpty()) {
                item(headlineContent = { Text(stringResource(R.string.datadetails_no_assistant)) })
            } else {
                usages.forEach { usage ->
                    item(
                        leadingContent = {
                            EntityIcon(
                                name = usage.assistantName.take(1).ifBlank { "?" },
                                image = usage.assistantAvatar.ifBlank { null },
                                style = entityAvatarStyle(Dimens.avatarSize),
                            )
                        },
                        headlineContent = { Text(usage.assistantName) },
                        trailingContent = { Text(formatBytes(usage.totalBytes)) },
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantUsageScreenPreview() {
    MineChatTheme {
        AssistantUsageScreenContent(
            usages = listOf(
                AssistantUsage("a1", "默认助手", "", 3_000_000, 700_000, 300_000),
                AssistantUsage("a2", "翻译官", "", 2_000_000, 500_000, 500_000),
            ),
            onBack = {},
        )
    }
}