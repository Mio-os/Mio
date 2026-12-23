package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.tool.AGENT_TOOL_ID
import com.mine.mio.core.designsystem.component.MioSwitch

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
                    MioSwitch(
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
    MioTheme {
        Column {
            ToolToggleSections(enabledGroups = listOf(AGENT_TOOL_ID), onToggleTool = { _, _ -> })
        }
    }
}
