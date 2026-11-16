package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID

@Composable
internal fun ToolToggleSections(
    enabledGroups: List<String>,
    onToggleTool: (String, Boolean) -> Unit,
    showAppConfig: Boolean = true,
) {
    LocalToolSection.entries.forEach { section ->
        if (showAppConfig || section != LocalToolSection.APP_CONFIG) {
            ToolGroupSwitches(section, enabledGroups, onToggleTool)
        }
    }
}

@Composable
private fun ToolGroupSwitches(
    section: LocalToolSection,
    enabledGroups: List<String>,
    onToggleTool: (String, Boolean) -> Unit,
) {
    CardGroup(title = { Text(stringResource(section.title)) }) {
        section.groupIds.forEach { groupId ->
            item(
                headlineContent = { Text(toolSetDisplayName(groupId)) },
                supportingContent = { toolSetSubtitle(groupId)?.let { Text(it) } },
                trailingContent = {
                    Switch(
                        checked = groupId in enabledGroups,
                        onCheckedChange = { onToggleTool(groupId, it) },
                    )
                },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ToolToggleSectionsPreview() {
    MineChatTheme {
        Column {
            ToolToggleSections(enabledGroups = listOf(AGENT_TOOL_ID), onToggleTool = { _, _ -> })
        }
    }
}
