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
import com.mine.minechat.core.domain.tool.IMAGE_TOOL_ID
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.feature.tools.R

/**
 * 助手·本地工具页「生图」分区（照 [WorkEnvToolsSection] 逐形复刻）：
 * 图片生成工具组开关 ⇄ [Assistant.localTools] + 绑定生图模型行（软引用 [Assistant.imageModelId]
 * 换绑，副标题显示已绑模型名·服务商 / 不绑定；弹窗单选即生效）。
 */
@Composable
internal fun ImageToolsSection(
    assistant: Assistant?,
    imageModels: List<ModelInfo>,
    onToggleTool: (String, Boolean) -> Unit,
    onBindImageModelClick: () -> Unit,
) {
    val a = assistant ?: return
    val bound = imageModels.find { it.id == a.imageModelId }
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_image_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_assistant_image_group)) },
            supportingContent = { Text(stringResource(R.string.tools_assistant_image_group_desc)) },
            trailingContent = {
                Switch(
                    checked = a.localTools.contains(IMAGE_TOOL_ID),
                    onCheckedChange = { onToggleTool(IMAGE_TOOL_ID, it) },
                )
            },
        )
        item(
            onClick = onBindImageModelClick,
            headlineContent = { Text(stringResource(R.string.tools_assistant_image_bind)) },
            supportingContent = {
                Text(
                    bound?.let { "${it.name} · ${it.providerName}" }
                        ?: stringResource(R.string.tools_assistant_image_bind_none),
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
}

@Preview(showBackground = true)
@Composable
private fun ImageToolsSectionPreview() {
    MineChatTheme {
        ImageToolsSection(
            assistant = Assistant(
                id = "a1", name = "默认助手", avatar = "", systemPrompt = "你好",
                modelId = "claude-sonnet", localTools = listOf(IMAGE_TOOL_ID),
                imageModelId = "img1",
            ),
            imageModels = listOf(
                ModelInfo(id = "img1", wireId = "Kwai-Kolors/Kolors", name = "Kolors", providerId = "p1", providerName = "SiliconFlow", type = ModelType.IMAGE),
                ModelInfo(id = "img2", wireId = "gpt-image-1", name = "GPT Image", providerId = "p2", providerName = "OpenAI", type = ModelType.IMAGE),
            ),
            onToggleTool = { _, _ -> },
            onBindImageModelClick = {},
        )
    }
}
