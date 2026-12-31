package com.mine.mio.feature.datadetails

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.AssistantUsage
import com.mine.mio.feature.datadetails.R
import org.koin.androidx.compose.koinViewModel
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines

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
    SettingsPage(
        title = stringResource(R.string.datadetails_assistant_usage),
        onBack = onBack,
        contentScrollable = usages.isNotEmpty(),
    ) {
        if (usages.isEmpty()) {
            EmptyStateHint(
                text = stringResource(R.string.datadetails_no_assistant),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            CardGroup {
                usages.forEach { usage ->
                    item(
                        leadingContent = {
                            EntityIcon(
                                name = usage.assistantName.take(1).ifBlank { "?" },
                                image = usage.assistantAvatar.ifBlank { null },
                                style = entityAvatarStyle(MaterialTheme.mioBaselines.avatarSize),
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
    MioTheme {
        AssistantUsageScreenContent(
            usages = listOf(
                AssistantUsage("a1", "默认助手", "", 3_000_000, 700_000, 300_000),
                AssistantUsage("a2", "翻译官", "", 2_000_000, 500_000, 500_000),
            ),
            onBack = {},
        )
    }
}