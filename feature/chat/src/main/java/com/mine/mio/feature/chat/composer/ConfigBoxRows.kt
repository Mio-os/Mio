package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ThinkingConfig
import com.mine.mio.feature.chat.R

// 配置盒菜单行私有尺寸（集中声明）
private val configRowIconSize = 18.dp
private val configRowIconGap = 10.dp
private val configRowValueGap = 10.dp
private val configRowMinHeight = 42.dp
private val configRowHorizontalPadding = 12.dp

// 菜单行：图标 + 标题 + 右对齐当前值（紧凑排布，避免中间留白过大）。
@Composable
internal fun ConfigBoxRow(
    leadingIcon: @Composable () -> Unit,
    title: String,
    value: String,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        contentPadding = PaddingValues(horizontal = configRowHorizontalPadding, vertical = 0.dp),
        modifier = Modifier.defaultMinSize(minHeight = configRowMinHeight),
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                leadingIcon()
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(start = configRowIconGap),
                )
                if (value.isNotEmpty()) {
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.textColors.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier
                            .padding(start = configRowValueGap)
                            .weight(1f),
                    )
                }
            }
        },
        trailingIcon = if (selected) { { ConfigBoxIcon(com.mine.mio.core.designsystem.icon.AppIcons.Settings_Check) } } else null,
        onClick = onClick,
    )
}

@Composable
internal fun ConfigBoxIcon(icon: ImageVector, modifier: Modifier = Modifier) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.size(configRowIconSize),
    )
}

// 思考行值：档位表选中项；空表 = 关闭（原 ConfigTiles 同口径）。
@Composable
internal fun thinkingValue(thinking: ThinkingConfig): String =
    thinking.selectedLabel().ifEmpty { stringResource(R.string.chat_config_thinking_off) }

// 绑定行值：仅展示真实生效的显式绑定，零默认预设兜底伪装。
@Composable
internal fun bindingModeValue(
    config: SessionConfig?,
    assistantName: String? = null,
    presetName: String? = null,
): String {
    val cleanAssistant = assistantName?.trim().orEmpty()
    val cleanPreset = presetName?.trim().orEmpty()
    val hasPresetId = config?.presetId?.isNotBlank() == true
    val parts = buildList {
        if (cleanAssistant.isNotEmpty()) add(cleanAssistant)
        if (cleanPreset.isNotEmpty()) add(cleanPreset)
        else if (hasPresetId) add(stringResource(R.string.chat_config_binding_preset_set))
    }
    if (parts.isNotEmpty()) return parts.joinToString(" · ")
    val hasOtherBinding = config != null && (
        config.regexGroupIds.isNotEmpty() ||
            config.knowledgeBaseId.isNotBlank() ||
            config.workenvId.isNotBlank() ||
            config.imageModelId.isNotBlank() ||
            config.advancedImageProfileId.isNotBlank() ||
            config.videoProfileId.isNotBlank() ||
            config.compressModelId.isNotBlank()
        )
    return if (hasOtherBinding) stringResource(R.string.chat_config_binding_bound)
    else stringResource(R.string.chat_config_binding_none)
}

// 工具行值：常驻本地工具组数（勾选才进上下文），MCP 不计数（原 ConfigTiles 同口径）。
@Composable
internal fun toolsSummary(config: SessionConfig?): String {
    val count = config?.localTools?.size ?: 0
    return if (count > 0) {
        String.format(stringResource(R.string.chat_config_tools_count), count)
    } else {
        stringResource(R.string.chat_config_tools_none)
    }
}
