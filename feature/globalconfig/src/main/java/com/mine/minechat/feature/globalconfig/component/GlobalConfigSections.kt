package com.mine.minechat.feature.globalconfig.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ValuePill
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
import com.mine.minechat.feature.globalconfig.R

/*
 * 全局配置页三页签内容（2026-10-27 用户令分类改版；无状态，只读 `state` + 发 [GlobalConfigActions]）：
 *  - **模型配置**：模型选择分区（聊天 / 压缩 / 生图三个模型行）+ 模型参数分区（温度 / Top-p / 上下文压缩）；
 *  - **注入绑定**：提示词注入分区（注入方式 / 预设 / 世界书 / 正则）；
 *  - **功能绑定**：知识库 / 工作环境两行（页签名即分区语义，不另设小标题）。
 *
 * **形状一律复用现成件**（CardGroup 分区 + 行级 supporting = 当前值；长按已绑定项 = 解绑——世界书 / 正则 / 知识库 / 工作环境；
 * 预设永远有一份不设解绑；模型行走公共 ModelSelectSheet，长按当前项 = 解绑写空串）。
 */
/** 页签 ①：模型选择分区（三个模型行）+ 模型参数分区（温度 / Top-p / 上下文压缩）。
 *  ⚠ 页签体**自持 Column**（spacedBy）：AnimatedContent 内容槽是 Box 语义不是 Column——
 *  多个分区裸排会被**叠放在同一位置**（2026-10-27 实机：两分区标题重合、行交错），间距也不进骨架的 spacedBy。 */
@Composable
internal fun GlobalModelTab(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val config = state.config
    val noneSelected = stringResource(R.string.global_config_none_selected)
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        CardGroup(title = { Text(stringResource(R.string.global_config_section_model_select)) }) {
            item(
                onClick = { actions.openPicker(GlobalConfigPicker.ChatModel) },
                headlineContent = { Text(stringResource(R.string.global_config_chat_model)) },
                supportingContent = { Text(state.chatModelName ?: noneSelected) },
            )
            item(
                onClick = { actions.openPicker(GlobalConfigPicker.CompressModel) },
                headlineContent = { Text(stringResource(R.string.global_config_compress_model)) },
                supportingContent = { Text(state.compressModelName ?: noneSelected) },
            )
            item(
                onClick = { actions.openPicker(GlobalConfigPicker.ImageModel) },
                headlineContent = { Text(stringResource(R.string.global_config_image_model)) },
                supportingContent = { Text(state.imageModelName ?: noneSelected) },
            )
        }
        GlobalModelParamsSection(config = config, actions = actions)
    }
}

/** 模型参数分区：温度 / Top-p（行尾值胶囊 + 密码锁滚轮）+ 上下文压缩（公共压缩弹窗入口行）。 */
@Composable
private fun GlobalModelParamsSection(config: SessionConfig, actions: GlobalConfigActions) {
    val offLabel = stringResource(R.string.global_config_off)
    CardGroup(title = { Text(stringResource(R.string.global_config_section_model_params)) }) {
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
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.Compress) },
            headlineContent = { Text(stringResource(R.string.global_config_compress)) },
            supportingContent = { Text(compressSummary(config)) },
        )
    }
}

/** 页签 ②：提示词注入分区（注入方式 / 预设 / 世界书 / 正则；世界书与正则长按解绑）。 */
@Composable
internal fun GlobalInjectTab(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val noneBound = stringResource(R.string.global_config_none_binding)
    CardGroup(title = { Text(stringResource(R.string.global_config_section_inject)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.PromptMode) },
            headlineContent = { Text(stringResource(R.string.global_config_inject_mode)) },
            supportingContent = { Text(stringResource(promptModeLabelRes(state.config.promptMode))) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.Preset) },
            headlineContent = { Text(stringResource(R.string.global_config_preset)) },
            supportingContent = { Text(state.presetName ?: noneBound) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.WorldBook) },
            onLongClick = if (state.worldBookName != null) actions.clearWorldBook else null,
            headlineContent = { Text(stringResource(R.string.global_config_world_book)) },
            supportingContent = { Text(state.worldBookName ?: noneBound) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.Regex) },
            onLongClick = if (state.regexName != null) actions.clearRegex else null,
            headlineContent = { Text(stringResource(R.string.global_config_regex)) },
            supportingContent = { Text(state.regexName ?: noneBound) },
        )
    }
}

/** 页签 ③：功能绑定（知识库 / 工作环境；长按解绑）。 */
@Composable
internal fun GlobalFeatureTab(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val noneBound = stringResource(R.string.global_config_none_binding)
    CardGroup {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.KnowledgeBase) },
            onLongClick = if (state.knowledgeBaseName != null) { { actions.writeKnowledgeBase("") } } else null,
            headlineContent = { Text(stringResource(R.string.global_config_knowledge)) },
            supportingContent = { Text(state.knowledgeBaseName ?: noneBound) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.WorkEnv) },
            onLongClick = if (state.workEnvName != null) { { actions.writeWorkEnv("") } } else null,
            headlineContent = { Text(stringResource(R.string.global_config_workenv)) },
            supportingContent = { Text(state.workEnvName ?: noneBound) },
        )
    }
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
