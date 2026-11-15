package com.mine.minechat.feature.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

@Composable
fun KnowledgeMemoryScreen(
    state: KnowledgeMemoryUiState,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onCreateKnowledge: () -> Unit,
    onCreateMemory: () -> Unit,
    knowledgeContent: @Composable ColumnScope.() -> Unit,
    memoryContent: @Composable ColumnScope.() -> Unit,
) {
    SettingsTabsPage(
        title = stringResource(R.string.settings_knowledge_memory),
        onBack = onBack,
        tabs = listOf(stringResource(R.string.settings_knowledge), stringResource(R.string.settings_memory)),
        selectedTab = state.selectedTab,
        onTabSelect = onTabSelect,
        topBarActions = {
            IconButton(onClick = if (state.selectedTab == 0) onCreateKnowledge else onCreateMemory) {
                Icon(
                    AppIcons.Add,
                    contentDescription = stringResource(
                        if (state.selectedTab == 0) R.string.settings_create_knowledge else R.string.settings_create_memory,
                    ),
                    modifier = Modifier.size(Dimens.iconMedium),
                )
            }
        },
    ) { page ->
        when (page) {
            0 -> knowledgeContent()
            1 -> memoryContent()
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun KnowledgeMemoryPreview() {
    MineChatTheme {
        KnowledgeMemoryScreen(KnowledgeMemoryUiState(), {}, {}, {}, {}, {}, {})
    }
}
