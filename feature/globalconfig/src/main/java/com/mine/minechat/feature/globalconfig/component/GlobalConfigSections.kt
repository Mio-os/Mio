package com.mine.minechat.feature.globalconfig.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.BindingBubble
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ValuePill
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
import com.mine.minechat.feature.globalconfig.R

/**
 * 全局配置页四段内容（无状态，只读 `state` + 发 [GlobalConfigActions]）。
 *
 * **形状一律复用现成件**，本模块不新增视觉语言：
 * - 绑定类（注入方式 / 预设 / 世界书 / 正则 / 压缩模型 / 知识库 / 工作环境 / 生图模型）
 *   = 公共 `BindingBubble`（= 助手 Tavern 绑定页 / 聊天注入页同一件：分区标题 + 卡内标题 + 宽胶囊）；
 *   **长按已绑定项 = 解绑**，没有开关、没有多选；
 * - 「上下文压缩」= 公共 `CompressParamsDialog` 的入口行（值 = 与聊天配置区同款摘要：自动压缩已关闭 / 触发 x% · 保留 y%）；
 * - 采样两行 = 助手模型配置页同款（行尾值胶囊 + 密码锁滚轮）。
 */
@Composable
internal fun GlobalBindingBubbles(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val config = state.config
    val noneBound = stringResource(R.string.global_config_none_binding)
    BindingBubble(
        title = stringResource(R.string.global_config_inject_mode),
        boundName = stringResource(promptModeLabelRes(config.promptMode)),
        noneText = noneBound,
        onClick = { actions.openPicker(GlobalConfigPicker.PromptMode) },
    )
    BindingBubble(
        title = stringResource(R.string.global_config_preset),
        boundName = state.presetName,
        noneText = noneBound,
        onClick = { actions.openPicker(GlobalConfigPicker.Preset) },
    )
    BindingBubble(
        title = stringResource(R.string.global_config_world_book),
        boundName = state.worldBookName,
        noneText = noneBound,
        onClick = { actions.openPicker(GlobalConfigPicker.WorldBook) },
        onLongClick = if (state.worldBookName != null) actions.clearWorldBook else null,
    )
    BindingBubble(
        title = stringResource(R.string.global_config_regex),
        boundName = state.regexName,
        noneText = noneBound,
        onClick = { actions.openPicker(GlobalConfigPicker.Regex) },
        onLongClick = if (state.regexName != null) actions.clearRegex else null,
    )
}

@Composable
internal fun GlobalParamSection(config: SessionConfig, actions: GlobalConfigActions) {
    val offLabel = stringResource(R.string.global_config_off)
    CardGroup(title = { Text(stringResource(R.string.global_config_section_params)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.Temperature) },
            headlineContent = { Text(stringResource(R.string.global_config_temperature)) },
            trailingContent = { ValuePill(text = paramDisplay(config.temperature, offLabel)) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.TopP) },
            headlineContent = { Text(stringResource(R.string.global_config_top_p)) },
            trailingContent = { ValuePill(text = paramDisplay(config.topP, offLabel)) },
        )
    }
}

@Composable
internal fun GlobalCompressBubbles(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val config = state.config
    BindingBubble(
        title = stringResource(R.string.global_config_compress_model),
        boundName = state.compressModelName,
        noneText = stringResource(R.string.global_config_none_selected),
        onClick = { actions.openPicker(GlobalConfigPicker.CompressModel) },
    )
    // 压缩本体：入口行（值 = 与聊天配置区同款摘要），点开 = 公共压缩弹窗
    CardGroup(title = { Text(stringResource(R.string.global_config_compress)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.Compress) },
            headlineContent = { Text(stringResource(R.string.global_config_compress)) },
            supportingContent = { Text(compressSummary(config)) },
        )
    }
}

@Composable
internal fun GlobalReferenceBubbles(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val noneBound = stringResource(R.string.global_config_none_binding)
    BindingBubble(
        title = stringResource(R.string.global_config_knowledge),
        boundName = state.knowledgeBaseName,
        noneText = noneBound,
        onClick = { actions.openPicker(GlobalConfigPicker.KnowledgeBase) },
        onLongClick = if (state.knowledgeBaseName != null) { { actions.writeKnowledgeBase("") } } else null,
    )
    BindingBubble(
        title = stringResource(R.string.global_config_workenv),
        boundName = state.workEnvName,
        noneText = noneBound,
        onClick = { actions.openPicker(GlobalConfigPicker.WorkEnv) },
        onLongClick = if (state.workEnvName != null) { { actions.writeWorkEnv("") } } else null,
    )
    BindingBubble(
        title = stringResource(R.string.global_config_image_model),
        boundName = state.imageModelName,
        noneText = noneBound,
        onClick = { actions.openPicker(GlobalConfigPicker.ImageModel) },
    )
}

/** 压缩摘要：触发档关着（`0`）⇒「自动压缩已关闭」，否则「触发 75% · 保留 30%」（与聊天配置区同串同口径）。 */
@Composable
private fun compressSummary(config: SessionConfig): String =
    if (config.compressTriggerPercent <= 0) {
        stringResource(R.string.global_config_compress_off)
    } else {
        stringResource(
            R.string.global_config_compress_summary,
            config.compressTriggerPercent,
            config.compressKeepPercent,
        )
    }

/** 注入方式 → 文案资源（`SIMPLE` = 普通提示 / `PRESET` = 预设，两值封顶，无第三档）。 */
private fun promptModeLabelRes(mode: PromptMode): Int = when (mode) {
    PromptMode.SIMPLE -> R.string.global_config_prompt_mode_simple
    PromptMode.PRESET -> R.string.global_config_prompt_mode_preset
}
