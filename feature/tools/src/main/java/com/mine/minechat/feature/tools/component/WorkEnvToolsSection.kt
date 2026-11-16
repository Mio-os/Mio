package com.mine.minechat.feature.tools.component

import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.feature.tools.R

// 「工作环境」分区：文件工具组开关 + 绑定工作环境行（软引用换绑，弹窗单选即生效）。
// 数据面 = SessionConfig（助手页喂出厂合成、会话页喂本会话快照）。
// onBindWorkEnvClick null = 不渲染绑定行（任务工具体：任务无工作环境存储位，跟锚走）。
@Composable
internal fun WorkEnvToolsSection(
    config: SessionConfig?,
    workEnvs: List<WorkEnv>,
    onToggleTool: (String, Boolean) -> Unit,
    onBindWorkEnvClick: (() -> Unit)?,
    onWorkDirectoryClick: (() -> Unit)? = null,
    onProjectSourcesClick: (() -> Unit)? = null,
) {
    val c = config ?: return
    val boundName = workEnvs.find { it.id == c.workenvId }?.name
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_workenv_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_assistant_workenv_group)) },
            supportingContent = { Text(stringResource(R.string.tools_assistant_workenv_group_desc)) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(WORKENV_TOOL_ID),
                    onCheckedChange = { onToggleTool(WORKENV_TOOL_ID, it) },
                )
            },
        )
        if (onBindWorkEnvClick != null) {
            item(
                onClick = onBindWorkEnvClick,
                headlineContent = { Text(stringResource(R.string.tools_assistant_workenv_bind)) },
                supportingContent = {
                    Text(
                        when {
                            boundName != null -> boundName
                            c.workenvId.isNotBlank() -> stringResource(R.string.tools_workspace_invalid)
                            else -> stringResource(R.string.tools_assistant_workenv_bind_none)
                        },
                    )
                },
                trailingContent = {
                    Icon(
                        imageVector = AppIcons.Chevron_Right,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                    )
                },
            )
        }
        if (onWorkDirectoryClick != null && boundName != null) {
            item(
                onClick = onWorkDirectoryClick,
                headlineContent = { Text(stringResource(R.string.tools_workspace_directory)) },
                supportingContent = { Text(c.workspaceCwd) },
            )
        }
        if (onProjectSourcesClick != null && c.workspaceContext && boundName != null) {
            item(
                onClick = onProjectSourcesClick,
                headlineContent = { Text(stringResource(R.string.tools_workspace_sources)) },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvToolsSectionPreview() {
    MineChatTheme {
        WorkEnvToolsSection(
            config = SessionConfig(localTools = listOf(WORKENV_TOOL_ID), workenvId = "env1"),
            workEnvs = listOf(WorkEnv(id = "env1", name = "测试区")),
            onToggleTool = { _, _ -> },
            onBindWorkEnvClick = {},
        )
    }
}
