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
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.tools.R

// 「生图」分区：图片生成工具组开关 + 绑定生图模型行（软引用换绑，弹窗单选即生效）。
// 数据面 = SessionConfig（助手页喂出厂合成、会话页喂本会话快照）。
// onBindImageModelClick null = 不渲染绑定行（任务工具体：任务无声图模型存储位，跟锚走）。
@Composable
internal fun ImageToolsSection(
    config: SessionConfig?,
    imageModels: List<ModelInfo>,
    onToggleTool: (String, Boolean) -> Unit,
    onBindImageModelClick: (() -> Unit)?,
) {
    val c = config ?: return
    val bound = imageModels.find { it.id == c.imageModelId }
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_image_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_assistant_image_group)) },
            supportingContent = { Text(stringResource(R.string.tools_assistant_image_group_desc)) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(IMAGE_TOOL_ID),
                    onCheckedChange = { onToggleTool(IMAGE_TOOL_ID, it) },
                )
            },
        )
        if (onBindImageModelClick != null) {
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
}

@Preview(showBackground = true)
@Composable
private fun ImageToolsSectionPreview() {
    MineChatTheme {
        ImageToolsSection(
            config = SessionConfig(localTools = listOf(IMAGE_TOOL_ID), imageModelId = "img1"),
            imageModels = listOf(
                ModelInfo(id = "img1", wireId = "Kwai-Kolors/Kolors", name = "Kolors", providerId = "p1", providerName = "SiliconFlow", type = ModelType.IMAGE),
                ModelInfo(id = "img2", wireId = "gpt-image-1", name = "GPT Image", providerId = "p2", providerName = "OpenAI", type = ModelType.IMAGE),
            ),
            onToggleTool = { _, _ -> },
            onBindImageModelClick = {},
        )
    }
}
