package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.DEFAULT_COMPRESS_KEEP_PERCENT
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.feature.chat.R
import java.util.Locale

// 配置区私有尺寸：集中声明
private val configTileGap = 10.dp

// 配置区展示层（纯渲染无状态）：思考/参数、工具/记忆、子代理/绑定并排 + 压缩/执行模式整宽，同构 ConfigTile。
// 会话级值由调用方从会话 config 生效快照取好传入；「思考」例外，值来自当前模型，单击弹档位窗。
@Composable
internal fun ConfigTiles(
    thinking: ThinkingConfig,
    temperature: Float?,
    topP: Float?,
    config: SessionConfig?,
    onThinkingClick: () -> Unit,
    onSamplingClick: () -> Unit,
    onToolsClick: () -> Unit,
    onBindingClick: () -> Unit,
    onCompressClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onSubagentClick: () -> Unit,
    onRunModeClick: () -> Unit = {},
    subagentCount: Int,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(configTileGap),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(configTileGap)) {
            ConfigTile(
                icon = AppIcons.Model_Thinking,
                title = stringResource(R.string.chat_config_thinking),
                value = thinking.selectedLabel()
                    .ifEmpty { stringResource(R.string.chat_config_thinking_off) },
                // 思考是模型资源属性：这里只弹档位窗，选中即写回当前模型。
                onClick = onThinkingClick,
                modifier = Modifier.weight(1f),
            )
            ConfigTile(
                icon = AppIcons.Settings_Model,
                title = stringResource(R.string.chat_config_params),
                value = samplingSummary(temperature, topP),
                onClick = onSamplingClick,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(configTileGap)) {
            ConfigTile(
                icon = AppIcons.Settings_Tools,
                title = stringResource(R.string.chat_config_tools),
                value = toolsSummary(
                    config = config,
                    countFormat = stringResource(R.string.chat_config_tools_count),
                    none = stringResource(R.string.chat_config_tools_none),
                ),
                onClick = onToolsClick,
                modifier = Modifier.weight(1f),
            )
            ConfigTile(
                icon = AppIcons.Settings_Memory,
                title = stringResource(R.string.chat_config_memory),
                value = stringResource(R.string.chat_config_memory_value),
                onClick = onMemoryClick,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(configTileGap)) {
            ConfigTile(
                icon = AppIcons.Agent,
                title = stringResource(R.string.chat_config_subagent),
                value = if (subagentCount > 0) {
                    stringResource(R.string.chat_config_subagent_count, subagentCount)
                } else {
                    stringResource(R.string.chat_config_subagent_value)
                },
                onClick = onSubagentClick,
                modifier = Modifier.weight(1f),
            )
            ConfigTile(
                icon = AppIcons.Assistant_TavernBinding,
                title = stringResource(R.string.chat_config_binding),
                // 绑定值 = 模式优先：SIMPLE 显「绑定不生效」，PRESET 显绑定来源短值；细节在注入 sheet/绑定页。
                value = bindingModeValue(config),
                onClick = onBindingClick,
                modifier = Modifier.weight(1f),
            )
        }
        ConfigTile(
            icon = AppIcons.Settings_ContextCompress,
            title = stringResource(R.string.chat_config_compress),
            value = compressSummary(
                triggerPercent = config?.compressTriggerPercent ?: 0,
                keepPercent = config?.compressKeepPercent ?: DEFAULT_COMPRESS_KEEP_PERCENT,
                off = stringResource(R.string.chat_config_compress_trigger_off),
                format = stringResource(R.string.chat_config_compress_value_percent),
            ),
            onClick = onCompressClick,
        )
        ConfigTile(
            icon = AppIcons.Settings_Flow,
            title = stringResource(R.string.chat_config_runmode),
            value = runModeValue(config),
            onClick = onRunModeClick,
        )
    }
}

// 执行模式 tile 值：只保短值（自由/流程），图名与详情在执行模式详情页。
@Composable
private fun runModeValue(config: SessionConfig?): String {
    val mode = config?.runMode ?: com.mine.minechat.core.model.RunMode.DEFAULT
    return stringResource(
        if (mode == com.mine.minechat.core.model.RunMode.FLOW) R.string.chat_runmode_flow
        else R.string.chat_runmode_free,
    )
}

// 绑定 tile 值 = 注入模式优先：SIMPLE 显「绑定不生效」；PRESET 显「已绑定 / 内置默认」短值。
@Composable
private fun bindingModeValue(config: SessionConfig?): String {
    val mode = config?.promptMode ?: PromptMode.DEFAULT
    return if (mode == PromptMode.PRESET) {
        if (config?.presetId?.isNotBlank() == true) stringResource(R.string.chat_config_binding_preset_bound)
        else stringResource(R.string.chat_config_binding_builtin)
    } else {
        stringResource(R.string.chat_config_binding_simple)
    }
}

// 采样摘要：`温度 0.70 · Top-p 关闭`（null = 关闭 = 该键不进请求体；两位小数固定 Locale.US）。
@Composable
private fun samplingSummary(temperature: Float?, topP: Float?): String {
    val off = stringResource(R.string.chat_config_sampling_off)
    val tempText = temperature?.let { String.format(Locale.US, "%.2f", it) } ?: off
    val topPText = topP?.let { String.format(Locale.US, "%.2f", it) } ?: off
    return stringResource(R.string.chat_config_sampling_value, tempText, topPText)
}

// 工具摘要：值 = 常驻本地工具组数（勾选才进上下文），MCP 不计数。
private fun toolsSummary(config: SessionConfig?, countFormat: String, none: String): String {
    val count = config?.localTools?.size ?: 0
    return if (count > 0) String.format(countFormat, count) else none
}

// 自动压缩摘要：触发档为 0 显「已关闭」，否则显「触发 x% · 保留 y%」；不显示 token 换算（配置栏拿不到分母）。
private fun compressSummary(triggerPercent: Int, keepPercent: Int, off: String, format: String): String =
    if (triggerPercent <= 0) off else String.format(format, triggerPercent, keepPercent)
