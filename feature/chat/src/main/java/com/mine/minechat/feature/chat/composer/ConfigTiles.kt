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

// 配置区私有尺寸（集中声明，design/claude/ui-rules.md §3.7）
private val configTileGap = 10.dp   // 并排两块之间 / 两行之间

/**
 * 配置区展示层（纯渲染，无状态）：思考/参数并排 + 工具/记忆并排 + 子代理/绑定并排 + 压缩整宽，
 * 同构 [ConfigTile]。**会话级值**由调用方从会话 config 生效快照取好传入；
 * 「思考」例外：值来自当前模型（模型页「思考字段」同源），单击弹档位窗。
 * 本文件 = tile 本体；ConfigSection 只留弹窗宿主。
 */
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
                // 值 = 模式优先（#47 快照）：SIMPLE 显「绑定不生效」；PRESET 显绑定来源（已绑定 / 内置默认）。
                // 全名与三件套细节在注入模式 sheet / 助手绑定页，tile 只保短值。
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

/**
 * 执行模式 tile 值（#65 M0）：只保短值——FREE =「自由模式」/ FLOW =「流程模式」；
 * 图名与死引用详情在执行模式详情页（同绑定 tile 先例：tile 不加载候选列表，拿不到名字）。
 */
@Composable
private fun runModeValue(config: SessionConfig?): String {
    val mode = config?.runMode ?: com.mine.minechat.core.model.RunMode.DEFAULT
    return stringResource(
        if (mode == com.mine.minechat.core.model.RunMode.FLOW) R.string.chat_runmode_flow
        else R.string.chat_runmode_free,
    )
}

/**
 * 绑定 tile 值 = 注入模式优先（路线唯一权威 → st-boundary.md §1 第 5 条；#47 快照）：
 *  - SIMPLE ⇒「普通提示 · 绑定不生效」（绑定可保存但不消费，D5）；
 *  - PRESET ⇒ 载荷来源短值：「预设 · 已绑定」/「预设 · 内置默认」（具体名在 sheet/绑定页）。
 */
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

/** 采样摘要：`温度 0.70 · Top-p 关闭`（null = 关闭 = 该键不进请求体；两位小数固定 Locale.US）。 */
@Composable
private fun samplingSummary(temperature: Float?, topP: Float?): String {
    val off = stringResource(R.string.chat_config_sampling_off)
    val tempText = temperature?.let { String.format(Locale.US, "%.2f", it) } ?: off
    val topPText = topP?.let { String.format(Locale.US, "%.2f", it) } ?: off
    return stringResource(R.string.chat_config_sampling_value, tempText, topPText)
}

/** 工具摘要：启用工具总数 = 快照勾组（本地工具组数 + MCP server 勾选数）；0 =「未启用工具」。 */
private fun toolsSummary(config: SessionConfig?, countFormat: String, none: String): String {
    val count = (config?.localTools?.size ?: 0) + (config?.enabledMcpTools?.size ?: 0)
    return if (count > 0) String.format(countFormat, count) else none
}

/**
 * 自动压缩摘要：触发档关着（`0`）⇒「自动压缩已关闭」，否则「触发 75% · 保留 30%」。
 *
 * ⚠ **本块不显示 token 换算**（与助手页不同）：配置栏不加载模型列表 ⇒ 拿不到分母（方案 §3.4），
 * 分母缺失（聊天模型行不存在）的情形由「立即压缩」被拦时的提示兜（§3.6）；这里只显两个百分比。
 */
private fun compressSummary(triggerPercent: Int, keepPercent: Int, off: String, format: String): String =
    if (triggerPercent <= 0) off else String.format(format, triggerPercent, keepPercent)
