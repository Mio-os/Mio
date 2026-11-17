package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Row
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
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.DEFAULT_COMPRESS_KEEP_PERCENT
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.feature.chat.R

// 配置盒菜单行私有尺寸（集中声明）
private val configRowIconSize = 18.dp
private val configRowIconGap = 10.dp
private val configRowValueGap = 12.dp

// 菜单行：图标 + 标题 + 右对齐当前值（长值省略）。
@Composable
internal fun ConfigBoxRow(
    leadingIcon: @Composable () -> Unit,
    title: String,
    value: String,
    singleLineTitle: Boolean = false,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                leadingIcon()
                val titleModifier = if (singleLineTitle) Modifier.weight(1f) else Modifier
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = if (singleLineTitle) 1 else Int.MAX_VALUE,
                    overflow = if (singleLineTitle) TextOverflow.Ellipsis else TextOverflow.Clip,
                    modifier = titleModifier.padding(start = configRowIconGap),
                )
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
        },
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

// 绑定行值：显绑定来源短值（空绑定 = 内置默认预设）。
@Composable
internal fun bindingModeValue(config: SessionConfig?): String {
    return if (config?.presetId?.isNotBlank() == true) stringResource(R.string.chat_config_binding_preset_bound)
    else stringResource(R.string.chat_config_binding_builtin)
}

// 执行模式行值：自由/流程短值（原 ConfigTiles 同口径）。
@Composable
internal fun runModeValue(config: SessionConfig?): String {
    val mode = config?.runMode ?: RunMode.DEFAULT
    return stringResource(
        if (mode == RunMode.FLOW) R.string.chat_runmode_flow else R.string.chat_runmode_free
    )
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

// 压缩行值：触发档为 0 显「已关闭」，否则显「触发 x% · 保留 y%」（原 ConfigTiles 同口径）。
@Composable
internal fun compressSummary(config: SessionConfig?): String {
    val trigger = config?.compressTriggerPercent ?: 0
    val keep = config?.compressKeepPercent ?: DEFAULT_COMPRESS_KEEP_PERCENT
    return if (trigger <= 0) {
        stringResource(R.string.chat_config_compress_trigger_off)
    } else {
        String.format(stringResource(R.string.chat_config_compress_value_percent), trigger, keep)
    }
}
