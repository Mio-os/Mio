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
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.feature.tools.R

/**
 * 助手·本地工具页「工作环境」分区（照 KnowledgeToolsContent 逐形复刻）：
 * 文件工具组开关 ⇄ [Assistant.localTools] + 绑定工作环境行（软引用 [Assistant.workenvId]
 * 换绑，副标题显示已绑区名 / 不绑定；弹窗单选即生效）。
 */
@Composable
internal fun WorkEnvToolsSection(
    assistant: Assistant?,
    workEnvs: List<WorkEnv>,
    onToggleTool: (String, Boolean) -> Unit,
    onBindWorkEnvClick: () -> Unit,
) {
    val a = assistant ?: return
    val boundName = workEnvs.find { it.id == a.workenvId }?.name
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_workenv_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_assistant_workenv_group)) },
            supportingContent = { Text(stringResource(R.string.tools_assistant_workenv_group_desc)) },
            trailingContent = {
                Switch(
                    checked = a.localTools.contains(WORKENV_TOOL_ID),
                    onCheckedChange = { onToggleTool(WORKENV_TOOL_ID, it) },
                )
            },
        )
        item(
            onClick = onBindWorkEnvClick,
            headlineContent = { Text(stringResource(R.string.tools_assistant_workenv_bind)) },
            supportingContent = {
                Text(boundName ?: stringResource(R.string.tools_assistant_workenv_bind_none))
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
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvToolsSectionPreview() {
    MineChatTheme {
        WorkEnvToolsSection(
            assistant = Assistant(
                id = "a1", name = "默认助手", avatar = "", systemPrompt = "你好",
                modelId = "claude-sonnet", localTools = listOf(WORKENV_TOOL_ID),
                workenvId = "env1",
            ),
            workEnvs = listOf(WorkEnv(id = "env1", name = "测试区")),
            onToggleTool = { _, _ -> },
            onBindWorkEnvClick = {},
        )
    }
}
